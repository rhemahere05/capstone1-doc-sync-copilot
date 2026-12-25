package com.example.docsync;

import com.example.docsync.Model.Config;
import com.example.docsync.Model.RepositorySnapshot;
import com.example.docsync.Model.Step;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.core.JsonFactory;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class GitHubRepositoryInspector implements Ports.RepositoryInspector {
    private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final int MAX_DOCUMENT_BYTES = 500_000;
    private final HttpRetry http;
    private final Clock clock;

    public GitHubRepositoryInspector(HttpRetry http, Clock clock) {
        this.http = http;
        this.clock = clock;
    }

    @Override public Step<RepositorySnapshot> inspect(Config config) {
        if (!new ConfigValidator().valid(config)) return Step.stop(Outcome.BLOCKED_VALIDATION);
        return inspect(config, clock.instant().plus(config.deadline()));
    }

    @Override public Step<RepositorySnapshot> inspect(Config config, Instant deadline) {
        if (!new ConfigValidator().valid(config)) return Step.stop(Outcome.BLOCKED_VALIDATION);
        String root = config.endpoint().toString().replaceAll("/$", "") + "/repos/" + config.repository();
        Step<JsonNode> metadata = json(config, URI.create(root), deadline, Outcome.NOT_FOUND);
        if (metadata.failure() != null) return Step.stop(metadata.failure());
        if (!metadata.value().isObject()
                || !config.repository().equalsIgnoreCase(metadata.value().path("full_name").asText())) {
            return Step.stop(Outcome.BLOCKED_REPOSITORY);
        }
        String branch = encodePath(config.base());
        Step<HttpRetry.Response> rawRef = http.get(URI.create(root + "/git/ref/heads/" + branch),
                config.timeout(), config.backoff(), config.backoffCap(), deadline);
        if (rawRef.failure() != null) return Step.stop(rawRef.failure());
        if (rawRef.value().status() == 404) return missingBase(config, root, deadline);
        Step<JsonNode> ref = parse(rawRef.value());
        if (ref.failure() != null) return Step.stop(ref.failure());
        if (!("refs/heads/" + config.base()).equals(ref.value().path("ref").asText())
                || !"commit".equals(ref.value().path("object").path("type").asText())) {
            return Step.stop(Outcome.BLOCKED_REPOSITORY);
        }
        String sha = ref.value().path("object").path("sha").asText("");
        if (!sha.matches("[0-9a-fA-F]{40}")) return Step.stop(Outcome.BLOCKED_REPOSITORY);
        Step<JsonNode> commit = json(config, URI.create(root + "/git/commits/" + sha),
                deadline, Outcome.BLOCKED_REPOSITORY);
        if (commit.failure() != null) return Step.stop(commit.failure());
        if (!sha.equalsIgnoreCase(commit.value().path("sha").asText())) return Step.stop(Outcome.BLOCKED_REPOSITORY);
        String treeSha = commit.value().path("tree").path("sha").asText("");
        if (!treeSha.matches("[0-9a-fA-F]{40}")) return Step.stop(Outcome.BLOCKED_REPOSITORY);
        Step<JsonNode> tree = json(config, URI.create(root + "/git/trees/" + treeSha + "?recursive=1"),
                deadline, Outcome.BLOCKED_REPOSITORY);
        if (tree.failure() != null) return Step.stop(tree.failure());
        if (!treeSha.equalsIgnoreCase(tree.value().path("sha").asText())
                || !tree.value().path("truncated").isBoolean() || tree.value().path("truncated").asBoolean()
                || !tree.value().path("tree").isArray()) return Step.stop(Outcome.BLOCKED_REPOSITORY);

        Map<String, JsonNode> entries = new HashMap<>();
        Set<String> normalized = new HashSet<>();
        for (JsonNode entry : tree.value().path("tree")) {
            String path = entry.path("path").asText("");
            if (path.isEmpty() || path.startsWith("/") || path.contains("\\") || path.contains("//")
                    || java.util.Arrays.stream(path.split("/")).anyMatch(p -> p.equals(".") || p.equals(".."))
                    || !normalized.add(path.toLowerCase(Locale.ROOT))) {
                return Step.stop(Outcome.BLOCKED_REPOSITORY);
            }
            entries.put(path, entry);
        }
        for (String path : entries.keySet()) {
            int slash = path.indexOf('/');
            while (slash >= 0) {
                JsonNode parent = entries.get(path.substring(0, slash));
                if (parent == null || !"tree".equals(parent.path("type").asText())
                        || !"040000".equals(parent.path("mode").asText())) {
                    return Step.stop(Outcome.BLOCKED_REPOSITORY);
                }
                slash = path.indexOf('/', slash + 1);
            }
        }
        for (String target : config.targets()) {
            if (!entries.containsKey(target) && normalized.contains(target.toLowerCase(Locale.ROOT))) {
                return Step.stop(Outcome.BLOCKED_REPOSITORY);
            }
            int slash = target.indexOf('/');
            while (slash >= 0) {
                String ancestor = target.substring(0, slash);
                JsonNode parent = entries.get(ancestor);
                if ((parent == null && normalized.contains(ancestor.toLowerCase(Locale.ROOT)))
                        || (parent != null && (!"tree".equals(parent.path("type").asText())
                        || !"040000".equals(parent.path("mode").asText())))) {
                    return Step.stop(Outcome.BLOCKED_REPOSITORY);
                }
                slash = target.indexOf('/', slash + 1);
            }
        }
        long found = config.targets().stream().filter(entries::containsKey).count();
        if (found == 0) return Step.stop(Outcome.NO_OP_NO_TARGET_DOCS);
        if (found != config.targets().size()) return Step.stop(Outcome.BLOCKED_REPOSITORY);
        Map<String, String> docs = new HashMap<>();
        for (String target : config.targets()) {
            JsonNode entry = entries.get(target);
            String blob = entry.path("sha").asText("");
            if (!"blob".equals(entry.path("type").asText())
                    || !Set.of("100644", "100755").contains(entry.path("mode").asText())
                    || !blob.matches("[0-9a-fA-F]{40}")
                    || !entry.path("size").isIntegralNumber() || !entry.path("size").canConvertToInt()
                    || entry.path("size").asInt() < 0 || entry.path("size").asInt() > MAX_DOCUMENT_BYTES) {
                return Step.stop(Outcome.BLOCKED_REPOSITORY);
            }
            Step<JsonNode> payload = json(config, URI.create(root + "/git/blobs/" + blob),
                    deadline, Outcome.BLOCKED_REPOSITORY);
            if (payload.failure() != null) return Step.stop(payload.failure());
            if (!blob.equalsIgnoreCase(payload.value().path("sha").asText())
                    || !"base64".equals(payload.value().path("encoding").asText())
                    || !payload.value().path("content").isTextual()) return Step.stop(Outcome.BLOCKED_REPOSITORY);
            try {
                String encoded = payload.value().path("content").asText().replace("\n", "").replace("\r", "");
                byte[] bytes = Base64.getDecoder().decode(encoded);
                if (bytes.length > MAX_DOCUMENT_BYTES || bytes.length != entry.path("size").asInt()) {
                    return Step.stop(Outcome.BLOCKED_REPOSITORY);
                }
                String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
                if (text.indexOf('\0') >= 0) return Step.stop(Outcome.BLOCKED_REPOSITORY);
                docs.put(target, text);
            } catch (IllegalArgumentException | CharacterCodingException ex) {
                return Step.stop(Outcome.BLOCKED_REPOSITORY);
            }
        }
        return Step.success(new RepositorySnapshot(sha, docs));
    }

    private Step<JsonNode> json(Config config, URI uri, Instant deadline, Outcome missing) {
        Step<HttpRetry.Response> response = http.get(uri, config.timeout(), config.backoff(),
                config.backoffCap(), deadline);
        if (response.failure() != null) return Step.stop(response.failure());
        if (response.value().status() == 404) return Step.stop(missing);
        return parse(response.value());
    }

    private Step<JsonNode> parse(HttpRetry.Response response) {
        try {
            JsonNode node = JSON.readTree(response.body());
            return node == null ? Step.stop(Outcome.BLOCKED_REPOSITORY) : Step.success(node);
        } catch (java.io.IOException ex) {
            return Step.stop(Outcome.BLOCKED_REPOSITORY);
        }
    }

    private Step<RepositorySnapshot> missingBase(Config config, String root, Instant deadline) {
        {
            Step<HttpRetry.Response> refs = http.get(URI.create(root + "/git/matching-refs/"),
                    config.timeout(), config.backoff(), config.backoffCap(), deadline);
            if (refs.failure() != null) return Step.stop(refs.failure());
            if (refs.value().status() != 200 || refs.value().hasLink()) return Step.stop(Outcome.BLOCKED_REPOSITORY);
            Step<JsonNode> parsed = parse(refs.value());
            if (parsed.failure() != null || !parsed.value().isArray() || !parsed.value().isEmpty()) {
                return Step.stop(Outcome.BLOCKED_REPOSITORY);
            }
        }
        return Step.stop(Outcome.NO_OP_EMPTY_REPO);
    }

    private String encodePath(String path) {
        StringBuilder encoded = new StringBuilder();
        for (String part : path.split("/")) {
            if (!encoded.isEmpty()) encoded.append('/');
            encoded.append(URLEncoder.encode(part, StandardCharsets.UTF_8));
        }
        return encoded.toString();
    }
}
