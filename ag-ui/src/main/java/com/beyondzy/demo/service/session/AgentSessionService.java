package com.beyondzy.demo.service.session;

import io.agentscope.core.session.SessionKey;
import java.util.List;
import java.util.Set;

/** 用户会话目录应用服务。目录在 agent_session，名称和侧栏偏好复用 agent_session_object。 */
public interface AgentSessionService {
    /** 用户侧栏偏好独立于执行日志，删除仅隐藏目录条目。 */
    record Sidebar(Set<String> pinned, Set<String> hidden) {
        public Sidebar { pinned = pinned == null ? Set.of() : Set.copyOf(pinned); hidden = hidden == null ? Set.of() : Set.copyOf(hidden); }
        public static Sidebar empty() { return new Sidebar(Set.of(), Set.of()); }
    }

    /** 读取指定用户在该 Agent 下的持久侧栏状态。 */
    Sidebar sidebar(long userId, String agentId);

    /** 修改置顶集合，保留同时存在的其他目录偏好。 */
    void pin(long userId, String agentId, String sessionId, boolean pinned);

    /** 从目录隐藏会话并移除置顶标记，不删除标题或执行记录。 */
    void hide(long userId, String agentId, String sessionId);

    /** 幂等登记会话到用户目录。 */
    void register(long userId, String agentId, String sessionId);

    /** 列出指定用户的全部会话键。 */
    List<SessionKey> list(long userId, String userIdText);

    /** 查询会话所属用户；不存在返回 null。 */
    Long findUserId(String agentId, String sessionId);

    String title(long userId, String agentId, String sessionId);

    void rename(long userId, String agentId, String sessionId, String title);
}
