package com.example.docsync;

import com.example.docsync.Model.IssueSnapshot;
import com.example.docsync.Model.Plan;
import com.example.docsync.Model.RepositorySnapshot;
import com.example.docsync.Model.Step;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DocumentPlanner implements Ports.Planner {
    private static final Pattern MARKER = Pattern.compile("<!-- ?[A-Za-z0-9][A-Za-z0-9_.: -]{0,80} ?-->");
    private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0,63}");
    private static final Pattern RETRIEVED = Pattern.compile("(?m)^- Retrieved \\(UTC\\): ([^\\r\\n]+)\\r?$");
    private static final Pattern UPDATED = Pattern.compile("(?m)^- Source update: ([^\\r\\n]+)\\r?$");
    private static final String HEADER = "## Jira source snapshot";
    private static final Pattern INTEGRITY = Pattern.compile("<!-- docsync-sha256:([0-9a-f]{64}) -->\\r?\\n\\z");
    private final String start;
    private final String end;
    private final String templateVersion;
    private final String clarificationsVersion;

    public DocumentPlanner(String start, String end, String templateVersion, String clarificationsVersion) {
        this.start = start;
        this.end = end;
        this.templateVersion = templateVersion;
        this.clarificationsVersion = clarificationsVersion;
    }

    public static boolean validSettings(String start, String end, String template, String clarifications) {
        return start != null && end != null && !start.equals(end) && !start.contains(end) && !end.contains(start)
                && MARKER.matcher(start).matches() && MARKER.matcher(end).matches()
                && template != null && VERSION.matcher(template).matches()
                && clarifications != null && VERSION.matcher(clarifications).matches();
    }

    @Override public Step<Plan> plan(RepositorySnapshot repository, IssueSnapshot issue) {
        if (!validSettings(start, end, templateVersion, clarificationsVersion) || issue == null
                || issue.summary() == null || issue.summary().isBlank() || issue.source() == null
                || issue.retrievedAt() == null || issue.updated() == null
                || (!issue.updated().isEmpty() && !issue.updated().matches("[0-9TZ:.+\\-]{10,40}"))
                || !issue.key().matches("[A-Z][A-Z0-9]{1,9}-[1-9][0-9]{0,17}")
                || !"https".equalsIgnoreCase(issue.source().getScheme()) || issue.source().getHost() == null
                || issue.source().getRawUserInfo() != null || issue.source().getRawQuery() != null
                || issue.source().getRawFragment() != null
                || !("/browse/" + issue.key()).equals(issue.source().getRawPath())
                || repository.documents().isEmpty()) {
            return Step.stop(Outcome.BLOCKED_VALIDATION);
        }
        Map<String, String> output = new TreeMap<>();
        for (Map.Entry<String, String> entry : repository.documents().entrySet()) {
            String doc = entry.getValue();
            int begin = doc.indexOf(start);
            int finish = doc.indexOf(end);
            if (begin < 0 || finish < begin + start.length() || begin != doc.lastIndexOf(start)
                    || finish != doc.lastIndexOf(end) || (begin > 0 && doc.charAt(begin - 1) != '\n')
                    || (finish > 0 && doc.charAt(finish - 1) != '\n')
                    || !lineEnd(doc, begin + start.length()) || !lineEnd(doc, finish + end.length())) {
                return Step.stop(Outcome.BLOCKED_VALIDATION);
            }
            String newline = doc.startsWith("\r\n", begin + start.length()) ? "\r\n" : "\n";
            String old = doc.substring(begin + start.length(), finish);
            if (!old.isBlank() && !old.stripLeading().startsWith(HEADER + newline)) {
                return Step.stop(Outcome.BLOCKED_VALIDATION);
            }
            if (!old.isBlank()) {
                Matcher integrity = INTEGRITY.matcher(old);
                if (!integrity.find() || !integrity.group(1).equals(digest(old.substring(0, integrity.start())))) {
                    return Step.stop(Outcome.BLOCKED_VALIDATION);
                }
            }
            String candidate = section(issue, issue.retrievedAt(), issue.updated(), newline);
            Matcher timestamp = RETRIEVED.matcher(old);
            if (timestamp.find()) {
                String value = timestamp.group(1).trim();
                if (timestamp.find()) return Step.stop(Outcome.BLOCKED_VALIDATION);
                Matcher updateMarker = UPDATED.matcher(old);
                if (!updateMarker.find()) return Step.stop(Outcome.BLOCKED_VALIDATION);
                String previousUpdate = updateMarker.group(1).trim();
                if (updateMarker.find()) return Step.stop(Outcome.BLOCKED_VALIDATION);
                if (previousUpdate.equals("not supplied")) previousUpdate = "";
                if (!previousUpdate.isEmpty() && !previousUpdate.matches("[0-9TZ:.+\\-]{10,40}")) {
                    return Step.stop(Outcome.BLOCKED_VALIDATION);
                }
                try {
                    String previous = section(issue, Instant.parse(value), previousUpdate, newline);
                    if (old.equals(previous)) candidate = previous;
                } catch (DateTimeParseException ex) {
                    return Step.stop(Outcome.BLOCKED_VALIDATION);
                }
            } else if (!old.isBlank()) {
                return Step.stop(Outcome.BLOCKED_VALIDATION);
            }
            output.put(entry.getKey(), doc.substring(0, begin + start.length())
                    + candidate + doc.substring(finish));
        }
        boolean changed = !output.equals(repository.documents());
        return Step.success(new Plan(output, changed, identity(repository.commit(), output)));
    }

    private boolean lineEnd(String value, int offset) {
        return offset == value.length() || value.startsWith("\n", offset) || value.startsWith("\r\n", offset);
    }

    private String section(IssueSnapshot issue, Instant retrieved, String update, String nl) {
        String updated = update.isBlank() ? "not supplied" : update;
        String body = nl + nl + HEADER + nl
                + "- Issue: " + issue.key() + nl
                + "- Source: " + issue.source().toASCIIString() + nl
                + "- Retrieved (UTC): " + retrieved + nl
                + "- Source update: " + updated + nl
                + "- Template version: " + templateVersion + nl
                + "- Clarifications version: " + clarificationsVersion + nl + nl
                + "### Summary" + nl + issue.summary() + nl + nl
                + "### Description" + nl + issue.content().stripTrailing().replace("\n", nl) + nl + nl;
        return body + "<!-- docsync-sha256:" + digest(body) + " -->" + nl;
    }

    private String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is required by Java", ex);
        }
    }

    private String identity(String commit, Map<String, String> documents) {
        try {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            update(hash, commit);
            update(hash, templateVersion);
            update(hash, clarificationsVersion);
            documents.forEach((path, content) -> { update(hash, path); update(hash, content); });
            return HexFormat.of().formatHex(hash.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is required by Java", ex);
        }
    }

    private void update(MessageDigest hash, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        hash.update(java.nio.ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        hash.update(bytes);
    }
}
