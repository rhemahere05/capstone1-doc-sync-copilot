package com.example.docsync;

import com.example.docsync.Model.Config;
import com.example.docsync.Model.IssueSnapshot;
import com.example.docsync.Model.Step;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class JiraIssueAdapter implements Ports.IssueSource {
    private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final URI endpoint;
    private final String approvedHost;
    private final HttpRetry http;
    private final Clock clock;
    private final WikiRenderer renderer;
    private final Redactor redactor = new Redactor(List.of());

    public JiraIssueAdapter(URI endpoint, String approvedHost, HttpRetry http, Clock clock, WikiRenderer renderer) {
        this.endpoint = endpoint;
        this.approvedHost = approvedHost;
        this.http = http;
        this.clock = clock;
        this.renderer = renderer;
    }

    public static boolean validEndpoint(URI endpoint, String host) {
        return endpoint != null && host != null && "https".equalsIgnoreCase(endpoint.getScheme())
                && endpoint.getHost() != null && endpoint.getHost().equalsIgnoreCase(host)
                && endpoint.getRawUserInfo() == null && endpoint.getRawQuery() == null
                && endpoint.getRawFragment() == null
                && (endpoint.getRawPath() == null || endpoint.getRawPath().isEmpty()
                    || endpoint.getRawPath().equals("/"));
    }

    @Override public Step<IssueSnapshot> read(Config config) {
        if (!new ConfigValidator().valid(config) || !validEndpoint(endpoint, approvedHost)) {
            return Step.stop(Outcome.BLOCKED_VALIDATION);
        }
        return read(config, clock.instant().plus(config.deadline()));
    }

    @Override public Step<IssueSnapshot> read(Config config, Instant deadline) {
        if (!new ConfigValidator().valid(config) || !validEndpoint(endpoint, approvedHost)) {
            return Step.stop(Outcome.BLOCKED_VALIDATION);
        }
        String origin = endpoint.toString().replaceAll("/$", "");
        URI request = URI.create(origin + "/rest/api/2/issue/" + config.issue()
                + "?fields=summary,description,updated");
        Step<HttpRetry.Response> response = http.get(request, config.timeout(), config.backoff(),
                config.backoffCap(), deadline);
        if (response.failure() != null) return Step.stop(response.failure());
        if (response.value().status() == 404) return Step.stop(Outcome.NOT_FOUND);
        try {
            JsonNode root = JSON.readTree(response.value().body());
            if (root == null || !root.isObject() || !config.issue().equals(root.path("key").asText())
                    || !root.path("fields").isObject()) return Step.stop(Outcome.BLOCKED_SOURCE);
            JsonNode fields = root.path("fields");
            JsonNode summary = fields.path("summary");
            JsonNode description = fields.path("description");
            JsonNode updated = fields.path("updated");
            if (!summary.isTextual() || summary.asText().isBlank() || summary.asText().length() > 2_000
                    || summary.asText().contains("\n") || summary.asText().contains("\r")
                    || !description.isTextual() || description.asText().isBlank()
                    || (!updated.isMissingNode() && !updated.isNull()
                        && (!updated.isTextual() || !updated.asText().matches("[0-9TZ:.+\\-]{10,40}")))
                    || redactor.isUnsafe(summary.asText()) || redactor.isUnsafe(description.asText())
                    || (!updated.isMissingNode() && !updated.isNull() && redactor.isUnsafe(updated.asText()))) {
                return Step.stop(Outcome.BLOCKED_SOURCE);
            }
            String renderedSummary = renderer.render(summary.asText()).stripTrailing();
            String rendered = renderer.render(description.asText());
            return Step.success(new IssueSnapshot(config.issue(), rendered, renderedSummary,
                    URI.create(origin + "/browse/" + config.issue()), clock.instant(),
                    updated.isMissingNode() || updated.isNull() ? "" : updated.asText()));
        } catch (IOException | IllegalArgumentException ex) {
            return Step.stop(Outcome.BLOCKED_SOURCE);
        }
    }

    public Step<Boolean> hasDrift(Config config, IssueSnapshot previous, Instant deadline) {
        Step<IssueSnapshot> current = read(config, deadline);
        if (current.failure() != null) return Step.stop(current.failure());
        IssueSnapshot now = current.value();
        return Step.success(!Objects.equals(previous.key(), now.key())
                || !Objects.equals(previous.content(), now.content())
                || !Objects.equals(previous.summary(), now.summary())
                || !Objects.equals(previous.source(), now.source())
                || !Objects.equals(previous.updated(), now.updated()));
    }
}
