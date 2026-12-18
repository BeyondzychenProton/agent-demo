package com.beyondzy.demo.session;

import com.beyondzy.demo.service.session.AgentSessionService;
import com.beyondzy.demo.service.user.UserService;
import com.beyondzy.demo.exception.session.SessionNotFoundException;

/** 会话归属校验：已登记到其他用户的会话对当前用户不可见。 */
public final class SessionAccess {
    /** findById 过滤停用和已删除用户。登记成功不能替代当前账号资格。 */
    public static void requireActiveUser(UserService users, long owner) {
        var user = users == null ? null : users.findById(owner);
        if (user == null || !Long.valueOf(owner).equals(user.getId()) || user.isPasswordChangeRequired())
            throw new SessionNotFoundException("会话不存在");
    }

    /** 文件访问和恢复只接受已登记的精确身份，不能沿用普通新会话的宽松分支。 */
    public static void requireRegistered(AgentSessionService directory, String agentId,
                                         String sessionId, String userId) {
        if (directory == null || !directory.registeredAndVisible(requireUserId(userId), agentId, sessionId))
            throw new SessionNotFoundException("会话不存在");
    }

    static long requireUserId(String userId) {
        if (userId != null && userId.matches("[1-9][0-9]{0,18}")) {
            try {
                return Long.parseLong(userId);
            } catch (NumberFormatException ignored) {
                // 超过有符号主键范围，统一按不可见处理。
            }
        }
        throw new SessionNotFoundException("会话不存在");
    }

    private SessionAccess() {}

    public static void assertOwnedOrNew(AgentSessionService agentSessions, String agentId,
                                        String sessionId, String userId) {
        if (agentSessions == null) return;
        Long owner = agentSessions.findUserId(agentId, sessionId);
        if (owner == null) return;
        if (!String.valueOf(owner).equals(userId))
            throw new SessionNotFoundException("会话不存在");
    }
}
