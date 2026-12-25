package com.example.docsync;

import static org.junit.jupiter.api.Assertions.*;

import com.example.docsync.Model.Config;
import com.example.docsync.Model.RepositorySnapshot;
import com.example.docsync.Model.Step;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GitHubRepositoryInspectorTest {
    private static final String COMMIT = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String TREE = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    static final String BLOB = "cccccccccccccccccccccccccccccccccccccccc";
    static final String ROOT = "/repos/owner/repo";

    record Reply(int status, String body) {}

    @Test void readsPinnedCompleteTreeAndExistingUtf8Blob() throws Exception {
        Map<String, Reply> replies = normal();
        try (Fixture fixture = new Fixture(replies)) {
            Step<RepositorySnapshot> result = fixture.inspect(CoreTest.valid());
            assertNull(result.failure());
            assertEquals(COMMIT, result.value().commit());
            assertEquals(Map.of("docs/guide.md", "hello"), result.value().documents());
            assertEquals(5, fixture.paths.size());
            assertTrue(fixture.paths.contains(ROOT + "/git/trees/" + TREE + "?recursive=1"));
        }
    }

    @Test void distinguishesNotFoundEmptyAndMissingBaseInNonemptyRepo() throws Exception {
        try (Fixture fixture = new Fixture(Map.of(ROOT, new Reply(404, "{}")))) {
            assertEquals(Outcome.NOT_FOUND, fixture.inspect(CoreTest.valid()).failure());
            assertEquals(1, fixture.paths.size());
        }
        Map<String, Reply> empty = new HashMap<>();
        empty.put(ROOT, new Reply(200, "{\"full_name\":\"owner/repo\"}"));
        empty.put(ROOT + "/git/ref/heads/main", new Reply(404, "{}"));
        empty.put(ROOT + "/git/matching-refs/", new Reply(200, "[]"));
        try (Fixture fixture = new Fixture(empty)) {
            assertEquals(Outcome.NO_OP_EMPTY_REPO, fixture.inspect(CoreTest.valid()).failure());
        }
        empty.put(ROOT + "/git/matching-refs/", new Reply(200, "[{}]"));
        try (Fixture fixture = new Fixture(empty)) {
            assertEquals(Outcome.BLOCKED_REPOSITORY, fixture.inspect(CoreTest.valid()).failure());
        }
        empty.put(ROOT + "/git/matching-refs/", new Reply(409, "{}"));
        try (Fixture fixture = new Fixture(empty)) {
            assertEquals(Outcome.TRANSPORT_FAILED, fixture.inspect(CoreTest.valid()).failure());
        }
        empty.put(ROOT + "/git/matching-refs/", new Reply(200, "[{\"ref\":\"refs/pull/1/head\"}]"));
        try (Fixture fixture = new Fixture(empty)) {
            assertEquals(Outcome.BLOCKED_REPOSITORY, fixture.inspect(CoreTest.valid()).failure());
        }
    }

    @Test void blocksTruncationPartialTargetsUnsafeBlobsAndInvalidText() throws Exception {
        Map<String, Reply> replies = normal();
        replies.put(treePath(), new Reply(200, "{\"sha\":\"" + TREE + "\",\"truncated\":true,\"tree\":[]}"));
        try (Fixture fixture = new Fixture(replies)) {
            assertEquals(Outcome.BLOCKED_REPOSITORY, fixture.inspect(CoreTest.valid()).failure());
        }
        replies = normal();
        Config partial = CoreTest.config("ABC-1", "owner/repo", "https://api.example.test",
                List.of("docs/guide.md", "docs/missing.md"), false);
        try (Fixture fixture = new Fixture(replies)) {
            assertEquals(Outcome.BLOCKED_REPOSITORY, fixture.inspect(partial).failure());
        }
        replies = normal();
        replies.put(treePath(), new Reply(200, tree("docs/guide.md", "120000", 5)));
        try (Fixture fixture = new Fixture(replies)) {
            assertEquals(Outcome.BLOCKED_REPOSITORY, fixture.inspect(CoreTest.valid()).failure());
        }
        replies = normal();
        replies.put(treePath(), new Reply(200, tree("docs/guide.md", "100644", 1)));
        replies.put(ROOT + "/git/blobs/" + BLOB, new Reply(200, blob(new byte[]{(byte) 0xff})));
        try (Fixture fixture = new Fixture(replies)) {
            assertEquals(Outcome.BLOCKED_REPOSITORY, fixture.inspect(CoreTest.valid()).failure());
        }
        replies = normal();
        replies.put(treePath(), new Reply(200, tree("docs/GUIDE.md", "100644", 5)));
        try (Fixture fixture = new Fixture(replies)) {
            assertEquals(Outcome.BLOCKED_REPOSITORY, fixture.inspect(CoreTest.valid()).failure());
        }
    }

    @Test void allMissingTargetsAreNoOpButBlobFailuresAreNot() throws Exception {
        Map<String, Reply> replies = normal();
        replies.put(treePath(), new Reply(200, "{\"sha\":\"" + TREE + "\",\"truncated\":false,\"tree\":[]}"));
        try (Fixture fixture = new Fixture(replies)) {
            assertEquals(Outcome.NO_OP_NO_TARGET_DOCS, fixture.inspect(CoreTest.valid()).failure());
        }

        replies = normal();
        replies.put(ROOT + "/git/blobs/" + BLOB, new Reply(404, "{}"));
        try (Fixture fixture = new Fixture(replies)) {
            assertEquals(Outcome.BLOCKED_REPOSITORY, fixture.inspect(CoreTest.valid()).failure());
        }
    }

    @Test void symlinkAndCaseAmbiguousAncestorsNeverBecomeNoOps() throws Exception {
        for (String parent : List.of("docs", "DOCS")) {
            Map<String, Reply> replies = normal();
            replies.put(treePath(), new Reply(200, tree(parent, "120000", 5)));
            try (Fixture fixture = new Fixture(replies)) {
                assertEquals(Outcome.BLOCKED_REPOSITORY, fixture.inspect(CoreTest.valid()).failure());
            }
            Map<String, Reply> inconsistent = normal();
            inconsistent.put(treePath(), new Reply(200, "{\"sha\":\"" + TREE
                    + "\",\"truncated\":false,\"tree\":[{\"path\":\"docs/other.md\",\"mode\":\"100644\","
                    + "\"type\":\"blob\",\"sha\":\"" + BLOB + "\",\"size\":5}]}"));
            try (Fixture fixture = new Fixture(inconsistent)) {
                assertEquals(Outcome.BLOCKED_REPOSITORY, fixture.inspect(CoreTest.valid()).failure());
            }
        }
    }

    @Test void hidden403IsNotFoundAndNeverRetried() throws Exception {
        try (Fixture fixture = new Fixture(Map.of(ROOT, new Reply(403, "{}")))) {
            assertEquals(Outcome.NOT_FOUND, fixture.inspect(CoreTest.valid()).failure());
            assertEquals(1, fixture.paths.size());
        }
    }

    @Test void malformedMetadataAndDuplicateTreeKeysBlock() throws Exception {
        Map<String, Reply> replies = normal();
        replies.put(ROOT, new Reply(200, "{}"));
        try (Fixture fixture = new Fixture(replies)) {
            assertEquals(Outcome.BLOCKED_REPOSITORY, fixture.inspect(CoreTest.valid()).failure());
        }
        replies = normal();
        replies.put(treePath(), new Reply(200, "{\"sha\":\"" + TREE
                + "\",\"truncated\":true,\"truncated\":false,\"tree\":[]}"));
        try (Fixture fixture = new Fixture(replies)) {
            assertEquals(Outcome.BLOCKED_REPOSITORY, fixture.inspect(CoreTest.valid()).failure());
        }
    }

    static Map<String, Reply> normal() {
        Map<String, Reply> replies = new HashMap<>();
        replies.put(ROOT, new Reply(200, "{\"full_name\":\"owner/repo\"}"));
        replies.put(ROOT + "/git/ref/heads/main", new Reply(200, "{\"ref\":\"refs/heads/main\",\"object\":{\"type\":\"commit\",\"sha\":\"" + COMMIT + "\"}}"));
        replies.put(ROOT + "/git/commits/" + COMMIT, new Reply(200, "{\"sha\":\"" + COMMIT + "\",\"tree\":{\"sha\":\"" + TREE + "\"}}"));
        replies.put(treePath(), new Reply(200, tree("docs/guide.md", "100644", 5)));
        replies.put(ROOT + "/git/blobs/" + BLOB, new Reply(200, blob("hello".getBytes(StandardCharsets.UTF_8))));
        return replies;
    }

    static String treePath() { return ROOT + "/git/trees/" + TREE + "?recursive=1"; }
    static String tree(String path, String mode, int size) {
        String parent = path.contains("/") ? "{\"path\":\"" + path.substring(0, path.indexOf('/'))
                + "\",\"mode\":\"040000\",\"type\":\"tree\",\"sha\":\"" + TREE + "\"}," : "";
        return "{\"sha\":\"" + TREE + "\",\"truncated\":false,\"tree\":[" + parent
                + "{\"path\":\"" + path + "\",\"mode\":\"" + mode
                + "\",\"type\":\"blob\",\"sha\":\"" + BLOB + "\",\"size\":" + size + "}]}";
    }
    static String blob(byte[] bytes) {
        return "{\"sha\":\"" + BLOB + "\",\"encoding\":\"base64\",\"content\":\"" + Base64.getEncoder().encodeToString(bytes) + "\"}";
    }

    static final class Fixture implements AutoCloseable {
        final HttpServer server;
        final List<String> paths = new ArrayList<>();
        final GitHubRepositoryInspector inspector;

        Fixture(Map<String, Reply> replies) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                if (!exchange.getRequestMethod().equals("GET")) throw new AssertionError("Unexpected write");
                String path = exchange.getRequestURI().toString();
                paths.add(path);
                Reply reply = replies.getOrDefault(path, new Reply(404, "{}"));
                byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(reply.status(), body.length);
                try (var output = exchange.getResponseBody()) { output.write(body); }
            });
            server.start();
            HttpClient client = HttpClient.newHttpClient();
            Clock clock = Clock.systemUTC();
            HttpRetry.Transport transport = (uri, timeout) -> {
                URI local = URI.create("http://127.0.0.1:" + server.getAddress().getPort()
                        + uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery()));
                HttpResponse<byte[]> response = client.send(HttpRequest.newBuilder(local).timeout(timeout).GET().build(),
                        HttpResponse.BodyHandlers.ofByteArray());
                return new HttpRetry.Response(response.statusCode(), response.body(),
                        response.headers().firstValue("Retry-After").orElse(null),
                        !response.headers().allValues("Link").isEmpty());
            };
            inspector = new GitHubRepositoryInspector(new HttpRetry(transport, clock,
                    delay -> Thread.sleep(delay.toMillis()), max -> 0), clock);
        }
        Step<RepositorySnapshot> inspect(Config config) { return inspector.inspect(config); }
        @Override public void close() { server.stop(0); }
    }
}
