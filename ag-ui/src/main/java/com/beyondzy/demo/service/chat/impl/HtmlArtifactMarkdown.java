package com.beyondzy.demo.service.chat.impl;

import org.commonmark.node.Paragraph;
import org.commonmark.node.Text;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;
import java.util.ArrayList;

/** 分享、复制和重写只输出可读占位；围栏、引用和列表里的静态示例不执行。 */
public final class HtmlArtifactMarkdown {
    public static final String NOTICE = "[可视化：仅在原会话查看]";
    private HtmlArtifactMarkdown() {}
    public static String readable(String text) {
        var document = Parser.builder().includeSourceSpans(IncludeSourceSpans.BLOCKS).build().parse(text);
        var lines = text.split("\n", -1); int[] offsets = new int[lines.length];
        for (int i = 1; i < lines.length; i++) offsets[i] = offsets[i - 1] + lines[i - 1].length() + 1;
        var ranges = new ArrayList<int[]>();
        for (var node = document.getFirstChild(); node != null; node = node.getNext()) {
            if (!(node instanceof Paragraph) || !(node.getFirstChild() instanceof Text value)
                    || value.getNext() != null || !value.getLiteral().matches("::html-artifact\\{id=\"[0-9a-f]{32}\"\\}")) continue;
            var spans = node.getSourceSpans(); if (spans.isEmpty()) continue;
            var first = spans.getFirst(); var last = spans.getLast();
            ranges.add(new int[]{offsets[first.getLineIndex()] + first.getColumnIndex(),
                    offsets[last.getLineIndex()] + last.getColumnIndex() + last.getLength()});
        }
        var result = new StringBuilder(text);
        for (int i = ranges.size() - 1; i >= 0; i--) result.replace(ranges.get(i)[0], ranges.get(i)[1], NOTICE);
        return result.toString();
    }
}
