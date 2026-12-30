package com.beyondzy.demo.web.agent;

import com.beyondzy.demo.exception.skill.SkillException;
import com.beyondzy.demo.handler.admin.CurrentUser;
import com.beyondzy.demo.service.agent.SpecialistCatalog;
import com.beyondzy.demo.web.agent.req.PublishSpecialistRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.function.LongFunction;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Tag(name = "专业岗位", description = "发布岗位版本并查询可用岗位")
@RestController
@ConditionalOnProperty(name = "chat.specialists.enabled", havingValue = "true")
public class SpecialistController {
    private final SpecialistCatalog catalog;

    public SpecialistController(SpecialistCatalog catalog) { this.catalog = catalog; }

    @GetMapping("/api/admin/specialists")
    @Operation(summary = "查询各专业岗位的最新定义")
    public Mono<List<SpecialistCatalog.Version>> definitions() {
        return current(catalog::definitions);
    }

    @PutMapping("/api/admin/specialists/{id}")
    @Operation(summary = "按前置版本发布专业岗位")
    public Mono<SpecialistCatalog.Version> publish(@PathVariable String id, @RequestBody PublishSpecialistRequest input) {
        return current(user -> {
            if (input.expectedRevision() == null) throw new SkillException(400, "缺少前置版本号");
            return catalog.publish(user, id, input.expectedRevision(), input.definition());
        });
    }

    @GetMapping("/api/specialists")
    @Operation(summary = "查询当前员工可用的专业岗位")
    public Mono<List<SpecialistCatalog.Summary>> available() {
        return current(catalog::available);
    }

    private static <T> Mono<T> current(LongFunction<T> action) {
        return CurrentUser.requireUserId().flatMap(id ->
                Mono.fromCallable(() -> action.apply(id)).subscribeOn(Schedulers.boundedElastic()));
    }
}
