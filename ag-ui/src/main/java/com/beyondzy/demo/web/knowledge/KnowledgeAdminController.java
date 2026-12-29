package com.beyondzy.demo.web.knowledge;

import com.beyondzy.demo.contract.PageResult;
import com.beyondzy.demo.contract.knowledge.KnowledgeView.*;
import com.beyondzy.demo.handler.admin.CurrentUser;
import com.beyondzy.demo.service.knowledge.KnowledgeAdminService;
import com.beyondzy.demo.web.knowledge.req.KnowledgeRequest.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.function.LongFunction;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** 管理操作从会话取身份，阻塞的目录请求和数据库操作在工作线程执行。 */
@RestController
@RequestMapping("/api/admin/knowledge-bases")
@Tag(name = "知识库管理")
public class KnowledgeAdminController {
    private final KnowledgeAdminService service;

    public KnowledgeAdminController(KnowledgeAdminService service) {
        this.service = service;
    }

    private <T> Mono<T> execute(LongFunction<T> action) {
        return CurrentUser.requireUserId().flatMap(id ->
                Mono.fromCallable(() -> action.apply(id)).subscribeOn(Schedulers.boundedElastic()));
    }

    @GetMapping({"", "/"})
    @Operation(summary = "查询已纳管知识库")
    public Mono<PageResult<Item>> list(@RequestParam(defaultValue = "") String keyword,
            @RequestParam(defaultValue = "ALL") String status, @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return execute(actor -> service.list(actor, keyword, status, page, size));
    }

    @GetMapping("/sources")
    @Operation(summary = "查询来源目录及纳管标记")
    public Mono<Sources> sources(@RequestParam(defaultValue = "") String keyword,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size) {
        return execute(actor -> service.sources(actor, keyword, page, size));
    }

    @PostMapping("/adoptions")
    @Operation(summary = "批量纳管")
    public Mono<List<Adoption>> adopt(@RequestBody Adopt request) {
        return execute(actor -> service.adopt(actor, request.datasetIds()));
    }

    @GetMapping("/{id}")
    @Operation(summary = "获取知识库配置")
    public Mono<Detail> detail(@PathVariable long id) {
        return execute(actor -> service.detail(actor, id));
    }

    @PostMapping("/{id}/preview")
    @Operation(summary = "预览授权人数、失效对象和解绑影响")
    public Mono<Preview> preview(@PathVariable long id, @RequestBody Configuration request) {
        return execute(actor -> service.preview(actor, id, request.command()));
    }

    @PutMapping("/{id}/configuration")
    @Operation(summary = "保存完整授权与 Skill 绑定")
    public Mono<Detail> configure(@PathVariable long id, @RequestBody Configuration request) {
        return execute(actor -> service.configure(actor, id, request.command()));
    }

    @PutMapping("/{id}/enabled")
    @Operation(summary = "启用或停用")
    public Mono<Detail> enabled(@PathVariable long id, @RequestBody Enabled request) {
        return execute(actor -> service.enabled(actor, id, request.revision(), request.enabled()));
    }

    @PostMapping("/{id}/withdraw")
    @Operation(summary = "取消纳管并解除授权与绑定")
    public Mono<Withdrawal> withdraw(@PathVariable long id, @RequestBody Withdraw request) {
        return execute(actor -> service.withdraw(actor, id, request.revision(), request.confirmedLastUnbindSkillIds()));
    }
}
