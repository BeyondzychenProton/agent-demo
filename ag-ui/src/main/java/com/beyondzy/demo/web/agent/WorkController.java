package com.beyondzy.demo.web.agent;

import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.handler.admin.AuthRequests;
import com.beyondzy.demo.service.agent.WorkBoard;
import com.beyondzy.demo.service.agent.WorkCoordinator;
import com.beyondzy.demo.web.agent.req.WorkDecision;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

@Tag(name = "协作任务", description = "查询当前会话的协作任务并答复待办")
@RestController
@RequestMapping("/api/sessions/{root}/work")
@ConditionalOnProperty(name="chat.specialists.enabled", havingValue="true")
public class WorkController {
    private final WorkCoordinator coordinator;

    public WorkController(WorkCoordinator coordinator) { this.coordinator = coordinator; }

    @GetMapping
    @Operation(summary = "查询当前会话的协作任务和交付结果")
    public Mono<ResponseEntity<WorkBoard.View>> view(@PathVariable String root) {
        return AuthRequests.call(() -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(coordinator.view(Long.parseLong(UserContext.require()),root)));
    }

    @PostMapping("/decision")
    @Operation(summary = "答复当前会话的协作待办")
    public Mono<ResponseEntity<Void>> decide(@PathVariable String root, @RequestBody WorkDecision decision) {
        return AuthRequests.call(() -> {
            coordinator.decide(Long.parseLong(UserContext.require()),root,decision);
            return ResponseEntity.accepted().build();
        });
    }
}
