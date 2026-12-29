package com.beyondzy.demo.handler.knowledge;

import com.beyondzy.demo.exception.knowledge.KnowledgeException;
import com.beyondzy.demo.mcp.ragflow.RagflowDatasetCatalog.CatalogException;
import com.beyondzy.demo.web.knowledge.KnowledgeAdminController;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 只返回已脱敏的业务提示，目录错误不泄露上游请求信息。 */
@RestControllerAdvice(assignableTypes = KnowledgeAdminController.class)
public class KnowledgeExceptionHandler {
    @ExceptionHandler(KnowledgeException.class)
    public ResponseEntity<Map<String, String>> handle(KnowledgeException error) {
        return ResponseEntity.status(error.status()).body(Map.of("error", error.getMessage()));
    }

    @ExceptionHandler(CatalogException.class)
    public ResponseEntity<Map<String, String>> catalog(CatalogException error) {
        return ResponseEntity.status(503).body(Map.of("error", error.getMessage()));
    }
}
