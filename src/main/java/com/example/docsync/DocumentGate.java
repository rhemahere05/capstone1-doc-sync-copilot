package com.example.docsync;

import com.example.docsync.Model.Config;
import com.example.docsync.Model.IssueSnapshot;
import com.example.docsync.Model.Plan;
import com.example.docsync.Model.RepositorySnapshot;
import com.example.docsync.Model.Step;
import java.time.Instant;
import java.util.HashSet;
import java.util.function.Supplier;

public final class DocumentGate implements Ports.ValidationGate {
    @FunctionalInterface public interface TestCheck {
        boolean run(Instant deadline);
    }
    private final DocumentPlanner planner;
    private final TestCheck tests;
    private final Supplier<Redactor> redactor;

    public DocumentGate(DocumentPlanner planner, TestCheck tests, Redactor redactor) {
        this(planner, tests, () -> redactor);
    }

    public DocumentGate(DocumentPlanner planner, TestCheck tests, Supplier<Redactor> redactor) {
        this.planner = planner;
        this.tests = tests;
        this.redactor = redactor;
    }

    @Override public boolean validate(Config config, Plan plan) {
        return false;
    }

    @Override public boolean validate(Config config, Plan plan, RepositorySnapshot original,
                                      IssueSnapshot source, Instant deadline) {
        Redactor outputSafety = redactor.get();
        if (!new ConfigValidator().valid(config)
                || !original.documents().keySet().equals(new HashSet<>(config.targets()))
                || !plan.documents().keySet().equals(original.documents().keySet())
                || original.documents().keySet().stream().anyMatch(outputSafety::isUnsafe)
                || original.documents().values().stream().anyMatch(outputSafety::isUnsafe)
                || plan.documents().values().stream().anyMatch(outputSafety::isUnsafe)
                || outputSafety.isUnsafe(source.content()) || outputSafety.isUnsafe(source.summary())
                || outputSafety.isUnsafe(source.source().toASCIIString())
                || outputSafety.isUnsafe(source.updated())) return false;
        Step<Plan> expected = planner.plan(original, source);
        if (expected.failure() != null || !expected.value().equals(plan) || !plan.changed()) return false;
        return tests.run(deadline);
    }
}
