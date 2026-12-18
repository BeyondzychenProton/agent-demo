package com.beyondzy.demo.web.chat;

import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.handler.admin.AuthRequests;
import com.beyondzy.demo.service.chat.ChatFileService;
import com.beyondzy.demo.service.chat.ChatFileService.Scope;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.*;
import org.springframework.http.codec.multipart.FilePartEvent;
import org.springframework.http.codec.multipart.PartEvent;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** 只接受一个流式文件段，避免 multipart 解码器先把未知大小的附件完整落盘。 */
@RestController
@RequestMapping("/api/sessions/{id}/files")
public class ChatFileController {
    private final ChatFileService files;
    private final Semaphore uploads = new Semaphore(2);

    public ChatFileController(ChatFileService files) { this.files = files; }

    private static Scope current(String id) {
        return new Scope(Long.parseLong(UserContext.require()), id);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<ChatFileService.Upload> upload(@PathVariable String id, @RequestBody Flux<PartEvent> parts) {
        return AuthRequests.call(() -> current(id)).flatMap(scope -> {
            if (!files.enabled()) return Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND));
            if (!uploads.tryAcquire()) return Mono.error(new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS));
            return parts.doOnDiscard(PartEvent.class, part -> DataBufferUtils.release(part.content()))
                    .reduceWith(UploadBody::new, UploadBody::append)
                    .flatMap(body -> AuthRequests.call(() -> {
                        if (!scope.equals(current(id)) || !body.done) throw new IllegalArgumentException("INVALID_MULTIPART");
                        return files.stage(scope, body.name, body.data.toByteArray());
                    })).doFinally(signal -> uploads.release());
        });
    }

    private static final class UploadBody {
        private final ByteArrayOutputStream data = new ByteArrayOutputStream();
        private String name;
        private boolean done;

        UploadBody append(PartEvent part) {
            var buffer = part.content();
            try {
                if (done || !(part instanceof FilePartEvent file) || !"file".equals(file.name())
                        || (name != null && !name.equals(file.filename())))
                    throw new IllegalArgumentException("INVALID_MULTIPART");
                name = file.filename();
                if (buffer.readableByteCount() > ChatFileService.MAX_BYTES - data.size())
                    throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE);
                byte[] chunk = new byte[buffer.readableByteCount()];
                buffer.read(chunk);
                data.writeBytes(chunk);
                done = file.isLast();
                return this;
            } finally {
                DataBufferUtils.release(buffer);
            }
        }
    }

    @GetMapping
    public Mono<List<ChatFileService.Artifact>> list(@PathVariable String id) {
        return AuthRequests.call(() -> files.list(current(id)));
    }

    @GetMapping("/{fileId}")
    public Mono<ResponseEntity<byte[]>> download(@PathVariable String id, @PathVariable String fileId) {
        return AuthRequests.call(() -> {
            var result = files.download(current(id), fileId);
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                            .filename(result.name(), StandardCharsets.UTF_8).build().toString())
                    .header("X-Content-Type-Options", "nosniff")
                    .header(HttpHeaders.CACHE_CONTROL, "private, no-store").body(result.bytes());
        });
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<?> invalid(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<?> conflict(IllegalStateException e) {
        return ResponseEntity.status(409).body(Map.of("error", e.getMessage()));
    }
}
