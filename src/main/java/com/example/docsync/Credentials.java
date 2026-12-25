package com.example.docsync;

import java.util.Optional;
import java.util.function.Function;

public final class Credentials {
    private final Function<String, String> environment;

    public Credentials() {
        this(System::getenv);
    }

    public Credentials(Function<String, String> environment) {
        this.environment = environment;
    }

    public Optional<String> githubReadToken() {
        return read("DOCSYNC_GITHUB_READ_TOKEN");
    }

    public Optional<String> jiraReadToken() {
        return read("DOCSYNC_JIRA_READ_TOKEN");
    }

    private Optional<String> read(String name) {
        return Optional.ofNullable(environment.apply(name))
                .filter(value -> !value.isEmpty()
                        && value.chars().allMatch(ch -> ch >= 33 && ch <= 126));
    }
}
