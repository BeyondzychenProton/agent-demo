package com.beyondzy.demo.service.agent;

import com.beyondzy.demo.config.skill.SkillJdbc;
import com.beyondzy.demo.domain.agent.Specialist;
import com.beyondzy.demo.exception.skill.SkillException;
import com.beyondzy.demo.mapper.agent.SpecialistMapper;
import com.beyondzy.demo.mapper.agent.SpecialistMapper.Release;
import com.beyondzy.demo.mapper.knowledge.KnowledgeAccessMapper;
import com.beyondzy.demo.service.skill.support.SkillJson;
import com.beyondzy.demo.service.user.UserService;
import com.beyondzy.demo.session.SessionAccess;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 岗位发布、发现和实时授权。模型只能看到 Summary。 */
@Service
@ConditionalOnProperty(name = "chat.specialists.enabled", havingValue = "true")
public class SpecialistCatalog {
    public record Version(String agentId, long revision, Specialist definition) {}
    public record Summary(String agentId, String title, String responsibility, String limits, String delivery) {}
    public record Access(Version version, long user, Set<Long> departments) {}

    private final SpecialistMapper mapper;
    private final KnowledgeAccessMapper directory;
    private final UserService users;

    public SpecialistCatalog(SpecialistMapper mapper, KnowledgeAccessMapper directory, UserService users) {
        this.mapper = mapper;
        this.directory = directory;
        this.users = users;
    }

    private void admin(long id) {
        var user = users.findById(id);
        if (user == null || user.isPasswordChangeRequired() || !user.isAdministrator())
            throw new SkillException(403, "需要管理员权限");
    }

    public List<Version> definitions(long operator) {
        admin(operator);
        return mapper.current().stream().map(SpecialistCatalog::decode).toList();
    }

    /** 读到同一前置版本的两个发布者只能插入同一主键一次，初始化绑定与发布一起回滚。 */
    @Transactional(rollbackFor = Exception.class)
    public Version publish(long operator, String id, long expected, Specialist definition) {
        admin(operator);
        if (id == null || !id.matches("[a-z][a-z0-9-]{1,63}") || SkillJdbc.SESSION_AGENT.equals(id)
                || definition == null || expected < 0 || expected == Long.MAX_VALUE)
            throw new SkillException(400, "岗位标识、版本或内容无效");
        var current = mapper.latest(id);
        if ((current == null ? 0 : current.revision()) != expected) throw conflict();
        try {
            var release = new Release(id, expected + 1, SkillJson.write(definition), operator);
            if (mapper.publish(release) != 1) throw new IllegalStateException("岗位版本写入失败");
            if (current == null && mapper.initBindings(id) != 1)
                throw new IllegalStateException("岗位技能绑定初始化失败");
        } catch (DuplicateKeyException stale) {
            throw conflict();
        }
        return new Version(id, expected + 1, definition);
    }

    private static SkillException conflict() {
        return new SkillException(409, "岗位版本已变化，请刷新后重试");
    }

    private static Version decode(Release row) {
        return new Version(row.agentId(), row.revision(), SkillJson.read(row.definition(), Specialist.class));
    }

    public String title(String id) {
        return definition(id).title();
    }

    Specialist definition(String id) {
        var row = mapper.latest(id);
        if (row == null) throw new SkillException(404, "岗位不存在");
        return decode(row).definition();
    }

    public List<Summary> available(long user) {
        var path = path(user);
        List<Summary> result = new ArrayList<>();
        for (var row : mapper.current()) {
            var role = decode(row).definition();
            if (role.enabled() && role.audience().allows(user, path))
                result.add(new Summary(row.agentId(), role.title(), role.responsibility(), role.limits(), role.delivery()));
        }
        return List.copyOf(result);
    }

    public Access require(long user, String id) {
        var row = mapper.latest(id);
        if (row == null) throw denied();
        var version = decode(row);
        var path = path(user);
        if (!version.definition().enabled() || !version.definition().audience().allows(user, path)) throw denied();
        return new Access(version, user, path);
    }

    private Set<Long> path(long user) {
        SessionAccess.requireActiveUser(users, user);
        var employees = directory.employees(user);
        if (employees.size() != 1 || employees.getFirst().userId() != user) throw denied();
        Map<Long, Long> parents = new HashMap<>();
        for (var d : directory.departments()) parents.put(d.sourceId(), d.parentId());
        Set<Long> path = new HashSet<>();
        Long id = employees.getFirst().departmentId();
        while (id != null && id > 0 && parents.containsKey(id)) {
            if (!path.add(id)) throw denied();
            id = parents.get(id);
        }
        return Set.copyOf(path);
    }

    static SkillException denied() {
        return new SkillException(403, "岗位不可用或当前工作未获授权");
    }
}
