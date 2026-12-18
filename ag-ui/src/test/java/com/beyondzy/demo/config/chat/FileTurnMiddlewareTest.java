package com.beyondzy.demo.config.chat;

import com.beyondzy.demo.service.chat.ChatFileService.Input;
import io.agentscope.harness.agent.context.ContextRenderer;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FileTurnMiddlewareTest {
    @Test void renderedOrderUsesSubmitPositionsEvenWhenIdsSortBackwards() {
        var first = input("ffffffff-ffff-4fff-8fff-ffffffffffff");
        var second = input("00000000-0000-4000-8000-000000000000");
        check(first, second);
        check(second, first);
    }

    private Input input(String id) {
        return new Input(id, "部门明细.xlsx", "files/" + id + ".xlsx", "a".repeat(64));
    }

    private void check(Input first, Input second) {
        var refs = FileTurnMiddleware.references(List.of(first, second));
        String text = ContextRenderer.render(refs);
        assertTrue(text.indexOf(first.relativePath()) < text.indexOf(second.relativePath()), text);
        assertTrue(text.contains("附件 1 · 部门明细.xlsx · " + first.id() + " · " + first.relativePath()), text);
        assertTrue(text.contains("附件 2 · 部门明细.xlsx · " + second.id() + " · " + second.relativePath()), text);
    }
}
