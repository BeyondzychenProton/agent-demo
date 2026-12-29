package com.beyondzy.demo.mcp.ragflow;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** 对话中只保留检索证据，不透传原始响应或文档元数据。 */
public record RagflowRetrievalResult(String status, List<Chunk> chunks, boolean truncated) {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Chunk(String content, String documentName, String datasetName, Double similarity) {}
}
