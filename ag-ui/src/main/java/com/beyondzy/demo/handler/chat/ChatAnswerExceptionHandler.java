package com.beyondzy.demo.handler.chat;

import com.beyondzy.demo.web.chat.ChatAnswerController;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 回答操作的输入及状态错误不暴露数据库细节。 */
@RestControllerAdvice(assignableTypes = {ChatAnswerController.class, com.beyondzy.demo.web.chat.ChatShareController.class})
public class ChatAnswerExceptionHandler {
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<?> invalid(IllegalArgumentException error) { return ResponseEntity.badRequest().body(Map.of("error", error.getMessage())); }
    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<?> conflict(IllegalStateException error) { return ResponseEntity.status(409).body(Map.of("error", error.getMessage())); }
    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    public ResponseEntity<?> unavailable() { return ResponseEntity.status(503).body(Map.of("error", "回答附加存储暂不可用，请核对数据库迁移")); }
}
