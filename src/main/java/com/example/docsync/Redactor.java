package com.example.docsync;

import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.Matcher;

public final class Redactor {
    private static final String REDACTED = "[REDACTED]";
    private static final Pattern UNICODE_ESCAPE = Pattern.compile("\\\\u([0-9a-fA-F]{4})");
    private static final Pattern ENTITY = Pattern.compile("&(#(?:[xX][0-9a-fA-F]+|[0-9]+)|[A-Za-z][A-Za-z0-9]{0,31});");
    private static final Pattern BASE64 = Pattern.compile("(?<![A-Za-z0-9+/_-])[A-Za-z0-9+/_-]{6,}={0,2}(?![A-Za-z0-9+/_=-])");
    private static final int MAX_DEPTH = 6;
    private static final int MAX_FORMS = 512;
    private static final long MAX_TOTAL_CHARS = 20_000_000;
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?i)(authorization[\"']?\\s*[:=]|(?:set-)?cookie[\"']?\\s*[:=]|\\b(?:bearer|basic)\\s+\\S+|"
            + "\\b[a-z][a-z0-9+.-]*://[^\\s/@]+@|[?&](?:access_token|refresh_token|id_token|token|client_secret|"
            + "api[_-]?key|access[_-]?key|session(?:id)?|password|secret|auth|authorization)\\s*=|"
            + "\\b(?:password|secret|client[_-]?secret|api[_-]?key|access[_-]?key|token|id[_-]?token|"
            + "access[_-]?token|refresh[_-]?token)[\"']?\\s*[:=]\\s*[\"']?[^\\s,}]+|"
            + "\\b(?:gh[pousr]_|github_pat_|glpat-)[a-z0-9_-]+|-----BEGIN [A-Z ]*PRIVATE KEY-----|"
            + "\\beyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+)");
    private final Collection<String> secrets;

    public Redactor(Collection<String> secrets) {
        this.secrets = secrets == null ? java.util.List.of() : java.util.List.copyOf(secrets);
    }

    public String sanitize(String text) {
        return isUnsafe(text) ? REDACTED : text;
    }

    public boolean isUnsafe(String text) {
        if (text == null) return true;
        record Form(String text, int depth) {}
        ArrayDeque<Form> pending = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        pending.add(new Form(text, 0));
        long total = 0;
        while (!pending.isEmpty()) {
            Form form = pending.remove();
            String decoded = form.text();
            if (!seen.add(decoded)) continue;
            total += decoded.length();
            if (seen.size() > MAX_FORMS || total > MAX_TOTAL_CHARS || sensitive(decoded)) return true;
            try {
                Matcher matcher = UNICODE_ESCAPE.matcher(decoded);
                StringBuffer unescaped = new StringBuffer();
                while (matcher.find()) {
                    matcher.appendReplacement(unescaped, Matcher.quoteReplacement(
                            String.valueOf((char) Integer.parseInt(matcher.group(1), 16))));
                }
                matcher.appendTail(unescaped);
                String next = URLDecoder.decode(unescaped.toString().replace("\\/", "/"), StandardCharsets.UTF_8);
                next = decodeEntities(next);
                if (!next.equals(decoded) && !seen.contains(next)) {
                    if (form.depth() >= MAX_DEPTH) return true;
                    pending.add(new Form(next, form.depth() + 1));
                }
                Matcher base64 = BASE64.matcher(decoded);
                while (base64.find()) {
                    String value = decodeBase64(base64.group());
                    if (value != null && !seen.contains(value)) {
                        if (form.depth() >= MAX_DEPTH || pending.size() >= MAX_FORMS) return true;
                        pending.add(new Form(value, form.depth() + 1));
                    }
                }
            } catch (IllegalArgumentException ex) {
                return true;
            }
        }
        return false;
    }

    private String decodeEntities(String text) {
        Matcher matcher = ENTITY.matcher(text);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            String entity = matcher.group(1);
            String value;
            if (entity.startsWith("#")) {
                boolean hex = entity.startsWith("#x") || entity.startsWith("#X");
                int code = Integer.parseInt(entity.substring(hex ? 2 : 1), hex ? 16 : 10);
                if (!Character.isValidCodePoint(code) || (code >= 0xd800 && code <= 0xdfff)) {
                    throw new IllegalArgumentException("Invalid entity");
                }
                value = new String(Character.toChars(code));
            } else {
                value = switch (entity) {
                    case "amp" -> "&";
                    case "lt" -> "<";
                    case "gt" -> ">";
                    case "quot" -> "\"";
                    case "apos" -> "'";
                    case "nbsp" -> "\u00a0";
                    default -> throw new IllegalArgumentException("Unsupported entity");
                };
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(result);
        if (result.indexOf("&#") >= 0) throw new IllegalArgumentException("Ambiguous entity");
        return result.toString();
    }

    private String decodeBase64(String value) {
        try {
            byte[] bytes = (value.indexOf('-') >= 0 || value.indexOf('_') >= 0
                    ? Base64.getUrlDecoder() : Base64.getDecoder()).decode(value);
            String decoded = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            return decoded.codePoints().anyMatch(c -> Character.isISOControl(c)
                    && c != '\n' && c != '\r' && c != '\t') ? null : decoded;
        } catch (IllegalArgumentException | CharacterCodingException ex) {
            return null;
        }
    }

    private boolean sensitive(String text) {
        if (SENSITIVE.matcher(text).find()) return true;
        String lower = text.toLowerCase(Locale.ROOT);
        for (String secret : secrets) {
            if (secret == null || secret.isEmpty()) continue;
            String known = secret.toLowerCase(Locale.ROOT);
            if (lower.contains(known)) return true;
            for (int i = 0; i + 4 <= known.length(); i++) {
                if (lower.contains(known.substring(i, i + 4))) return true;
            }
        }
        return false;
    }
}
