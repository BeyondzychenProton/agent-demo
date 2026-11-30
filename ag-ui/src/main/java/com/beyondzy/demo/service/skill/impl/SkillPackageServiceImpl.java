package com.beyondzy.demo.service.skill.impl;

import com.beyondzy.demo.domain.skill.*;
import com.beyondzy.demo.enums.skill.*;
import com.beyondzy.demo.exception.skill.SkillException;
import com.beyondzy.demo.mapper.skill.*;
import com.beyondzy.demo.mapper.user.UserMapper;
import com.beyondzy.demo.service.skill.*;
import com.beyondzy.demo.service.skill.support.*;
import com.beyondzy.demo.service.skill.view.*;
import com.beyondzy.demo.web.skill.res.SkillPackageResponse;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigInteger;
import java.util.*;

/** 原包自动匹配工具；提交时才生成草稿并按需要恢复归档，发布仍复用版本门禁。 */
@Service
public class SkillPackageServiceImpl implements SkillPackageService {
    private final SkillImportService imports;
    private final SkillVersionService versions;
    private final SkillManagementService management;
    private final SkillLifecycleService lifecycle;
    private final SkillToolMapper tools;
    private final SkillVersionMapper versionRows;
    private final SkillMapper skills;
    private final SkillReleaseMapper releases;
    private final SkillAdminService admin;
    private final UserMapper users;
    private final SkillVersionDependencyMapper dependencies;

    public SkillPackageServiceImpl(
            SkillImportService imports,
            SkillVersionService versions,
            SkillManagementService management,
            SkillLifecycleService lifecycle,
            SkillToolMapper tools,
            SkillVersionMapper versionRows,
            SkillMapper skills,
            SkillReleaseMapper releases,
            SkillAdminService admin,
            UserMapper users,
            SkillVersionDependencyMapper dependencies) {
        this.imports = imports;
        this.versions = versions;
        this.management = management;
        this.lifecycle = lifecycle;
        this.tools = tools;
        this.versionRows = versionRows;
        this.skills = skills;
        this.releases = releases;
        this.admin = admin;
        this.users = users;
        this.dependencies = dependencies;
    }

    @Override
    public SkillPackageResponse upload(long actor, String key, String filename, byte[] body) {
        if (!SkillPackageInspector.zipName(filename))
            throw new SkillException(415, "请选择或拖入一个 ZIP 文件");
        var batch = imports.upload(actor, key, filename, body).view();
        if (batch.packageInfo() == null)
            throw new SkillException(
                    422,
                    "PACKAGE_DAMAGED",
                    batch.checks().isEmpty() ? "无法识别技能包" : batch.checks().getFirst().message());
        if (SkillImportState.UPLOADED.name().equals(batch.state())) {
            SkillBean existing = skills.findGoverned(batch.packageInfo().name());
            batch =
                    imports.configure(
                            actor,
                            Long.parseLong(batch.id()),
                            batch.revision(),
                            batch.packageInfo().name(),
                            SkillEntryPolicy.KEEP_ORIGINAL.name(),
                            SkillContentPolicy.PRESERVE_PACKAGE.name(),
                            existing == null
                                    ? SkillVisibleScope.PUBLIC.code()
                                    : existing.getVisibleScope(),
                            existing == null ? null : existing.getOwnerDeptId());
        }
        return preview(actor, Long.parseLong(batch.id()));
    }

    @Override
    public SkillPackageResponse preview(long actor, long id) {
        var batch = imports.get(actor, id);
        if (batch.result() != null) return version(Long.parseLong(batch.result().versionId()));
        var source = imports.source(actor, id);
        var inspection = SkillPackageInspector.inspect(source.filename(), source.body());
        if (inspection.structural())
            throw new SkillException(422, "PACKAGE_DAMAGED", inspection.message());
        String name = inspection.name();
        var runtime = skills.findGoverned(name);
        return new SkillPackageResponse(
                batch.id(),
                null,
                batch.revision(),
                name,
                name,
                inspection.description(),
                inspection.packageVersion(),
                current(name),
                next(name),
                runtime == null ? null : runtime.getStatus(),
                owner(runtime == null ? Long.valueOf(actor) : runtime.getCreateBy()),
                SkillPackageState.PREVIEW.name(),
                inspection.files().stream()
                        .map(f -> new SkillPackageResponse.File(f.path(), f.body().length))
                        .toList(),
                toolViews(batch.dependencies()),
                archive(name));
    }

    @Override
    public SkillPackageResponse detail(String name, boolean draft) {
        var overview = management.overview(name);
        String id =
                draft || overview.item().currentVersionId() == null
                        ? overview.item().draftVersionId()
                        : overview.item().currentVersionId();
        if (id == null) throw new SkillException(404, "尚无可查看的版本，请先建立存量基线");
        return version(Long.parseLong(id));
    }

    @Override
    public SkillPackageResponse version(long id) {
        var version = versions.get(id);
        var runtime = skills.findGoverned(version.skillName());
        return new SkillPackageResponse(
                version.importId(),
                version.id(),
                version.revision(),
                version.skillName(),
                version.displayName() == null ? version.skillName() : version.displayName(),
                version.description(),
                version.packageVersion(),
                current(version.skillName()),
                next(version.skillName()),
                runtime == null ? null : runtime.getStatus(),
                owner(
                        runtime == null
                                ? versionRows.find(id).getCreatedBy()
                                : runtime.getCreateBy()),
                version.state(),
                version.files().stream()
                        .map(f -> new SkillPackageResponse.File(f.path(), f.byteSize()))
                        .toList(),
                toolViews(version.dependencies()),
                archive(version.skillName()));
    }

    @Override
    public String source(long actor, long id, String path) {
        var source = imports.source(actor, id);
        var inspection = SkillPackageInspector.inspect(source.filename(), source.body());
        return inspection.files().stream()
                .filter(f -> f.path().equals(path))
                .findFirst()
                .map(f -> new String(f.body(), java.nio.charset.StandardCharsets.UTF_8))
                .orElseThrow(() -> new SkillException(404, "文件不存在"));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SkillPackageResponse commit(
            long actor,
            long id,
            String revision,
            boolean restore,
            String archiveRevision,
            boolean publish) {
        var batch = imports.get(actor, id);
        String name = batch.configuration().targetName();
        // 恢复、确认导入和可选发布共用一把锁及一个事务，取消不会提前恢复旧技能。
        lifecycle.lock(name);
        if (batch.result() == null) {
            lifecycle.restore(actor, name, restore, archiveRevision);
            batch =
                    imports.confirm(
                            actor,
                            id,
                            revision,
                            true,
                            batch.checks().stream()
                                    .filter(SkillImportView.Check::acknowledge)
                                    .map(SkillImportView.Check::ruleKey)
                                    .toList());
        } else lifecycle.requireActive(name);
        long versionId = Long.parseLong(batch.result().versionId());
        return publish
                ? publish(actor, versionId, versions.get(versionId).revision())
                : version(versionId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SkillPackageResponse publish(long actor, long id, String revision) {
        var version = versions.get(id);
        lifecycle.requireActive(version.skillName());
        if (SkillVersionState.DRAFT.name().equals(version.state())) refreshTools(id);
        String target =
                SkillVersionState.PUBLISHED.name().equals(version.state())
                        ? version.platformVersion()
                        : next(version.skillName());
        versions.publish(
                actor, id, new SkillVersionService.PublishRequest(revision, target, List.of()));
        return version(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void status(long actor, String name, boolean enabled) {
        lifecycle.requireActive(name);
        var row = skills.findGoverned(name);
        if (row == null || releases.current(row.getId()) == null)
            throw new SkillException(422, "请先发布 Skill");
        if (Objects.equals(
                row.getStatus(), enabled ? SkillBean.STATUS_ENABLED : SkillBean.STATUS_DISABLED))
            return;
        var before = lifecycle.snapshot(name);
        admin.setEnabled(name, enabled);
        lifecycle.record(
                actor,
                name,
                null,
                enabled ? SkillOperationAction.ENABLED : SkillOperationAction.DISABLED,
                before,
                lifecycle.snapshot(name));
    }

    private List<SkillPackageResponse.Tool> toolViews(
            List<SkillImportView.Dependency> dependencies) {
        var directory = toolIndex();
        return dependencies.stream()
                .map(
                        dependency -> {
                            String provider = dependency.targetProviderKey(),
                                    tool = dependency.targetToolKey();
                            int separator = dependency.sourceKey().indexOf(':');
                            if (separator > 0) {
                                provider = dependency.sourceKey().substring(0, separator);
                                tool = dependency.sourceKey().substring(separator + 1);
                            }
                            String providerKey = provider, toolKey = tool;
                            var match = directory.get(new ToolKey(providerKey, toolKey));
                            return new SkillPackageResponse.Tool(
                                    dependency.sourceKey(),
                                    providerKey,
                                    match == null ? null : match.getProviderName(),
                                    toolKey,
                                    match == null ? null : match.getDescription(),
                                    match == null ? null : Objects.equals(match.getWriteFlag(), 1),
                                    match != null,
                                    match != null && match.isAvailable(),
                                    dependency.required());
                        })
                .toList();
    }

    /** 发布前重新读取实际目录，历史匹配快照不能替代当前工具可用状态。 */
    private void refreshTools(long versionId) {
        var directory = toolIndex();
        List<SkillVersionDependencyBean> updates = new ArrayList<>();
        for (var row : dependencies.listByVersion(versionId)) {
            int colon = row.getSourceKey().indexOf(':');
            if (colon <= 0) continue;
            String provider = row.getSourceKey().substring(0, colon),
                    tool = row.getSourceKey().substring(colon + 1);
            var match = directory.get(new ToolKey(provider, tool));
            boolean available = match != null && match.isAvailable();
            row.setTargetKind(
                    available
                            ? SkillTargetKind.MCP_TOOL.name()
                            : SkillTargetKind.UNRESOLVED.name());
            row.setMappingState(
                    available
                            ? SkillMappingState.CONFIRMED.name()
                            : SkillMappingState.PENDING.name());
            row.setTargetProviderKey(available ? provider : null);
            row.setTargetToolKey(available ? tool : null);
            row.setReason(available ? null : "数据库中未匹配到可用工具");
            updates.add(row);
        }
        if (!updates.isEmpty()
                && dependencies.updateMappings(versionId, updates, SkillTimes.now())
                        != updates.size()) throw new SkillException(409, "工具映射已变化，请重新发布");
    }

    private record ToolKey(String provider, String tool) {}

    /** 目录的唯一键是服务与工具的组合，避免同名工具跨服务误匹配。 */
    private Map<ToolKey, SkillToolRow> toolIndex() {
        Map<ToolKey, SkillToolRow> index = new HashMap<>();
        for (var tool : tools.directory()) {
            if (index.putIfAbsent(new ToolKey(tool.getProviderKey(), tool.getToolKey()), tool)
                    != null) throw new SkillException(409, "工具目录存在重复标识");
        }
        return index;
    }

    private SkillPackageResponse.Archive archive(String name) {
        var row = lifecycle.state(name);
        return new SkillPackageResponse.Archive(
                row != null && SkillLifecycleBean.ARCHIVED.equals(row.getArchivedFlag()),
                row == null ? "0" : row.getRevision().toString(),
                row == null ? null : SkillTimes.format(row.getArchivedAt()),
                row == null ? null : owner(row.getArchivedBy()));
    }

    private String owner(Long id) {
        String name = id == null ? null : users.displayName(id);
        return name == null ? "未登记" : name;
    }

    private String current(String name) {
        var skill = skills.findGoverned(name);
        Long id = skill == null ? null : releases.current(skill.getId());
        var version = id == null ? null : versionRows.find(id);
        return version == null
                ? null
                : version.getPlatformVersion() != null
                        ? version.getPlatformVersion()
                        : "基线 #" + version.getVersionNo();
    }

    /** 平台版本独立于原包版本；已占用的版本号只递增，不回填覆盖。 */
    private String next(String name) {
        String current = current(name);
        String prefix = "0.0.";
        BigInteger patch = BigInteger.ONE;
        if (current != null && current.matches("[0-9]+\\.[0-9]+\\.[0-9]+")) {
            int dot = current.lastIndexOf('.');
            prefix = current.substring(0, dot + 1);
            patch = new BigInteger(current.substring(dot + 1)).add(BigInteger.ONE);
        }
        while (versionRows.findByPlatform(name, prefix + patch) != null)
            patch = patch.add(BigInteger.ONE);
        return prefix + patch;
    }
}
