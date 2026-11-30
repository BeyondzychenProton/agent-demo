package com.beyondzy.demo.web.skill;

import com.beyondzy.demo.contract.PageResult;
import com.beyondzy.demo.domain.skill.SkillOperationBean;
import com.beyondzy.demo.exception.skill.SkillException;
import com.beyondzy.demo.service.skill.*;
import com.beyondzy.demo.service.skill.support.*;
import com.beyondzy.demo.service.user.UserService;
import com.beyondzy.demo.web.skill.req.*;
import com.beyondzy.demo.web.skill.res.SkillPackageResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.core.io.buffer.*;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.web.bind.annotation.*;

import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.Map;
import java.util.concurrent.Callable;

/** Skills 管理 V2.9 的包预览、只读详情、归档和管理历史。 */
@RestController
@RequestMapping("/api/admin/skill-packages")
@Tag(name = "技能包管理", description = "自动解析包和工具展示、归档恢复、管理变更记录")
public class SkillPackageController {
    private final SkillPackageService packages;
    private final SkillLifecycleService lifecycle;
    private final UserService users;

    public SkillPackageController(
            SkillPackageService packages, SkillLifecycleService lifecycle, UserService users) {
        this.packages = packages;
        this.lifecycle = lifecycle;
        this.users = users;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "上传并自动解析 ZIP 技能包")
    public Mono<SkillPackageResponse> upload(
            @RequestHeader("Idempotency-Key") String key, @RequestPart("file") FilePart file) {
        return SkillAdminAccess.requireAdmin(users)
                .flatMap(
                        actor ->
                                DataBufferUtils.join(file.content(), SkillDocuments.ARCHIVE_LIMIT)
                                        .map(
                                                buffer -> {
                                                    try {
                                                        byte[] body =
                                                                new byte
                                                                        [buffer
                                                                                .readableByteCount()];
                                                        buffer.read(body);
                                                        return body;
                                                    } finally {
                                                        DataBufferUtils.release(buffer);
                                                    }
                                                })
                                        .onErrorMap(
                                                DataBufferLimitException.class,
                                                error -> new SkillException(413, "压缩包超过 10MB"))
                                        .flatMap(
                                                body ->
                                                        blocking(
                                                                () ->
                                                                        packages.upload(
                                                                                actor,
                                                                                key,
                                                                                file.filename(),
                                                                                body))));
    }

    @GetMapping("/imports/{id}")
    @Operation(summary = "查询只读导入预览")
    public Mono<SkillPackageResponse> preview(@PathVariable String id) {
        return SkillAdminAccess.requireAdmin(users)
                .flatMap(actor -> blocking(() -> packages.preview(actor, id(id))));
    }

    @GetMapping(value = "/imports/{id}/source", produces = "text/plain;charset=UTF-8")
    @Operation(summary = "查看导入包内原文")
    public Mono<String> source(@PathVariable String id, @RequestParam String path) {
        return SkillAdminAccess.requireAdmin(users)
                .flatMap(actor -> blocking(() -> packages.source(actor, id(id), path)));
    }

    @PostMapping("/imports/{id}/commit")
    @Operation(summary = "确认保存或发布包预览，按确认恢复归档")
    public Mono<SkillPackageResponse> commit(
            @PathVariable String id, @RequestBody CommitSkillPackageRequest request) {
        return SkillAdminAccess.requireAdmin(users)
                .flatMap(
                        actor ->
                                blocking(
                                        () ->
                                                packages.commit(
                                                        actor,
                                                        id(id),
                                                        request.revision(),
                                                        request.restoreArchived(),
                                                        request.archiveRevision(),
                                                        request.publish())));
    }

    @GetMapping("/{name}/detail")
    @Operation(summary = "查询技能只读详情")
    public Mono<SkillPackageResponse> detail(
            @PathVariable String name, @RequestParam(defaultValue = "false") boolean draft) {
        return SkillAdminAccess.requireAdmin(users)
                .flatMap(actor -> blocking(() -> packages.detail(name, draft)));
    }

    @GetMapping("/versions/{id}")
    @Operation(summary = "查询具体版本只读详情")
    public Mono<SkillPackageResponse> version(@PathVariable String id) {
        return SkillAdminAccess.requireAdmin(users)
                .flatMap(actor -> blocking(() -> packages.version(id(id))));
    }

    @PostMapping("/versions/{id}/publish")
    @Operation(summary = "发布技能草稿并自动分配平台版本")
    public Mono<SkillPackageResponse> publish(
            @PathVariable String id, @RequestBody PublishSkillPackageRequest request) {
        return SkillAdminAccess.requireAdmin(users)
                .flatMap(
                        actor ->
                                blocking(
                                        () -> packages.publish(actor, id(id), request.revision())));
    }

    @PostMapping("/{name}/status")
    @Operation(summary = "变更技能启停并记录操作")
    public Mono<Map<String, Boolean>> status(
            @PathVariable String name, @RequestBody SkillStatusRequest request) {
        return SkillAdminAccess.requireAdmin(users)
                .flatMap(
                        actor ->
                                blocking(
                                        () -> {
                                            packages.status(actor, name, request.enabled());
                                            return Map.of("success", true);
                                        }));
    }

    @PostMapping("/{name}/archive")
    @Operation(summary = "归档技能，保留历史和引用")
    public Mono<Map<String, Boolean>> archive(@PathVariable String name) {
        return SkillAdminAccess.requireAdmin(users)
                .flatMap(
                        actor ->
                                blocking(
                                        () -> {
                                            lifecycle.archive(actor, name);
                                            return Map.of("success", true);
                                        }));
    }

    @GetMapping("/operations")
    @Operation(summary = "分页查询技能管理变更记录")
    public Mono<PageResult<SkillOperationBean>> operations(
            @RequestParam(required = false) String name,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return SkillAdminAccess.requireAdmin(users)
                .flatMap(actor -> blocking(() -> lifecycle.operations(name, page, size)));
    }

    private static long id(String value) {
        return SkillSupport.positiveId(value, "NOT_FOUND", "记录不存在");
    }

    private static <T> Mono<T> blocking(Callable<T> work) {
        return Mono.fromCallable(work).subscribeOn(Schedulers.boundedElastic());
    }
}
