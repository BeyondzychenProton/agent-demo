package com.beyondzy.demo.mcp.ragflow;

import com.beyondzy.demo.enums.mcp.McpCallCode;
import com.beyondzy.demo.exception.mcp.McpCallException;
import com.beyondzy.demo.mcp.ragflow.RagflowRetrievalResult.Chunk;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class RagflowRetrievalResultMapper {
    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
    private static final int MAX_CHARS = 8000;
    private static final int MAX_CHUNK_CHARS = 2000;

    private RagflowRetrievalResultMapper() {}

    static RagflowRetrievalResult map(JsonNode result, int pageSize, Set<String> allowed) {
        if (result.path("isError").asBoolean(false)) throw toolError();
        JsonNode payload = result.path("structuredContent");
        if (payload.isMissingNode() || payload.isNull()) {
            JsonNode content = result.path("content");
            if (!content.isArray() || content.size() != 1 || !"text".equals(content.path(0).path("type").asText())
                    || !content.path(0).path("text").isTextual()) throw malformed();
            try {
                payload = JSON.readTree(content.get(0).get("text").textValue());
            } catch (JsonProcessingException e) {
                throw malformed();
            }
        }
        if (payload.hasNonNull("error") || (payload.has("code") && payload.path("code").asInt(-1) != 0)) {
            throw toolError();
        }
        JsonNode data = payload.has("chunks") ? payload : payload.path("data");
        JsonNode chunks = data.path("chunks");
        if (!chunks.isArray()) throw malformed();
        JsonNode source = data.path("source");
        // 先核完所有命中，再裁剪。隐藏在展示上限之后的越界条目同样使整批失效。
        for (JsonNode chunk : chunks) {
            String id = chunk.path("dataset_id").textValue();
            if (id == null || id.isBlank() || !allowed.contains(id)
                    || conflicts(source, id) || conflicts(chunk.path("source"), id)
                    || conflicts(chunk.path("metadata"), id) || conflicts(data, id)) {
                throw new McpCallException(McpCallCode.KNOWLEDGE_SCOPE_INVALID, "检索来源已变化或无法核实，已丢弃结果");
            }
        }
        boolean truncated = data.path("pagination").path("truncated").asBoolean(false);
        List<Chunk> hits = new ArrayList<>();
        int remaining = MAX_CHARS;
        for (JsonNode chunk : chunks) {
            if (hits.size() == pageSize || remaining == 0) {
                truncated = true;
                break;
            }
            String content = chunk.path("content").textValue();
            if (content == null || content.isBlank()) throw malformed();
            content = content.strip();
            String excerpt = limit(content, Math.min(remaining, MAX_CHUNK_CHARS));
            if (excerpt.isEmpty()) {
                truncated = true;
                break;
            }
            truncated |= excerpt.length() < content.length();
            remaining -= excerpt.length();
            JsonNode score = chunk.path("similarity");
            hits.add(new Chunk(excerpt, name(chunk, source, "document_name"), name(chunk, source, "dataset_name"),
                    score.isNumber() && Double.isFinite(score.doubleValue()) ? score.doubleValue() : null));
        }
        return new RagflowRetrievalResult(hits.isEmpty() ? "EMPTY" : "HIT", List.copyOf(hits), truncated);
    }

    private static boolean conflicts(JsonNode source, String id) {
        return source.has("dataset_id") && !id.equals(source.get("dataset_id").textValue());
    }

    private static String name(JsonNode chunk, JsonNode source, String key) {
        String value = chunk.path(key).textValue();
        if (value == null || value.isBlank()) value = source.path(key).textValue();
        return value == null || value.isBlank() ? null : limit(value.strip(), 160);
    }

    private static String limit(String text, int max) {
        if (text.length() <= max) return text;
        return text.substring(0, Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max);
    }

    private static McpCallException malformed() {
        return new McpCallException(McpCallCode.PROTOCOL, "RAGFlow 检索结果格式异常");
    }

    private static McpCallException toolError() {
        return new McpCallException(McpCallCode.TOOL_ERROR, "RAGFlow 未能完成检索");
    }
}
