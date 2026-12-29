package com.beyondzy.demo.service.session;

import io.agentscope.core.session.SessionKey;
import java.util.List;
import com.beyondzy.demo.domain.session.AgentSessionBean;
import java.util.Set;

/** 用户会话目录应用服务。目录、标题与偏好统一存入 agent_session。 */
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

    /** 仅未登记返回 false。非唯一、归属不符或隐藏均拒绝。 */
    boolean registeredAndVisible(long userId, String agentId, String sessionId);

    /** 仅给过期回收核对身份，允许隐藏记录；不能用于授权。 */
    boolean registeredForCleanup(long userId, String agentId, String sessionId);

    /** 列出指定用户的全部会话键。 */
    List<SessionKey> list(long userId, String userIdText);

    /** 查询会话所属用户；不存在返回 null。 */
    Long findUserId(String agentId, String sessionId);

    void assertAccessible(long userId, String agentId, List<String> sessionIds);

    List<AgentSessionBean> page(long userId, String agentId, boolean pinned, Long time, String id, int size);
    AgentSessionBean row(long userId, String agentId, String sessionId);
    void accepted(long userId, String agentId, String sessionId, String preview, long time);

    String title(long userId, String agentId, String sessionId);

    /** 标题版本用于拒绝晚到的旧事件，不参与会话排序。 */
    record Title(String name, long revision) {}
    Title titleState(long userId, String agentId, String sessionId);

    void rename(long userId, String agentId, String sessionId, String title);

    /** 首轮标题生成只领取一次，失败时保留原始消息标题。 */
    boolean claimTitleGeneration(long userId, String agentId, String sessionId);

    /** 仅在尚无持久标题时写入；手动改名始终优先于后台生成。 */
    boolean nameIfAbsent(long userId, String agentId, String sessionId, String title);
}
