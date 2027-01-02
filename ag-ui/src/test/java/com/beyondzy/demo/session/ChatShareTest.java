package com.beyondzy.demo.session;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.service.chat.impl.ChatShareServiceImpl;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.message.*;
import io.agentscope.core.model.Model;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.util.JsonUtils;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

class ChatShareTest {
    @TempDir Path workspace;
    @Test void shareKeepsSummaryButDoesNotExposeActiveUiSource() {
        var model = mock(Model.class); when(model.getModelName()).thenReturn("share-ui");
        try (var db = new ChatTestDatabase(); var sessions = db.sessionsWithDirectory(workspace, model)) {
            db.agentSessions.register(1, "session-chat", "shared");
            append(sessions, "安排会议", "请填写会议条件。\n\n```openui-lang\nroot = MeetingForm()\n```\n\n北京时间，查询后仍需确认。");
            var service = new ChatShareServiceImpl(sessions, db.shares, db.agentSessions);
            UserContext.run("1", () -> {
                assertFalse(service.preview("shared").toString().contains("MeetingForm"));
                var link = service.shareNow("shared", "ui-share");
                assertFalse(service.current("shared").toString().contains("MeetingForm"));
                String html = service.html(key(link.path()));
                assertTrue(html.contains("请填写会议条件"), html);
                assertTrue(html.contains("交互或可视化内容仅在原会话中查看"), html);
                assertFalse(html.contains("MeetingForm")); assertFalse(html.contains("<form"));
            });
        }
    }
    @Test void freezesWhitelistedContentRotatesAndRevokesLinksWithoutGrantingSessionAccess() {
        var model = mock(Model.class); when(model.getModelName()).thenReturn("share-test");
        try (var db = new ChatTestDatabase(); var sessions = db.sessionsWithDirectory(workspace, model)) {
            db.agentSessions.register(1, "session-chat", "shared");
            append(sessions, "第一问", "**第一答** <img src=x onerror=alert(1)> [恶意链接](javascript:alert(1))");
            var service = new ChatShareServiceImpl(sessions, db.shares, db.agentSessions);
            UserContext.run("1", () -> {
                var preview = service.preview("shared"); assertEquals(2, preview.messages().size());
                var shared = service.publish("shared", "create", 0, preview.seq());
                assertEquals(shared.path(), service.publish("shared", "create", 0, preview.seq()).path());
                String key = key(shared.path()); String html = service.html(key);
                assertTrue(UserContext.call("", () -> service.html(key)).contains("第一问"));
                assertThrows(ResponseStatusException.class, () -> service.html(key.toUpperCase(Locale.ROOT)));
                assertTrue(html.contains("<strong>第一答</strong>")); assertFalse(html.contains("工具秘密"));
                assertFalse(html.contains("<img")); assertFalse(html.contains("href=\"javascript:"));
                UserContext.run("2", () -> assertThrows(RuntimeException.class, () -> service.current("shared")));
                append(sessions, "新问题", "新回答");
                assertFalse(service.html(key).contains("新回答"));
                assertThrows(IllegalStateException.class, () -> service.publish("shared", "stale", shared.revision(), preview.seq()));
                var updated = service.publish("shared", "update", shared.revision(), service.preview("shared").seq());
                assertThrows(ResponseStatusException.class, () -> service.html(key));
                assertTrue(service.html(key(updated.path())).contains("新回答"));
                assertThrows(IllegalStateException.class, () -> service.revoke("shared", shared.revision()));
                service.revoke("shared", updated.revision());
                assertThrows(ResponseStatusException.class, () -> service.html(key(updated.path())));
                assertThrows(IllegalStateException.class, () -> service.publish("shared", "update", updated.revision(), service.preview("shared").seq()));
                var again = service.publish("shared", "again", service.current("shared").revision(), service.preview("shared").seq());
                var direct = service.shareNow("shared", "one-click");
                assertEquals(direct, service.shareNow("shared", "one-click"));
                assertTrue(service.html(key(direct.path())).contains("新回答"));
                assertThrows(ResponseStatusException.class, () -> service.html(key(again.path())));
                sessions.hideThread("shared");
                assertThrows(ResponseStatusException.class, () -> service.html(key(direct.path())));
            });
            verify(model, never()).stream(anyList(), anyList(), any());
        }
    }
    @Test void javaAndBrowserUseTheSameTopLevelFenceFixtures() throws Exception {
        var fixtures = ReadModelFixtures.read();
        var parser = org.commonmark.parser.Parser.builder().build();
        for (var fixture : fixtures) {
            int active = 0;
            var doc = parser.parse((String) fixture.get("text"));
            for (var child = doc.getFirstChild(); child != null; child = child.getNext()) {
                if (child instanceof org.commonmark.node.FencedCodeBlock block
                        && "openui-lang".equals(block.getInfo().strip().split("\\s+", 2)[0])) active++;
            }
            assertEquals(((Number) fixture.get("active")).intValue(), active, fixture.toString());
            String readable = com.beyondzy.demo.service.chat.impl.OpenUiMarkdown.readable((String) fixture.get("text"));
            assertEquals(active > 0, readable.contains("仅在原会话中查看"));
            if (active == 0) assertEquals(fixture.get("text"), readable);
        }
    }
    private static final class ReadModelFixtures {
        @SuppressWarnings("unchecked")
        static List<Map<String, Object>> read() throws java.io.IOException {
            return JsonUtils.getJsonCodec().fromJson(java.nio.file.Files.readString(Path.of("../frontend/tests/fixtures/openui-fences.json")), List.class);
        }
    }
    private static String key(String path) { return path.substring(7, path.length() - 5); }
    private static void append(ChatSessions sessions, String question, String answer) {
        var log = sessions.log("shared"); var writer = log.acquire("seed", Duration.ofSeconds(10));
        try {
            long seq = log.head().seq(); List<SessionEvent> facts = new ArrayList<>();
            for (var entry : List.of(Map.entry("message/user", Msg.builder().role(MsgRole.USER).textContent(question).build()),
                    Map.entry("message/assistant", Msg.builder().role(MsgRole.ASSISTANT).textContent("工具秘密").build()),
                    Map.entry("turn/output", Msg.builder().role(MsgRole.ASSISTANT).textContent(answer).build())))
                facts.add(new SessionEvent(1, UUID.randomUUID().toString(), ++seq, System.currentTimeMillis(), entry.getKey(), "seed", "turn" + seq, true,
                        JsonUtils.getJsonCodec().toJson(Map.of("message", entry.getValue(), "status", "completed"))));
            log.commit(writer, UUID.randomUUID().toString(), log.head().seq(), facts);
        } finally { log.release(writer); }
    }
}
