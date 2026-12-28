package com.beyondzy.demo.mcp.ragflow;

import com.beyondzy.demo.config.chat.RagflowProperties;
import com.beyondzy.demo.support.DbTimes;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

/** RAGFlow 的只读数据集接口。地址和凭据只能来自服务端配置。 */
public final class RagflowDatasetCatalog {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int PAGE_SIZE = 100;
    private final URI endpoint;
    private final String sourceKey;
    private final Duration timeout;
    private final WebClient client;

    public record Dataset(String sourceKey, String tenantId, String datasetId, String name,
            String description, Long documentCount, LocalDateTime sourceUpdatedAt) {}

    public enum Failure { NOT_CONFIGURED, UNAUTHORIZED, UNAVAILABLE, INVALID_RESPONSE }

    public static final class CatalogException extends RuntimeException {
        private final Failure reason;

        private CatalogException(Failure reason) {
            super(switch (reason) {
                case NOT_CONFIGURED -> "尚未配置 RAGFlow 知识库来源";
                case UNAUTHORIZED -> "RAGFlow 目录鉴权失败";
                case UNAVAILABLE -> "暂时无法读取 RAGFlow 目录";
                case INVALID_RESPONSE -> "RAGFlow 目录响应不完整";
            });
            this.reason = reason;
        }

        public Failure reason() { return reason; }
    }

    public static RagflowDatasetCatalog unconfigured() { return new RagflowDatasetCatalog(); }

    private RagflowDatasetCatalog() {
        endpoint = null;
        sourceKey = null;
        timeout = Duration.ZERO;
        client = null;
    }

    public RagflowDatasetCatalog(RagflowProperties settings) {
        URI mcp = settings.endpoint().normalize();
        String path = mcp.getPath().replaceFirst("/+$", "");
        // 使用同一来源的兄弟路由，保留反向代理路径前缀。旧独立 MCP 地址无法推断 HTTP 目录。
        if (!path.endsWith("/api/v1/mcp")) {
            endpoint = null;
            sourceKey = null;
            timeout = Duration.ZERO;
            client = null;
            return;
        }
        String scheme = mcp.getScheme().toLowerCase(Locale.ROOT);
        int port = mcp.getPort();
        if (port == ("https".equals(scheme) ? 443 : 80)) port = -1;
        endpoint = UriComponentsBuilder.newInstance().scheme(scheme).host(mcp.getHost().toLowerCase(Locale.ROOT))
                .port(port).path(path.substring(0, path.length() - 3) + "datasets").build().encode().toUri();
        sourceKey = identity(endpoint);
        timeout = settings.timeout();
        client = WebClient.builder().defaultHeaders(h -> h.setBearerAuth(settings.apiKey()))
                .codecs(c -> c.defaultCodecs().maxInMemorySize(4 * 1024 * 1024)).build();
    }

    private static String identity(URI endpoint) {
        try {
            // 仅用于稳定标识服务实例，换密钥不改变来源。租户身份由目录响应另行核对。
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(endpoint.toASCIIString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public String sourceKey() {
        if (client == null) throw new CatalogException(Failure.NOT_CONFIGURED);
        return sourceKey;
    }

    public List<Dataset> page(String keyword, int page, int size) {
        if (page < 1 || size < 1 || size > PAGE_SIZE) throw new IllegalArgumentException("目录分页参数无效");
        return read(keyword, null, page, size, timeout);
    }

    /** 整批共享超时。先分页批量查询，只对目录中未找到的目标再按 ID 精确核实。 */
    public Map<String, Dataset> lookup(Set<String> ids) {
        if (ids.isEmpty()) return Map.of();
        if (ids.size() > PAGE_SIZE || ids.stream().anyMatch(String::isBlank))
            throw new IllegalArgumentException("一次最多查询 100 个有效知识库");
        sourceKey();
        long deadline = System.nanoTime() + timeout.toNanos();
        var found = new HashMap<String, Dataset>();
        for (int page = 1; ids.size() > 1 && page <= 10; page++) {
            var rows = read(null, null, page, PAGE_SIZE, remaining(deadline));
            for (Dataset row : rows) {
                if (ids.contains(row.datasetId())) add(found, row);
            }
            if (rows.size() < PAGE_SIZE || found.size() == ids.size()) break;
        }
        for (String id : ids) {
            if (found.containsKey(id)) continue;
            for (Dataset row : read(null, id, 1, 1, remaining(deadline))) {
                if (!row.datasetId().equals(id)) throw invalid();
                add(found, row);
            }
        }
        return Map.copyOf(found);
    }

    private static void add(Map<String, Dataset> found, Dataset row) {
        var prior = found.putIfAbsent(row.datasetId(), row);
        if (prior != null && !prior.equals(row)) throw invalid();
    }

    private static Duration remaining(long deadline) {
        long nanos = deadline - System.nanoTime();
        if (nanos <= 0) throw new CatalogException(Failure.UNAVAILABLE);
        return Duration.ofNanos(nanos);
    }

    private List<Dataset> read(String keyword, String id, int page, int size, Duration budget) {
        sourceKey();
        var builder = UriComponentsBuilder.fromUri(endpoint).queryParam("page", page).queryParam("page_size", size);
        var params = new HashMap<String, String>();
        if (keyword != null && !keyword.isBlank()) params.put("keywords", keyword.strip());
        if (id != null) params.put("id", id);
        params.keySet().forEach(k -> builder.queryParam(k, "{" + k + "}"));
        URI uri = builder.encode().buildAndExpand(params).toUri();
        try {
            byte[] body = client.get().uri(uri).exchangeToMono(response -> {
                int status = response.statusCode().value();
                if (status == 401 || status == 403) return Mono.error(new CatalogException(Failure.UNAUTHORIZED));
                if (status != 200) return Mono.error(new CatalogException(Failure.UNAVAILABLE));
                return response.bodyToMono(byte[].class);
            }).block(budget);
            if (body == null) throw invalid();
            JsonNode root = JSON.readTree(body);
            JsonNode code = root.path("code");
            if (!code.isIntegralNumber() || !code.canConvertToInt()) throw invalid();
            // 仅按 ID 明确返回业务码 404 才视作来源失效，代理路由 404 和空分页都不能据此停库。
            if (id != null && code.intValue() == 404) return List.of();
            if (code.intValue() == 401 || code.intValue() == 403) throw new CatalogException(Failure.UNAUTHORIZED);
            if (code.intValue() != 0) throw new CatalogException(Failure.UNAVAILABLE);
            JsonNode data = root.path("data");
            if (!data.isArray() || data.size() > size || (id != null && data.isEmpty())) throw invalid();
            var rows = new ArrayList<Dataset>();
            for (var item : data) rows.add(dataset(item));
            return List.copyOf(rows);
        } catch (CatalogException error) {
            throw error;
        } catch (java.io.IOException error) {
            throw invalid();
        } catch (RuntimeException error) {
            throw new CatalogException(Failure.UNAVAILABLE);
        }
    }

    private Dataset dataset(JsonNode row) {
        Long updated = number(row.get("update_time"));
        if (updated != null && (updated < 1_000_000_000_000L || updated > 9_999_999_999_999L)) throw invalid();
        JsonNode description = row.get("description");
        if (description != null && !description.isNull() && !description.isTextual()) throw invalid();
        return new Dataset(sourceKey, required(row, "tenant_id", 128), required(row, "id", 128),
                required(row, "name", 512), row.path("description").textValue(), number(row.get("document_count")),
                updated == null ? null : DbTimes.ofEpochMilli(updated));
    }

    private static String required(JsonNode row, String field, int length) {
        String value = row.path(field).textValue();
        if (value == null || value.isBlank() || !value.equals(value.strip()) || value.length() > length) throw invalid();
        return value;
    }

    private static Long number(JsonNode node) {
        if (node == null || node.isNull()) return null;
        if (!node.isIntegralNumber() || !node.canConvertToLong() || node.longValue() < 0) throw invalid();
        return node.longValue();
    }

    private static CatalogException invalid() { return new CatalogException(Failure.INVALID_RESPONSE); }
}
