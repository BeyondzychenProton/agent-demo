package com.beyondzy.demo.mcp.mantianxing;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.*;
import java.nio.file.*;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/** 仅离线验证脱敏协议样本。不加载项目配置、不发请求、不输出正文，也不生成业务回执。 */
public class MeetingReceiptReplayTest {
    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);

    enum Result { COMPATIBLE, INVALID_SAMPLE, RESERVATION_UNCONFIRMED, TARGET_MISMATCH, VERIFICATION_UNCONFIRMED }

    public static void main(String[] args) {
        Result outcome = Result.INVALID_SAMPLE;
        if (args.length == 1) {
            try (var input = Files.newInputStream(Path.of(args[0]))) {
                byte[] bytes = input.readNBytes(1024*1024+1);
                if (bytes.length <= 1024*1024) outcome = replay(JSON.readTree(bytes));
            } catch (IOException | RuntimeException invalid) {
                // 异常可能含有路径或原文，命令行仅报告分类。
                outcome = Result.INVALID_SAMPLE;
            }
        }
        System.out.println("offlineReceiptShape="+outcome);
        if (outcome != Result.COMPATIBLE) System.exit(2);
    }

    private static Result replay(JsonNode root) throws IOException {
        if (root == null) return Result.INVALID_SAMPLE;
        var reserve = root.path("reservation");
        var verify = root.path("verification");
        String key = reserve.path("requestId").textValue();
        JsonNode target = verify.path("meetingId");
        if (key == null || key.isBlank() || !(target.isIntegralNumber() || target.isTextual()))
            return Result.INVALID_SAMPLE;
        var created = facts(reserve,"room.reserve",true,Map.of("requestId",key));
        if (!"CREATED".equals(created.get("status"))) return Result.RESERVATION_UNCONFIRMED;
        if (!target.asText().equals(created.get("meeting"))) return Result.TARGET_MISMATCH;
        var checked = facts(verify,"calendar.verify",false,Map.of("meetingId",target.asText()));
        return "VERIFIED".equals(checked.get("status")) ? Result.COMPATIBLE : Result.VERIFICATION_UNCONFIRMED;
    }

    private static Map<?,?> facts(JsonNode sample,String tool,boolean write,Map<String,Object> original) throws IOException {
        JsonNode id=sample.path("rpcId"), response=sample.path("response");
        if (!id.isIntegralNumber() || !id.canConvertToInt()) return Map.of();
        var rpc=MantianxingMcpClient.selectRpc(response.isTextual()?response.textValue():response.toString(),id.intValue());
        if (rpc == null || !rpc.has("result")) return Map.of();
        var fact=MeetingReceipt.metadata(Map.of("serviceKey","mantianxing","sourceToolKey",tool),write,
                original,MantianxingMcpClient.interpret(rpc.get("result"))).get(MeetingReceipt.KEY);
        return fact instanceof Map<?,?> value ? value : Map.of();
    }

    @Test void checkOnlyMatchedStructuredOrTextJsonReceipts() throws Exception {
        var sample=JSON.readTree(new ClassPathResource("pilot/会议回执脱敏样例.json").getContentAsByteArray());
        assertEquals(Result.COMPATIBLE,replay(sample));
        var verification=(ObjectNode)sample.path("verification");
        verification.put("meetingId",45);
        assertEquals(Result.TARGET_MISMATCH,replay(sample));
        verification.put("meetingId",44);
        var reply=verification.path("response");
        verification.put("response","data: "+reply+"\n\n");
        assertEquals(Result.COMPATIBLE,replay(sample));
        verification.put("response","data: "+reply+"\n\ndata: "+reply+"\n\n");
        assertEquals(Result.VERIFICATION_UNCONFIRMED,replay(sample));
        verification.set("response",reply);
        ((ObjectNode)reply.path("result")).put("isError",true);
        assertEquals(Result.VERIFICATION_UNCONFIRMED,replay(sample));
        ((ObjectNode)sample.path("reservation")).put("requestId","other");
        assertEquals(Result.RESERVATION_UNCONFIRMED,replay(sample));
    }
}
