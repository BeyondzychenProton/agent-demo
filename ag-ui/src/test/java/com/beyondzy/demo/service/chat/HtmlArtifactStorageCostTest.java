package com.beyondzy.demo.service.chat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.readmodel.ReadModelStore;
import com.beyondzy.demo.service.chat.impl.HtmlArtifactServiceImpl;
import com.beyondzy.demo.service.session.AgentSessionService;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.agentscope.core.session.SessionEvent;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;

/** 受控日志事件与H2投影成本测量；不是SDK真实生成或MySQL物理成本验收。 */
class HtmlArtifactStorageCostTest {
    @TempDir Path workspace;
    @Test void measureControlledArtifactAndOpenCallCopies() throws Exception {
        var measurements = new ArrayList<Map<String, Object>>();
        for (String kind : List.of("small", "near-limit-escaped")) {
            String marker = "COST_SOURCE_MARKER";
            String html = marker + (kind.equals("small") ? "<p>中文</p>" : "x\n\"\\".repeat(65536));
            if (html.getBytes(StandardCharsets.UTF_8).length > 256 * 1024) html = html.substring(0, 256 * 1024);
            Path path = workspace.resolve(kind);
            var directory = mock(AgentSessionService.class);
            when(directory.findUserId(anyString(), anyString())).thenReturn(1L);
            when(directory.sidebar(anyLong(), anyString())).thenReturn(AgentSessionService.Sidebar.empty());
            var artifacts = new HtmlArtifactServiceImpl(path, directory, "session-chat", u -> true, u -> true);
            var row = new LinkedHashMap<String, Object>(); row.put("sample", kind);
            row.put("htmlUtf8Bytes", html.getBytes(StandardCharsets.UTF_8).length);
            try (var db = new ChatTestDatabase(); var sessions = db.sessions(path, new NoModel())) {
                row.put("before", measure(path, db));
                var saved = artifacts.save("1", "cost", "run", "call", "成本测试", "仅模拟数据", html);
                row.put("artifactFileBytes", Files.size(path.resolve("1/artifacts/cost/" + saved.artifactId() + ".json")));
                String arguments = ReadModelStore.json(Map.of("title", "成本测试", "summary", "仅模拟数据", "html", html));
                row.put("argumentsUtf8Bytes", arguments.getBytes(StandardCharsets.UTF_8).length);
                int step = Math.max(1, (arguments.length() + 15) / 16); long seq = 0;
                long cumulativeRaw = 0, cumulativeCheckpoint = 0;
                var log = sessions.log("cost");
                for (int offset = 0; offset < arguments.length(); offset += step) {
                    String fragment = arguments.substring(offset, Math.min(arguments.length(), offset + step));
                    var event = new SessionEvent(1, "event" + (++seq), seq, seq, "model/chunk", "run", "turn", true,
                            ReadModelStore.json(Map.of("modelCallId", "model", "chunk", Map.of("id", "answer", "content", List.of(
                                    Map.of("type", "tool_use", "id", "call", "name", "save_html_artifact", "content", fragment))))));
                    var writer = log.acquire("cost-writer", Duration.ofSeconds(10));
                    try { log.commit(writer, "batch" + seq, log.head().seq(), List.of(event)); }
                    finally { log.release(writer); }
                    sessions.projection().sync("cost");
                    cumulativeRaw += fieldBytes(db, "rm_raw", "payload");
                    cumulativeCheckpoint += fieldBytes(db, "rm_head", "checkpoint");
                }
                row.put("chunks", seq); row.put("afterOpenCall", measure(path, db));
                row.put("sumRawBytesAcrossCheckpoints", cumulativeRaw);
                row.put("sumCheckpointBytesAcrossCheckpoints", cumulativeCheckpoint);
                row.put("openCheckpointContainsSource", db.jdbc.queryForObject("SELECT checkpoint FROM rm_head", String.class).contains(marker));
                assertTrue((boolean) row.get("openCheckpointContainsSource"));
                String display = ReadModelStore.json(sessions.projection().store().page("cost", 50, null));
                assertFalse(display.contains(marker));
                assertEquals(saved, artifacts.save("1", "cost", "run", "call", "成本测试", "仅模拟数据", html));
                assertEquals(html, artifacts.read("1", "cost", saved.artifactId()).html());
                row.put("afterIdempotentRead", measure(path, db));
            }
            measurements.add(row);
        }
        Path output = Path.of("target/html-artifact-storage-cost.json");
        Files.createDirectories(output.getParent());
        Files.writeString(output, ReadModelStore.json(Map.of("boundary", "controlled events, SQLite files plus H2 UTF-8 field sizes; not provider, MySQL, binlog or backup", "samples", measurements)));
    }
    private static Map<String, Object> measure(Path path, ChatTestDatabase db) throws Exception {
        var value = new LinkedHashMap<String, Object>();
        long sqlite = 0, wal = 0, artifacts = 0;
        if (Files.exists(path)) try (var paths = Files.walk(path)) {
            for (Path file : paths.filter(Files::isRegularFile).toList()) {
                String name = file.getFileName().toString();
                if (name.endsWith(".sqlite3")) sqlite += Files.size(file);
                if (name.endsWith("-wal")) wal += Files.size(file);
                if (file.toString().contains("artifacts") && name.endsWith(".json")) artifacts += Files.size(file);
            }
        }
        value.put("sqliteBytes", sqlite); value.put("walBytes", wal); value.put("artifactBytes", artifacts);
        for (var entry : Map.of("rm_raw", List.of("payload"), "rm_head", List.of("checkpoint", "control"),
                "rm_item", List.of("payload"), "rm_block", List.of("body")).entrySet())
            for (String column : entry.getValue()) value.put(entry.getKey() + "." + column, fieldBytes(db, entry.getKey(), column));
        for (String table : List.of("rm_raw", "rm_head", "rm_item", "rm_block", "rm_change", "rm_content"))
            value.put(table + ".rows", db.jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class));
        return value;
    }
    private static long fieldBytes(ChatTestDatabase db, String table, String field) {
        return db.jdbc.query("SELECT " + field + " FROM " + table, (rs, row) -> rs.getString(1)).stream()
                .filter(Objects::nonNull).mapToLong(s -> s.getBytes(StandardCharsets.UTF_8).length).sum();
    }
    private static class NoModel implements Model {
        public String getModelName() { return "cost-controlled-events"; }
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            return Flux.error(new AssertionError("成本夹具不得连接模型"));
        }
    }
}
