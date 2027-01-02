package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;
import com.beyondzy.demo.contract.UiSubmissionReceipt;
import com.beyondzy.demo.config.chat.OpenUiTurnMiddleware;
import com.beyondzy.demo.enums.chat.OpenUiGenerationMode;
import com.beyondzy.demo.readmodel.ReadModelStore;
import com.beyondzy.demo.support.ChatTestDatabase;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 原生 Inbox、SessionLog 和读模型中验证摘要持久化，不执行真实业务工具。 */
class UiSubmissionReceiptTest {
    @Test void cardReceiptCarriesCountOnly() {
        var receipt=UiSubmissionReceipt.card(40);
        assertEquals(40,receipt.totalFields());
        assertTrue(receipt.fields().isEmpty());
        assertEquals(receipt,UiSubmissionReceipt.read(java.util.Map.of(UiSubmissionReceipt.METADATA_KEY,receipt)));
    }
    @TempDir Path workspace;
    static final String TEXT = "普通条件提交\n\n{\"form\":{\"duration\":\"30\",\"count\":\"5\"}}";
    static UiSubmissionReceipt.Spec spec() {
        return new UiSubmissionReceipt.Spec(1, List.of(
                new UiSubmissionReceipt.SpecField("duration", "时长", List.of(new UiSubmissionReceipt.Choice("30", "30 分钟"))),
                new UiSubmissionReceipt.SpecField("count", "数量", null)));
    }
    @Test void receiptValuesComeFromTextAndInvalidVersionsOrOversizeSpecsReject() {
        var receipt = UiSubmissionReceipt.create(spec(), TEXT);
        assertEquals(List.of(new UiSubmissionReceipt.Field("时长", "30 分钟"), new UiSubmissionReceipt.Field("数量", "5")), receipt.fields());
        assertEquals("普通条件提交", receipt.action());
        assertNull(UiSubmissionReceipt.create(null, TEXT));
        assertNull(UiSubmissionReceipt.read(Map.of()));
        assertThrows(IllegalArgumentException.class, () -> UiSubmissionReceipt.create(new UiSubmissionReceipt.Spec(2, List.of()), TEXT));
        assertThrows(IllegalArgumentException.class, () -> UiSubmissionReceipt.create(new UiSubmissionReceipt.Spec(1, Collections.nCopies(17, spec().fields().getFirst())), TEXT));
        String longText = "提交\n\n{\"form\":{\"content\":\"" + "😀".repeat(1000) + "\"}}";
        var longReceipt = UiSubmissionReceipt.create(new UiSubmissionReceipt.Spec(1, List.of()), longText);
        assertEquals(161, longReceipt.fields().getFirst().value().codePointCount(0, longReceipt.fields().getFirst().value().length()));
        assertTrue(ReadModelStore.json(longReceipt).getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 4096);
    }
    @Test void originalInputAndReceiptSurviveRetryProjectionAndRestart() throws Exception {
        var model = new OpenUiCatalogTest.Script();
        var policy = OpenUiCatalogTest.policy(OpenUiGenerationMode.ON_DEMAND, true);
        try (var db = new ChatTestDatabase()) {
            try (var sessions = db.sessionsWithDirectory(workspace, model, List.of(), policy)) {
                sessions.submit("receipt", "request", TEXT, null, OpenUiTurnMiddleware.VERSION, "web-pc", spec());
                OpenUiCatalogTest.settled(sessions, "receipt", "request");
                int calls = model.seen.size();
                sessions.submit("receipt", "request", TEXT, null, OpenUiTurnMiddleware.VERSION, "web-pc", new UiSubmissionReceipt.Spec(1, List.of()));
                assertEquals(calls, model.seen.size());
                var user = sessions.snapshot("receipt").messages().stream().filter(m -> m.getRole() == io.agentscope.core.message.MsgRole.USER).findFirst().orElseThrow();
                assertEquals(TEXT, user.getTextContent());
                assertEquals("时长", UiSubmissionReceipt.read(user.getMetadata()).fields().getFirst().label());
                sessions.projection().sync("receipt");
                assertTrue(ReadModelStore.json(sessions.projection().store().page("receipt", 20, null)).contains("30 分钟"));
                sessions.submit("plain", "plain-request", TEXT, null, OpenUiTurnMiddleware.VERSION, "web-pc");
                OpenUiCatalogTest.settled(sessions, "plain", "plain-request");
                assertTrue(sessions.snapshot("plain").messages().stream().filter(m -> m.getRole() == io.agentscope.core.message.MsgRole.USER)
                        .allMatch(m -> UiSubmissionReceipt.read(m.getMetadata()) == null));
            }
            try (var restored = db.sessionsWithDirectory(workspace, model, List.of(), policy)) {
                restored.projection().sync("receipt");
                String view = ReadModelStore.json(restored.projection().store().page("receipt", 20, null));
                assertTrue(view.contains("uiSubmission")); assertTrue(view.contains("30 分钟")); assertTrue(view.contains("数量"));
            }
        }
    }
}
