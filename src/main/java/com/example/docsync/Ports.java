package com.example.docsync;

import com.example.docsync.Model.Config;
import com.example.docsync.Model.IssueSnapshot;
import com.example.docsync.Model.Plan;
import com.example.docsync.Model.RepositorySnapshot;
import com.example.docsync.Model.Step;

public final class Ports {
    private Ports() {}

    @FunctionalInterface public interface RepositoryInspector {
        Step<RepositorySnapshot> inspect(Config config);
    }
    @FunctionalInterface public interface IssueSource {
        Step<IssueSnapshot> read(Config config);
    }
    @FunctionalInterface public interface Planner {
        Step<Plan> plan(RepositorySnapshot repository, IssueSnapshot issue);
    }
    @FunctionalInterface public interface ValidationGate {
        boolean validate(Config config, Plan plan);
    }
    @FunctionalInterface public interface Publisher {
        Outcome publish(Config config, Plan plan);
    }
}
