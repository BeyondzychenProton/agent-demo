package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;

/** 真实 Harness、持久日志与 H2 对象存储；模型仅使用隔离替身。 */
class ThreadTitleIntegrationTest {
    @TempDir Path workspace;
    static class TitleModel implements Model {
        final AtomicInteger titles = new AtomicInteger();
        final CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        volatile List<Msg> titleInput;
        String output = "18会议室空闲查询";
        boolean hold;
        public String getModelName() { return "isolated-title-model"; }
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            if (tools.isEmpty()) return Flux.defer(() -> {
                titles.incrementAndGet(); titleInput = messages; started.countDown();
                if (hold) {
                    try { if (!release.await(10, TimeUnit.SECONDS)) return Flux.error(new IllegalStateException("测试超时")); }
                    catch (InterruptedException error) { Thread.currentThread().interrupt(); return Flux.error(error); }
                }
                return reply(output);
            });
            return reply("18会议室今天下午3点空闲。");
        }
        private Flux<ChatResponse> reply(String text) {
            return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString())
                    .content(List.of(TextBlock.builder().text(text).build())).finishReason("stop").build());
        }
    }
    static void await(BooleanSupplier check) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadline) { if (check.getAsBoolean()) return; Thread.sleep(25); }
        fail("等待首轮标题/命令收口超时");
    }

    @Test void firstCompletedAnswerGeneratesOnceAndSurvivesReopening() throws Exception {
        var model = new TitleModel();
        try (var db = new ChatTestDatabase()) {
            try (var sessions = db.sessionsWithDirectory(workspace, model)) {
                sessions.submit("title-test", "first", "今天下午3点18会议室是否空闲？");
                await(() -> "18会议室空闲查询".equals(sessions.savedTitle("title-test")));
                assertEquals("18会议室空闲查询", sessions.thread("title-test").title());
                var initial = sessions.threads(20, null).threads().getFirst();
                assertEquals(SessionActivity.history(sessions.log("title-test")).last, initial.updatedAt());
                var replay = sessions.submitWithActivity("title-test", "first", "今天下午3点18会议室是否空闲？",
                        null, null, null, null, null);
                assertEquals(initial.updatedAt(), replay.lastMessageTime());
                assertEquals(initial.updatedAt(), sessions.threads(20, null).threads().getFirst().updatedAt());
                var controller = new com.beyondzy.demo.web.readmodel.ReadModelController(sessions);
                String view = controller.view("title-test", 50, null).contextWrite(ChatTestDatabase.security())
                        .block(Duration.ofSeconds(5));
                var parsed = io.agentscope.core.util.JsonUtils.getJsonCodec().fromJson(view, Map.class);
                String cursor = (String) ((Map<?, ?>) parsed.get("page")).get("eventCursor");
                var titleEvent = controller.events("title-test", cursor, null)
                        .filter(frame -> "thread-title".equals(frame.event())).next()
                        .contextWrite(ChatTestDatabase.security()).block(Duration.ofSeconds(5));
                assertNotNull(titleEvent);
                assertTrue(titleEvent.data().contains("18会议室空闲查询"));
                assertTrue(titleEvent.data().contains("titleRevision"));
                assertEquals(2, model.titleInput.size());
                assertEquals(MsgRole.SYSTEM, model.titleInput.getFirst().getRole());
                String prompt = model.titleInput.getFirst().getTextContent();
                assertTrue(prompt.contains("Aim for about 5 words in non-CJK languages or 10 CJK characters."));
                assertFalse(prompt.contains("6～16"));
                String data = model.titleInput.getLast().getTextContent();
                assertTrue(data.contains("今天下午3点18会议室是否空闲？"));
                assertTrue(data.startsWith("Generate the session title from this JSON array of human messages:\n["));
                assertFalse(data.contains("18会议室今天下午3点空闲。"));
                sessions.submit("title-test", "second", "再查询明天");
                await(() -> sessions.task("title-test", "second").settled());
                assertTrue(sessions.threads(20, null).threads().getFirst().updatedAt() > initial.updatedAt());
                assertEquals(1, model.titles.get());
                assertNull(db.agentSessions.title(2, com.beyondzy.demo.config.skill.SkillJdbc.SESSION_AGENT, "title-test"));
            }
            try (var reopened = db.sessionsWithDirectory(workspace, model)) {
                assertEquals("18会议室空闲查询", reopened.thread("title-test").title());
                assertEquals(1, model.titles.get());
            }
        }
    }

    @Test void manualRenameWinsWhileSlowTitleDoesNotBlockAnswer() throws Exception {
        var model = new TitleModel(); model.hold = true;
        try (var db = new ChatTestDatabase()) {
            try (var sessions = db.sessionsWithDirectory(workspace, model)) {
                try {
                    sessions.submit("manual", "first", "查会议室");
                    assertTrue(model.started.await(15, TimeUnit.SECONDS));
                    await(() -> sessions.task("manual", "first").settled());
                    assertNull(sessions.savedTitle("manual"));
                    sessions.renameThread("manual", "我的会议安排");
                    model.release.countDown();
                } finally { model.release.countDown(); }
            }
            assertEquals("我的会议安排", db.agentSessions.title(1,
                    com.beyondzy.demo.config.skill.SkillJdbc.SESSION_AGENT, "manual"));
        }
    }

    @Test void invalidGenerationKeepsFallbackAndIsNotRetriedOnFollowingTurns() throws Exception {
        var model = new TitleModel(); model.output = "";
        try (var db = new ChatTestDatabase(); var sessions = db.sessionsWithDirectory(workspace, model)) {
            sessions.submit("invalid", "first", "查看会议室空闲情况");
            assertTrue(model.started.await(15, TimeUnit.SECONDS));
            await(() -> sessions.task("invalid", "first").settled());
            sessions.submit("invalid", "second", "再查一次");
            await(() -> sessions.task("invalid", "second").settled());
            assertNull(sessions.savedTitle("invalid"));
            assertEquals("查看会议室空闲情况", sessions.thread("invalid").title());
            assertEquals(1, model.titles.get());
        }
    }
}
