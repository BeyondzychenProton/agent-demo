package com.beyondzy.demo.web.permission;

import com.beyondzy.demo.contract.PageResult;
import com.beyondzy.demo.handler.admin.CurrentUser;
import com.beyondzy.demo.service.permission.PermissionAdminService;
import com.beyondzy.demo.web.permission.req.*;
import com.beyondzy.demo.contract.permission.PermissionView.*;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.*;

import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * 用户与权限管理入口，身份来自当前登录会话。
 */
@RestController
@RequestMapping("/api/admin/permissions")
@Tag(name = "用户与权限", description = "真实用户权限、部门授权与变更记录")
public class PermissionController {
    private final PermissionAdminService service;

    public PermissionController(PermissionAdminService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "读取权限配置快照")
    public Mono<Snapshot> snapshot() {
        return CurrentUser.require()
                .flatMap(
                        u ->
                                Mono.fromCallable(() -> service.snapshot(u.userId()))
                                        .subscribeOn(Schedulers.boundedElastic()));
    }

    @PutMapping("/users/{id}")
    @Operation(summary = "保存个人权限并记录原因")
    public Mono<Void> user(@PathVariable long id, @RequestBody SaveUserPermissionRequest body) {
        return CurrentUser.require()
                .flatMap(
                        u ->
                                Mono.<Void>fromRunnable(
                                                () -> service.saveUser(u.userId(), id, body.command()))
                                        .subscribeOn(Schedulers.boundedElastic()));
    }

    @PostMapping("/rules/preview")
    @Operation(summary = "预览部门授权生效范围")
    public Mono<Preview> preview(
            @RequestParam(required = false) Long ruleId,
            @RequestBody SaveDepartmentPermissionRequest body) {
        return CurrentUser.require()
                .flatMap(
                        u ->
                                Mono.fromCallable(() -> service.preview(u.userId(), ruleId, body.command()))
                                        .subscribeOn(Schedulers.boundedElastic()));
    }

    @PostMapping("/rules")
    @Operation(summary = "新增部门授权")
    public Mono<Void> create(@RequestBody SaveDepartmentPermissionRequest body) {
        return CurrentUser.require()
                .flatMap(
                        u ->
                                Mono.<Void>fromRunnable(
                                                () -> service.saveRule(u.userId(), null, body.command()))
                                        .subscribeOn(Schedulers.boundedElastic()));
    }

    @PutMapping("/rules/{id}")
    @Operation(summary = "修改部门授权")
    public Mono<Void> update(
            @PathVariable long id, @RequestBody SaveDepartmentPermissionRequest body) {
        return CurrentUser.require()
                .flatMap(
                        u ->
                                Mono.<Void>fromRunnable(
                                                () -> service.saveRule(u.userId(), id, body.command()))
                                        .subscribeOn(Schedulers.boundedElastic()));
    }

    @PostMapping("/rules/{id}/revoke")
    @Operation(summary = "撤销部门授权")
    public Mono<Void> revoke(@PathVariable long id, @RequestBody RevokePermissionRequest body) {
        return CurrentUser.require()
                .flatMap(
                        u ->
                                Mono.<Void>fromRunnable(
                                                () ->
                                                        service.revoke(
                                                                u.userId(),
                                                                id,
                                                                body.expectedRevision(),
                                                                body.reason()))
                                        .subscribeOn(Schedulers.boundedElastic()));
    }

    @GetMapping("/history")
    @Operation(summary = "分页读取真实权限及通讯录变更记录")
    public Mono<PageResult<Change>> history(
            @RequestParam(defaultValue = "ALL") String type,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return CurrentUser.require()
                .flatMap(
                        u ->
                                Mono.fromCallable(
                                                () -> service.history(u.userId(), type, page, size))
                                        .subscribeOn(Schedulers.boundedElastic()));
    }
}
