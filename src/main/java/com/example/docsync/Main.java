package com.example.docsync;

import com.example.docsync.Model.Config;
import com.example.docsync.Model.Step;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

public final class Main {
    private static final Set<String> OPTIONS = Set.of("issue", "repo", "endpoint", "host", "base",
            "target", "timeout-ms", "deadline-ms", "backoff-ms", "backoff-cap-ms");
    private Main() {}

    public static void main(String[] args) {
        Outcome outcome = run(args);
        System.out.println(new SafeReporter().report(outcome));
        if (outcome != Outcome.PREVIEW_READY && outcome != Outcome.NO_OP_UNCHANGED
                && outcome != Outcome.NO_OP_EMPTY_REPO && outcome != Outcome.NO_OP_NO_TARGET_DOCS) {
            System.exit(1);
        }
    }

    static Outcome run(String[] args) {
        try {
            Map<String, String> values = new HashMap<>();
            List<String> targets = new ArrayList<>();
            for (int i = 0; i < args.length; i += 2) {
                if (i + 1 >= args.length || !args[i].startsWith("--")) return Outcome.BLOCKED_VALIDATION;
                String key = args[i].substring(2);
                if (!OPTIONS.contains(key)) return Outcome.BLOCKED_VALIDATION;
                if (key.equals("target")) targets.add(args[i + 1]);
                else if (values.putIfAbsent(key, args[i + 1]) != null) return Outcome.BLOCKED_VALIDATION;
            }
            if (values.size() != OPTIONS.size() - 1) return Outcome.BLOCKED_VALIDATION;
            Config config = new Config(values.get("issue"), values.get("repo"),
                    URI.create(values.get("endpoint")), Set.of(values.get("host")), values.get("base"),
                    targets, Duration.ofMillis(Long.parseLong(values.get("timeout-ms"))),
                    Duration.ofMillis(Long.parseLong(values.get("deadline-ms"))),
                    Duration.ofMillis(Long.parseLong(values.get("backoff-ms"))),
                    Duration.ofMillis(Long.parseLong(values.get("backoff-cap-ms"))), false);
            ConfigValidator validator = new ConfigValidator();
            if (!validator.valid(config)) return Outcome.BLOCKED_VALIDATION;
            Clock clock = Clock.systemUTC();
            HttpRetry retry = new HttpRetry(new JdkReadTransport(config.timeout(), new Credentials()), clock,
                    delay -> Thread.sleep(delay.toMillis()),
                    max -> max == 0 ? 0 : ThreadLocalRandom.current().nextLong(max + 1));
            SyncOrchestrator orchestrator = new SyncOrchestrator(validator,
                    new GitHubRepositoryInspector(retry, clock), ignored -> Step.stop(Outcome.BLOCKED_SOURCE),
                    (repo, issue) -> Step.stop(Outcome.BLOCKED_SOURCE), (cfg, plan) -> false);
            return orchestrator.run(config);
        } catch (IllegalArgumentException ex) {
            return Outcome.BLOCKED_VALIDATION;
        }
    }
}
