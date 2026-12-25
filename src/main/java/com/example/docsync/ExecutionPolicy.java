package com.example.docsync;

import java.net.URI;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

record ExecutionPolicy(URI githubOrigin, URI jiraOrigin, Set<String> documents, Path pipelineProject) {
    ExecutionPolicy {
        documents = Set.copyOf(documents);
    }

    static ExecutionPolicy fromEnvironment(Function<String, String> environment) {
        String github = environment.apply("DOCSYNC_TRUSTED_GITHUB_ORIGIN");
        String jira = environment.apply("DOCSYNC_TRUSTED_JIRA_ORIGIN");
        String paths = environment.apply("DOCSYNC_TRUSTED_DOCUMENT_PATHS");
        String project = environment.apply("DOCSYNC_TRUSTED_PIPELINE_PROJECT");
        if (github == null || jira == null || paths == null || project == null || project.isBlank()) {
            throw new IllegalArgumentException("Missing trusted policy");
        }
        Set<String> documents = Arrays.stream(paths.split(",", -1)).collect(Collectors.toSet());
        if (documents.isEmpty() || documents.contains("")) throw new IllegalArgumentException("Invalid policy");
        return new ExecutionPolicy(URI.create(github), URI.create(jira), documents, Path.of(project));
    }

    boolean permits(URI github, URI jira) {
        return sameOrigin(githubOrigin, github) && sameOrigin(jiraOrigin, jira);
    }

    private boolean sameOrigin(URI trusted, URI actual) {
        return origin(trusted) && origin(actual) && trusted.getHost().equalsIgnoreCase(actual.getHost())
                && port(trusted) == port(actual);
    }

    private boolean origin(URI uri) {
        return uri != null && "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                && uri.getRawUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null
                && (uri.getRawPath() == null || uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))
                && uri.getPort() <= 65535;
    }

    private int port(URI uri) {
        return uri.getPort() == -1 ? 443 : uri.getPort();
    }
}
