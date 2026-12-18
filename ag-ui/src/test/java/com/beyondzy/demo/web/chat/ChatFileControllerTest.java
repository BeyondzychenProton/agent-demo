package com.beyondzy.demo.web.chat;

import com.beyondzy.demo.support.ChatFileFixture;
import com.beyondzy.demo.support.ChatTestDatabase;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.BodyInserters;

import static com.beyondzy.demo.support.ChatFileFixture.workbook;
import static org.junit.jupiter.api.Assertions.*;

class ChatFileControllerTest {
    @TempDir Path root;
    private static final String URL = "/api/sessions/thread/files";

    private WebTestClient.ResponseSpec upload(WebTestClient client, int count, byte[] data) {
        var parts = new MultipartBodyBuilder();
        for (int i = 0; i < count; i++) parts.part("file", data).filename("input.xlsx");
        return client.post().uri(URL).contentType(MediaType.MULTIPART_FORM_DATA)
                .body(BodyInserters.fromMultipartData(parts.build())).exchange();
    }

    @Test void multipartAuthAndDownload() throws Exception {
        try (var f = new ChatFileFixture(root)) {
            var controller = new ChatFileController(f.files);
            WebTestClient.bindToController(controller).build().get().uri(URL).exchange().expectStatus().isUnauthorized();
            var client = WebTestClient.bindToController(controller)
                    .webFilter((exchange, chain) -> chain.filter(exchange).contextWrite(ChatTestDatabase.security())).build();
            byte[] data = workbook(1);
            upload(client, 2, data).expectStatus().isBadRequest();
            upload(client, 1, new byte[10485761]).expectStatus().isEqualTo(413);
            var receipt = upload(client, 1, data).expectStatus().isOk().expectBody(java.util.Map.class)
                    .returnResult().getResponseBody();
            assertNotNull(receipt.get("file_id"));
            assertEquals("input.xlsx", receipt.get("name"));
            client.get().uri(URL).exchange().expectStatus().isNotFound();
            f.register();
            var run = f.files.acquire(f.scope);
            f.files.publishInputs(run, "turn", List.of());
            var item = f.files.deliver(run, "turn", "结果.xlsx", data, false);
            f.files.release(run);
            var items = client.get().uri(URL).exchange().expectStatus().isOk().expectBodyList(java.util.Map.class)
                    .returnResult().getResponseBody();
            assertEquals(1, items.size());
            assertEquals("turn", items.getFirst().get("turn_id"));
            assertNotNull(items.getFirst().get("expires_at"));
            assertFalse(items.getFirst().containsKey("sha256"));
            var body = client.get().uri(URL + "/" + item.file_id()).exchange().expectStatus().isOk()
                    .expectHeader().valueMatches("Content-Disposition", "attachment;.*")
                    .expectHeader().valueEquals("X-Content-Type-Options", "nosniff")
                    .expectHeader().valueEquals("Cache-Control", "private, no-store")
                    .expectBody().returnResult().getResponseBody();
            assertArrayEquals(data, body);
        }
    }
}
