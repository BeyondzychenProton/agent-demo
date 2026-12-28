package com.beyondzy.demo.mcp.ragflow;

import com.beyondzy.demo.config.chat.RagflowProperties;
import com.beyondzy.demo.enums.mcp.McpCallCode;
import com.beyondzy.demo.exception.mcp.McpCallException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

/** 一次发现或检索独占 MCP 会话，握手和后续请求共享同一超时预算。 */
final class RagflowTransport {
    private static final String PROTOCOL = "2025-03-26";
    private static final String SESSION = "Mcp-Session-Id";
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
    private static final ParameterizedTypeReference<ServerSentEvent<String>> EVENT =
            new ParameterizedTypeReference<>() {};
    private final WebClient http;
    private final RagflowProperties config;

    RagflowTransport(RagflowProperties config) {
        this.config = config;
        http = WebClient.builder()
                .clientConnector(new ReactorClientHttpConnector(HttpClient.create().disableRetry(true)))
                .defaultHeaders(h -> h.setBearerAuth(config.apiKey()))
                .codecs(c -> c.defaultCodecs().maxInMemorySize(2 * 1024 * 1024))
                .build();
    }

    Session open() {
        Session session = new Session();
        JsonNode init = session.request("initialize", Map.of("protocolVersion", PROTOCOL,
                "capabilities", Map.of(), "clientInfo", Map.of("name", "ag-ui", "version", "1.0")));
        if (!PROTOCOL.equals(init.path("protocolVersion").asText())) throw protocolError();
        session.request("notifications/initialized", null);
        return session;
    }

    final class Session {
        private final long deadline = System.nanoTime() + config.timeout().toNanos();
        private String sessionId;
        private int sequence;

        JsonNode request(String method, Map<String, Object> params) {
            boolean notification = params == null;
            var rpc = JSON.createObjectNode().put("jsonrpc", "2.0").put("method", method);
            if (!notification) rpc.put("id", ++sequence).set("params", JSON.valueToTree(params));
            var request = http.post().uri(config.endpoint()).contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM);
            if (sessionId != null) request.header(SESSION, sessionId);
            if (!"initialize".equals(method)) request.header("MCP-Protocol-Version", PROTOCOL);
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) throw timeout();
            try {
                return request.bodyValue(rpc.toString())
                        .exchangeToMono(response -> read(response, notification))
                        .timeout(Duration.ofNanos(remaining))
                        .onErrorMap(TimeoutException.class, e -> timeout())
                        .block();
            } catch (McpCallException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new McpCallException(McpCallCode.TRANSPORT_FAILURE, "RAGFlow 通信失败");
            }
        }

        private Mono<JsonNode> read(ClientResponse response, boolean notification) {
            int status = response.statusCode().value();
            if (status == 401 || status == 403) {
                return Mono.error(new McpCallException(McpCallCode.UNAUTHENTICATED, "RAGFlow 服务鉴权失败"));
            }
            if (!response.statusCode().is2xxSuccessful()) {
                return Mono.error(new McpCallException(McpCallCode.http(status), "RAGFlow 返回 HTTP " + status));
            }
            String next = response.headers().asHttpHeaders().getFirst(SESSION);
            if (next != null) sessionId = next;
            if (notification) return response.releaseBody().thenReturn(JSON.nullNode());
            boolean stream = response.headers().contentType().map(MediaType.TEXT_EVENT_STREAM::isCompatibleWith)
                    .orElse(false);
            // SSE 可能先收到进度通知。只消费对应请求的响应，不等服务端关闭长连接。
            Mono<JsonNode> message = stream
                    ? response.bodyToFlux(EVENT).mapNotNull(ServerSentEvent::data)
                            .filter(s -> !s.isBlank()).map(RagflowTransport::parse)
                            .filter(this::matches).next()
                    : response.bodyToMono(String.class).map(RagflowTransport::parse).filter(this::matches);
            return message.switchIfEmpty(Mono.error(protocolError())).map(rpc -> {
                if (rpc.hasNonNull("error") || !rpc.path("result").isObject()) throw protocolError();
                return rpc.get("result");
            });
        }

        private boolean matches(JsonNode rpc) {
            return "2.0".equals(rpc.path("jsonrpc").asText()) && rpc.path("id").isIntegralNumber()
                    && rpc.get("id").longValue() == sequence;
        }
    }

    private static JsonNode parse(String raw) {
        try {
            return JSON.readTree(raw);
        } catch (JsonProcessingException e) {
            throw protocolError();
        }
    }

    private static McpCallException protocolError() {
        return new McpCallException(McpCallCode.PROTOCOL, "RAGFlow MCP 响应异常");
    }

    private static McpCallException timeout() {
        return new McpCallException(McpCallCode.TRANSPORT_FAILURE, "RAGFlow 请求超时");
    }
}
