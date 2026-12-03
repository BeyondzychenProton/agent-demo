package com.beyondzy.demo.service.chat;

import com.beyondzy.demo.session.ChatSessions.ShareSnapshot;

/** 发布与访问分开：管理操作使用当前用户，公开查看只读取已发布快照。 */
public interface ChatShareService {
    record State(String status, long revision, String path, String publishedAt, ShareSnapshot snapshot) {}
    record Link(String path) {}
    Link shareNow(String thread, String requestId);
    State current(String thread);
    ShareSnapshot preview(String thread);
    State publish(String thread, String requestId, long revision, long sourceSeq);
    State revoke(String thread, long revision);
    String html(String key);
}
