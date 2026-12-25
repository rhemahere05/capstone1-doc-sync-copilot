package com.example.docsync;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

public final class PreviewDiff {
    private PreviewDiff() {}

    public static String render(Map<String, String> original, Map<String, String> candidate) {
        StringBuilder out = new StringBuilder();
        for (String path : new TreeSet<>(candidate.keySet())) {
            if (!original.containsKey(path)) throw new IllegalArgumentException("Unexpected path");
            String originalText = original.get(path);
            String candidateText = candidate.get(path);
            List<String> before = lines(originalText);
            List<String> after = lines(candidateText);
            if (before.equals(after)) continue;
            int prefix = 0;
            while (prefix < before.size() && prefix < after.size()
                    && before.get(prefix).equals(after.get(prefix))) prefix++;
            int suffix = 0;
            while (suffix < before.size() - prefix && suffix < after.size() - prefix
                    && before.get(before.size() - 1 - suffix).equals(after.get(after.size() - 1 - suffix))) suffix++;
            int removed = before.size() - prefix - suffix;
            int added = after.size() - prefix - suffix;
            out.append("--- a/").append(path).append("\n+++ b/").append(path)
                    .append("\n@@ -").append(removed == 0 ? prefix : prefix + 1).append(',').append(removed)
                    .append(" +").append(added == 0 ? prefix : prefix + 1).append(',').append(added)
                    .append(" @@\n");
            for (int i = prefix; i < before.size() - suffix; i++) out.append('-').append(before.get(i)).append('\n');
            for (int i = prefix; i < after.size() - suffix; i++) out.append('+').append(after.get(i)).append('\n');
            if (out.length() > 2_000_000) throw new IllegalArgumentException("Preview too large");
        }
        return out.toString();
    }

    private static List<String> lines(String value) {
        List<String> result = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) != '\n') continue;
            boolean crlf = i > start && value.charAt(i - 1) == '\r';
            result.add(value.substring(start, crlf ? i - 1 : i) + (crlf ? " [CRLF]" : " [LF]"));
            start = i + 1;
        }
        if (start < value.length()) result.add(value.substring(start) + " [no newline]");
        return result;
    }
}
