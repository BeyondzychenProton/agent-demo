package com.beyondzy.demo.session;

import com.beyondzy.demo.service.chat.impl.HtmlArtifactMarkdown;
import com.beyondzy.demo.service.chat.impl.ChatShareServiceImpl;
import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.model.Model;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

/** 正文复制、冻结及旧快照兜底不公开可执行引用。 */
class HtmlArtifactBoundaryTest {
    @TempDir Path workspace;
    static final String ID = "0123456789abcdef0123456789abcdef";
    static final String REF = "::html-artifact{id=\"" + ID + "\"}";
    private static void append(ChatSessions sessions, String question, String answer) {
        var log = sessions.log("shared"); var writer = log.acquire("seed", java.time.Duration.ofSeconds(10));
        try {
            var message = io.agentscope.core.message.Msg.builder().role(io.agentscope.core.message.MsgRole.ASSISTANT).textContent(answer).build();
            log.commit(writer, "seed", 0, java.util.List.of(new io.agentscope.core.session.SessionEvent(1, "seed", 1, System.currentTimeMillis(),
                    "turn/output", "run", "turn", true, io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(java.util.Map.of("message", message, "status", "completed")))));
        } finally { log.release(writer); }
    }
    @Test void 仅顶层独立引用转可读摘要静态示例保持() {
        assertEquals(HtmlArtifactMarkdown.NOTICE, HtmlArtifactMarkdown.readable(REF));
        for (String example : new String[]{"```text\n" + REF + "\n```", "> " + REF, "- " + REF, "`" + REF + "`", "前缀 " + REF})
            assertEquals(example, HtmlArtifactMarkdown.readable(example));
    }
    @Test void 独立重写请求不含源码与引用输出也转摘要() throws Exception {
        String marker = "REWRITE_HTML_SOURCE_UNIQUE_04ef";
        var captured = new java.util.concurrent.atomic.AtomicReference<String>();
        var model = new Model() {
            public String getModelName() { return "rewrite-boundary"; }
            public reactor.core.publisher.Flux<io.agentscope.core.model.ChatResponse> stream(java.util.List<io.agentscope.core.message.Msg> messages,
                    java.util.List<io.agentscope.core.model.ToolSchema> tools, io.agentscope.core.model.GenerateOptions options) {
                captured.set(io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(messages));
                assertTrue(tools.isEmpty());
                return reactor.core.publisher.Flux.just(io.agentscope.core.model.ChatResponse.builder().id("rewrite")
                        .content(java.util.List.of(io.agentscope.core.message.TextBlock.builder().text(REF).build())).build());
            }
        };
        try (var db = new ChatTestDatabase(); var sessions = db.sessionsWithDirectory(workspace, model);
             var actions = new com.beyondzy.demo.service.chat.impl.AnswerActionServiceImpl(sessions, db.answerVersions, db.answerFeedback)) {
            db.agentSessions.register(1, "session-chat", "shared");
            var log = sessions.log("shared"); var writer = log.acquire("seed", java.time.Duration.ofSeconds(10));
            String text = "模拟结果。\n\n" + REF;
            try {
                var call = io.agentscope.core.message.ToolUseBlock.builder().id("artifact").name("save_html_artifact")
                        .input(java.util.Map.of("html", marker)).content(marker).build();
                var tool = io.agentscope.core.message.ToolResultBlock.builder().id("artifact").name("save_html_artifact")
                        .output(java.util.List.of(io.agentscope.core.message.TextBlock.builder().text(marker).build())).build();
                var use = io.agentscope.core.message.Msg.builder().role(io.agentscope.core.message.MsgRole.ASSISTANT).content(java.util.List.of(call)).build();
                var result = io.agentscope.core.message.Msg.builder().role(io.agentscope.core.message.MsgRole.TOOL).content(java.util.List.of(tool)).build();
                var answer = io.agentscope.core.message.Msg.builder().id("answer").role(io.agentscope.core.message.MsgRole.ASSISTANT).textContent(text).build();
                var facts = new java.util.ArrayList<io.agentscope.core.session.SessionEvent>(); long seq = 0;
                for (var entry : java.util.List.of(java.util.Map.entry("message/assistant", use), java.util.Map.entry("tool/result", result), java.util.Map.entry("turn/output", answer)))
                    facts.add(new io.agentscope.core.session.SessionEvent(1, "e" + (++seq), seq, System.currentTimeMillis(), entry.getKey(), "run", "turn", true,
                            io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(java.util.Map.of("message", entry.getValue(), "status", "completed"))));
                log.commit(writer, "seed", 0, facts);
            } finally { log.release(writer); }
            var body = UserContext.call("1", () -> actions.regenerate("shared", "answer", "rewrite", com.beyondzy.demo.service.chat.impl.AnswerActionServiceImpl.hash(text)));
            long until = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
            while (System.nanoTime() < until && !"COMPLETED".equals(body.status()) && !"FAILED".equals(body.status())) {
                Thread.sleep(20); String version = body.id(); body = UserContext.call("1", () -> actions.body("shared", "answer", version));
            }
            assertEquals("COMPLETED", body.status(), body.error());
            assertNotNull(captured.get()); assertFalse(captured.get().contains(marker)); assertFalse(captured.get().contains(ID));
            assertEquals(HtmlArtifactMarkdown.NOTICE, body.text());
            assertTrue(io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(sessions.snapshot("shared")).contains(marker));
        }
    }
    @Test void 新旧分享快照均没有产物编号() {
        var model = mock(Model.class); when(model.getModelName()).thenReturn("artifact-share");
        try (var db = new ChatTestDatabase(); var sessions = db.sessionsWithDirectory(workspace, model)) {
            db.agentSessions.register(1, "session-chat", "shared");
            append(sessions, "模拟图表", "结果如下。\n\n" + REF);
            var service = new ChatShareServiceImpl(sessions, db.shares, db.agentSessions);
            UserContext.run("1", () -> {
                var preview = service.preview("shared");
                assertFalse(preview.messages().toString().contains(ID));
                var link = service.shareNow("shared", "html-share");
                String key = link.path().substring("/share/".length(), link.path().length() - 5);
                assertFalse(service.html(key).contains(ID));
                // 模拟已有快照仍保存原引用，读取兜底不能依赖新冻结时的转换。
                db.jdbc.update("UPDATE chat_share SET snapshot_json = ?", io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(sessions.shareSnapshot("shared")));
                assertFalse(service.html(key).contains(ID));
            });
        }
    }
}
