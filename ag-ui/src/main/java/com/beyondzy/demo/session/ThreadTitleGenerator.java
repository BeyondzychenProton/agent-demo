package com.beyondzy.demo.session;

import com.beyondzy.demo.readmodel.ChatItems;
import com.beyondzy.demo.readmodel.ChatHistory;
import com.beyondzy.demo.service.session.AgentSessionService;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.agentscope.core.session.SessionLog;
import io.agentscope.core.util.JsonUtils;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import org.slf4j.LoggerFactory;

/** 使用独立的无工具模型请求生成标题；数据库 CAS 保护手动名称和重复回调。 */
public final class ThreadTitleGenerator implements AutoCloseable {
    private static final java.util.regex.Pattern EMPHASIS_WRAPPER =
            java.util.regex.Pattern.compile("^(\\*{1,3})(\\S(?:.*\\S)?)\\1$");
    private final Model model;
    private final AgentSessionService sessions;
    private final ExecutorService worker = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32), Thread.ofPlatform().name("thread-title-", 0).daemon(true).factory(),
            new ThreadPoolExecutor.AbortPolicy());

    public ThreadTitleGenerator(Model model, AgentSessionService sessions) {
        this.model = model;
        this.sessions = sessions;
    }

    public void afterTurn(String userId, String agentId, String sessionId, String turnId, Supplier<SessionLog> log) {
        if (sessions == null || userId == null || !userId.matches("[1-9][0-9]{0,18}")) return;
        try {
            worker.execute(() -> {
                try { generate(Long.parseLong(userId), agentId, sessionId, turnId, log); }
                catch (RuntimeException error) {
                    // 不记录问答、模型原文或供应商异常文本，避免泄露内容和凭据。
                    LoggerFactory.getLogger(getClass()).warn("会话标题生成未完成，保留原名称：{}", error.getClass().getSimpleName());
                }
            });
        } catch (RejectedExecutionException busy) {
            LoggerFactory.getLogger(getClass()).warn("会话标题生成队列已满或已关闭，保留原名称");
        }
    }

    private void generate(long user, String agent, String session, String turnId, Supplier<SessionLog> source) {
        if (sessions.title(user, agent, session) != null) return;
        var log = source.get();
        String firstTurn = null, question = null, answer = null;
        long questionSeq = 0;
        boolean completed = false;
        // 首轮可因审批多次恢复，按逻辑 turn 而非模型调用次数确定边界。
        for (var event : ChatHistory.visibleEvents(log, log.head().seq())) {
            if (firstTurn == null && "turn/start".equals(event.type())) firstTurn = event.turnId();
            if (firstTurn == null || !firstTurn.equals(event.turnId())) continue;
            if ("message/user".equals(event.type()) && question == null && event.data().get("message") != null) {
                var msg = JsonUtils.getJsonCodec().convertValue(event.data().get("message"), Msg.class);
                if (msg.getRole() == MsgRole.USER) { question = msg.getTextContent(); questionSeq = event.seq(); }
            }
            if (ChatItems.isCompletedOutput(event) && event.data().get("message") != null) {
                var msg = JsonUtils.getJsonCodec().convertValue(event.data().get("message"), Msg.class);
                if (msg.getRole() == MsgRole.ASSISTANT) answer = msg.getTextContent();
            }
            if ("run/end".equals(event.type())) completed = "completed".equals(event.data().get("status"));
        }
        if (!Objects.equals(firstTurn, turnId) || !completed
                || question == null || question.isBlank() || answer == null || answer.isBlank()) return;
        if (!sessions.claimTitleGeneration(user, agent, session)) return;
        if (sessions.title(user, agent, session) != null) return;
        String prompt;
        try (var input = getClass().getResourceAsStream("/prompts/thread-title.txt")) {
            if (input == null) throw new IllegalStateException("标题提示词缺失");
            prompt = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (java.io.IOException error) { throw new IllegalStateException("标题提示词读取失败", error); }
        // 沿用 DeepSeek Harness 首消息策略：只传用户首问，避免长回答把短主题扩写成摘要。
        var messages = List.of(Msg.builder().role(MsgRole.SYSTEM).textContent(prompt).build(),
                Msg.builder().role(MsgRole.USER).textContent(
                        "Generate the session title from this JSON array of human messages:\n"
                        + JsonUtils.getJsonCodec().toJson(List.of(Map.of("seq", questionSeq,
                                "text", bounded(question))))).build());
        var text = new StringBuilder();
        model.stream(messages, List.of(), GenerateOptions.builder().toolChoice(new ToolChoice.None())
                        .temperature(0.2).maxTokens(4096).build())
                .doOnNext(chunk -> {
                    if (chunk.getContent() == null) return;
                    for (var block : chunk.getContent()) {
                        if (block instanceof ToolUseBlock) throw new IllegalStateException("标题生成禁止调用工具");
                        if (block instanceof TextBlock value && value.getText() != null) text.append(value.getText());
                    }
                    if (text.length() > 2048) throw new IllegalStateException("标题响应过长");
                }).then().block(Duration.ofSeconds(30));
        String title = parseTitle(text.toString());
        sessions.nameIfAbsent(user, agent, session, title);
    }

    private static String bounded(String value) {
        return value.length() <= 12000 ? value : value.substring(0, 12000) + "\n[内容已截断]";
    }

    static String parseTitle(String response) {
        // 对齐上游：取第一行非空标题，仅去除整行外包的 1～3 个星号强调标记。
        String title = response.lines().map(String::strip).filter(line -> !line.isEmpty()).findFirst().orElse("");
        var wrapper = EMPHASIS_WRAPPER.matcher(title);
        if (wrapper.matches() && !wrapper.group(2).contains(wrapper.group(1))) title = wrapper.group(2);
        boolean chinese = title.codePoints().anyMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN);
        if (title.isEmpty() || title.codePointCount(0, title.length()) > (chinese ? 24 : 100)
                || title.codePoints().anyMatch(Character::isISOControl)
                || title.startsWith("{") || title.startsWith("[") || title.startsWith("<") || title.startsWith("```"))
            throw new IllegalArgumentException("标题长度或内容无效");
        return title;
    }

    @Override public void close() {
        worker.shutdown();
        try { if (!worker.awaitTermination(2, TimeUnit.SECONDS)) worker.shutdownNow(); }
        catch (InterruptedException error) { worker.shutdownNow(); Thread.currentThread().interrupt(); }
    }
}
