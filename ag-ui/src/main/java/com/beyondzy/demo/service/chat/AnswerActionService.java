package com.beyondzy.demo.service.chat;

import java.util.List;
import java.util.Map;

/** 回答版本与反馈；生成不进入原会话执行链。 */
public interface AnswerActionService {
    record Feedback(String rating, String reason, long revision) {}
    record Version(String id, String status, String error) {}
    record Answer(String contentHash, boolean canRegenerate, List<Version> versions, Map<String, Feedback> feedback) {}
    record Body(String id, String status, String text, String error) {}
    Map<String, Answer> describe(String thread, List<String> messages);
    Body body(String thread, String message, String version);
    Body regenerate(String thread, String message, String requestId, String sourceHash);
    Feedback feedback(String thread, String message, String version, String rating, String reason, long revision);
}
