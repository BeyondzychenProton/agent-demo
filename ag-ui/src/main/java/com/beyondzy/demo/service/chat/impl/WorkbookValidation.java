package com.beyondzy.demo.service.chat.impl;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipFile;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;

/** 文件实体校验。Office 附件禁止宏和加密。按实际解压字节计量，不展开到磁盘。 */
final class WorkbookValidation {
    private static final String SHEET_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String MAIN = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml";

    static String name(String raw) {
        if (raw == null || raw.length() > 160 || raw.isBlank() || !raw.equals(raw.strip())
                || raw.matches("(?s).*[\\p{Cc}\\p{Cf}/\\\\:*?\"<>|].*")
                || raw.startsWith(".") || raw.lastIndexOf('.') <= 0)
            throw new IllegalArgumentException("INVALID_FILE_NAME");
        return Normalizer.normalize(raw, Normalizer.Form.NFC);
    }

    static void check(Path path, String format, long expandedLimit, int entryLimit, String image) throws IOException {
        if ("pdf".equals(format)) {
            com.beyondzy.demo.config.chat.OfficePdf.check(image, java.nio.file.Files.readAllBytes(path));
            return;
        }
        if (!"xlsx".equals(format) && !"docx".equals(format)) {
            TextFileValidation.check(path, format);
            return;
        }
        boolean word = "docx".equals(format);
        try (var zip = new ZipFile(path.toFile())) {
            if (zip.size() > entryLimit) throw new IllegalArgumentException("ZIP_LIMIT");
            var names = new HashSet<String>();
            var entries = zip.entries();
            byte[] buffer = new byte[8192];
            long remaining = expandedLimit;
            boolean sheet = false;
            var required = new HashSet<>(word ? Set.of("[Content_Types].xml", "_rels/.rels", "word/document.xml") : Set.of("[Content_Types].xml", "_rels/.rels",
                    "xl/workbook.xml", "xl/_rels/workbook.xml.rels"));
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                String name = entry.getName();
                required.remove(name);
                String key = name.toLowerCase(Locale.ROOT);
                if (name.startsWith("/") || name.contains("\\") || name.contains(":")
                        || ("/" + name + "/").contains("/../") || !names.add(key)
                        || key.contains("encryptedpackage") || key.contains("vbaproject") || key.contains("macrosheets/"))
                    throw invalid();
                if (entry.getSize() > remaining) throw new IllegalArgumentException("ZIP_LIMIT");
                CRC32 crc = new CRC32();
                try (InputStream data = zip.getInputStream(entry)) {
                    for (int n; (n = data.read(buffer)) != -1;) {
                        remaining -= n;
                        if (remaining < 0) throw new IllegalArgumentException("ZIP_LIMIT");
                        crc.update(buffer, 0, n);
                    }
                }
                if (crc.getValue() != entry.getCrc()) throw invalid();
                if (key.endsWith(".xml") || key.endsWith(".rels")) {
                    try (var xml = zip.getInputStream(entry)) {
                        sheet |= validateXml(name, xml, word);
                    }
                }
            }
            if (!sheet || !required.isEmpty()) throw invalid();
        } catch (IOException | XMLStreamException e) {
            throw invalid();
        }
    }

    private static boolean validateXml(String name, InputStream input, boolean word) throws XMLStreamException {
        var factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        var xml = factory.createXMLStreamReader(input);
        boolean types = name.equals("[Content_Types].xml");
        boolean document = name.equals("word/document.xml");
        boolean book = name.equals("xl/workbook.xml");
        if ((word && book) || (!word && document)) throw invalid();
        boolean sheet = name.startsWith("xl/worksheets/") && !name.contains("/_rels/");
        boolean declared = false, hasSheet = false, body = false;
        int depth = 0;
        try {
            while (xml.hasNext()) {
                int token = xml.next();
                if (token == XMLStreamConstants.DTD) throw invalid();
                if (token == XMLStreamConstants.END_ELEMENT) depth--;
                if (token != XMLStreamConstants.START_ELEMENT) continue;
                if (++depth > 128) throw invalid();
                if ((book || sheet) && depth == 1 && (!SHEET_NS.equals(xml.getNamespaceURI())
                        || !(book ? "workbook" : "worksheet").equals(xml.getLocalName()))) throw invalid();
                if (document) {
                    boolean ns = "http://schemas.openxmlformats.org/wordprocessingml/2006/main".equals(xml.getNamespaceURI());
                    if (depth == 1 && (!ns || !"document".equals(xml.getLocalName()))) throw invalid();
                    if (depth == 2 && ns && "body".equals(xml.getLocalName())) body = true;
                }
                if (book && "sheet".equals(xml.getLocalName())) hasSheet = true;
                if (types) {
                    String type = xml.getAttributeValue(null, "ContentType");
                    if (type != null && type.toLowerCase(Locale.ROOT).contains("macro")) throw invalid();
                    String expected = word ? "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml" : MAIN;
                    if (expected.equals(type) && (word ? "/word/document.xml" : "/xl/workbook.xml")
                            .equals(xml.getAttributeValue(null, "PartName")))
                        declared = true;
                }
            }
            if ((book && !hasSheet) || (types && !declared)) throw invalid();
            return word ? body : sheet;
        } finally {
            xml.close();
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("INVALID_OFFICE_OR_ENCRYPTED");
    }
}
