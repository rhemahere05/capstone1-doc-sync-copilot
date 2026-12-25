package com.example.docsync;

import com.example.docsync.Model.Config;
import com.example.docsync.Model.IssueSnapshot;
import com.example.docsync.Model.Plan;
import com.example.docsync.Model.RepositorySnapshot;
import com.example.docsync.Model.Step;
import com.example.docsync.Model.RunResult;
import com.example.docsync.Ports.IssueSource;
import com.example.docsync.Ports.Planner;
import com.example.docsync.Ports.RepositoryInspector;
import com.example.docsync.Ports.ValidationGate;
import java.time.Clock;
import java.time.Instant;

public final class SyncOrchestrator {
    private final Redactor redactor = new Redactor(java.util.List.of());
    private final ConfigValidator validator;
    private final RepositoryInspector repositories;
    private final IssueSource issues;
    private final Planner planner;
    private final ValidationGate gate;
    private final Clock clock;

    public SyncOrchestrator(ConfigValidator validator, RepositoryInspector repositories,
                            IssueSource issues, Planner planner, ValidationGate gate) {
        this(validator, repositories, issues, planner, gate, Clock.systemUTC());
    }

    public SyncOrchestrator(ConfigValidator validator, RepositoryInspector repositories,
                            IssueSource issues, Planner planner, ValidationGate gate, Clock clock) {
        this.validator = validator;
        this.repositories = repositories;
        this.issues = issues;
        this.planner = planner;
        this.gate = gate;
        this.clock = clock;
    }

    public Outcome run(Config config) {
        return execute(config).outcome();
    }

    public RunResult execute(Config config) {
        if (!validator.valid(config)) return result(Outcome.BLOCKED_VALIDATION);
        Instant deadline = clock.instant().plus(config.deadline());
        Step<RepositorySnapshot> repo = repositories.inspect(config, deadline);
        if (repo.failure() != null) return result(repo.failure());
        if (!clock.instant().isBefore(deadline)) return result(Outcome.RETRY_EXHAUSTED);
        if (repo.value().documents().values().stream().anyMatch(redactor::isUnsafe)) {
            return result(Outcome.BLOCKED_VALIDATION);
        }
        Step<IssueSnapshot> issue = issues.read(config, deadline);
        if (issue.failure() != null) return result(issue.failure());
        if (!clock.instant().isBefore(deadline)) return result(Outcome.RETRY_EXHAUSTED);
        if (redactor.isUnsafe(issue.value().content())) return result(Outcome.BLOCKED_VALIDATION);
        Step<Plan> plan = planner.plan(repo.value(), issue.value());
        if (plan.failure() != null) return result(plan.failure());
        if (plan.value().documents().values().stream().anyMatch(redactor::isUnsafe)) {
            return result(Outcome.BLOCKED_VALIDATION);
        }
        if (!clock.instant().isBefore(deadline)) return result(Outcome.RETRY_EXHAUSTED);
        if (!plan.value().changed()) return new RunResult(Outcome.NO_OP_UNCHANGED, "", issue.value().retrievedAt());
        if (!gate.validate(config, plan.value(), repo.value(), issue.value(), deadline)) {
            return result(Outcome.BLOCKED_VALIDATION);
        }
        if (!clock.instant().isBefore(deadline)) return result(Outcome.RETRY_EXHAUSTED);
        if (config.delivery()) return result(Outcome.DELIVERY_BLOCKED);
        try {
            String preview = PreviewDiff.render(repo.value().documents(), plan.value().documents());
            if (redactor.isUnsafe(preview)) return result(Outcome.BLOCKED_VALIDATION);
            return new RunResult(Outcome.PREVIEW_READY, preview, issue.value().retrievedAt());
        } catch (IllegalArgumentException ex) {
            return result(Outcome.BLOCKED_VALIDATION);
        }
    }

    private RunResult result(Outcome outcome) {
        return new RunResult(outcome, "", null);
    }
}
