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
                store.commit("model-evaluation", state, state == null ? 1 : state.execSeq() + 1, 0, "idle", "{}", "{}",
                        List.of(), Map.of("answer", message), Map.of("answer", 20L));
                var out = new LinkedHashMap<String, Object>(); out.putAll(row);
                out.put("bytes", text.getBytes(StandardCharsets.UTF_8).length);
                out.put("entry", store.page("model-evaluation", 1, null).items().getFirst()); rows.add(out);
            }
        }
        Files.writeString(Path.of(args[1]), ReadModelStore.json(rows), StandardCharsets.UTF_8);
    }
}
