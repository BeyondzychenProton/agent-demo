package com.beyondzy.demo.service.chat;

/** 不可变 HTML 产物。身份和执行键必须来自可信运行上下文。 */
public interface HtmlArtifactService {
    record Receipt(String status, String artifactId, String title, String summary, long bytes,
                   String sha256, String reference) {}
    record Content(String artifactId, String title, String summary, String html, String sha256, long bytes) {}

    Receipt save(String owner, String session, String runId, String toolCallId,
                 String title, String summary, String html);
    Content read(String owner, String session, String artifactId);
}
