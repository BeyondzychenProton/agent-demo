package com.beyondzy.demo.config.chat;

import java.util.*;

/** 已发布版本的格式不可变。配置只允许从已实现的双白名单中选择。 */
public record ChatFileFormats(Set<String> enabled) {
    public static final Set<String> INPUT = Set.of("xlsx", "csv", "docx", "pdf", "txt", "md");
    public static final Set<String> OUTPUT = Set.of("xlsx", "csv", "docx", "txt", "md", "html");
    public static final ChatFileFormats XLSX = new ChatFileFormats(Set.of("xlsx"));

    public ChatFileFormats {
        enabled = Set.copyOf(enabled);
        if (!enabled.contains("xlsx") || enabled.stream().anyMatch(s -> !INPUT.contains(s) && !OUTPUT.contains(s)))
            throw new IllegalArgumentException("未知文件格式");
    }

    public List<String> allowed(boolean output) {
        return enabled.stream().filter((output ? OUTPUT : INPUT)::contains).sorted().toList();
    }

    public String require(String name, boolean output) {
        String format = extension(name);
        if (!enabled.contains(format) || !(output ? OUTPUT : INPUT).contains(format))
            throw new IllegalArgumentException("FILE_FORMAT_DISABLED");
        return format;
    }

    public static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot <= 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public String instructions() {
        var rules = new StringBuilder("可读附件：" + allowed(false) + "。可交付：" + allowed(true) + "。");
        if (enabled.contains("csv")) rules.append("CSV 用 UTF-8，合并前核对列名、行数和金额，重开核对合计。");
        if (enabled.contains("docx")) rules.append("用 python-docx 仅修改用户指定段落，重开核对其他段落和表格。");
        if (enabled.contains("pdf")) rules.append("用 pypdf 逐页提取文字，保留页码，逐页列明无文字层、乱码或未提取的范围，不推测扫描页。遇到 /uni 字形编码尝试 pdfplumber 复核。");
        if (enabled.contains("txt") || enabled.contains("md")) rules.append("文本使用 UTF-8，重开核对中文和换行。");
        if (enabled.contains("html")) rules.append("HTML 文件仅作下载附件，不调用预览工具，不含活动脚本。");
        return rules.toString();
    }
}
