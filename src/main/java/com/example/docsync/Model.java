package com.example.docsync;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class Model {
    private Model() {}

    public record Config(String issue, String repository, URI endpoint, Set<String> approvedHosts,
                         String base, List<String> targets, Duration timeout, Duration deadline,
                         Duration backoff, Duration backoffCap, boolean delivery) {
        public Config {
            approvedHosts = approvedHosts == null ? Set.of() : Set.copyOf(approvedHosts);
            targets = targets == null ? List.of() : List.copyOf(targets);
        }
    }

    public record RepositorySnapshot(String commit, Map<String, String> documents) {
        public RepositorySnapshot {
            Objects.requireNonNull(commit);
            documents = Map.copyOf(documents);
        }
        @Override public String toString() { return "RepositorySnapshot[content omitted]"; }
    }

    public record IssueSnapshot(String key, String content) {
        public IssueSnapshot {
            Objects.requireNonNull(key);
            Objects.requireNonNull(content);
        }
        @Override public String toString() { return "IssueSnapshot[content omitted]"; }
    }

    public record Plan(Map<String, String> documents, boolean changed) {
        public Plan {
            documents = Map.copyOf(documents);
        }
        @Override public String toString() { return "Plan[content omitted]"; }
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
