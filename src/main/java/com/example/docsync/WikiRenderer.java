package com.example.docsync;

import java.net.URI;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A deliberately restricted Server/DC wiki profile; unsupported syntax blocks the sync. */
public final class WikiRenderer {
    private static final int MAX_CHARS = 500_000;
    private static final int MAX_LINES = 10_000;
    private static final int MAX_DEPTH = 16;
    private static final Pattern HEADING = Pattern.compile("^h([1-6])\\. (.*)$");
    private static final Pattern LIST = Pattern.compile("^([*#]+) (.*)$");
    private static final Pattern STATUS = Pattern.compile("^status:(.+)$");
    private static final Pattern UNSUPPORTED_INLINE = Pattern.compile(
            "(?<!\\S)(?:\\+\\S(?:.*?\\S)?\\+|~\\S(?:.*?\\S)?~|\\^\\S(?:.*?\\S)?\\^|"
            + "-\\S(?:.*?\\S)?-|\\?\\?\\S(?:.*?\\S)?\\?\\?)(?=\\s|$)");
    private final Redactor redactor = new Redactor(List.of());

    public String render(String input) {
        if (input == null || input.isBlank() || input.length() > MAX_CHARS || redactor.isUnsafe(input)) {
            throw new IllegalArgumentException("Invalid wiki content");
        }
        String[] lines = input.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        if (lines.length > MAX_LINES) throw new IllegalArgumentException("Too many lines");
        StringBuilder out = new StringBuilder();
        int expandDepth = 0;
        boolean inCode = false;
        boolean inTable = false;
        int tableColumns = 0;
        String previousList = "";
        for (String line : lines) {
            if (!LIST.matcher(line).matches()) previousList = "";
            if (inCode) {
                if (line.equals("{code}")) {
                    out.append("```\n");
                    inCode = false;
                } else {
                    if (line.contains("```")) throw new IllegalArgumentException("Unsupported code fence");
                    out.append(line).append('\n');
                }
                continue;
            }
            if (line.equals("{code}") || line.matches("\\{code:[A-Za-z0-9_-]{1,20}\\}")) {
                String language = line.equals("{code}") ? "" : line.substring(6, line.length() - 1);
                out.append("```").append(language).append('\n');
                inCode = true;
                inTable = false;
                continue;
            }
            if (line.equals("{expand}")) {
                if (expandDepth == 0) throw new IllegalArgumentException("Unmatched expand");
                expandDepth--;
                out.append('\n');
                inTable = false;
                continue;
            }
            if (line.startsWith("{expand:") && line.endsWith("}")) {
                String parameter = line.substring(8, line.length() - 1);
                if (!parameter.startsWith("title=") || parameter.substring(6).isBlank()
                        || ++expandDepth > MAX_DEPTH) throw new IllegalArgumentException("Unsupported expand");
                out.append("**").append(escape(parameter.substring(6))).append("**\n\n");
                inTable = false;
                continue;
            }
            if (line.startsWith("|")) {
                boolean header = line.startsWith("||") && line.endsWith("||");
                if (!line.endsWith("|") || (!inTable && !header) || (inTable && header)) {
                    throw new IllegalArgumentException("Unsupported table");
                }
                String delimiter = header ? "||" : "|";
                String body = line.substring(delimiter.length(), line.length() - delimiter.length());
                String[] cells = body.split(Pattern.quote(delimiter), -1);
                if (cells.length == 0 || cells.length > 30 || (inTable && cells.length != tableColumns)) {
                    throw new IllegalArgumentException("Invalid table");
                }
                out.append('|');
                for (String cell : cells) out.append(' ').append(inline(cell.trim(), 0)).append(" |");
                out.append('\n');
                if (header) {
                    tableColumns = cells.length;
                    out.append('|');
                    for (int i = 0; i < cells.length; i++) out.append(" --- |");
                    out.append('\n');
                }
                inTable = true;
                continue;
            }
            inTable = false;
            Matcher heading = HEADING.matcher(line);
            Matcher list = LIST.matcher(line);
            if (heading.matches()) {
                out.append("#".repeat(Integer.parseInt(heading.group(1)))).append(' ')
                        .append(inline(heading.group(2), 0));
            } else if (list.matches()) {
                String nesting = list.group(1);
                if (nesting.length() > MAX_DEPTH) throw new IllegalArgumentException("List too deep");
                if (nesting.length() > 1 && (previousList.length() < nesting.length() - 1
                        || !previousList.startsWith(nesting.substring(0, nesting.length() - 1)))) {
                    throw new IllegalArgumentException("Ambiguous list hierarchy");
                }
                int indent = 0;
                for (int i = 0; i < nesting.length() - 1; i++) indent += nesting.charAt(i) == '#' ? 3 : 2;
                out.append(" ".repeat(indent))
                        .append(nesting.endsWith("#") ? "1. " : "- ").append(inline(list.group(2), 0));
                previousList = nesting;
            } else {
                out.append(inline(line, 0));
            }
            out.append('\n');
            if (out.length() > MAX_CHARS * 4) throw new IllegalArgumentException("Output too large");
        }
        if (inCode || expandDepth != 0) throw new IllegalArgumentException("Unclosed wiki block");
        if (out.length() > MAX_CHARS * 4) throw new IllegalArgumentException("Output too large");
        return out.toString();
    }

    private String inline(String text, int depth) {
        if (depth > MAX_DEPTH) throw new IllegalArgumentException("Markup too deep");
        if (UNSUPPORTED_INLINE.matcher(text).find()) throw new IllegalArgumentException("Unsupported inline markup");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length();) {
            char ch = text.charAt(i);
            if (ch == '\\') {
                if (i + 1 >= text.length()) throw new IllegalArgumentException("Invalid escape");
                out.append(escape(text.substring(i + 1, i + 2)));
                i += 2;
            } else if (ch == '*' || ch == '_') {
                int end = text.indexOf(ch, i + 1);
                if (end < 0 || end == i + 1) throw new IllegalArgumentException("Invalid emphasis");
                String marker = ch == '*' ? "**" : "*";
                out.append(marker).append(inline(text.substring(i + 1, end), depth + 1)).append(marker);
                i = end + 1;
            } else if (ch == '[') {
                int end = text.indexOf(']', i + 1);
                if (end < 0) throw new IllegalArgumentException("Invalid link");
                String[] parts = text.substring(i + 1, end).split("\\|", -1);
                if (parts.length != 2 || parts[0].isBlank() || !safeLink(parts[1])) {
                    throw new IllegalArgumentException("Unsupported link");
                }
                out.append('[').append(inline(parts[0], depth + 1)).append("](").append(parts[1]).append(')');
                i = end + 1;
            } else if (ch == '{') {
                int end = text.indexOf('}', i + 1);
                if (end < 0) throw new IllegalArgumentException("Invalid macro");
                Matcher status = STATUS.matcher(text.substring(i + 1, end));
                if (!status.matches()) throw new IllegalArgumentException("Unsupported macro");
                String title = null;
                for (String part : status.group(1).split("\\|")) {
                    String[] pair = part.split("=", 2);
                    if (pair.length != 2) throw new IllegalArgumentException("Invalid status");
                    if (pair[0].equals("title") && title == null) title = pair[1];
                    else if (!pair[0].equals("colour") && !pair[0].equals("color") && !pair[0].equals("subtle")) {
                        throw new IllegalArgumentException("Unsupported status");
                    }
                }
                if (title == null || title.isBlank()) throw new IllegalArgumentException("Missing status");
                out.append("**").append(escape(title)).append("**");
                i = end + 1;
            } else {
                if (ch == ']' || ch == '}' || (ch == '!' && text.indexOf('!', i + 1) >= 0) || ch == '|') {
                    throw new IllegalArgumentException("Unsupported wiki syntax");
                }
                out.append(escape(String.valueOf(ch)));
                i++;
            }
        }
        return out.toString();
    }

    private boolean safeLink(String value) {
        try {
            URI uri = URI.create(value);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && uri.getRawUserInfo() == null && uri.getRawQuery() == null
                    && value.indexOf(')') < 0 && value.indexOf('\\') < 0 && !redactor.isUnsafe(value);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private String escape(String text) {
        StringBuilder out = new StringBuilder();
        for (char ch : text.toCharArray()) {
            if (ch == '&') out.append("&amp;");
            else if (ch == '<') out.append("&lt;");
            else if (ch == '>') out.append("&gt;");
            else {
                if ("\\`*_{}[]()#+-.!|".indexOf(ch) >= 0) out.append('\\');
                out.append(ch);
            }
        }
        return out.toString();
    }
}
