package com.beyondzy.demo.service.chat.impl;

import org.commonmark.node.FencedCodeBlock;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;
import java.util.ArrayList;

/** 将顶层活动围栏转换为可读提示，原文与静态示例保持。 */
public final class OpenUiMarkdown {
    private OpenUiMarkdown() {}
    public static String readable(String text) {
        var parser = Parser.builder().includeSourceSpans(IncludeSourceSpans.BLOCKS).build();
        var document = parser.parse(text);
        var ranges = new ArrayList<int[]>();
        var lines = text.split("\n", -1); int[] offsets = new int[lines.length];
        for (int i = 1; i < lines.length; i++) offsets[i] = offsets[i - 1] + lines[i - 1].length() + 1;
        for (var node = document.getFirstChild(); node != null; node = node.getNext()) {
            if (!(node instanceof FencedCodeBlock code) || !"openui-lang".equals(code.getInfo().strip().split("\\s+", 2)[0])) continue;
            var spans = code.getSourceSpans(); if (spans.isEmpty()) continue;
            var first = spans.getFirst(); var last = spans.getLast();
            ranges.add(new int[]{offsets[first.getLineIndex()] + first.getColumnIndex(), offsets[last.getLineIndex()] + last.getColumnIndex() + last.getLength()});
        }
        var result = new StringBuilder(text);
        for (int i = ranges.size() - 1; i >= 0; i--) result.replace(ranges.get(i)[0], ranges.get(i)[1], "交互或可视化内容仅在原会话中查看。");
        return result.toString();
    }
}
