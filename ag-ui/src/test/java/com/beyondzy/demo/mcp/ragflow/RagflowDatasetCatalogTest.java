package com.beyondzy.demo.mcp.ragflow;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.config.chat.RagflowCatalogConfiguration;
import com.beyondzy.demo.config.chat.RagflowConfiguration;
import com.beyondzy.demo.config.chat.RagflowProperties;
import com.beyondzy.demo.domain.knowledge.KnowledgeBaseBean;
import com.beyondzy.demo.domain.knowledge.KnowledgeSnapshot;
import com.beyondzy.demo.domain.knowledge.KnowledgeSnapshot.Status;
import com.beyondzy.demo.mapper.knowledge.KnowledgeBaseMapper;
import com.beyondzy.demo.mcp.McpServer;
import com.beyondzy.demo.mcp.ragflow.RagflowDatasetCatalog.CatalogException;
import com.beyondzy.demo.mcp.ragflow.RagflowDatasetCatalog.Failure;
import com.beyondzy.demo.service.knowledge.impl.KnowledgeSourceServiceImpl;
import com.beyondzy.demo.support.DbTimes;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

class RagflowDatasetCatalogTest {
    private static final String A = """
            {"id":"A","tenant_id":"t","name":"价格","description":null,"document_count":2,
             "update_time":1798000000123,"avatar":"ignore"}""";
    private static final String B = """
            {"id":"B","tenant_id":"t","name":"价格"}""";
    private final List<String> queries = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private String endpoint;
    private volatile int status = 200;
    private volatile Function<String,String> data = query -> page(A, B);

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/proxy/api/v1/datasets", exchange -> {
            try (exchange) {
                if (!exchange.getRequestMethod().equals("GET")
                        || !"Bearer fixture".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                String query = exchange.getRequestURI().getRawQuery();
                queries.add(query);
                byte[] body = data.apply(query).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/proxy/api/v1/mcp";
    }

    @AfterEach void close() { server.stop(0); }

    @Test void managementCatalogRemainsAvailableWithChatDisabled() {
        try (var context = context(Map.of("ragflow.enabled", "false", "ragflow.endpoint", endpoint,
                "ragflow.api-key", "fixture"))) {
            assertTrue(context.getBeansOfType(McpServer.class).isEmpty());
            var catalog = context.getBean(RagflowDatasetCatalog.class);
            var rows = catalog.page("数据 +&", 2, 10);
            assertEquals(2, rows.size());
            assertEquals("A", rows.getFirst().datasetId());
            assertEquals("价格", rows.getLast().name());
            assertEquals(2L, rows.getFirst().documentCount());
            assertEquals(DbTimes.ofEpochMilli(1798000000123L), rows.getFirst().sourceUpdatedAt());
            assertNull(rows.getLast().documentCount());
            assertNull(rows.getLast().sourceUpdatedAt());
            assertNull(rows.getFirst().description());
            assertEquals("page=2&page_size=10&keywords=%E6%95%B0%E6%8D%AE%20%2B%26", queries.getFirst());
            assertEquals(catalog.sourceKey(), catalog(endpoint, "rotated").sourceKey());
            assertNotEquals(catalog.sourceKey(), catalog(endpoint.replace("proxy", "other"), "fixture").sourceKey());
            var service = new KnowledgeSourceServiceImpl(catalog, mock(KnowledgeBaseMapper.class));
            var verified = service.verifySelection(List.of("B", "A", "A"));
            assertEquals(List.of(rows.getLast(), rows.getFirst()), verified);
            assertEquals(2, queries.size());
        }
    }

    @Test void absentCredentialsDoNotPreventLocalReadsOrRequireMcpDependencies() {
        try (var context = context(Map.of("ragflow.enabled", "true", "ragflow.endpoint", endpoint, "ragflow.api-key", ""))) {
            assertTrue(context.getBeansOfType(McpServer.class).isEmpty());
            var mapper = mock(KnowledgeBaseMapper.class);
            var service = new KnowledgeSourceServiceImpl(context.getBean(RagflowDatasetCatalog.class), mapper);
            var local = List.of(base(1,"old","t","A"));
            when(mapper.adoptedByIds(List.of(1L))).thenReturn(local);
            assertEquals(local, service.refresh(List.of(1L)));
            assertEquals(Failure.NOT_CONFIGURED, assertThrows(CatalogException.class,
                    () -> service.page(null, 1, 20)).reason());
            assertTrue(queries.isEmpty());
        }
    }

    @Test void exactBusiness404AloneConfirmsMissingSource() {
        var catalog = catalog(endpoint, "fixture");
        data = q -> q.contains("id=B") ? "{\"code\":404}" : page(A);
        assertEquals(Set.of("A"), catalog.lookup(Set.of("A", "B")).keySet());
        assertEquals(2, queries.size());
        var service = new KnowledgeSourceServiceImpl(catalog, mock(KnowledgeBaseMapper.class));
        assertThrows(IllegalArgumentException.class, () -> service.verifySelection(List.of("A","B")));
        data = q -> page();
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(CatalogException.class,
                () -> catalog.lookup(Set.of("B"))).reason());
        data = q -> page(A);
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(CatalogException.class,
                () -> catalog.lookup(Set.of("B"))).reason());
        status = 404;
        assertEquals(Failure.UNAVAILABLE, assertThrows(CatalogException.class,
                () -> catalog.lookup(Set.of("B"))).reason());
        status = 401;
        assertEquals(Failure.UNAUTHORIZED, assertThrows(CatalogException.class,
                () -> catalog.page(null, 1, 10)).reason());
        status = 200;
        data = q -> page("{\"id\":\"A\",\"name\":\"no tenant\"}");
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(CatalogException.class,
                () -> catalog.page(null, 1, 10)).reason());
    }

    @Test void batchRefreshRejectsChangedTenantAndSeparatesTimeoutFromDeletion() {
        var catalog = catalog(endpoint, "fixture");
        var bases = mock(KnowledgeBaseMapper.class);
        var ids = List.of(1L,2L,3L);
        var rows = List.of(base(1,catalog.sourceKey(),"t","A"),
                base(2,catalog.sourceKey(),"other","B"),base(3,"old","t","A"));
        when(bases.adoptedByIds(ids)).thenReturn(rows);
        var service = new KnowledgeSourceServiceImpl(catalog, bases);
        service.refresh(ids);
        verify(bases).refreshSnapshots(argThat(values -> values.stream().map(KnowledgeSnapshot::status).toList()
                .equals(List.of(Status.AVAILABLE, Status.UNAVAILABLE, Status.UNAVAILABLE))), any());
        assertEquals(1, queries.size());
        var slow = new RagflowDatasetCatalog(new RagflowProperties(URI.create(endpoint), "fixture",
                Duration.ofMillis(40), 5, 0.2, ""));
        data = q -> {
            try { Thread.sleep(200); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return page(A, B);
        };
        var fallback = new KnowledgeSourceServiceImpl(slow, bases);
        assertEquals(rows, fallback.refresh(ids));
        verify(bases).refreshSnapshots(argThat(values -> values.stream()
                .allMatch(v -> v.status() == Status.FAILED && v.name() == null)), any());
    }

    private static KnowledgeBaseBean base(long id, String source, String tenant, String dataset) {
        var base = new KnowledgeBaseBean();
        base.setId(id);
        base.setDatasetId(dataset);
        base.setTenantId(tenant);
        base.setSourceKey(source);
        base.setRevision(1L);
        base.setSnapshotVersion(0L);
        return base;
    }

    private static String page(String... values) {
        return "{\"code\":0,\"data\":[" + String.join(",", values) + "]}";
    }

    private static RagflowDatasetCatalog catalog(String endpoint, String key) {
        return new RagflowDatasetCatalog(new RagflowProperties(URI.create(endpoint), key, Duration.ofSeconds(5), 5, 0.2, ""));
    }

    private static AnnotationConfigApplicationContext context(Map<String,Object> config) {
        var context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", config));
        context.register(RagflowCatalogConfiguration.class, RagflowConfiguration.class);
        context.refresh();
        return context;
    }
}
