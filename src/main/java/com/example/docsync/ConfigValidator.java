package com.example.docsync;

import com.example.docsync.Model.Config;
import java.net.URI;
import java.time.Duration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public final class ConfigValidator {
    public boolean valid(Config config) {
        if (config == null || config.issue() == null
                || !config.issue().matches("[A-Z][A-Z0-9]{1,9}-[1-9][0-9]{0,17}")
                || config.repository() == null
                || !config.repository().matches("[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?/[A-Za-z0-9_.-]{1,100}")
                || config.repository().endsWith("/.") || config.repository().endsWith("/..")
                || config.repository().toLowerCase(Locale.ROOT).endsWith(".git")
                || !validEndpoint(config.endpoint(), config.approvedHosts())
                || !validBranch(config.base()) || config.targets().isEmpty()
                || !positive(config.timeout()) || !positive(config.deadline())
                || !positive(config.backoff()) || !positive(config.backoffCap())
                || config.backoff().compareTo(config.backoffCap()) > 0) {
            return false;
        }
        Set<String> paths = new HashSet<>();
        for (String path : config.targets()) {
            if (!validPath(path) || !config.approvedTargets().contains(path)
                    || !paths.add(path.toLowerCase(Locale.ROOT))) {
                return false;
            }
        }
        return true;
    }

    private boolean validEndpoint(URI uri, Set<String> hosts) {
        return uri != null && "https".equalsIgnoreCase(uri.getScheme())
                && uri.getHost() != null && uri.getRawUserInfo() == null
                && uri.getRawQuery() == null && uri.getRawFragment() == null
                && (uri.getRawPath() == null || uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()))
                && hosts.stream().anyMatch(host -> host.equalsIgnoreCase(uri.getHost()));
    }

    private boolean validBranch(String branch) {
        if (branch == null || !branch.matches("[A-Za-z0-9][A-Za-z0-9._/-]{0,199}")
                || branch.endsWith("/") || branch.endsWith(".") || branch.contains("..")
                || branch.contains("//") || branch.contains("@{")) {
            return false;
        }
        for (String part : branch.split("/")) {
            if (part.startsWith(".") || part.endsWith(".lock")) return false;
        }
        return true;
    }

    private boolean validPath(String path) {
        if (path == null || !path.matches("[A-Za-z0-9_][A-Za-z0-9._/-]{0,239}")
                || path.endsWith("/") || path.contains("//")
                || !path.toLowerCase(Locale.ROOT).matches(".*\\.(md|markdown|adoc|rst|txt)")) {
            return false;
        }
        for (String part : path.split("/")) {
            if (part.equals(".") || part.equals("..") || part.startsWith(".")) {
                return false;
            }
        }
        return true;
    }

    private boolean positive(Duration value) {
        return value != null && !value.isNegative() && !value.isZero()
                && value.compareTo(Duration.ofDays(1)) <= 0;
    }
}
