package com.beyondzy.demo.web.knowledge;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.contract.AuthPrincipal;
import com.beyondzy.demo.contract.knowledge.KnowledgeView.*;
import com.beyondzy.demo.exception.knowledge.KnowledgeException;
import com.beyondzy.demo.handler.knowledge.KnowledgeExceptionHandler;
import com.beyondzy.demo.mapper.knowledge.KnowledgeAdminMapper;
import com.beyondzy.demo.mapper.knowledge.KnowledgeBaseMapper;
import com.beyondzy.demo.service.knowledge.KnowledgeAdminService;
import com.beyondzy.demo.service.knowledge.KnowledgeAdminService.Draft;
import com.beyondzy.demo.service.knowledge.KnowledgeSourceService;
import com.beyondzy.demo.service.knowledge.impl.KnowledgeAdminServiceImpl;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.test.web.reactive.server.WebTestClient;

class KnowledgeAdminControllerTest {
    private static final String ROOT = "/api/admin/knowledge-bases";
    private static final String CLEAR = """
            {"revision":3,"allow":{"all":false,"userIds":[],"departmentIds":[],"roles":[],"includeChildren":true},
            "exclude":{"userIds":[],"departmentIds":[]},"skillIds":[]}
            """;

    private WebTestClient client(KnowledgeAdminService service, boolean login) {
        var builder = WebTestClient.bindToController(new KnowledgeAdminController(service))
                .controllerAdvice(new KnowledgeExceptionHandler());
        if (login) {
            var auth = new UsernamePasswordAuthenticationToken(new AuthPrincipal(42, 1, "test", "test"), null, List.of());
            builder.webFilter((exchange, chain) -> chain.filter(exchange)
                    .contextWrite(ReactiveSecurityContextHolder.withAuthentication(auth)));
        }
        return builder.build();
    }

    @Test
    void eachRouteChecksCurrentAdministratorBeforeAccessingData() {
        var source = mock(KnowledgeSourceService.class);
        var admin = mock(KnowledgeAdminMapper.class);
        var bases = mock(KnowledgeBaseMapper.class);
        var service = new KnowledgeAdminServiceImpl(bases, admin, null, null, source, null,
                new DataSourceTransactionManager(new DriverManagerDataSource("jdbc:h2:mem:admin", "sa", "")));
        client(service, false).get().uri(ROOT).exchange().expectStatus().isUnauthorized();
        var http = client(service, true);
        for (var path : List.of("", "/sources", "/5"))
            http.get().uri(ROOT + path).exchange().expectStatus().isForbidden();
        for (var path : List.of("/adoptions", "/5/withdraw", "/5/preview"))
            http.post().uri(ROOT + path).contentType(MediaType.APPLICATION_JSON)
                    .bodyValue("{}").exchange().expectStatus().isForbidden();
        for (var path : List.of("/5/configuration", "/5/enabled"))
            http.put().uri(ROOT + path).contentType(MediaType.APPLICATION_JSON)
                    .bodyValue("{}").exchange().expectStatus().isForbidden();
        verify(admin, times(5)).administrator(42, false);
        verify(admin, times(3)).administrator(42, true);
        verifyNoInteractions(bases, source);
    }

    @Test
    void acceptsExplicitClearUsingSessionActorAndRejectsInjectedMetadata() {
        var service = mock(KnowledgeAdminService.class);
        var http = client(service, true);
        var draft = new Draft(3L, new Allow(false, List.of(), true, List.of(), List.of()),
                new Exclude(List.of(), List.of()), List.of(), null);
        when(service.preview(42, 5, draft)).thenReturn(new Preview(3, false, 0, List.of(), List.of(), List.of("55")));
        var result = http.post().uri(ROOT + "/5/preview").contentType(MediaType.APPLICATION_JSON)
                .bodyValue(CLEAR).exchange().expectStatus().isOk().expectBody(String.class).returnResult();
        assertTrue(result.getResponseBody().contains("\"lastUnbindSkillIds\":[\"55\"]"));
        when(service.configure(42, 5, draft)).thenThrow(new KnowledgeException(409, "版本冲突"));
        http.put().uri(ROOT + "/5/configuration").contentType(MediaType.APPLICATION_JSON)
                .bodyValue(CLEAR).exchange().expectStatus().isEqualTo(409);
        http.post().uri(ROOT + "/adoptions").contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"datasetIds\":[\"a\"],\"actor\":1,\"documentCount\":900}")
                .exchange().expectStatus().isBadRequest();
        verify(service, never()).adopt(anyLong(), any());
    }
}
