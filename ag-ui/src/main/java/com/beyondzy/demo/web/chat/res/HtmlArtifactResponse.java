package com.beyondzy.demo.web.chat.res;

import io.swagger.v3.oas.annotations.media.Schema;

/** 经当前会话归属和渲染准入验证的不可变正文。 */
@Schema(description = "HTML产物正文")
public record HtmlArtifactResponse(
        @Schema(description = "产物标识") String artifactId,
        @Schema(description = "标题") String title,
        @Schema(description = "文字摘要") String summary,
        @Schema(description = "HTML正文") String html,
        @Schema(description = "正文摘要") String sha256,
        @Schema(description = "正文UTF-8字节数") long bytes) {}
