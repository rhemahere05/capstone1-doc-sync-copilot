package com.example.docsync;

import static org.junit.jupiter.api.Assertions.*;

import com.example.docsync.Model.Config;
import com.example.docsync.Model.IssueSnapshot;
import com.example.docsync.Model.Plan;
import com.example.docsync.Model.RepositorySnapshot;
import com.example.docsync.Model.Step;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CoreTest {
    static Config config(String issue, String repo, String endpoint, List<String> targets, boolean delivery) {
        return new Config(issue, repo, URI.create(endpoint), Set.of("api.example.test"), "main", targets, Set.copyOf(targets),
                Duration.ofSeconds(2), Duration.ofSeconds(20), Duration.ofMillis(1), Duration.ofMillis(10), delivery);
    }

    static Config valid() {
        return config("EPMEDUAI-3405", "owner/repo", "https://api.example.test", List.of("docs/guide.md"), false);
    }

    @Test void rejectsInvalidInputsBeforeAnyPortCall() {
        List<String> calls = new ArrayList<>();
        SyncOrchestrator orchestrator = orchestrator(calls, Outcome.PREVIEW_READY, true, true);
        for (Config bad : List.of(
                config("wrong-1", "owner/repo", "https://api.example.test", List.of("docs/a.md"), false),
                config("ABC-1", "../repo", "https://api.example.test", List.of("docs/a.md"), false),
                config("ABC-1", "owner/repo", "http://api.example.test", List.of("docs/a.md"), false),
                config("ABC-1", "owner/repo", "https://user:pass@api.example.test", List.of("docs/a.md"), false),
                config("ABC-1", "owner/repo", "https://api.example.test", List.of("docs/../a.md"), false),
                config("ABC-1", "owner/repo", "https://api.example.test", List.of("docs/A.md", "docs/a.md"), false),
                config("ABC-1", "owner/repo", "https://api.example.test?token=x", List.of("docs/a.md"), false))) {
            assertEquals(Outcome.BLOCKED_VALIDATION, orchestrator.run(bad));
        }
        assertTrue(calls.isEmpty());
    }

    @Test void stopsWithoutCallingDownstreamPorts() {
        for (Outcome outcome : List.of(Outcome.NOT_FOUND, Outcome.NO_OP_EMPTY_REPO,
                Outcome.NO_OP_NO_TARGET_DOCS, Outcome.BLOCKED_REPOSITORY, Outcome.RETRY_EXHAUSTED)) {
            List<String> calls = new ArrayList<>();
            assertEquals(outcome, orchestrator(calls, outcome, true, true).run(valid()));
            assertEquals(List.of("repo"), calls);
        }
        List<String> calls = new ArrayList<>();
        assertEquals(Outcome.NO_OP_UNCHANGED, orchestrator(calls, Outcome.PREVIEW_READY, false, true).run(valid()));
        assertEquals(List.of("repo", "issue", "plan"), calls);
        calls.clear();
        assertEquals(Outcome.BLOCKED_VALIDATION, orchestrator(calls, Outcome.PREVIEW_READY, true, false).run(valid()));
        assertEquals(List.of("repo", "issue", "plan", "gate"), calls);
        calls.clear();
        assertEquals(Outcome.PREVIEW_READY, orchestrator(calls, Outcome.PREVIEW_READY, true, true).run(valid()));
        assertEquals(List.of("repo", "issue", "plan", "gate"), calls);
        calls.clear();
        Config delivery = config("ABC-1", "owner/repo", "https://api.example.test", List.of("docs/a.md"), true);
        assertEquals(Outcome.DELIVERY_BLOCKED, orchestrator(calls, Outcome.PREVIEW_READY, true, true).run(delivery));
        assertEquals(List.of("repo", "issue", "plan", "gate"), calls);
    }

    private SyncOrchestrator orchestrator(List<String> calls, Outcome repoResult, boolean changed, boolean pass) {
        return new SyncOrchestrator(new ConfigValidator(),
                config -> {
                    calls.add("repo");
                    return repoResult == Outcome.PREVIEW_READY
                            ? Step.success(new RepositorySnapshot("sha", Map.of("docs/a.md", "existing")))
                            : Step.stop(repoResult);
                },
                config -> { calls.add("issue"); return Step.success(new IssueSnapshot(config.issue(), "content")); },
                (repo, issue) -> { calls.add("plan"); return Step.success(new Plan(repo.documents(), changed)); },
                (config, plan) -> { calls.add("gate"); return pass; });
    }

    @Test void sourceFailureDoesNotReachPlannerOrGate() {
        List<String> calls = new ArrayList<>();
        SyncOrchestrator orchestrator = new SyncOrchestrator(new ConfigValidator(),
                c -> Step.success(new RepositorySnapshot("sha", Map.of())),
                c -> Step.stop(Outcome.NOT_FOUND),
                (r, i) -> { calls.add("plan"); throw new AssertionError(); },
                (c, p) -> { calls.add("gate"); return true; });
        assertEquals(Outcome.NOT_FOUND, orchestrator.run(valid()));
        assertTrue(calls.isEmpty());
    }

    @Test void cliRejectsUnknownOrUnsafeOptionsWithoutPrintingThem() {
        assertEquals(Outcome.BLOCKED_VALIDATION, Main.run(new String[]{"--token", "do-not-print"}));
        assertEquals(Outcome.BLOCKED_VALIDATION, Main.run(new String[]{"--issue"}));
        assertEquals("Not Found / inaccessible", new SafeReporter().report(Outcome.NOT_FOUND));
    }

    @Test void credentialsAreFetchedLazilyAndNotAcceptedAsNewlines() {
        List<String> names = new ArrayList<>();
        Credentials credentials = new Credentials(name -> { names.add(name); return "example\nvalue"; });
        assertTrue(names.isEmpty());
        assertTrue(credentials.githubReadToken().isEmpty());
        assertEquals(List.of("DOCSYNC_GITHUB_READ_TOKEN"), names);
    }

    @Test void redactCanariesEncodedValuesHeadersAndFragments() {
        String secret = "syntheticCanaryXYZ987";
        Redactor redactor = new Redactor(List.of(secret));
        for (String text : List.of(secret, "nested " + secret.substring(4, 12),
                "https://user:pass@example.test/path",
                "ftp://user:pass@example.test/path",
                "https://example.test/?%74oken=value",
                "https:\\/\\/user:pass@example.test/path",
                "https://example.test/?client_secret=value",
                "Authorization: Bearer synthetic", "Cookie: session=value",
                "nested access_token=hidden", "{\"token\":\"opaque-value\"}", "\\u0073yntheticCanaryXYZ987",
                "https://example.test/?x=syntheticCanary%58YZ987")) {
            assertTrue("[REDACTED]".equals(redactor.sanitize(text)));
        }
        assertEquals("safe summary", redactor.sanitize("safe summary"));
    }

    @Test void canariesInBase64BlobsAndExistingDocumentsBlockWithoutExposure() {
        String secret = "syntheticCanaryXYZ987";
        String blob = "{\"encoding\":\"base64\",\"content\":\""
                + java.util.Base64.getEncoder().encodeToString(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                + "\"}";
        assertTrue(JdkReadTransport.unsafeResponse(blob.getBytes(java.nio.charset.StandardCharsets.UTF_8), secret));
        assertFalse(JdkReadTransport.unsafeResponse("{\"ok\":true}".getBytes(java.nio.charset.StandardCharsets.UTF_8), secret));
        List<String> calls = new ArrayList<>();
        SyncOrchestrator orchestrator = new SyncOrchestrator(new ConfigValidator(),
                c -> Step.success(new RepositorySnapshot("sha", Map.of("docs/a.md", "password=unsafe-value"))),
                c -> { calls.add("source"); throw new AssertionError(); },
                (r, i) -> { calls.add("planner"); throw new AssertionError(); },
                (c, p) -> { calls.add("gate"); throw new AssertionError(); });
        assertEquals(Outcome.BLOCKED_VALIDATION, orchestrator.run(valid()));
        assertTrue(calls.isEmpty());
        assertFalse(new RepositorySnapshot("sha", Map.of("a", secret)).toString().contains(secret));
    }
}
