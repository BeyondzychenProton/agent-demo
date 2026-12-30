package com.beyondzy.demo.config.skill;

import com.beyondzy.demo.domain.skill.SkillBean;
import com.beyondzy.demo.domain.skill.SkillVersionBean;
import com.beyondzy.demo.domain.skill.SkillVersionFileBean;
import com.beyondzy.demo.enums.skill.SkillFileKind;
import com.beyondzy.demo.enums.skill.SkillVersionState;
import com.beyondzy.demo.mapper.skill.AgentSkillMapper;
import com.beyondzy.demo.mapper.skill.SkillVersionFileMapper;
import com.beyondzy.demo.mapper.skill.SkillVersionMapper;
import com.beyondzy.demo.service.skill.support.SkillJson;
import com.beyondzy.demo.service.skill.support.SkillSupport;
import com.beyondzy.demo.service.skill.SkillVisibilityService;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.skill.repository.AgentSkillRepository;
import io.agentscope.core.skill.repository.AgentSkillRepositoryInfo;
import io.agentscope.core.skill.repository.RuntimeContextSkillRepository;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 共享仓库不缓存用户目录。每轮在 RuntimeContext 中保存固定版本内容快照。 */
public final class VersionedSkillRepository implements RuntimeContextSkillRepository {
    public static final String TURN_PINS = "chat_skill_turn_pins";
    public static final String UNPINNED_TURN = "chat_skill_unpinned_turn";

    /** 已发布内容只保存不可变版本引用；未迁移的旧内容随输入保存，兼容重启恢复。 */
    public record Pin(String name, Long versionId, String hash, Map<String, Object> metadata,
                      String content, Map<String, String> resources, Long skillId) {}

    public static String freeze(Snapshot snapshot) {
        return SkillJson.write(snapshot.skills().stream().map(skill -> {
            Object version = skill.getMetadataValue("chat_bound_version");
            Long id = version == null ? null : Long.valueOf(version.toString());
            return new Pin(skill.getName(), id, fingerprint(skill), id == null ? skill.getMetadata() : null,
                    id == null ? skill.getSkillContent() : null, id == null ? skill.getResources() : null,
                    snapshot.originalIds().get(skill.getName()));
        }).toList());
    }
    /** 内容变化时要求用户重新选择，避免目录和实际执行静默漂移。 */
    public static String fingerprint(AgentSkill skill) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            String identity = skill.getMetadataValue("chat_bound_version") + "\n" + skill.getSkillContent()
                    + "\n" + new java.util.TreeMap<>(skill.getResources());
            return java.util.HexFormat.of().formatHex(digest.digest(identity.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    /** originalIds 保留原轮次身份，skills 仅含此次执行仍获准读取的内容。 */
    public record Snapshot(List<AgentSkill> skills, Map<String, Long> originalIds) {
        public Snapshot {
            skills = List.copyOf(skills);
            originalIds = Map.copyOf(originalIds);
        }

        /** 文件模式移除本次被过滤的技能。恢复时已撤权的历史 ID 仅用于识别旧请求，不能还原正文。 */
        public Snapshot filter(java.util.function.Predicate<AgentSkill> approved) {
            var allowed = skills.stream().filter(approved).toList();
            var ids = new java.util.HashMap<>(originalIds);
            var names = allowed.stream().map(AgentSkill::getName).collect(java.util.stream.Collectors.toSet());
            for (var skill : skills) if (!names.contains(skill.getName())) ids.remove(skill.getName());
            return new Snapshot(allowed, ids);
        }
    }

    private final AgentSkillRepository legacy;
    private final AgentSkillMapper bindings;
    private final SkillVersionMapper versions;
    private final SkillVersionFileMapper files;
    private final SkillVisibilityService visibility;

    public VersionedSkillRepository(AgentSkillRepository legacy, AgentSkillMapper bindings,
            SkillVersionMapper versions, SkillVersionFileMapper files, SkillVisibilityService visibility) {
        this.legacy = legacy;
        this.bindings = bindings;
        this.versions = versions;
        this.files = files;
        this.visibility = visibility;
    }

    public Snapshot capture(String agentId, String userId) {
        return capture(agentId, userId, null);
    }

    /** 内容沿用本轮版本，允许使用的技能集合每次恢复都重新计算。 */
    public Snapshot restore(String agentId, String userId, String frozen) {
        Pin[] pins = SkillJson.read(frozen, Pin[].class);
        if (pins == null) throw new IllegalStateException("本轮技能版本记录无效");
        Map<String, Pin> byName = new LinkedHashMap<>();
        for (Pin pin : pins) {
            if (pin == null || pin.name() == null || byName.putIfAbsent(pin.name(), pin) != null)
                throw new IllegalStateException("本轮技能版本记录无效");
        }
        return capture(agentId, userId, byName);
    }

    private Snapshot capture(String agentId, String userId, Map<String, Pin> pins) {
        Set<String> allowed = Set.copyOf(visibility.namesFor(agentId, userId));
        List<SkillBean> selected = new ArrayList<>();
        List<Long> versionIds = new ArrayList<>();
        Map<String, Long> identities = new LinkedHashMap<>();
        if (pins != null) {
            for (Pin pin : pins.values()) {
                if (pin.skillId() != null && pin.skillId() > 0) identities.put(pin.name(), pin.skillId());
                else if (pin.versionId() != null) versionIds.add(pin.versionId());
                else throw new IllegalStateException("旧轮次无法确认技能身份，请重新发起请求");
            }
        }
        for (SkillBean binding : bindings.listBound(agentId)) {
            if (!allowed.contains(binding.getName()) || !SkillBean.STATUS_ENABLED.equals(binding.getStatus())) continue;
            if (pins != null) {
                Pin pin = pins.get(binding.getName());
                if (pin == null) continue;
                if (pin.skillId() != null && !pin.skillId().equals(binding.getId())) continue;
                binding.setVersionId(pin.versionId());
            }
            if (pins == null) identities.put(binding.getName(), binding.getId());
            selected.add(binding);
            if (binding.getVersionId() != null) versionIds.add(binding.getVersionId());
        }
        Map<Long, SkillVersionBean> versionById = new HashMap<>();
        if (!versionIds.isEmpty()) {
            for (SkillVersionBean version : versions.listByIds(versionIds.stream().distinct().toList())) {
                versionById.putIfAbsent(version.getId(), version);
            }
        }
        // 老格式只能由不可变版本反查平台 ID，禁止凭同名或相同正文继承身份。
        if (pins != null) {
            for (Pin pin : pins.values()) {
                if (pin.skillId() != null) continue;
                var version = versionById.get(pin.versionId());
                if (version == null || !pin.name().equals(version.getSkillName()))
                    throw new IllegalStateException("原技能版本无法核实，请重新发起请求");
                identities.put(pin.name(), version.getSkillId());
            }
        }
        List<Long> contentIds = new ArrayList<>();
        for (SkillBean binding : selected) {
            SkillVersionBean version = published(binding, versionById);
            if (pins != null && binding.getVersionId() != null && version == null)
                throw new IllegalStateException("本轮固定的技能版本不可用，请重新发起请求");
            if (version != null) contentIds.add(version.getId());
        }
        Map<Long, List<SkillVersionFileBean>> filesByVersion = new HashMap<>();
        if (!contentIds.isEmpty()) {
            for (SkillVersionFileBean file : files.listContentByVersions(contentIds)) {
                filesByVersion.computeIfAbsent(file.getVersionId(), ignored -> new ArrayList<>()).add(file);
            }
        }
        List<AgentSkill> result = new ArrayList<>();
        Long parsedUser = null;
        for (SkillBean binding : selected) {
            if (binding.getVersionId() == null) {
                // 尚未迁移的旧绑定只读运行内容；发布前会先快照并固定，不在启动期写数据。
                Pin pin = pins == null ? null : pins.get(binding.getName());
                AgentSkill skill = pin == null ? legacy.getSkill(binding.getName())
                        : new AgentSkill(pin.metadata(), pin.content(), pin.resources(), getSource());
                if (skill != null) result.add(skill);
                continue;
            }
            SkillVersionBean version = published(binding, versionById);
            if (version == null) continue;
            if (parsedUser == null) parsedUser = Long.parseLong(userId);
            SkillBean placement = new SkillBean();
            placement.setVisibleScope(version.getVisibleScope());
            placement.setOwnerDeptId(version.getOwnerDeptId());
            placement.setCreateBy(version.getCreatedBy());
            if (!visibility.visibleTo(placement, parsedUser)) continue;
            LinkedHashMap<String, String> resources = new LinkedHashMap<>();
            for (SkillVersionFileBean file : filesByVersion.getOrDefault(version.getId(), List.of())) {
                if ((SkillFileKind.REFERENCE.name().equals(file.getFileKind()) || SkillFileKind.SCRIPT.name().equals(file.getFileKind()))
                        && SkillSupport.utf8(file.getContent())) {
                    resources.put(file.getResourcePath(), new String(file.getContent(), StandardCharsets.UTF_8));
                }
            }
            LinkedHashMap<String, Object> metadata = new LinkedHashMap<>();
            try {
                java.util.Map<?, ?> preserved = SkillJson.read(version.getMetadataJson(), java.util.Map.class);
                if (preserved != null) preserved.forEach((key, value) -> {
                    if (key instanceof String text) metadata.put(text, value);
                });
            } catch (RuntimeException invalidMetadata) {
                // 与 JDBC 仓库一致：损坏的可选元数据不应让有效正文失效。
            }
            metadata.put("name", version.getSkillName());
            metadata.put("description", version.getDescription());
            metadata.put("chat_bound_version", version.getId());
            result.add(new AgentSkill(metadata, version.getSkillContent(), resources, getSource()));
        }
        if (pins != null) {
            for (AgentSkill skill : result) {
                if (!fingerprint(skill).equals(pins.get(skill.getName()).hash()))
                    throw new IllegalStateException("本轮技能内容与固定版本不一致，请重新发起请求");
            }
        }
        if (pins == null) identities.keySet().retainAll(result.stream().map(AgentSkill::getName).toList());
        return new Snapshot(result, identities);
    }

    private static SkillVersionBean published(SkillBean binding, Map<Long, SkillVersionBean> versionById) {
        if (binding.getVersionId() == null) return null;
        SkillVersionBean version = versionById.get(binding.getVersionId());
        if (version == null || !SkillVersionState.PUBLISHED.name().equals(version.getState())
                || !binding.getId().equals(version.getSkillId())
                || !binding.getName().equals(version.getSkillName())) return null;
        return version;
    }

    @Override public List<AgentSkill> getAllSkills(RuntimeContext context) {
        Snapshot snapshot = context == null ? null : context.get(Snapshot.class);
        if (snapshot == null) return List.of();
        var turn = context.get(SkillTurn.class);
        if (turn == null) return snapshot.skills();
        return snapshot.skills().stream().map(skill -> new AgentSkill(skill.getMetadata(),
                turn.instructions(skill), skill.getResources(), skill.getSource())).toList();
    }
    @Override public AgentSkill getSkill(String name) { return null; }
    @Override public List<String> getAllSkillNames() { return List.of(); }
    @Override public List<AgentSkill> getAllSkills() { return List.of(); }
    @Override public boolean save(List<AgentSkill> skills, boolean force) { return false; }
    @Override public boolean delete(String name) { return false; }
    @Override public boolean skillExists(String name) { return false; }
    @Override public AgentSkillRepositoryInfo getRepositoryInfo() { return legacy.getRepositoryInfo(); }
    @Override public String getSource() { return SkillJdbc.SOURCE; }
    @Override public void setWriteable(boolean writeable) {
        if (writeable) throw new UnsupportedOperationException("运行技能仓库只读");
    }
    @Override public boolean isWriteable() { return false; }
    @Override public void close() { legacy.close(); }
}
