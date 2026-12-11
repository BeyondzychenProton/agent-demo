package com.beyondzy.demo.exception.chat;

import com.beyondzy.demo.enums.chat.HtmlArtifactReason;

/** 仅携带固定原因码，避免把生成正文或文件系统细节带出边界。 */
public final class HtmlArtifactException extends RuntimeException {
    private final HtmlArtifactReason reason;
    public HtmlArtifactException(HtmlArtifactReason reason) { super(reason.name()); this.reason = reason; }
    public String reasonCode() { return reason.name(); }
}
