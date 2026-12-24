package com.beyondzy.demo.mcp.ragflow;

import static org.junit.jupiter.api.Assertions.*;

import com.beyondzy.demo.exception.mcp.McpCallException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class RagflowRetrievalResultMapperTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test void onlyExplicitEmptyChunksMeanNoHit() throws Exception {
        var result = RagflowRetrievalResultMapper.map(
                json.readTree("""
                        {"structuredContent":{"code":0,"data":{"chunks":[]}}}
                        """), 5);
        assertEquals("EMPTY", result.status());
        assertTrue(result.chunks().isEmpty());
        for (String invalid : new String[] {
                "{}",
                "{\"isError\":true,\"structuredContent\":{\"chunks\":[]}}",
                "{\"structuredContent\":{\"code\":102,\"chunks\":[]}}",
                "{\"structuredContent\":{\"chunks\":[{}]}}",
                "{\"content\":[{\"type\":\"text\",\"text\":\"sensitive failure\"}]}"
        }) {
            var error = assertThrows(McpCallException.class,
                    () -> RagflowRetrievalResultMapper.map(json.readTree(invalid), 5));
            assertFalse(error.getMessage().contains("sensitive"));
        }
    }

    @Test void boundsExcerptsAndReadsSharedSourceWithoutLeakingMetadata() throws Exception {
        var data = json.createObjectNode();
        data.putObject("source").put("document_name", "示例文件").put("dataset_name", "示例库");
        var chunks = data.putArray("chunks");
        for (int i = 0; i < 7; i++) {
            chunks.addObject().put("content", "检索".repeat(1100)).put("similarity", 0.86)
                    .put("metadata", "private");
        }
        var result = RagflowRetrievalResultMapper.map(json.createObjectNode().set("structuredContent", data), 5);
        assertEquals("HIT", result.status());
        assertTrue(result.truncated());
        assertEquals(8000, result.chunks().stream().mapToInt(c -> c.content().length()).sum());
        assertEquals("示例文件", result.chunks().getFirst().documentName());
        assertEquals("示例库", result.chunks().getFirst().datasetName());
        assertEquals(0.86, result.chunks().getFirst().similarity());
        assertFalse(json.writeValueAsString(result).contains("private"));
    }
}
