package com.beyondzy.demo.session;
import static org.mockito.Mockito.*;
import com.beyondzy.demo.config.security.SecurityConfiguration;
import com.beyondzy.demo.handler.admin.*;
import com.beyondzy.demo.service.chat.ChatShareService;
import com.beyondzy.demo.web.chat.SharedPageController;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.*;
import org.springframework.security.authentication.*;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.config.EnableWebFlux;
import reactor.core.publisher.Mono;

class SharedPageSecurityTest {
    @Configuration @EnableWebFlux @EnableWebFluxSecurity
    @Import({SecurityConfiguration.class, SharedPageController.class})
    static class Config {
        @Bean ChatShareService shares() { var service = mock(ChatShareService.class); when(service.html(anyString())).thenReturn("<!doctype html><html>只读快照</html>"); return service; }
        @Bean SessionTokenAuthenticationManager manager() { var manager = mock(SessionTokenAuthenticationManager.class); when(manager.authenticate(any())).thenReturn(Mono.error(new BadCredentialsException("过期凭证"))); return manager; }
        @Bean SessionTokenAuthenticationConverter converter() { var converter = mock(SessionTokenAuthenticationConverter.class); when(converter.convert(any())).thenReturn(Mono.just(new UsernamePasswordAuthenticationToken("", "expired"))); return converter; }
    }
    @Test void onlyHtmlGetBypassesLoginIncludingExpiredCookies() {
        try (var context = new AnnotationConfigApplicationContext(Config.class)) {
            var client = WebTestClient.bindToApplicationContext(context).build();
            client.get().uri("/share/test.html").header("Cookie", "old=expired").exchange().expectStatus().isOk()
                    .expectHeader().valueEquals("Cache-Control", "no-store").expectHeader().valueEquals("Referrer-Policy", "no-referrer");
            verifyNoInteractions(context.getBean(SessionTokenAuthenticationConverter.class));
            when(context.getBean(ChatShareService.class).html("gone")).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND));
            client.get().uri("/share/gone.html").exchange().expectStatus().isNotFound().expectHeader().valueEquals("Cache-Control", "no-store")
                    .expectBody(String.class).consumeWith(result -> org.junit.jupiter.api.Assertions.assertTrue(result.getResponseBody().contains("此分享已停止")));
            client.get().uri("/api/threads/private/share").exchange().expectStatus().isUnauthorized();
            client.post().uri("/share/test.html").exchange().expectStatus().isUnauthorized();
        }
    }
}
