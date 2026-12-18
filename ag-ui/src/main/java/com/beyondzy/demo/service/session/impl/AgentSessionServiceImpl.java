package com.beyondzy.demo.service.session.impl;

import com.beyondzy.demo.mapper.session.AgentSessionMapper;
import com.beyondzy.demo.exception.session.SessionNotFoundException;
import com.beyondzy.demo.service.session.AgentSessionService;
import com.beyondzy.demo.service.session.SessionObjectService;
import com.beyondzy.demo.support.DbTimes;
import io.agentscope.core.session.SessionKey;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.HashSet;
import java.util.function.UnaryOperator;
import io.agentscope.core.util.JsonUtils;
import org.springframework.stereotype.Service;

/** 用户会话目录服务实现。 */
@Service
public class AgentSessionServiceImpl implements AgentSessionService {
    private final AgentSessionMapper mapper;
    private final SessionObjectService objects;

    public AgentSessionServiceImpl(AgentSessionMapper mapper, SessionObjectService objects) {
        this.mapper = mapper;
        this.objects = objects;
    }

    @Override
    public void register(long userId, String agentId, String sessionId) {
        // 旧库尚无单列唯一键，先拒绝已知的异主登记。并发最终由 V26 仲裁。
        if (registeredAndVisible(userId, agentId, sessionId)) return;
        mapper.insertIfAbsent(userId, agentId, sessionId, DbTimes.now());
        // INSERT IGNORE 可能因另一连接先登记而忽略本次写入，必须以实际归属为准。
        if (!registeredAndVisible(userId, agentId, sessionId))
            throw new SessionNotFoundException("会话不存在");
    }

    @Override
    public boolean registeredAndVisible(long userId, String agentId, String sessionId) {
        boolean registered = registeredForCleanup(userId, agentId, sessionId);
        if (sidebar(userId, agentId).hidden().contains(sessionId))
            throw new SessionNotFoundException("会话不存在");
        return registered;
    }

    @Override
    public boolean registeredForCleanup(long userId, String agentId, String sessionId) {
        if (userId <= 0 || agentId == null || agentId.isBlank() || agentId.length() > 128
                || sessionId == null || !sessionId.matches("[A-Za-z0-9_-]{1,80}"))
            throw new SessionNotFoundException("会话不存在");
        var rows = mapper.findOwners(sessionId);
        if (!rows.isEmpty()) {
            var row = rows.getFirst();
            // MySQL 排序规则可能忽略大小写，路径和沙箱键必须逐字一致。
            if (rows.size() != 1 || !Long.valueOf(userId).equals(row.getUserId())
                    || !agentId.equals(row.getAgentId()) || !sessionId.equals(row.getSessionId()))
                throw new SessionNotFoundException("会话不存在");
        }
        return !rows.isEmpty();
    }

    @Override
    public List<SessionKey> list(long userId, String userIdText) {
        return mapper.findByUserId(userId).stream()
                .map(row -> new SessionKey(userIdText, row.getAgentId(), row.getSessionId()))
                .toList();
    }

    @Override
    public Long findUserId(String agentId, String sessionId) {
        return mapper.findUserId(agentId, sessionId);
    }

    @Override
    public void assertAccessible(long userId, String agentId, List<String> sessionIds) {
        // 首次排序可能覆盖整个用户工作区，分批限制 IN 参数数量。
        for (int start = 0; start < sessionIds.size(); start += 500) {
            var batch = sessionIds.subList(start, Math.min(start + 500, sessionIds.size()));
            if (mapper.findOwnershipConflict(userId, agentId, batch) != null)
                throw new SessionNotFoundException("会话不存在");
        }
    }

    @Override
    public Map<String, String> titles(long userId, String agentId, List<String> sessionIds) {
        var paths = sessionIds.stream().map(id -> titlePath(agentId, id)).toList();
        var payloads = objects.readPayloads(userId, paths);
        Map<String, String> result = new HashMap<>();
        for (String id : sessionIds) {
            byte[] bytes = payloads.get(titlePath(agentId, id));
            if (bytes != null) result.put(id, new String(bytes, StandardCharsets.UTF_8));
        }
        return result;
    }

    @Override
    public Sidebar sidebar(long userId, String agentId) {
        return decodeSidebar(objects.read(userId, "thread-sidebar/" + agentId));
    }

    @Override
    public void pin(long userId, String agentId, String sessionId, boolean pinned) {
        changeSidebar(userId, agentId, old -> {
            if (old.hidden().contains(sessionId)) throw new IllegalArgumentException("会话已从列表移除");
            var ids = new HashSet<>(old.pinned());
            if (pinned) ids.add(sessionId); else ids.remove(sessionId);
            return new Sidebar(ids, old.hidden());
        });
    }

    @Override
    public void hide(long userId, String agentId, String sessionId) {
        changeSidebar(userId, agentId, old -> {
            var pinned = new HashSet<>(old.pinned()); pinned.remove(sessionId);
            var hidden = new HashSet<>(old.hidden()); hidden.add(sessionId);
            return new Sidebar(pinned, hidden);
        });
    }

    /** 沿用已有用户对象存储与 CAS，不新增业务表或改动会话执行事实。 */
    private void changeSidebar(long userId, String agentId, UnaryOperator<Sidebar> change) {
        String path = "thread-sidebar/" + agentId;
        for (int attempt = 0; attempt < 16; attempt++) {
            var current = objects.read(userId, path);
            var old = decodeSidebar(current);
            var updated = change.apply(old);
            if (old.equals(updated)) return;
            byte[] bytes = JsonUtils.getJsonCodec().toJson(updated).getBytes(StandardCharsets.UTF_8);
            if (objects.compareAndSet(userId, path, current == null ? 0 : current.version(), bytes)) return;
        }
        throw new IllegalStateException("会话列表更新冲突，请重试");
    }

    private static Sidebar decodeSidebar(io.agentscope.core.session.AtomicSessionStorage.Value value) {
        return value == null ? Sidebar.empty() : JsonUtils.getJsonCodec().fromJson(new String(value.bytes(), StandardCharsets.UTF_8), Sidebar.class);
    }

    @Override
    public String title(long userId, String agentId, String sessionId) {
        var value = titleState(userId, agentId, sessionId);
        return value == null ? null : value.name();
    }

    @Override
    public Title titleState(long userId, String agentId, String sessionId) {
        var value = objects.read(userId, titlePath(agentId, sessionId));
        return value == null ? null : new Title(new String(value.bytes(), StandardCharsets.UTF_8), value.version());
    }

    @Override
    public void rename(long userId, String agentId, String sessionId, String title) {
        String path = titlePath(agentId, sessionId);
        byte[] bytes = title.getBytes(StandardCharsets.UTF_8);
        for (int attempt = 0; attempt < 16; attempt++) {
            var current = objects.read(userId, path);
            if (objects.compareAndSet(userId, path, current == null ? 0 : current.version(), bytes)) return;
        }
        throw new IllegalStateException("会话名称更新冲突，请重试");
    }

    private static String titlePath(String agentId, String sessionId) {
        return "thread-titles/" + agentId + "/" + sessionId;
    }

    @Override
    public boolean claimTitleGeneration(long userId, String agentId, String sessionId) {
        return objects.compareAndSet(userId, "thread-title-attempts/" + agentId + "/" + sessionId,
                0, new byte[] {1});
    }

    @Override
    public boolean nameIfAbsent(long userId, String agentId, String sessionId, String title) {
        return objects.compareAndSet(userId, titlePath(agentId, sessionId), 0,
                title.getBytes(StandardCharsets.UTF_8));
    }
}
