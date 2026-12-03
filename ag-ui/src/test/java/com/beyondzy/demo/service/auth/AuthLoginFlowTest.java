package com.beyondzy.demo.service.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.baomidou.mybatisplus.core.*;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.beyondzy.demo.config.mybatis.MybatisPlusMetaObjectHandler;
import com.beyondzy.demo.config.security.SecurityConfiguration;
import com.beyondzy.demo.domain.auth.LoginCaptchaBean;
import com.beyondzy.demo.domain.user.UserBean;
import com.beyondzy.demo.handler.admin.*;
import com.beyondzy.demo.handler.auth.AuthExceptionHandler;
import com.beyondzy.demo.mapper.auth.*;
import com.beyondzy.demo.service.auth.impl.*;
import com.beyondzy.demo.service.user.UserService;
import com.beyondzy.demo.support.DbTimes;
import com.beyondzy.demo.web.auth.AuthController;
import com.beyondzy.demo.web.auth.res.LoginCaptchaResponse;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import org.apache.ibatis.mapping.Environment;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.config.EnableWebFlux;
import org.springframework.web.server.ResponseStatusException;

/** 生产鉴权链、真实 Mapper 与隔离 H2；仅用户密码来源使用测试替身。 */
class AuthLoginFlowTest {
    @Configuration @EnableWebFlux
    @Import({SecurityConfiguration.class, AuthController.class, AuthExceptionHandler.class,
            SessionTokenAuthenticationManager.class, SessionTokenAuthenticationConverter.class})
    static class Config {
        @Bean Harness harness() throws Exception { return new Harness(); }
        @Bean AuthSessionService sessions(Harness h) { return h.sessions; }
        @Bean LoginCaptchaService captcha(Harness h) { return h.captchas; }
        @Bean UserService users() {
            var users = mock(UserService.class);
            var user = new UserBean(); user.setId(1L); user.setPhone("13900000000"); user.setName("测试用户"); user.setMustChangePassword(0);
            when(users.findByPhone("13900000000")).thenReturn(user);
            when(users.findById(1L)).thenReturn(user);
            when(users.matchesPassword(user, "test-password")).thenReturn(true);
            return users;
        }
        @Bean AuthService auth(UserService users, AuthSessionService sessions) { return new AuthServiceImpl(users, sessions); }
        @Bean AuthCookieSupport cookies() { return new AuthCookieSupport(new CookieTokenCipher("isolated-login-test-key"), "AS_SESSION", true); }
    }
    static class Harness implements AutoCloseable {
        final JdbcTemplate jdbc;
        final LoginCaptchaMapper captchaMapper;
        final AuthSessionService sessions;
        final LoginCaptchaService captchas;
        Harness() throws Exception {
            var ds = new JdbcDataSource(); ds.setURL("jdbc:h2:mem:auth_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
            jdbc = new JdbcTemplate(ds);
            for (String file : List.of("V5__auth_session.sql", "V22__login_captcha_remember.sql")) {
                String sql = new ClassPathResource("db/mysql/" + file).getContentAsString(StandardCharsets.UTF_8)
                        .replaceAll("(?m)^--[^\\r\\n]*", "").replaceAll("(?i)\\) ENGINE=InnoDB[^;]*", ")")
                        .replaceAll("(?i)UNIQUE KEY \\w+\\s*\\(", "UNIQUE (").replaceAll(",\\s*KEY \\w+ \\([^)]*\\)", "");
                for (String statement : sql.split(";")) if (!statement.isBlank()) jdbc.execute(statement);
            }
            var config = new MybatisConfiguration(new Environment("auth", new SpringManagedTransactionFactory(), ds));
            config.setMapUnderscoreToCamelCase(true);
            var global = new GlobalConfig(); global.setBanner(false); global.setDbConfig(new GlobalConfig.DbConfig());
            global.setMetaObjectHandler(new MybatisPlusMetaObjectHandler()); GlobalConfigUtils.setGlobalConfig(config, global);
            config.addMapper(AuthSessionMapper.class); config.addMapper(LoginCaptchaMapper.class);
            var template = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
            captchaMapper = template.getMapper(LoginCaptchaMapper.class);
            sessions = new AuthSessionServiceImpl(template.getMapper(AuthSessionMapper.class), Duration.ofDays(7), Duration.ofDays(1), Duration.ofHours(8));
            captchas = new LoginCaptchaServiceImpl(captchaMapper);
        }
        String knownCaptcha() {
            String id = UUID.randomUUID().toString().replace("-", "");
            var row = new LoginCaptchaBean(); row.setId(id); row.setAnswerHash(TokenHasher.sha256(id + ":ABCDE"));
            row.setExpiresAt(DbTimes.now().plusSeconds(120)); captchaMapper.insert(row); return id;
        }
        int sessionsCount() { return jdbc.queryForObject("SELECT COUNT(*) FROM auth_session", Integer.class); }
        @Override public void close() { jdbc.execute("SHUTDOWN"); }
    }
    AnnotationConfigApplicationContext context;
    WebTestClient client;
    Harness h;
    @BeforeEach void open() {
        context = new AnnotationConfigApplicationContext(Config.class);
        h = context.getBean(Harness.class); client = WebTestClient.bindToApplicationContext(context).build();
    }
    @AfterEach void close() { context.close(); }
    WebTestClient.ResponseSpec login(String id, String code, String password, boolean remember) {
        return client.post().uri("/api/auth/login").bodyValue(Map.of("phone", "13900000000", "password", password,
                "captchaId", id, "captchaCode", code, "rememberMe", remember)).exchange();
    }

    @Test void captchaIsAnonymousImageAndRefreshInvalidatesOldChallenge() throws Exception {
        var first = client.get().uri("/api/auth/captcha").header("Authorization", "Bearer expired")
                .exchange().expectStatus().isOk().expectHeader().valueEquals("Cache-Control", "no-store")
                .expectBody(LoginCaptchaResponse.class).returnResult().getResponseBody();
        assertNotNull(first); assertEquals(120, first.expiresInSeconds());
        var image = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(first.image().split(",")[1])));
        assertEquals(160, image.getWidth()); assertEquals(48, image.getHeight());
        assertNotNull(h.captchaMapper.selectById(first.id()));
        client.get().uri("/api/auth/captcha?previousId=" + first.id()).exchange().expectStatus().isOk();
        assertNull(h.captchaMapper.selectById(first.id()));
        client.post().uri("/api/auth/captcha").exchange().expectStatus().isUnauthorized();
    }

    @Test void missingWrongExpiredAndReplayedCaptchasCannotCreateSessions() {
        client.post().uri("/api/auth/login").bodyValue(Map.of("phone", "13900000000", "password", "test-password"))
                .exchange().expectStatus().isBadRequest().expectBody(Map.class)
                .consumeWith(result -> assertEquals("验证码错误或已过期，请刷新后重试", result.getResponseBody().get("error")));
        String wrong = h.knownCaptcha();
        login(wrong, "ZZZZZ", "test-password", false).expectStatus().isBadRequest();
        login(wrong, "ABCDE", "test-password", false).expectStatus().isBadRequest();
        String expired = h.knownCaptcha();
        h.jdbc.update("UPDATE auth_login_captcha SET expires_at=? WHERE id=?", DbTimes.now().minusSeconds(1), expired);
        login(expired, "ABCDE", "test-password", false).expectStatus().isBadRequest();
        assertEquals(0, h.sessionsCount());
        verify(context.getBean(UserService.class), never()).matchesPassword(any(), any());
    }

    @Test void passwordFailureAlsoConsumesCaptcha() {
        String id = h.knownCaptcha();
        login(id, "ABCDE", "wrong", true).expectStatus().isUnauthorized();
        login(id, "ABCDE", "test-password", true).expectStatus().isBadRequest();
        assertEquals(0, h.sessionsCount());
    }

    @Test void onlyOneInstanceCanConsumeTheSameCaptcha() throws Exception {
        String id = h.knownCaptcha();
        var otherInstance = new LoginCaptchaServiceImpl(h.captchaMapper);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            List<Future<Boolean>> results = new ArrayList<>();
            for (var service : List.of(h.captchas, otherInstance)) results.add(executor.submit(() -> {
                start.await();
                try { service.verifyAndConsume(id, "abcde"); return true; }
                catch (ResponseStatusException ignored) { return false; }
            }));
            start.countDown();
            int successes = 0; for (var result : results) if (result.get(5, TimeUnit.SECONDS)) successes++;
            assertEquals(1, successes);
        }
    }

    @Test void rememberMeControlsExpiryAndSurvivesCookieRenewalThenLogoutRevokesIt() {
        for (boolean remember : List.of(false, true)) {
            String id = h.knownCaptcha();
            var response = login(id, "abcde", "test-password", remember).expectStatus().isOk()
                    .expectHeader().valueEquals("Cache-Control", "no-store").expectBody().returnResult();
            var cookie = response.getResponseCookies().getFirst("AS_SESSION"); assertNotNull(cookie);
            assertTrue(cookie.isHttpOnly()); assertTrue(cookie.isSecure()); assertEquals("Lax", cookie.getSameSite());
            assertEquals(remember, cookie.getMaxAge().getSeconds() > 0);
            var row = h.jdbc.queryForMap("SELECT * FROM auth_session ORDER BY id DESC LIMIT 1");
            var expires = ((java.sql.Timestamp) row.get("EXPIRES_AT")).toLocalDateTime();
            long seconds = Duration.between(DbTimes.now(), expires).getSeconds();
            long expected = remember ? Duration.ofDays(7).toSeconds() : Duration.ofHours(8).toSeconds();
            assertTrue(seconds >= expected - 5 && seconds <= expected);
            h.jdbc.update("UPDATE auth_session SET renewed_at=?", DbTimes.now().minusDays(2));
            var refreshed = client.get().uri("/api/auth/me").cookie("AS_SESSION", cookie.getValue()).exchange()
                    .expectStatus().isOk().expectBody().returnResult().getResponseCookies().getFirst("AS_SESSION");
            assertNotNull(refreshed); assertEquals(remember, refreshed.getMaxAge().getSeconds() > 0);
            client.post().uri("/api/auth/logout").cookie("AS_SESSION", refreshed.getValue()).exchange().expectStatus().isNoContent();
            client.get().uri("/api/auth/me").cookie("AS_SESSION", cookie.getValue()).exchange().expectStatus().isUnauthorized();
            login(id, "ABCDE", "test-password", remember).expectStatus().isBadRequest();
            assertEquals(0, h.sessionsCount());
        }
    }
}
