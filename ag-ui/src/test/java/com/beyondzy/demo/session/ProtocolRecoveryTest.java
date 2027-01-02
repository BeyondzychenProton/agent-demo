package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;
import static com.beyondzy.demo.session.InputQueueTest.*;
import static com.beyondzy.demo.readmodel.ReadModelStore.json;
import com.beyondzy.demo.support.ChatTestDatabase;
import com.beyondzy.demo.web.chat.req.*;
import io.agentscope.core.session.SessionInbox;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 相同夹具支持 H2 重启和显式隔离 MySQL 的分进程还原。 */
class ProtocolRecoveryTest {
    @TempDir Path temp;
    final String thread="p6-upgrade";
    final BusinessCardTest script=new BusinessCardTest();
    final String marker="P6_DETAIL_ONLY";

    @Test void upgradeAndDrain() throws Exception {
        String phase=System.getProperty("p6.phase","h2");
        assertTrue(Set.of("h2","seed","restore").contains(phase));
        var run=System.getProperty("p6.id","");
        if (!phase.equals("h2")) assertTrue(run.matches("[0-9a-f]{32}"));
        var root=phase.equals("h2")?temp:Path.of("target","p6mysql-"+run,phase+"-workspace").toAbsolutePath();
        try(var db=new ChatTestDatabase(phase.equals("h2")?null:
                "jdbc:mysql://127.0.0.1:13389/openui_acceptance?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai")) {
            if (!phase.equals("restore")) seed(db,root);
            if (phase.equals("h2")) {
                // 只清本用例专属 H2 展示缓存。
                for(String table:List.of("rm_block","rm_content","rm_change","rm_item","rm_pending","rm_raw","rm_head"))
                    db.jdbc.update("DELETE FROM "+table);
            }
            if (!phase.equals("seed")) restore(db,root);
        }
    }

    void seed(ChatTestDatabase db,Path root) throws Exception {
        assertFalse(InputQueue.needsDrain(db.jdbc.getDataSource()));
        try(var sessions=db.sessionsWithDirectory(root,script.model)) {
            var legacy=sessions.submit(thread,"old","旧输入");
            await(()->script.seen.contains("旧输入") && sessions.log(thread).head().owner()==null);
            sessions.enableInputs(db.jdbc.getDataSource(),Clock.systemUTC(),false);
            var q=sessions.inputs();
            q.accept(thread,new SubmitTurnRequest("ui","表单验证",null,"chat-ui-v1","web-pc"));
            await(()->script.seen.contains("表单验证") && sessions.log(thread).head().owner()==null);
            sessions.scanApprovals();
            String message=db.jdbc.queryForObject("SELECT DISTINCT message_id FROM chat_business_card WHERE session_pk=(SELECT id FROM agent_session WHERE session_id=?)",String.class,thread);
            var cards=sessions.cards().window(thread,List.of(message)).items();
            assertEquals(4,cards.size());
            var left=cards.stream().filter(c->"form0".equals(c.schema().ui().node().node())).findFirst().orElseThrow();
            var log=sessions.log(thread);
            long before=log.inbox().head().seq();
            assertEquals(legacy.commandId(),sessions.submit(thread,"old","旧输入").commandId());
            assertThrows(IllegalStateException.class,()->sessions.submit(thread,"old","变更"));
            assertThrows(IllegalStateException.class,()->sessions.submit(thread,"bypass","旧端请求"));
            assertEquals(before,log.inbox().head().seq());
            q.accept(thread,body("approval","等待审批"));
            await(()->!sessions.session(thread).pending().isEmpty() && log.head().owner()==null);
            var request=sessions.session(thread).pending().keySet().iterator().next();
            q.accept(thread,body("later","排队保留"));
            sessions.cards().respond(thread,left.cardId(),new CardResponseRequest("answer",left.sourceVersion(),
                    left.sourceVersion()+".send0",Map.of("period","季度","note",marker)));
            assertThrows(IllegalStateException.class,()->sessions.hideThread(thread));
            assertThrows(IllegalStateException.class,()->sessions.beginRewrite(thread));
            assertThrows(IllegalStateException.class,()->sessions.shareSnapshot(thread));
            sessions.answer(thread,request,"reject","隔离拒绝");
            assertEquals("ready",db.jdbc.queryForObject("SELECT delivery_state FROM chat_approval_decision WHERE interaction_id=?",String.class,request));
            assertEquals(2,q.status(thread).queuedCount());
            sessions.projection().sync(thread);
            assertNotNull(sessions.projection().store().state(thread).checkpoint());
        }
    }

    void restore(ChatTestDatabase db,Path root) throws Exception {
        assertTrue(InputQueue.needsDrain(db.jdbc.getDataSource()));
        try(var sessions=db.sessionsWithDirectory(root,script.model)) {
            sessions.enableInputs(db.jdbc.getDataSource(),Clock.systemUTC(),true,false);
            var q=sessions.inputs();
            assertFalse(q.status(thread).accepting());
            assertThrows(IllegalStateException.class,()->q.accept(thread,body("new","回退期间")));
            assertEquals("later",q.accept(thread,body("later","排队保留")).requestId());
            assertThrows(IllegalStateException.class,()->sessions.submit(thread,"bypass","兼容绕过"));
            await(()->"delivered".equals(q.get(thread,"later").state()));
            await(()->"delivered".equals(q.get(thread,"answer").state()));
            await(()->script.seen.stream().anyMatch(m->m.contains("季度")) && sessions.log(thread).head().owner()==null);
            await(()->!q.status(thread).pending());
            assertEquals(1,Collections.frequency(script.seen,"排队保留"));
            var log=sessions.log(thread);
            var cmds=new SessionInbox(log).snapshot().commands();
            assertEquals(1,cmds.stream().filter(c->"respond".equals(c.kind())).count());
            String id=db.jdbc.queryForObject("SELECT card_id FROM chat_input WHERE request_id='answer' AND session_pk=(SELECT id FROM agent_session WHERE session_id=?)",String.class,thread);
            var card=sessions.cards().detail(thread,id);
            assertEquals(marker,card.answer().values().get("note"));
            assertEquals("answer",sessions.cards().respond(thread,id,new CardResponseRequest("answer",card.sourceVersion(),
                    card.sourceVersion()+".send0",Map.of("period","季度","note",marker))).requestId());
            var another=sessions.cards().window(thread,List.of(card.messageId())).items().stream()
                    .filter(c->"form1".equals(c.schema().ui().node().node())).findFirst().orElseThrow();
            assertThrows(IllegalStateException.class,()->sessions.cards().respond(thread,another.cardId(),
                    new CardResponseRequest("blocked",another.sourceVersion(),another.sourceVersion()+".send2",Map.of("period","月"))));
            long seq=log.head().seq(),inbox=log.inbox().head().seq();
            sessions.projection().sync(thread);
            var store=sessions.projection().store();
            assertEquals(seq,store.state(thread).execSeq());
            var history=json(store.page(thread,50,null));
            assertTrue(history.contains("排队保留") && history.contains("已提交表单"));
            assertFalse(history.contains(marker));
            String shared=sessions.shareSnapshot(thread).toString();
            assertFalse(shared.contains(marker));
            assertFalse(shared.contains("用户已提交操作"));
            assertTrue(shared.contains("已提交业务答复"));
            assertEquals(seq,log.head().seq());
            assertEquals(inbox,log.inbox().head().seq());
            assertEquals(0,q.health(System.currentTimeMillis()).reconciling());
            assertFalse(Files.exists(root.resolve("hold.txt")));
        }
    }
}
