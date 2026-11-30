package com.beyondzy.demo.handler.permission;

import com.beyondzy.demo.exception.permission.PermissionException;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

/** 将权限配置错误返回为可读的接口提示。 */
@RestControllerAdvice
public class PermissionExceptionHandler {
    @ExceptionHandler(PermissionException.class)
    public ResponseEntity<Map<String, String>> handle(PermissionException error) {
        return ResponseEntity.status(error.status()).body(Map.of("error", error.getMessage()));
    }
}
