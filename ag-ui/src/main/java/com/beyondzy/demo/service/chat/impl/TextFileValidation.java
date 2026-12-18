package com.beyondzy.demo.service.chat.impl;

import java.io.IOException;
import java.nio.charset.MalformedInputException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** 文本统一使用严格 UTF-8。CSV 检查引号和记录宽度，允许引号内换行和双引号转义。 */
final class TextFileValidation {
    static void check(Path file, String format) throws IOException {
        String text;
        try { text = Files.readString(file); }
        catch (MalformedInputException invalid) { throw new IllegalArgumentException("INVALID_UTF8"); }
        if (text.startsWith("\ufeff")) text = text.substring(1);
        if (text.isBlank() || text.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t'))
            throw new IllegalArgumentException("INVALID_TEXT");
        String start = text.stripLeading().toLowerCase(Locale.ROOT);
        if ("html".equals(format)) {
            if (!(start.startsWith("<!doctype html>") || start.startsWith("<html"))
                    || !start.contains("<body") || !start.stripTrailing().endsWith("</html>"))
                throw new IllegalArgumentException("INVALID_HTML");
        } else if (start.startsWith("<!doctype html") || start.startsWith("<html") || start.startsWith("%pdf-")) {
            throw new IllegalArgumentException("FORMAT_MISMATCH");
        }
        if ("csv".equals(format)) checkCsv(text);
    }

    private static void checkCsv(String text) {
        boolean quoted = false, closed = false, first = true;
        int width = 0, fields = 1;
        for (int i = 0; i <= text.length(); i++) {
            char c = i == text.length() ? '\n' : text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') i++;
                    else { quoted = false; closed = true; }
                }
            } else if (c == ',' || c == '\n' || c == '\r') {
                if (c == ',') fields++;
                else {
                    if (fields > 1 || !first) {
                        if (width == 0) width = fields;
                        if (width != fields) throw new IllegalArgumentException("INVALID_CSV");
                    }
                    fields = 1;
                }
                first = true;
                closed = false;
            } else {
                if (closed || (c == '"' && !first)) throw new IllegalArgumentException("INVALID_CSV");
                quoted = c == '"';
                first = false;
            }
        }
        if (quoted || width < 1) throw new IllegalArgumentException("INVALID_CSV");
    }
}
