package com.example.docsync;

import com.example.docsync.Model.Config;
import com.example.docsync.Model.IssueSnapshot;
import com.example.docsync.Model.Plan;
import com.example.docsync.Model.RepositorySnapshot;
import com.example.docsync.Model.Step;
import java.time.Instant;

public final class Ports {
    private Ports() {}

    @FunctionalInterface public interface RepositoryInspector {
        Step<RepositorySnapshot> inspect(Config config);
        default Step<RepositorySnapshot> inspect(Config config, Instant deadline) { return inspect(config); }
    }
    @FunctionalInterface public interface IssueSource {
        Step<IssueSnapshot> read(Config config);
        default Step<IssueSnapshot> read(Config config, Instant deadline) { return read(config); }
    }
    @FunctionalInterface public interface Planner {
        Step<Plan> plan(RepositorySnapshot repository, IssueSnapshot issue);
    }
    @FunctionalInterface public interface ValidationGate {
        boolean validate(Config config, Plan plan);
        default boolean validate(Config config, Plan plan, RepositorySnapshot original,
                                 IssueSnapshot source, Instant deadline) {
            return validate(config, plan);
        }
    }
    @FunctionalInterface public interface Publisher {
        Outcome publish(Config config, Plan plan);
    }
}
