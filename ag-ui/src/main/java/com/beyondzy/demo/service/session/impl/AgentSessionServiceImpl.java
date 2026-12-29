package com.beyondzy.demo.service.session.impl;

import com.beyondzy.demo.domain.session.AgentSessionBean;
import com.beyondzy.demo.mapper.session.AgentSessionMapper;
import com.beyondzy.demo.exception.session.SessionNotFoundException;
import com.beyondzy.demo.service.session.AgentSessionService;
import com.beyondzy.demo.support.DbTimes;
import io.agentscope.core.session.SessionKey;
import java.util.List;
import java.util.HashSet;
import org.springframework.stereotype.Service;

/** 用户会话目录服务实现。 */
@Service
public class AgentSessionServiceImpl implements AgentSessionService {
    private final AgentSessionMapper mapper;

    public AgentSessionServiceImpl(AgentSessionMapper mapper) {
        this.mapper = mapper;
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
    public List<AgentSessionBean> page(long userId, String agentId, boolean pinned, Long time, String id, int size) {
        var rows = mapper.page(userId, agentId, pinned ? 1 : 0, time == null ? null : DbTimes.ofEpochMilli(time), id, size);
        if (rows.stream().anyMatch(AgentSessionBean::isOwnershipConflict))
            throw new SessionNotFoundException("会话不存在");
        return rows;
    }

    @Override
    public AgentSessionBean row(long userId, String agentId, String sessionId) {
        return mapper.row(userId, agentId, sessionId);
    }

    @Override
    public void accepted(long userId, String agentId, String sessionId, String preview, long time) {
        mapper.accepted(userId, agentId, sessionId, preview, DbTimes.ofEpochMilli(time), DbTimes.now());
    }

    @Override
    public Sidebar sidebar(long userId, String agentId) {
        var pinned = new HashSet<String>();
        var hidden = new HashSet<String>();
        for (var row : mapper.preferences(userId, agentId)) {
            if (row.isHidden()) hidden.add(row.getSessionId());
            else if (row.isPinned()) pinned.add(row.getSessionId());
        }
        return new Sidebar(pinned, hidden);
    }

    @Override
    public void pin(long userId, String agentId, String sessionId, boolean pinned) {
        if (mapper.pin(userId, agentId, sessionId, pinned ? 1 : 0, DbTimes.now()) == 0)
            throw new IllegalArgumentException("会话已从列表移除");
    }

    @Override
    public void hide(long userId, String agentId, String sessionId) {
        mapper.hide(userId, agentId, sessionId, DbTimes.now());
    }

    @Override
    public String title(long userId, String agentId, String sessionId) {
        var state = titleState(userId, agentId, sessionId);
        return state == null ? null : state.name();
    }

    /** 默认预览不触发改名事件，也不阻止自动生成。 */
    @Override
    public Title titleState(long userId, String agentId, String sessionId) {
        var row = mapper.row(userId, agentId, sessionId);
        return row == null || row.getTitleSource() == 0 ? null : new Title(row.getTitle(), row.getTitleVersion());
    }

    @Override
    public void rename(long userId, String agentId, String sessionId, String title) {
        if (mapper.name(userId, agentId, sessionId, title, 2, DbTimes.now()) == 0)
            throw new SessionNotFoundException("会话不存在");
    }

    @Override
    public boolean claimTitleGeneration(long userId, String agentId, String sessionId) {
        return mapper.claim(userId, agentId, sessionId, DbTimes.now()) == 1;
    }

    @Override
    public boolean nameIfAbsent(long userId, String agentId, String sessionId, String title) {
        return mapper.name(userId, agentId, sessionId, title, 1, DbTimes.now()) == 1;
    }
}
