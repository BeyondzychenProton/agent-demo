package com.beyondzy.demo.support;

import com.beyondzy.demo.config.chat.ChatFileSettings;
import com.beyondzy.demo.domain.user.UserBean;
import com.beyondzy.demo.service.chat.ChatFileService.Scope;
import com.beyondzy.demo.service.chat.impl.LocalChatFiles;
import com.beyondzy.demo.service.user.UserService;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.mockito.Mockito.*;

public class ChatFileFixture implements AutoCloseable {
    public final ChatTestDatabase db = new ChatTestDatabase();
    public final Scope scope = new Scope(1, "thread");
    public final Clock clock = mock(Clock.class);
    public final UserService users = mock(UserService.class);
    public final LocalChatFiles files;
    public final Path root;
    public final long now = Instant.parse("2026-12-01T00:00:00Z").toEpochMilli();

    public ChatFileFixture(Path root) throws IOException {
        this.root = root.toRealPath();
        for (long id : new long[]{1, 2}) {
            var user = new UserBean();
            user.setId(id);
            when(users.findById(id)).thenReturn(user);
        }
        when(clock.millis()).thenReturn(now);
        files = reopen();
    }

    public LocalChatFiles reopen() {
        return new LocalChatFiles(new ChatFileSettings(true, true, root, ""), db.agentSessions, users,
                clock, new LocalChatFiles.Limits(20, 30_000_000, 0, 20_000_000, 100));
    }

    public void register() { db.agentSessions.register(1, "session-chat", scope.session()); }
    @Override public void close() { db.close(); }

    public static byte[] workbook(int amount) {
        return workbookXml("<row r='1'><c r='A1'><v>" + amount + "</v></c></row>");
    }

    public static byte[] departmentSheet(int... amounts) {
        var rows = new StringBuilder("<row r='1'><c r='A1' t='inlineStr'><is><t>部门</t></is></c>"
                + "<c r='B1' t='inlineStr'><is><t>金额</t></is></c></row>");
        for (int i = 0; i < amounts.length; i++) {
            int n = i + 2;
            rows.append("<row r='").append(n).append("'><c r='A").append(n).append("' t='inlineStr'><is><t>")
                    .append(i == amounts.length - 1 ? "研发部" : "销售部")
                    .append("</t></is></c><c r='B").append(n).append("'><v>").append(amounts[i]).append("</v></c></row>");
        }
        return workbookXml(rows.toString());
    }

    private static byte[] workbookXml(String rows) {
        var bytes = new ByteArrayOutputStream();
        String ns = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
        String rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
        String prefix = "<Relationships xmlns='http://schemas.openxmlformats.org/package/2006/relationships'><Relationship Id='rId1' Type='" + rel;
        try (var zip = new ZipOutputStream(bytes)) {
            entry(zip, "[Content_Types].xml", """
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                    <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                    <Default Extension="xml" ContentType="application/xml"/>
                    <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                    <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                    </Types>
                    """);
            entry(zip, "_rels/.rels", prefix + "/officeDocument' Target='xl/workbook.xml'/></Relationships>");
            entry(zip, "xl/workbook.xml", "<workbook xmlns='" + ns + "' xmlns:r='" + rel
                    + "'><sheets><sheet name='表' sheetId='1' r:id='rId1'/></sheets></workbook>");
            entry(zip, "xl/_rels/workbook.xml.rels", prefix + "/worksheet' Target='worksheets/sheet1.xml'/></Relationships>");
            entry(zip, "xl/worksheets/sheet1.xml", "<worksheet xmlns='" + ns
                    + "'><sheetData>" + rows + "</sheetData></worksheet>");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static void entry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
