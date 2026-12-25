package com.example.docsync;

import com.example.docsync.Model.Config;
import com.example.docsync.Model.RunResult;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

public final class Main {
    private static final Set<String> OPTIONS = Set.of("issue", "repo", "endpoint", "host", "base",
            "target", "timeout-ms", "deadline-ms", "backoff-ms", "backoff-cap-ms",
            "jira-endpoint", "jira-host", "jira-profile", "managed-start", "managed-end",
            "template-version", "clarifications-version", "pipeline-dir");
    private Main() {}
    record Settings(URI jira, String jiraHost, String start, String end, String templateVersion,
                    String clarificationsVersion, Path pipelineDir, Path trustedPipelineDir) {}
    @FunctionalInterface interface OrchestratorFactory {
        SyncOrchestrator create(Config config, Settings settings);
    }

    public static void main(String[] args) {
        RunResult result = runResult(args);
        Outcome outcome = result.outcome();
        System.out.println(new SafeReporter().report(outcome));
        if (result.retrievedAt() != null) System.out.println("Retrieved (UTC): " + result.retrievedAt());
        if (outcome == Outcome.PREVIEW_READY) System.out.print(result.preview());
        if (outcome != Outcome.PREVIEW_READY && outcome != Outcome.NO_OP_UNCHANGED
                && outcome != Outcome.NO_OP_EMPTY_REPO && outcome != Outcome.NO_OP_NO_TARGET_DOCS) {
            System.exit(1);
        }
    }

    static Outcome run(String[] args) {
        return runResult(args).outcome();
    }

    static RunResult runResult(String[] args) {
        return runResult(args, Main::createOrchestrator);
    }

    static RunResult runResult(String[] args, OrchestratorFactory factory) {
        try {
            return runResult(args, ExecutionPolicy.fromEnvironment(System::getenv), factory);
        } catch (IllegalArgumentException ex) {
            return blocked();
        }
    }

    static RunResult runResult(String[] args, ExecutionPolicy policy, OrchestratorFactory factory) {
        try {
            Map<String, String> values = new HashMap<>();
            List<String> targets = new ArrayList<>();
            for (int i = 0; i < args.length; i += 2) {
                if (i + 1 >= args.length || !args[i].startsWith("--")) return blocked();
                String key = args[i].substring(2);
                if (!OPTIONS.contains(key)) return blocked();
                if (key.equals("target")) targets.add(args[i + 1]);
                else if (values.putIfAbsent(key, args[i + 1]) != null) return blocked();
            }
            if (values.size() != OPTIONS.size() - 1) return blocked();
            Config config = new Config(values.get("issue"), values.get("repo"),
                    URI.create(values.get("endpoint")), Set.of(values.get("host")), values.get("base"),
                    targets, policy.documents(), Duration.ofMillis(Long.parseLong(values.get("timeout-ms"))),
                    Duration.ofMillis(Long.parseLong(values.get("deadline-ms"))),
                    Duration.ofMillis(Long.parseLong(values.get("backoff-ms"))),
                    Duration.ofMillis(Long.parseLong(values.get("backoff-cap-ms"))), false);
            ConfigValidator validator = new ConfigValidator();
            URI jiraEndpoint = URI.create(values.get("jira-endpoint"));
            if (!policy.permits(config.endpoint(), jiraEndpoint) || !validator.valid(config)
                    || !JiraIssueAdapter.validEndpoint(jiraEndpoint, values.get("jira-host"))
                    || !"server-dc-v2-wiki".equals(values.get("jira-profile"))
                    || !DocumentPlanner.validSettings(values.get("managed-start"), values.get("managed-end"),
                            values.get("template-version"), values.get("clarifications-version"))) return blocked();
            Settings settings = new Settings(jiraEndpoint, values.get("jira-host"), values.get("managed-start"),
                    values.get("managed-end"), values.get("template-version"),
                    values.get("clarifications-version"), Path.of(values.get("pipeline-dir")), policy.pipelineProject());
            if (!new MavenTestCheck(settings.pipelineDir(), settings.trustedPipelineDir(), Clock.systemUTC())
                    .validProject()) return blocked();
            return factory.create(config, settings).execute(config);
        } catch (IllegalArgumentException ex) {
            return blocked();
        }
    }

    private static SyncOrchestrator createOrchestrator(Config config, Settings settings) {
        Clock clock = Clock.systemUTC();
        Credentials credentials = new Credentials();
        HttpRetry retry = retry(new JdkReadTransport(config.timeout(), credentials), clock);
        HttpRetry jiraRetry = retry(new JdkReadTransport(config.timeout(), credentials::jiraReadToken,
                "application/json"), clock);
        DocumentPlanner planner = new DocumentPlanner(settings.start(), settings.end(),
                settings.templateVersion(), settings.clarificationsVersion());
        return new SyncOrchestrator(new ConfigValidator(), new GitHubRepositoryInspector(retry, clock),
                new JiraIssueAdapter(settings.jira(), settings.jiraHost(), jiraRetry, clock, new WikiRenderer()),
                planner, new DocumentGate(planner, new MavenTestCheck(settings.pipelineDir(),
                        settings.trustedPipelineDir(), clock),
                        () -> {
                            List<String> known = new ArrayList<>();
                            credentials.githubReadToken().ifPresent(known::add);
                            credentials.jiraReadToken().ifPresent(known::add);
                            return new Redactor(known);
                        }), clock);
    }

    private static HttpRetry retry(HttpRetry.Transport transport, Clock clock) {
        return new HttpRetry(transport, clock, delay -> Thread.sleep(delay.toMillis()),
                max -> max == 0 ? 0 : ThreadLocalRandom.current().nextLong(max + 1));
    }

    private static RunResult blocked() {
        return new RunResult(Outcome.BLOCKED_VALIDATION, "", null);
    }
}
