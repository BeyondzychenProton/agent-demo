package com.beyondzy.demo.service.skill.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.beyondzy.demo.contract.*;
import com.beyondzy.demo.domain.skill.*;
import com.beyondzy.demo.enums.skill.SkillOperationAction;
import com.beyondzy.demo.exception.skill.SkillException;
import com.beyondzy.demo.mapper.skill.*;
import com.beyondzy.demo.mapper.user.UserMapper;
import com.beyondzy.demo.service.skill.SkillLifecycleService;
import com.beyondzy.demo.service.skill.support.*;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/** 归档只停用并隐藏，恢复保留原标识和历史，默认仍为停用。 */
@Service
public class SkillLifecycleServiceImpl implements SkillLifecycleService {
    private final SkillLifecycleMapper states;
    private final SkillOperationMapper operations;
    private final SkillMapper skills;
    private final SkillVersionMapper versions;
    private final SkillReleaseMapper releases;
    private final UserMapper users;

    public SkillLifecycleServiceImpl(
            SkillLifecycleMapper states,
            SkillOperationMapper operations,
            SkillMapper skills,
            SkillVersionMapper versions,
            SkillReleaseMapper releases,
            UserMapper users) {
        this.states = states;
        this.operations = operations;
        this.skills = skills;
        this.versions = versions;
        this.releases = releases;
        this.users = users;
    }

    @Override
    public SkillLifecycleBean state(String name) {
        return states.selectById(name);
    }

    @Override
    public SkillLifecycleBean lock(String name) {
        states.ensure(name);
        return states.lock(name);
    }

    @Override
    public void requireActive(String name) {
        SkillLifecycleBean row = lock(name);
        if (SkillLifecycleBean.ARCHIVED.equals(row.getArchivedFlag()))
            throw new SkillException(409, "SKILL_ARCHIVED", "技能已归档，请通过导入确认恢复");
    }

    @Override
    public void restore(long actor, String name, boolean confirmed, String expectedRevision) {
        SkillLifecycleBean row = lock(name);
        if (!SkillLifecycleBean.ARCHIVED.equals(row.getArchivedFlag())) {
            if (expectedRevision != null && !expectedRevision.equals(row.getRevision().toString()))
                throw new SkillException(409, "ARCHIVE_CHANGED", "归档状态已变化，请重新查看导入预览");
            return;
        }
        if (!confirmed || !row.getRevision().toString().equals(expectedRevision))
            throw new SkillException(409, "RESTORE_REQUIRED", "请确认恢复归档技能后继续导入");
        Map<String, Object> before = snapshot(name);
        // 使用新实体触发统一审计填充，预期版本作为更新条件。
        SkillLifecycleBean update = new SkillLifecycleBean();
        update.setArchivedFlag(SkillLifecycleBean.ACTIVE);
        update.setRevision(row.getRevision() + 1);
        updateState(name, row.getRevision(), update);
        record(actor, name, null, SkillOperationAction.RESTORED, before, snapshot(name));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void archive(long actor, String name) {
        if (name == null || !SkillDocuments.NAME.matcher(name).matches())
            throw new SkillException(400, "技能标识不合法");
        SkillLifecycleBean row = lock(name);
        if (SkillLifecycleBean.ARCHIVED.equals(row.getArchivedFlag())) return;
        SkillBean skill = skills.lockByName(name);
        if (skill == null && versions.countBySkillName(name) == 0)
            throw new SkillException(404, "技能不存在");
        Map<String, Object> before = snapshot(name);
        if (skill != null
                && !Objects.equals(skill.getStatus(), SkillBean.STATUS_DISABLED)
                && skills.updateStatus(name, skill.getStatus(), SkillBean.STATUS_DISABLED) != 1)
            throw new SkillException(409, "技能状态已变化，请重试");
        SkillLifecycleBean update = new SkillLifecycleBean();
        update.setArchivedFlag(SkillLifecycleBean.ARCHIVED);
        update.setArchivedBy(actor);
        update.setArchivedAt(SkillTimes.now());
        update.setRevision(row.getRevision() + 1);
        updateState(name, row.getRevision(), update);
        record(actor, name, null, SkillOperationAction.ARCHIVED, before, snapshot(name));
    }

    @Override
    public void record(
            long actor,
            String name,
            Long version,
            SkillOperationAction action,
            Object before,
            Object after) {
        String actorName = users.displayName(actor);
        SkillOperationBean row = new SkillOperationBean();
        row.setSkillName(name);
        row.setVersionId(version);
        row.setAction(action.name());
        row.setActorId(actor);
        row.setActorName(actorName == null ? "用户 #" + actor : actorName);
        row.setBeforeJson(SkillJson.write(before));
        row.setAfterJson(SkillJson.write(after));
        if (operations.insert(row) != 1) throw new SkillException(409, "技能操作记录未保存");
    }

    private void updateState(String name, long revision, SkillLifecycleBean update) {
        if (states.update(
                        update,
                        Wrappers.<SkillLifecycleBean>lambdaUpdate()
                                .eq(SkillLifecycleBean::getSkillName, name)
                                .eq(SkillLifecycleBean::getRevision, revision))
                != 1) throw new SkillException(409, "归档状态已变化，请重试");
    }

    @Override
    public Map<String, Object> snapshot(String name) {
        Map<String, Object> result = new LinkedHashMap<>();
        SkillBean skill = skills.findGoverned(name);
        SkillLifecycleBean state = state(name);
        result.put("skillName", name);
        result.put(
                "archived",
                state != null && SkillLifecycleBean.ARCHIVED.equals(state.getArchivedFlag()));
        if (skill != null) {
            result.put("status", skill.getStatus());
            result.put("description", skill.getDescription());
            Long current = releases.current(skill.getId());
            if (current != null) {
                var version = versions.find(current);
                result.put("currentVersionId", current.toString());
                result.put(
                        "platformVersion", version == null ? null : version.getPlatformVersion());
            }
        }
        return result;
    }

    @Override
    public PageResult<SkillOperationBean> operations(String name, int page, int size) {
        if (!Pages.valid(page, size)) throw new SkillException(400, "分页参数不合法");
        var query =
                Wrappers.<SkillOperationBean>lambdaQuery()
                        .eq(name != null && !name.isBlank(), SkillOperationBean::getSkillName, name)
                        .orderByDesc(SkillOperationBean::getId);
        Page<SkillOperationBean> result = operations.selectPage(new Page<>(page, size), query);
        return new PageResult<>(result.getRecords(), result.getTotal(), page, size);
    }
}
