package com.example.docsync;

import static org.junit.jupiter.api.Assertions.*;

import com.example.docsync.Model.Config;
import com.example.docsync.Model.IssueSnapshot;
import com.example.docsync.Model.RepositorySnapshot;
import com.example.docsync.Model.RunResult;
import com.example.docsync.Model.Step;
import com.example.docsync.Ports.RepositoryInspector;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class PreviewIntegrationTest {
    private static final Instant NOW = Instant.parse("2026-01-02T03:04:05Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test void fullReadAdaptersProducePreviewUsingOnlyLocalGetFixtures() throws Exception {
        Map<String, GitHubRepositoryInspectorTest.Reply> replies = GitHubRepositoryInspectorTest.normal();
        byte[] content = DocumentPlannerTest.DOC.getBytes(StandardCharsets.UTF_8);
        replies.put(GitHubRepositoryInspectorTest.treePath(),
                new GitHubRepositoryInspectorTest.Reply(200,
                        GitHubRepositoryInspectorTest.tree("docs/guide.md", "100644", content.length)));
        replies.put(GitHubRepositoryInspectorTest.ROOT + "/git/blobs/" + GitHubRepositoryInspectorTest.BLOB,
                new GitHubRepositoryInspectorTest.Reply(200, GitHubRepositoryInspectorTest.blob(content)));
        try (var github = new GitHubRepositoryInspectorTest.Fixture(replies);
             var jira = new JiraIssueAdapterTest.JiraFixture(200, JiraIssueAdapterTest.fixture())) {
            AtomicInteger checks = new AtomicInteger();
            RunResult result = runResult(args(), (config, settings) -> {
                DocumentPlanner planner = planner();
                return new SyncOrchestrator(new ConfigValidator(), github.inspector, jira.adapter, planner,
                        new DocumentGate(planner, deadline -> { checks.incrementAndGet(); return true; },
                                new Redactor(List.of())), Clock.systemUTC());
            });
            assertEquals(Outcome.PREVIEW_READY, result.outcome());
            assertTrue(result.preview().contains("+## Jira source snapshot"));
            assertEquals(5, github.paths.size());
            assertEquals(1, jira.calls.get());
            assertEquals(1, checks.get());
        }
    }

    @Test void cliPreviewUsesLocalJiraAndPreservesHumanContent() throws Exception {
        try (var jira = new JiraIssueAdapterTest.JiraFixture(200, JiraIssueAdapterTest.fixture())) {
            AtomicInteger testCalls = new AtomicInteger();
            RunResult result = runResult(args(), factory(jira, repo(DocumentPlannerTest.DOC), testCalls, true));
            assertEquals(Outcome.PREVIEW_READY, result.outcome());
            assertEquals(NOW, result.retrievedAt());
            assertTrue(result.preview().contains("+## Jira source snapshot"));
            assertTrue(result.preview().contains("+Synthetic documentation example"));
            assertFalse(result.preview().contains("Keep this."));
            assertEquals(1, testCalls.get());
            assertEquals(1, jira.calls.get());
        }
    }

    @Test void emptyAndUnchangedAreNoOpsWithoutWrites() throws Exception {
        try (var jira = new JiraIssueAdapterTest.JiraFixture(200, JiraIssueAdapterTest.fixture())) {
            AtomicInteger checks = new AtomicInteger();
            RepositoryInspector empty = config -> Step.stop(Outcome.NO_OP_EMPTY_REPO);
            assertEquals(Outcome.NO_OP_EMPTY_REPO, runResult(args(), factory(jira, empty, checks, true)).outcome());
            assertEquals(0, jira.calls.get());
            IssueSnapshot issue = jira.adapter.read(CoreTest.valid()).value();
            String saved = planner().plan(DocumentPlannerTest.repository(DocumentPlannerTest.DOC), issue)
                    .value().documents().get("docs/guide.md");
            RunResult unchanged = runResult(args(), factory(jira, repo(saved), checks, true));
            assertEquals(Outcome.NO_OP_UNCHANGED, unchanged.outcome());
            assertEquals("", unchanged.preview());
            assertEquals(NOW, unchanged.retrievedAt());
            assertEquals(0, checks.get());
        }
    }

    @Test void notFoundAndHidden403StopWithoutPreview() throws Exception {
        for (int status : List.of(403, 404)) {
            try (var jira = new JiraIssueAdapterTest.JiraFixture(status, "{}")) {
                AtomicInteger checks = new AtomicInteger();
                RunResult result = runResult(args(), factory(jira, repo(DocumentPlannerTest.DOC), checks, true));
                assertEquals(Outcome.NOT_FOUND, result.outcome());
                assertEquals("", result.preview());
                assertEquals(0, checks.get());
                assertEquals(1, jira.calls.get());
            }
        }
    }

    @Test void canariesAndFailedChecksNeverProducePreview() throws Exception {
        String source = JiraIssueAdapterTest.fixture().replace("An example story for local tests.",
                "password=synthetic-canary");
        try (var jira = new JiraIssueAdapterTest.JiraFixture(200, source)) {
            AtomicInteger checks = new AtomicInteger();
            RunResult result = runResult(args(), factory(jira, repo(DocumentPlannerTest.DOC), checks, true));
            assertEquals(Outcome.BLOCKED_SOURCE, result.outcome());
            assertTrue(result.preview().isEmpty());
            assertEquals(0, checks.get());
        }

        String opaqueCanary = JiraIssueAdapterTest.fixture().replace("An example story for local tests.",
                "A synthetic fragment x9z7q5w3.");
        try (var jira = new JiraIssueAdapterTest.JiraFixture(200, opaqueCanary)) {
            AtomicInteger checks = new AtomicInteger();
            RunResult result = runResult(args(), factory(jira, repo(DocumentPlannerTest.DOC), checks, true));
            assertEquals(Outcome.BLOCKED_VALIDATION, result.outcome());
            assertTrue(result.preview().isEmpty());
            assertEquals(0, checks.get());
        }
        try (var jira = new JiraIssueAdapterTest.JiraFixture(200, JiraIssueAdapterTest.fixture())) {
            AtomicInteger checks = new AtomicInteger();
            RunResult result = runResult(args(), factory(jira, repo(DocumentPlannerTest.DOC), checks, false));
            assertEquals(Outcome.BLOCKED_VALIDATION, result.outcome());
            assertEquals("", result.preview());
            assertEquals(1, checks.get());
        }
    }

    @Test void multilayerEncodedCredentialNeverReachesPreview() throws Exception {
        String encoded = "x9z7q5w3";
        for (int i = 0; i < 3; i++) {
            StringBuilder next = new StringBuilder();
            for (char c : encoded.toCharArray()) next.append(String.format("%%%02X", (int) c));
            encoded = next.toString();
        }
        String source = JiraIssueAdapterTest.fixture().replace("An example story for local tests.", encoded);
        try (var jira = new JiraIssueAdapterTest.JiraFixture(200, source)) {
            AtomicInteger checks = new AtomicInteger();
            RunResult result = runResult(args(), factory(jira, repo(DocumentPlannerTest.DOC), checks, true));
            assertEquals(Outcome.BLOCKED_VALIDATION, result.outcome());
            assertTrue(result.preview().isEmpty());
            assertEquals(0, checks.get());
        }
    }

    @Test void cliRejectsUnsafeJiraConfigurationBeforeAnyPortCall() {
        String[] invalid = args();
        for (int i = 0; i < invalid.length; i++) {
            if (invalid[i].equals("--jira-endpoint")) invalid[i + 1] = "http://jira.example.test";
        }
        RunResult result = runResult(invalid, (config, settings) -> {
            fail("Invalid configuration reached a port");
            return null;
        });
        assertEquals(Outcome.BLOCKED_VALIDATION, result.outcome());
        String[] invalidProject = args();
        for (int i = 0; i < invalidProject.length; i++) {
            if (invalidProject[i].equals("--pipeline-dir")) invalidProject[i + 1] = "nonexistent-project";
        }
        assertEquals(Outcome.BLOCKED_VALIDATION, runResult(invalidProject, (config, settings) -> {
            fail("Invalid project reached a port");
            return null;
        }).outcome());
    }

    private static Main.OrchestratorFactory factory(JiraIssueAdapterTest.JiraFixture jira,
                                                      RepositoryInspector repositories,
                                                      AtomicInteger checks, boolean testResult) {
        return (config, settings) -> {
            DocumentPlanner planner = new DocumentPlanner(settings.start(), settings.end(),
                    settings.templateVersion(), settings.clarificationsVersion());
            DocumentGate gate = new DocumentGate(planner, deadline -> {
                checks.incrementAndGet();
                return testResult;
            }, new Redactor(List.of("x9z7q5w3")));
            return new SyncOrchestrator(new ConfigValidator(), repositories, jira.adapter, planner, gate, CLOCK);
        };
    }

    private static RepositoryInspector repo(String document) {
        return config -> Step.success(new RepositorySnapshot("base", Map.of("docs/guide.md", document)));
    }
    private static DocumentPlanner planner() { return DocumentPlannerTest.planner(); }

    static Model.RunResult runResult(String[] args, Main.OrchestratorFactory factory) {
        return Main.runResult(args, policy(), factory);
    }

    static ExecutionPolicy policy() {
        return new ExecutionPolicy(java.net.URI.create("https://api.example.test"),
                java.net.URI.create("https://jira.example.test"), java.util.Set.of("docs/guide.md"),
                java.nio.file.Path.of("."));
    }

    static String[] args() {
        return new String[]{
                "--issue", "EPMEDUAI-3405", "--repo", "owner/repo",
                "--endpoint", "https://api.example.test", "--host", "api.example.test",
                "--base", "main", "--target", "docs/guide.md",
                "--timeout-ms", "2000", "--deadline-ms", "20000",
                "--backoff-ms", "1", "--backoff-cap-ms", "10",
                "--jira-endpoint", "https://jira.example.test", "--jira-host", "jira.example.test",
                "--jira-profile", "server-dc-v2-wiki",
                "--managed-start", DocumentPlannerTest.START, "--managed-end", DocumentPlannerTest.END,
                "--template-version", "v1", "--clarifications-version", "qa-v1",
                "--pipeline-dir", "."
        };
    }
}
