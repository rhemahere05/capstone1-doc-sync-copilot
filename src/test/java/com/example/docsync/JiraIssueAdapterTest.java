package com.example.docsync;

import static org.junit.jupiter.api.Assertions.*;

import com.example.docsync.Model.Config;
import com.example.docsync.Model.IssueSnapshot;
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
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class JiraIssueAdapterTest {
    private static final Instant NOW = Instant.parse("2026-01-02T03:04:05Z");

    static String fixture() throws IOException {
        try (var stream = JiraIssueAdapterTest.class.getResourceAsStream("/jira-server-dc-synthetic.json")) {
            assertNotNull(stream);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test void readsSafeSnapshotAndDetectsDrift() throws Exception {
        try (JiraFixture fixture = new JiraFixture(200, fixture())) {
            Config config = CoreTest.valid();
            Step<IssueSnapshot> result = fixture.adapter.read(config);
            assertNull(result.failure());
            IssueSnapshot issue = result.value();
            assertEquals("EPMEDUAI-3405", issue.key());
            assertEquals(URI.create("https://jira.example.test/browse/EPMEDUAI-3405"), issue.source());
            assertEquals(NOW, issue.retrievedAt());
            assertTrue(issue.content().contains("## Overview"));
            assertTrue(issue.content().contains("**Ready**"));
            assertTrue(issue.content().contains("| --- | --- |"));
            assertTrue(issue.content().contains("[Reference](https://example.test/guide)"));
            assertFalse(fixture.adapter.hasDrift(config, issue, NOW.plusSeconds(10)).value());
            fixture.body = fixture.body.replace("Paper example", "Changed example");
            assertTrue(fixture.adapter.hasDrift(config, issue, NOW.plusSeconds(10)).value());
            assertEquals(3, fixture.calls.get());
            assertTrue(fixture.paths.stream().allMatch(path -> path.equals(
                    "/rest/api/2/issue/EPMEDUAI-3405?fields=summary,description,updated")));
        }
    }

    @Test void missingHiddenAndUnsupportedSourceNeverFabricate() throws Exception {
        for (int status : List.of(403, 404)) {
            try (JiraFixture fixture = new JiraFixture(status, "{}")) {
                assertEquals(Outcome.NOT_FOUND, fixture.adapter.read(CoreTest.valid()).failure());
                assertEquals(1, fixture.calls.get());
            }
            try (JiraFixture fixture = new JiraFixture(200, fixture())) {
                assertEquals(Outcome.BLOCKED_VALIDATION, fixture.adapter.read(null).failure());
                assertEquals(0, fixture.calls.get());
            }
        }
        for (String body : List.of(
                fixture().replace("EPMEDUAI-3405", "OTHER-1"),
                fixture().replace("Synthetic documentation example", ""),
                fixture().replace("An example story for local tests.", "{unknown:payload}"),
                fixture().replace("An example story for local tests.", "password=unsafe-value"),
                fixture().replace("\"description\":", "\"description\": {}, \"duplicate\":"))) {
            try (JiraFixture fixture = new JiraFixture(200, body)) {
                assertEquals(Outcome.BLOCKED_SOURCE, fixture.adapter.read(CoreTest.valid()).failure());
            }
        }
    }

    @Test void rendererEscapesHtmlAndRejectsUnsupportedSemantics() {
        WikiRenderer renderer = new WikiRenderer();
        assertTrue(renderer.render("Visible <script> text").contains("&lt;script&gt;"));
        assertThrows(IllegalArgumentException.class, () -> renderer.render("{unknown:thing}"));
        assertThrows(IllegalArgumentException.class, () -> renderer.render("[label|http://example.test/]"));
        assertThrows(IllegalArgumentException.class, () -> renderer.render("{expand:title=unclosed}"));
        assertThrows(IllegalArgumentException.class, () -> renderer.render("||header||\n|a|b|"));
        assertThrows(IllegalArgumentException.class, () -> renderer.render("+underlined+"));
        assertTrue(renderer.render("A sentence!").contains("sentence\\!"));
        assertTrue(renderer.render("# Parent\n#* Child\n#*# Grandchild")
                .contains("1. Parent\n   - Child\n     1. Grandchild"));
        assertThrows(IllegalArgumentException.class, () -> renderer.render("#* Orphan"));
        assertThrows(IllegalArgumentException.class, () -> renderer.render("# Parent\n** Wrong parent"));
    }

    static final class JiraFixture implements AutoCloseable {
        final HttpServer server;
        final JiraIssueAdapter adapter;
        final AtomicInteger calls = new AtomicInteger();
        final List<String> paths = new ArrayList<>();
        volatile int status;
        volatile String body;

        JiraFixture(int status, String body) throws IOException {
            this.status = status;
            this.body = body;
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                if (!exchange.getRequestMethod().equals("GET")) throw new AssertionError("Unexpected write");
                calls.incrementAndGet();
                paths.add(exchange.getRequestURI().toString());
                byte[] bytes = this.body.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(this.status, bytes.length);
                try (var output = exchange.getResponseBody()) { output.write(bytes); }
            });
            server.start();
            HttpClient client = HttpClient.newHttpClient();
            Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
            HttpRetry.Transport transport = (uri, timeout) -> {
                URI local = URI.create("http://127.0.0.1:" + server.getAddress().getPort()
                        + uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery()));
                HttpResponse<byte[]> response = client.send(HttpRequest.newBuilder(local).timeout(timeout).GET().build(),
                        HttpResponse.BodyHandlers.ofByteArray());
                return new HttpRetry.Response(response.statusCode(), response.body(), null);
            };
            HttpRetry retry = new HttpRetry(transport, clock, delay -> {}, ceiling -> 0);
            adapter = new JiraIssueAdapter(URI.create("https://jira.example.test"), "jira.example.test",
                    retry, clock, new WikiRenderer());
        }
        @Override public void close() { server.stop(0); }
    }
}
