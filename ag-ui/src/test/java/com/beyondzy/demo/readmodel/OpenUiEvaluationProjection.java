package com.beyondzy.demo.readmodel;

import com.beyondzy.demo.contract.ThreadView;
import com.beyondzy.demo.enums.chat.*;
import com.beyondzy.demo.support.ChatTestDatabase;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Replays synthetic real-model answers through the actual unchanged 4 KiB projection. */
public final class OpenUiEvaluationProjection {
    public static void main(String[] args) throws Exception {
        var rows = new ArrayList<Map<String, Object>>();
        try (var db = new ChatTestDatabase(); var store = new ReadModelStore(db.readModels)) {
            for (String line : Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8)) {
                var row = ReadModelStore.decode(line, Map.class);
                String text = Objects.toString(row.get("answer"), "");
                var message = new ThreadView.MessageItem("message", "answer", "turn", "run", "assistant", text, false,
                        MessagePurpose.FINAL, MessageCompletion.COMPLETED);
                var state = store.state("model-evaluation");
                var raw = new ArrayList<ChatItems.Item>(); var views = new LinkedHashMap<String, Object>();
                var orders = new LinkedHashMap<String, Long>(); views.put("answer", message); orders.put("answer", 20L);
                raw.add(new ChatItems.Item("answer", "message", "assistant", "turn", "run", 20, 1, 2, "completed",
                        List.of(io.agentscope.core.message.TextBlock.builder().text(text).build()), List.of(), null, null, "", MessagePurpose.FINAL, MessageCompletion.COMPLETED));
                if ("tool-result".equals(row.get("category"))) {
                    String call = "controlled-result-" + ((Number) row.get("id")).intValue(); var items = new ArrayList<Map<String, Object>>();
                    for (int i = 0; i < 20; i++) items.add(Map.of("name", "受控工具合成条目" + i, "quantity", 2));
                    String result = ReadModelStore.json(Map.of("tool", "controlled_query", "result", Map.of("status", "VERIFIED_FIXTURE", "items", items)));
                    var tool = new ChatItems.Item("tool:turn:" + call, "tool", "tool", "turn", "run", 5, 1, 2, "success", List.of(), List.of(),
                            io.agentscope.core.message.ToolUseBlock.builder().id(call).name("controlled_query").input(Map.of()).build(),
                            io.agentscope.core.message.ToolResultBlock.text(result).withIdAndName(call, "controlled_query").withState(io.agentscope.core.message.ToolResultState.SUCCESS), "{}", null, null);
                    raw.add(tool); views.put(tool.id(), ThreadViewAssembler.item(tool)); orders.put(tool.id(), 5L);
                }
                store.commit("model-evaluation", state, new ReadModelStore.Progress(state == null ? 1 : state.execSeq() + 1, 0, "idle", "{}", "{}", false), raw, views, orders);
                var out = new LinkedHashMap<String, Object>(); out.putAll(row);
                out.put("bytes", text.getBytes(StandardCharsets.UTF_8).length);
                out.put("entry", store.page("model-evaluation", 1, null).items().getFirst());
                if ("tool-result".equals(row.get("category"))) out.put("toolResult", ToolResultResolver.resolve(store, "model-evaluation", "answer", "controlled-result-" + ((Number) row.get("id")).intValue()));
                rows.add(out);
            }
        }
        Files.writeString(Path.of(args[1]), ReadModelStore.json(rows), StandardCharsets.UTF_8);
    }
}
