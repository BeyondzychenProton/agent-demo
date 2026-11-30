package com.beyondzy.demo.service.permission.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.beyondzy.demo.contract.PageResult;
import com.beyondzy.demo.contract.Pages;
import com.beyondzy.demo.domain.auth.AuthSessionBean;
import com.beyondzy.demo.domain.directory.DirectoryPushHistoryBean;
import com.beyondzy.demo.domain.directory.DirectoryUserBean;
import com.beyondzy.demo.domain.permission.*;
import com.beyondzy.demo.domain.skill.SkillBean;
import com.beyondzy.demo.domain.user.UserBean;
import com.beyondzy.demo.enums.agent.AgentIdentifier;
import com.beyondzy.demo.enums.permission.PermissionChangeType;
import com.beyondzy.demo.enums.permission.SkillPermissionMode;
import com.beyondzy.demo.exception.permission.PermissionException;
import com.beyondzy.demo.mapper.auth.AuthSessionMapper;
import com.beyondzy.demo.mapper.directory.DirectoryPushHistoryMapper;
import com.beyondzy.demo.mapper.permission.*;
import com.beyondzy.demo.mapper.skill.SkillMapper;
import com.beyondzy.demo.mapper.user.UserMapper;
import com.beyondzy.demo.service.directory.DirectoryService;
import com.beyondzy.demo.service.permission.*;
import com.beyondzy.demo.web.permission.req.*;
import com.beyondzy.demo.web.permission.res.PermissionResponse.*;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/** 配置与审计原子提交；全局版本锁避免并发授权互相覆盖。 */
@Service
public class PermissionAdminServiceImpl implements PermissionAdminService {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final PermissionStateMapper state;
    private final PermissionUserMapper personal;
    private final PermissionRuleMapper rules;
    private final PermissionChangeMapper changes;
    private final UserMapper users;
    private final SkillMapper skills;
    private final AuthSessionMapper sessions;
    private final DirectoryPushHistoryMapper pushes;
    private final DirectoryService directory;
    private final PermissionPolicyService policy;

    public PermissionAdminServiceImpl(
            PermissionStateMapper state,
            PermissionUserMapper personal,
            PermissionRuleMapper rules,
            PermissionChangeMapper changes,
            UserMapper users,
            SkillMapper skills,
            AuthSessionMapper sessions,
            DirectoryPushHistoryMapper pushes,
            DirectoryService directory,
            PermissionPolicyService policy) {
        this.state = state;
        this.personal = personal;
        this.rules = rules;
        this.changes = changes;
        this.users = users;
        this.skills = skills;
        this.sessions = sessions;
        this.pushes = pushes;
        this.directory = directory;
        this.policy = policy;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Snapshot snapshot(long actorId) {
        admin(actorId);
        String revision = Long.toString(state.revision());
        var people = directory.read();
        var catalog = skills.listPermissionOptions();
        var policyView = policy.readView();
        var accountsBySource = accountsBySource();
        var placements = placements();
        Set<Long> bound = placements.keySet();
        List<Account> accounts = new ArrayList<>();
        for (var member : people.users()) {
            var account = accountsBySource.get(Long.parseLong(member.id()));
            if (account == null) continue;
            Map<String, String> overrides = policyView.overrides(account.getId());
            var access =
                    catalog.stream()
                            .map(
                                    skill ->
                                            new Access(
                                                    skill.getId().toString(),
                                                    overrides.getOrDefault(
                                                            skill.getId().toString(),
                                                            SkillPermissionMode.INHERIT.name()),
                                                    effective(
                                                            account, skill, placements, policyView),
                                                    source(
                                                            account,
                                                            skill,
                                                            placements,
                                                            overrides,
                                                            policyView)))
                            .toList();
            accounts.add(
                    new Account(
                            member.id(),
                            account.getId().toString(),
                            account.isAdministrator()
                                    ? Integer.toString(UserBean.ADMINISTRATOR)
                                    : Integer.toString(UserBean.REGULAR_USER),
                            active(account) ? UserBean.LOCAL_ENABLED : UserBean.LOCAL_DISABLED,
                            access));
        }
        var storedRules =
                rules.selectList(
                        Wrappers.<PermissionRuleBean>lambdaQuery()
                                .orderByAsc(PermissionRuleBean::getId));
        List<Rule> ruleViews = new ArrayList<>();
        var accountBySource = new HashMap<String, Account>();
        accounts.forEach(account -> accountBySource.put(account.sourceId(), account));
        for (var rule : storedRules) {
            var ids = policy.departmentIds(rule.getDepartmentIdsJson());
            var covered =
                    people.users().stream()
                            .filter(m -> contains(people, ids, m.departmentId()))
                            .toList();
            int count =
                    (int)
                            covered.stream()
                                    .map(member -> accountBySource.get(member.id()))
                                    .filter(Objects::nonNull)
                                    .filter(
                                            account ->
                                                    account.skills().stream()
                                                            .anyMatch(
                                                                    access ->
                                                                            access.skillId()
                                                                                            .equals(
                                                                                                    rule.getSkillId()
                                                                                                            .toString())
                                                                                    && access
                                                                                            .effective()))
                                    .count();
            ruleViews.add(
                    new Rule(
                            rule.getId().toString(),
                            rule.getSkillId().toString(),
                            ids,
                            rule.getReason(),
                            covered.size(),
                            count));
        }
        var latest =
                pushes.selectOne(
                        Wrappers.<DirectoryPushHistoryBean>lambdaQuery()
                                .select(
                                        DirectoryPushHistoryBean::getId,
                                        DirectoryPushHistoryBean::getGmtCreate)
                                .eq(
                                        DirectoryPushHistoryBean::getStatus,
                                        DirectoryService.PushStatus.ACCEPTED.name())
                                .orderByDesc(DirectoryPushHistoryBean::getId)
                                .last("LIMIT 1"));
        return new Snapshot(
                revision,
                people,
                accounts,
                catalog.stream()
                        .map(
                                s ->
                                        new Skill(
                                                s.getId().toString(),
                                                s.getName(),
                                                label(s),
                                                s.getStatus(),
                                                bound.contains(s.getId())))
                        .toList(),
                ruleViews,
                latest == null ? null : latest.getGmtCreate().toString());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveUser(long actorId, long userId, SaveUserPermissionRequest request) {
        lock(actorId, request.expectedRevision());
        require(
                Set.of(
                                        Integer.toString(UserBean.REGULAR_USER),
                                        Integer.toString(UserBean.ADMINISTRATOR))
                                .contains(Objects.toString(request.role(), ""))
                        && Set.of(UserBean.LOCAL_ENABLED, UserBean.LOCAL_DISABLED)
                                .contains(Objects.toString(request.status(), "")),
                400,
                "角色或账号状态无效");
        String reason = reason(request.reason(), true);
        var account = users.findPermissionAccount(userId);
        require(account != null, 404, "用户不存在");
        require(
                actorId != userId
                        || (Integer.toString(UserBean.ADMINISTRATOR).equals(request.role())
                                && UserBean.LOCAL_ENABLED.equals(request.status())),
                409,
                "不能撤销自己的管理员身份或停用自己");
        require(request.overrides() != null, 400, "必须提交完整的Skill权限配置");
        Set<String> skillIds = new HashSet<>();
        skills.listPermissionOptions().forEach(s -> skillIds.add(s.getId().toString()));
        Map<String, String> next = new TreeMap<>();
        for (var entry : request.overrides().entrySet()) {
            require(skillIds.contains(entry.getKey()), 400, "Skill不存在，请刷新配置");
            require(entry.getValue() != null, 400, "个人权限模式无效");
            SkillPermissionMode mode;
            try {
                mode = SkillPermissionMode.valueOf(entry.getValue());
            } catch (IllegalArgumentException error) {
                throw new PermissionException(400, "个人权限模式无效");
            }
            if (mode != SkillPermissionMode.INHERIT) next.put(entry.getKey(), mode.name());
        }
        Object before = userState(account, policy.overrides(userId));
        var updatedAccount = new UserBean();
        updatedAccount.setId(userId);
        updatedAccount.setIsAdmin(Integer.parseInt(request.role()));
        updatedAccount.setLocalDisabled(request.status());
        require(users.updateById(updatedAccount) == 1, 409, "账号已变化，请刷新后重试");
        var row = new PermissionUserBean();
        row.setUserId(userId);
        row.setOverridesJson(write(next));
        int personalChanged =
                personal.exists(
                                Wrappers.<PermissionUserBean>lambdaQuery()
                                        .eq(PermissionUserBean::getUserId, userId))
                        ? personal.updateById(row)
                        : personal.insert(row);
        require(personalChanged == 1, 409, "个人配置已变化，请刷新后重试");
        // 所有个人配置变化撤销已有会话，角色与停用状态在下一请求即生效。
        if (actorId != userId)
            sessions.delete(
                    Wrappers.<AuthSessionBean>lambdaQuery().eq(AuthSessionBean::getUserId, userId));
        record(
                actorId,
                PermissionChangeType.USER.name(),
                "更新个人权限",
                account.getName(),
                reason,
                before,
                userState(users.findPermissionAccount(userId), next));
        require(state.advance() == 1, 409, "配置版本已变化，请刷新后重试");
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Preview preview(long actorId, Long ruleId, SaveDepartmentPermissionRequest request) {
        admin(actorId);
        var skill = validateRule(ruleId, request);
        return previewRule(ruleId, skill, request.departmentIds());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveRule(long actorId, Long ruleId, SaveDepartmentPermissionRequest request) {
        lock(actorId, request.expectedRevision());
        var skill = validateRule(ruleId, request);
        var before = ruleId == null ? null : rules.selectById(ruleId);
        var row = new PermissionRuleBean();
        row.setId(ruleId);
        row.setSkillId(skill.getId());
        row.setDepartmentIdsJson(write(request.departmentIds()));
        row.setReason(reason(request.reason(), false));
        require(
                (ruleId == null ? rules.insert(row) : rules.updateById(row)) == 1,
                409,
                "规则已变化，请刷新后重试");
        record(
                actorId,
                PermissionChangeType.DEPARTMENT.name(),
                ruleId == null ? "新增部门授权" : "编辑部门授权",
                skill.getName(),
                row.getReason(),
                before == null ? null : ruleState(before),
                ruleState(row));
        require(state.advance() == 1, 409, "配置版本已变化，请刷新后重试");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void revoke(long actorId, long ruleId, String expectedRevision, String reason) {
        lock(actorId, expectedRevision);
        var row = rules.selectById(ruleId);
        require(row != null, 404, "规则不存在");
        var skill = skills.selectById(row.getSkillId());
        require(rules.deleteById(ruleId) == 1, 409, "规则已变化，请刷新后重试");
        record(
                actorId,
                PermissionChangeType.DEPARTMENT.name(),
                "撤销部门授权",
                skill == null ? "已移除Skill" : skill.getName(),
                reason(reason, true),
                ruleState(row),
                null);
        require(state.advance() == 1, 409, "配置版本已变化，请刷新后重试");
    }

    private SkillBean validateRule(Long ruleId, SaveDepartmentPermissionRequest request) {
        long skillId = id(request.skillId());
        var skill = skills.selectById(skillId);
        require(skill != null, 404, "Skill不存在");
        var existingRule = ruleId == null ? null : rules.selectById(ruleId);
        require(ruleId == null || existingRule != null, 404, "授权规则不存在");
        require(
                existingRule == null || Objects.equals(existingRule.getSkillId(), skillId),
                400,
                "编辑规则时不可更换Skill，请新增规则");
        require(
                request.departmentIds() != null
                        && !request.departmentIds().isEmpty()
                        && request.departmentIds().size() <= 500,
                400,
                "请选择1–500个部门");
        var seen = new HashSet<String>();
        for (String raw : request.departmentIds()) {
            long departmentId = id(raw);
            require(seen.add(Long.toString(departmentId)), 400, "部门不可重复");
        }
        var departmentIds = seen.stream().map(Long::parseLong).toList();
        require(
                policy.activeDepartmentIds(departmentIds).size() == seen.size(),
                400,
                "所选部门已停用或不存在");
        var others =
                rules.selectList(
                        Wrappers.<PermissionRuleBean>lambdaQuery()
                                .eq(PermissionRuleBean::getSkillId, skillId));
        for (var other : others)
            if (!Objects.equals(other.getId(), ruleId)) {
                require(
                        policy.departmentIds(other.getDepartmentIdsJson()).stream()
                                .noneMatch(seen::contains),
                        409,
                        "所选部门已有该Skill授权");
            }
        reason(request.reason(), false);
        return skill;
    }

    /** 预览并集包括旧部门，编辑时才能准确显示将失去授权的成员。 */
    private Preview previewRule(Long ruleId, SkillBean skill, List<String> ids) {
        var people = directory.read();
        var placements = placements();
        Set<Long> bound = placements.keySet();
        var policyView = policy.readView();
        var otherRules =
                rules.selectList(
                        Wrappers.<PermissionRuleBean>lambdaQuery()
                                .eq(PermissionRuleBean::getSkillId, skill.getId()));
        var accountsBySource = accountsBySource();
        var old = ruleId == null ? null : rules.selectById(ruleId);
        List<String> oldIds =
                old == null ? List.of() : policy.departmentIds(old.getDepartmentIdsJson());
        List<Affected> result = new ArrayList<>();
        for (var member : people.users()) {
            if (!contains(people, ids, member.departmentId())
                    && !contains(people, oldIds, member.departmentId())) continue;
            var user = accountsBySource.get(Long.parseLong(member.id()));
            boolean before = user != null && effective(user, skill, placements, policyView);
            String mode =
                    user == null
                            ? SkillPermissionMode.INHERIT.name()
                            : policyView
                                    .overrides(user.getId())
                                    .getOrDefault(
                                            skill.getId().toString(),
                                            SkillPermissionMode.INHERIT.name());
            boolean otherRule =
                    otherRules.stream()
                            .filter(r -> !Objects.equals(r.getId(), ruleId))
                            .anyMatch(
                                    r ->
                                            contains(
                                                    people,
                                                    policy.departmentIds(r.getDepartmentIdsJson()),
                                                    member.departmentId()));
            boolean after =
                    user != null
                            && active(user)
                            && DirectoryUserBean.STATUS_ENABLED.equals(member.status())
                            && policyView.visibleTo(user.getId(), skill)
                            && SkillBean.STATUS_ENABLED.equals(skill.getStatus())
                            && bound.contains(skill.getId())
                            && !SkillPermissionMode.DENY.name().equals(mode)
                            && policyView.visibleTo(user.getId(), placements.get(skill.getId()))
                            && (SkillPermissionMode.GRANT.name().equals(mode)
                                    || otherRule
                                    || contains(people, ids, member.departmentId()));
            String outcome =
                    after
                            ? (before ? "已有授权" : "新增授权")
                            : before
                                    ? "移除授权"
                                    : SkillPermissionMode.DENY.name().equals(mode)
                                            ? "跳过：个人排除"
                                            : user == null
                                                            || !active(user)
                                                            || !DirectoryUserBean.STATUS_ENABLED
                                                                    .equals(member.status())
                                                    ? "跳过：账号停用或未开通"
                                                    : !SkillBean.STATUS_ENABLED.equals(
                                                                    skill.getStatus())
                                                            ? "跳过：Skill已停用"
                                                            : !bound.contains(skill.getId())
                                                                    ? "跳过：Agent未绑定"
                                                                    : "跳过：超出Skill可见范围";
            result.add(
                    new Affected(
                            member.id(),
                            member.name(),
                            member.departmentId(),
                            before,
                            after,
                            outcome));
        }
        return new Preview(
                (int) result.stream().filter(r -> !r.before() && r.after()).count(),
                (int) result.stream().filter(r -> r.before() && r.after()).count(),
                (int) result.stream().filter(r -> r.before() && !r.after()).count(),
                (int) result.stream().filter(r -> !r.before() && !r.after()).count(),
                result);
    }

    /** 两类历史在同一快照下合并分页，SQL只返回当前页，不加载通讯录原始JSON。 */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<Change> history(long actorId, String type, int page, int size) {
        admin(actorId);
        require(Pages.valid(page, size), 400, "筛选或分页无效");
        try {
            PermissionChangeType.valueOf(type);
        } catch (IllegalArgumentException | NullPointerException error) {
            throw new PermissionException(400, "筛选或分页无效");
        }
        require((long) page * size <= 10000, 400, "请缩小历史查询范围");
        var result = changes.historyPage(new Page<>(page, size), type);
        var items =
                result.getRecords().stream()
                        .map(
                                row ->
                                        new Change(
                                                row.getId(),
                                                row.getChangeType(),
                                                row.getAction(),
                                                row.getTarget(),
                                                row.getActorName(),
                                                row.getGmtCreate().toString(),
                                                row.getReason(),
                                                read(row.getBeforeJson()),
                                                read(row.getAfterJson())))
                        .toList();
        return new PageResult<>(items, result.getTotal(), page, size);
    }

    private boolean effective(
            UserBean user,
            SkillBean skill,
            Map<Long, SkillBean> placements,
            PermissionPolicyService.View policyView) {
        return active(user)
                && SkillBean.STATUS_ENABLED.equals(skill.getStatus())
                && placements.containsKey(skill.getId())
                && policyView.visibleTo(user.getId(), skill)
                && policyView.visibleTo(user.getId(), placements.get(skill.getId()))
                && policyView.granted(user.getId(), skill);
    }

    private String source(
            UserBean user,
            SkillBean skill,
            Map<Long, SkillBean> placements,
            Map<String, String> overrides,
            PermissionPolicyService.View policyView) {
        if (!active(user)) return "账号停用";
        if (!SkillBean.STATUS_ENABLED.equals(skill.getStatus())) return "Skill已停用";
        if (!placements.containsKey(skill.getId())) return "Agent未绑定或版本不可用";
        if (!policyView.visibleTo(user.getId(), skill)) return "超出Skill可见范围";
        if (!policyView.visibleTo(user.getId(), placements.get(skill.getId()))) return "超出固定版本可见范围";
        String mode = overrides.get(skill.getId().toString());
        if (SkillPermissionMode.DENY.name().equals(mode)) return "个人排除";
        if (SkillPermissionMode.GRANT.name().equals(mode)) return "个人授权";
        return policyView.granted(user.getId(), skill) ? "部门授权" : "未授权";
    }

    private Map<Long, SkillBean> placements() {
        var result = new HashMap<Long, SkillBean>();
        state.placements(AgentIdentifier.SESSION_CHAT.code())
                .forEach(s -> result.put(s.getId(), s));
        return result;
    }

    private Map<Long, UserBean> accountsBySource() {
        var result = new HashMap<Long, UserBean>();
        users.permissionAccounts().stream()
                .filter(u -> u.getMantianxingUserId() != null)
                .forEach(u -> result.put(u.getMantianxingUserId(), u));
        return result;
    }

    private boolean active(UserBean user) {
        return Objects.equals(user.getIsDeleted(), UserBean.NOT_DELETED)
                && !user.isLocallyDisabled();
    }

    private UserBean admin(long id) {
        var user = users.findPermissionAccount(id);
        require(user != null && active(user) && user.isAdministrator(), 403, "需要平台管理员权限");
        return user;
    }

    /** 全局配置行锁覆盖账号、规则和审计写入；版本过期时整笔拒绝。 */
    private void lock(long actor, String expected) {
        long current = state.lock();
        admin(actor);
        require(Long.toString(current).equals(expected), 409, "配置已被修改，请刷新后重试");
    }

    private void record(
            long actor,
            String type,
            String action,
            String target,
            String reason,
            Object before,
            Object after) {
        var row = new PermissionChangeBean();
        row.setActorId(actor);
        row.setActorName(admin(actor).getName());
        row.setChangeType(type);
        row.setAction(action);
        row.setTarget(target);
        row.setReason(reason);
        row.setBeforeJson(before == null ? null : write(before));
        row.setAfterJson(after == null ? null : write(after));
        require(changes.insert(row) == 1, 500, "权限变更记录保存失败");
    }

    private Object userState(UserBean u, Map<String, String> overrides) {
        return Map.of(
                "role",
                u.isAdministrator()
                        ? Integer.toString(UserBean.ADMINISTRATOR)
                        : Integer.toString(UserBean.REGULAR_USER),
                "status",
                u.isLocallyDisabled() ? UserBean.LOCAL_DISABLED : UserBean.LOCAL_ENABLED,
                "overrides",
                overrides);
    }

    private Object ruleState(PermissionRuleBean row) {
        return Map.of(
                "skillId",
                row.getSkillId().toString(),
                "departmentIds",
                policy.departmentIds(row.getDepartmentIdsJson()),
                "reason",
                row.getReason());
    }

    private static String label(SkillBean skill) {
        return skill.getDescription() == null || skill.getDescription().isBlank()
                ? skill.getName()
                : skill.getDescription();
    }

    private static long id(String value) {
        try {
            long id = Long.parseLong(value);
            require(id > 0 && Long.toString(id).equals(value), 400, "ID无效");
            return id;
        } catch (RuntimeException e) {
            throw new PermissionException(400, "ID无效");
        }
    }

    private static String reason(String raw, boolean required) {
        String value = raw == null ? "" : raw.strip();
        require(
                (!required || !value.isBlank()) && value.codePointCount(0, value.length()) <= 500,
                400,
                "请填写500字符以内的变更原因");
        return value;
    }

    private static void require(boolean ok, int status, String message) {
        if (!ok) throw new PermissionException(status, message);
    }

    private static String write(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("权限快照无法保存", e);
        }
    }

    private static Object read(String value) {
        try {
            return value == null ? null : JSON.readValue(value, Object.class);
        } catch (Exception e) {
            throw new IllegalStateException("权限快照无法读取", e);
        }
    }

    private static boolean contains(
            DirectoryService.Directory directory, List<String> roots, String child) {
        Set<String> seen = new HashSet<>();
        while (child != null && seen.add(child)) {
            String id = child;
            var row =
                    directory.departments().stream()
                            .filter(d -> d.id().equals(id))
                            .findFirst()
                            .orElse(null);
            if (row == null || !"0".equals(row.status())) return false;
            if (roots.contains(child)) return true;
            child = row.parentId();
        }
        return false;
    }
}
