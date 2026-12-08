package com.beyondzy.demo.session;

import com.beyondzy.demo.config.chat.*;
import com.beyondzy.demo.enums.chat.OpenUiGenerationMode;
import com.beyondzy.demo.readmodel.ReadModelStore;
import com.beyondzy.demo.support.ChatTestDatabase;
import java.nio.file.*;
import java.util.*;

/** Local controlled Harness timing, deliberately separate from real provider network latency. */
public final class OpenUiHarnessBenchmark {
    public static void main(String[] args) throws Exception {
        ((ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME))
                .setLevel(ch.qos.logback.classic.Level.ERROR);
        Path root = Files.createTempDirectory("openui-benchmark-"); var report = new LinkedHashMap<String, Object>();
        report.put("workspace", root.toString()); report.put("java", System.getProperty("java.version"));
        report.put("os", System.getProperty("os.name")); report.put("processors", Runtime.getRuntime().availableProcessors());
        for (var mode : List.of(OpenUiGenerationMode.INLINE, OpenUiGenerationMode.ON_DEMAND)) {
            var times = new ArrayList<Double>(); var settledTimes = new ArrayList<Double>();
            var firstText = new java.util.concurrent.atomic.AtomicLong();
            var model = new OpenUiCatalogTest.Script() {
                @Override public reactor.core.publisher.Flux<io.agentscope.core.model.ChatResponse> stream(java.util.List<io.agentscope.core.message.Msg> messages,
                        java.util.List<io.agentscope.core.model.ToolSchema> tools, io.agentscope.core.model.GenerateOptions options) {
                    return super.stream(messages, tools, options).doOnNext(response -> firstText.compareAndSet(0, System.nanoTime()));
                }
            };
            try (var db = new ChatTestDatabase(); var sessions = db.sessionsWithDirectory(root.resolve(mode.code()), model, List.of(), OpenUiCatalogTest.policy(mode, true))) {
                for (int i = -5; i < 100; i++) {
                    firstText.set(0); long start = System.nanoTime(); String thread = "ordinary-" + (i + 5);
                    sessions.submit(thread, "request", "普通问答", null, OpenUiTurnMiddleware.VERSION, "web-pc");
                    OpenUiCatalogTest.settled(sessions, thread, "request");
                    if (i >= 0) { times.add((firstText.get() - start) / 1e6); settledTimes.add((System.nanoTime() - start) / 1e6); }
                }
            }
            report.put(mode.code() + "OrdinaryFirstModelText", stats(times)); report.put(mode.code() + "OrdinarySettled", stats(settledTimes));
        }
        var model = new OpenUiCatalogTest.Script(); var times = new ArrayList<Double>();
        try (var db = new ChatTestDatabase(); var sessions = db.sessionsWithDirectory(root.resolve("ui"), model, List.of(), OpenUiCatalogTest.policy(OpenUiGenerationMode.ON_DEMAND, true))) {
            for (int i = 0; i < 100; i++) {
                long start = System.nanoTime(); String thread = "ui-" + i;
                sessions.submit(thread, "request", "按需界面", null, OpenUiTurnMiddleware.VERSION, "web-pc");
                OpenUiCatalogTest.settled(sessions, thread, "request"); times.add((System.nanoTime() - start) / 1e6);
            }
        }
        report.put("onDemandUiWarm", stats(times));
        Files.writeString(Path.of(args[0]), ReadModelStore.json(report)); System.out.println(ReadModelStore.json(report));
    }
    static Map<String, Object> stats(List<Double> values) {
        var sorted = values.stream().sorted().toList();
        return Map.of("n", sorted.size(), "p50Ms", sorted.get((int) Math.ceil(sorted.size() * .5) - 1),
                "p95Ms", sorted.get((int) Math.ceil(sorted.size() * .95) - 1), "rawMs", values);
    }
}
