package com.example.docsync;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class Model {
    private Model() {}

    public record Config(String issue, String repository, URI endpoint, Set<String> approvedHosts,
                         String base, List<String> targets, Set<String> approvedTargets, Duration timeout, Duration deadline,
                         Duration backoff, Duration backoffCap, boolean delivery) {
        public Config {
            approvedHosts = approvedHosts == null ? Set.of() : Set.copyOf(approvedHosts);
            targets = targets == null ? List.of() : List.copyOf(targets);
            approvedTargets = approvedTargets == null ? Set.of() : Set.copyOf(approvedTargets);
        }
    }

    public record RepositorySnapshot(String commit, Map<String, String> documents) {
        public RepositorySnapshot {
            Objects.requireNonNull(commit);
            documents = Map.copyOf(documents);
        }
        @Override public String toString() { return "RepositorySnapshot[content omitted]"; }
    }

    public record IssueSnapshot(String key, String content, String summary, URI source,
                                Instant retrievedAt, String updated) {
        public IssueSnapshot {
            Objects.requireNonNull(key);
            Objects.requireNonNull(content);
        }
        public IssueSnapshot(String key, String content) {
            this(key, content, null, null, null, null);
        }
        @Override public String toString() { return "IssueSnapshot[content omitted]"; }
    }

    public record Plan(Map<String, String> documents, boolean changed, String identity) {
        public Plan {
            documents = Map.copyOf(documents);
        }
        public Plan(Map<String, String> documents, boolean changed) {
            this(documents, changed, "");
        }
        @Override public String toString() { return "Plan[content omitted]"; }
    }

    public record RunResult(Outcome outcome, String preview, Instant retrievedAt) {
        @Override public String toString() { return "RunResult[" + outcome + "]"; }
    }

    public record Step<T>(T value, Outcome failure) {
        public Step {
            if ((value == null) == (failure == null)) {
                throw new IllegalArgumentException("A step must contain exactly one result");
            }
        }

        public static <T> Step<T> success(T value) {
            return new Step<>(Objects.requireNonNull(value), null);
        }

        public static <T> Step<T> stop(Outcome outcome) {
            return new Step<>(null, Objects.requireNonNull(outcome));
        }
    }
}
