package com.beyondzy.demo.web.auth;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.beyondzy.demo.handler.admin.AuthCookieSupport;
import com.beyondzy.demo.handler.admin.CurrentUser;
import com.beyondzy.demo.service.auth.AuthService;
import com.beyondzy.demo.service.auth.AuthSessionService;
import com.beyondzy.demo.service.auth.LoginCaptchaService;
import com.beyondzy.demo.web.auth.res.LoginCaptchaResponse;
import com.beyondzy.demo.service.user.UserService;
import com.beyondzy.demo.web.auth.req.LoginRequest;
import com.beyondzy.demo.web.auth.res.AuthUserResponse;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** 登录 / 退出 / 当前用户。 */
@Tag(name = "登录", description = "登录、退出和当前用户")
@RestController
@RequestMapping(value = "/api/auth", produces = MediaType.APPLICATION_JSON_VALUE)
public class AuthController {
    private final AuthService auth;
    private final AuthSessionService sessions;
    private final AuthCookieSupport cookies;
    private final UserService users;
    private final LoginCaptchaService captchas;

    public AuthController(AuthService auth, AuthSessionService sessions, AuthCookieSupport cookies,
                          UserService users, LoginCaptchaService captchas) {
        this.auth = auth;
        this.sessions = sessions;
        this.cookies = cookies;
        this.users = users;
        this.captchas = captchas;
    }

    @GetMapping("/captcha")
    @Operation(summary = "获取或刷新一次性图形验证码")
    public Mono<ResponseEntity<LoginCaptchaResponse>> captcha(
            @RequestParam(required = false) String previousId) {
        return Mono.fromCallable(() -> captchas.issue(previousId))
                .subscribeOn(Schedulers.boundedElastic())
                .map(value -> ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                        .body(new LoginCaptchaResponse(value.id(), value.image(), value.expiresInSeconds())));
    }

    @PostMapping("/login")
    @Operation(summary = "登录")
    public Mono<ResponseEntity<AuthUserResponse>> login(
            @RequestBody LoginRequest body, ServerWebExchange exchange) {
        return Mono.fromCallable(() -> {
                    captchas.verifyAndConsume(body.captchaId(), body.captchaCode());
                    return auth.login(body.phone(), body.password(), Boolean.TRUE.equals(body.rememberMe()));
                })
                .subscribeOn(Schedulers.boundedElastic())
                .map(result -> {
                    cookies.write(exchange.getResponse(), result.session().rawToken(),
                            Boolean.TRUE.equals(body.rememberMe()) ? sessions.remainingMaxAgeSeconds(result.session().row()) : -1);
                    return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(AuthUserResponse.of(
                            result.user(),
                            result.session().row().getExpiresAt(),
                            result.session().rawToken(), users.departmentName(result.user())));
                });
    }

    @PostMapping("/logout")
    @Operation(summary = "退出")
    public Mono<ResponseEntity<Void>> logout(ServerWebExchange exchange) {
        String raw = cookies.readRawToken(exchange);
        String bearer = bearer(exchange);
        String token = bearer != null ? bearer : raw;
        return Mono.fromRunnable(() -> {
                    auth.logout(token);
                    cookies.clear(exchange.getResponse());
                })
                .subscribeOn(Schedulers.boundedElastic())
                .thenReturn(ResponseEntity.noContent().build());
    }

    @GetMapping("/me")
    @Operation(summary = "查询当前用户")
    public Mono<AuthUserResponse> me() {
        return CurrentUser.require()
                .flatMap(principal -> Mono.fromCallable(() -> {
                    var user = auth.requireUser(principal.userId());
                    return AuthUserResponse.of(user, null, null, users.departmentName(user));
                }).subscribeOn(Schedulers.boundedElastic()));
    }

    @PostMapping(path = "/password", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "修改密码")
    public Mono<ResponseEntity<Void>> changePassword(@RequestBody PasswordChange body) {
        return CurrentUser.require()
                .flatMap(principal -> Mono.fromRunnable(() -> users.changePassword(
                        principal.userId(), principal.authSessionId(), body.currentPassword(), body.newPassword()))
                        .subscribeOn(Schedulers.boundedElastic()))
                .thenReturn(ResponseEntity.noContent().build());
    }

    @Schema(description = "修改密码")
    public record PasswordChange(@Schema(description = "当前密码") String currentPassword,
            @Schema(description = "新密码") String newPassword) {}

    private static String bearer(ServerWebExchange exchange) {
        String header = exchange.getRequest().getHeaders().getFirst("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) return null;
        String token = header.substring(7).trim();
        return token.isEmpty() ? null : token;
    }
}
