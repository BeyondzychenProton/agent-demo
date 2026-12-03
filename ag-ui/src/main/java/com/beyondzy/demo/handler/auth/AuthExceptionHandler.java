package com.beyondzy.demo.handler.auth;

import com.beyondzy.demo.web.auth.AuthController;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/** 登录业务错误的稳定前端提示。 */
@RestControllerAdvice(assignableTypes = AuthController.class)
public class AuthExceptionHandler {
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> handle(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode())
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .body(Map.of("error", error.getReason() == null ? "请求未完成，请重试" : error.getReason()));
    }
}
