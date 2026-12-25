package com.example.docsync;

import com.example.docsync.Model.Config;
import com.example.docsync.Model.IssueSnapshot;
import com.example.docsync.Model.Plan;
import com.example.docsync.Model.RepositorySnapshot;
import com.example.docsync.Model.Step;
import com.example.docsync.Ports.IssueSource;
import com.example.docsync.Ports.Planner;
import com.example.docsync.Ports.RepositoryInspector;
import com.example.docsync.Ports.ValidationGate;

public final class SyncOrchestrator {
    private final Redactor redactor = new Redactor(java.util.List.of());
    private final ConfigValidator validator;
    private final RepositoryInspector repositories;
    private final IssueSource issues;
    private final Planner planner;
    private final ValidationGate gate;

    public SyncOrchestrator(ConfigValidator validator, RepositoryInspector repositories,
                            IssueSource issues, Planner planner, ValidationGate gate) {
        this.validator = validator;
        this.repositories = repositories;
        this.issues = issues;
        this.planner = planner;
        this.gate = gate;
    }

    public Outcome run(Config config) {
        if (!validator.valid(config)) return Outcome.BLOCKED_VALIDATION;
        Step<RepositorySnapshot> repo = repositories.inspect(config);
        if (repo.failure() != null) return repo.failure();
        if (repo.value().documents().values().stream().anyMatch(redactor::isUnsafe)) {
            return Outcome.BLOCKED_VALIDATION;
        }
        Step<IssueSnapshot> issue = issues.read(config);
        if (issue.failure() != null) return issue.failure();
        if (redactor.isUnsafe(issue.value().content())) return Outcome.BLOCKED_VALIDATION;
        Step<Plan> plan = planner.plan(repo.value(), issue.value());
        if (plan.failure() != null) return plan.failure();
        if (plan.value().documents().values().stream().anyMatch(redactor::isUnsafe)) {
            return Outcome.BLOCKED_VALIDATION;
        }
        if (!plan.value().changed()) return Outcome.NO_OP_UNCHANGED;
        if (!gate.validate(config, plan.value())) return Outcome.BLOCKED_VALIDATION;
        return config.delivery() ? Outcome.DELIVERY_BLOCKED : Outcome.PREVIEW_READY;
    }
}
