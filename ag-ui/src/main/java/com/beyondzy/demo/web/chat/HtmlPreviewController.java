package com.beyondzy.demo.web.chat;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 仅交付无业务数据的固定预览壳；生成正文由授权 JSON 接口提供。 */
@RestController
@Tag(name = "HTML预览", description = "固定沙箱外壳")
public final class HtmlPreviewController {
    public static final String CSP = "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; font-src 'none'; connect-src 'none'; media-src 'none'; object-src 'none'; frame-src 'self'; worker-src 'none'; base-uri 'none'; form-action 'none'; sandbox allow-scripts";
    @GetMapping(value = "/api/chat/html-preview", produces = MediaType.TEXT_HTML_VALUE)
    @Operation(summary = "读取固定预览外壳")
    public ResponseEntity<String> preview() throws IOException {
        String shell = new ClassPathResource("htmlui/preview.html").getContentAsString(StandardCharsets.UTF_8);
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML)
                .header("Content-Security-Policy", CSP)
                .header("Connection-Allowlist", "(); webrtc=block; redirects=block")
                .header("Permissions-Policy", "camera=(), microphone=(), geolocation=(), clipboard-read=(), clipboard-write=(), fullscreen=()")
                .header("Cache-Control", "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header("X-Frame-Options", "SAMEORIGIN")
                .header("Referrer-Policy", "no-referrer").body(shell);
    }
}
