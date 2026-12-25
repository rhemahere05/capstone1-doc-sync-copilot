package com.example.docsync;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.regex.Matcher;

public final class Redactor {
    private static final String REDACTED = "[REDACTED]";
    private static final Pattern UNICODE_ESCAPE = Pattern.compile("\\\\u([0-9a-fA-F]{4})");
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?i)(authorization[\"']?\\s*[:=]|(?:set-)?cookie[\"']?\\s*[:=]|\\b(?:bearer|basic)\\s+\\S+|"
            + "https?://[^\\s/@]+@|[?&](?:access_token|refresh_token|id_token|token|client_secret|"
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
        String decoded = text;
        for (int i = 0; i < 3; i++) {
            if (sensitive(decoded)) return true;
            try {
                Matcher matcher = UNICODE_ESCAPE.matcher(decoded);
                StringBuffer unescaped = new StringBuffer();
                while (matcher.find()) {
                    matcher.appendReplacement(unescaped, Matcher.quoteReplacement(
                            String.valueOf((char) Integer.parseInt(matcher.group(1), 16))));
                }
                matcher.appendTail(unescaped);
                String next = URLDecoder.decode(unescaped.toString().replace("\\/", "/"), StandardCharsets.UTF_8);
                if (next.equals(decoded)) break;
                decoded = next;
            } catch (IllegalArgumentException ex) {
                return true;
            }
        }
        return false;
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
