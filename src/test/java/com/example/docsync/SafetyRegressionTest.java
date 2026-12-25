package com.example.docsync;

import static org.junit.jupiter.api.Assertions.*;

import com.example.docsync.Model.Config;
import com.example.docsync.Model.Plan;
import com.example.docsync.Model.RepositorySnapshot;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SafetyRegressionTest {
    @Test void decodesNestedPercentBase64AndHtmlWithoutExposingCanaries() {
        String secret = "x9z7q5w3";
        Redactor redactor = new Redactor(List.of(secret));
        String percent = secret;
        for (int i = 0; i < 3; i++) percent = percentEncode(percent);
        String html = secret.chars().collect(StringBuilder::new,
                (out, c) -> out.append("&#").append(c).append(';'), StringBuilder::append).toString();
        String base64 = Base64.getEncoder().encodeToString(html.getBytes(StandardCharsets.UTF_8));
        assertTrue(redactor.isUnsafe(percent));
        assertTrue(redactor.isUnsafe(base64));
        assertTrue(redactor.isUnsafe(percentEncode(base64)));
        assertTrue(new Redactor(List.of("abcd")).isUnsafe("YWJjZA=="));
        assertTrue(redactor.isUnsafe("&#x;"));
        assertFalse(redactor.isUnsafe("ordinary safe text"));
        String deep = "safe";
        for (int i = 0; i < 8; i++) deep = percentEncode(deep);
        assertTrue(redactor.isUnsafe(deep));
    }

    @Test void independentlyTrustedOriginsAndPathsBlockBeforePortWiring() {
        for (String[] changes : List.of(
                new String[]{"--endpoint", "https://evil.example.test", "--host", "evil.example.test"},
                new String[]{"--jira-endpoint", "https://evil.example.test", "--jira-host", "evil.example.test"},
                new String[]{"--endpoint", "https://api.example.test:8443"},
                new String[]{"--target", "docs/unapproved.md"},
                new String[]{"--target", "src/main/java/Example.java"})) {
            String[] args = PreviewIntegrationTest.args();
            for (int i = 0; i < changes.length; i += 2) {
                for (int j = 0; j < args.length; j += 2) {
                    if (args[j].equals(changes[i])) args[j + 1] = changes[i + 1];
                }
            }
            assertEquals(Outcome.BLOCKED_VALIDATION, Main.runResult(args, PreviewIntegrationTest.policy(),
                    (config, settings) -> { fail("Unexpected port wiring"); return null; }).outcome());
        }
        assertThrows(IllegalArgumentException.class, () -> ExecutionPolicy.fromEnvironment(name -> null));
        Map<String, String> environment = Map.of(
                "DOCSYNC_TRUSTED_GITHUB_ORIGIN", "https://api.example.test",
                "DOCSYNC_TRUSTED_JIRA_ORIGIN", "https://jira.example.test:443",
                "DOCSYNC_TRUSTED_DOCUMENT_PATHS", "docs/guide.md,README.md",
                "DOCSYNC_TRUSTED_PIPELINE_PROJECT", ".");
        ExecutionPolicy policy = ExecutionPolicy.fromEnvironment(environment::get);
        assertTrue(policy.permits(URI.create("https://api.example.test:443"),
                URI.create("https://jira.example.test")));
        assertEquals(Set.of("docs/guide.md", "README.md"), policy.documents());

        Config good = CoreTest.valid();
        Config unapproved = new Config(good.issue(), good.repository(), good.endpoint(), good.approvedHosts(),
                good.base(), List.of("docs/other.md"), Set.of("docs/guide.md"), good.timeout(), good.deadline(),
                good.backoff(), good.backoffCap(), false);
        assertFalse(new ConfigValidator().valid(unapproved));
        Config source = new Config(good.issue(), good.repository(), good.endpoint(), good.approvedHosts(),
                good.base(), List.of("src/main/java/Example.java"), Set.of("src/main/java/Example.java"),
                good.timeout(), good.deadline(), good.backoff(), good.backoffCap(), false);
        assertFalse(new ConfigValidator().valid(source));
        RepositorySnapshot original = DocumentPlannerTest.repository(DocumentPlannerTest.DOC);
        Plan plan = DocumentPlannerTest.planner().plan(original, DocumentPlannerTest.issue(DocumentPlannerTest.TIME)).value();
        assertFalse(new DocumentGate(DocumentPlannerTest.planner(), deadline -> true, new Redactor(List.of()))
                .validate(unapproved, plan, original, DocumentPlannerTest.issue(DocumentPlannerTest.TIME),
                        DocumentPlannerTest.TIME.plusSeconds(5)));
    }

    @Test void trustedProjectIsExplicitAndReportsAreRemovedOnSuccessAndFailure(@TempDir Path temp) throws Exception {
        Path project = Files.createDirectory(temp.resolve("pipeline"));
        Files.writeString(project.resolve("pom.xml"), "<project/>");
        Files.createDirectory(project.resolve("src"));
        Path other = Files.createDirectory(temp.resolve("untrusted"));
        Files.writeString(other.resolve("pom.xml"), "<project/>");
        Files.createDirectory(other.resolve("src"));
        assertFalse(new MavenTestCheck(other, project, Clock.systemUTC()).validProject());
        for (boolean result : List.of(true, false)) {
            AtomicReference<Path> workspace = new AtomicReference<>();
            MavenTestCheck check = new MavenTestCheck(project, project, Clock.systemUTC(), (root, deadline) -> {
                workspace.set(root);
                Path reports = Files.createDirectories(root.resolve("target").resolve("surefire-reports"));
                Files.writeString(reports.resolve("TEST-example.xml"), "synthetic-canary");
                return result;
            });
            assertEquals(result, check.run(Clock.systemUTC().instant().plusSeconds(10)));
            assertNotNull(workspace.get());
            assertFalse(Files.exists(workspace.get()));
        }
    }

    @Test void previewShowsLineEndingAndFinalNewlineChanges() {
        String endings = PreviewDiff.render(Map.of("docs/a.md", "same\r\n"),
                Map.of("docs/a.md", "same\n"));
        assertTrue(endings.contains("-same [CRLF]"));
        assertTrue(endings.contains("+same [LF]"));
        String finalNewline = PreviewDiff.render(Map.of("docs/a.md", "same"),
                Map.of("docs/a.md", "same\n"));
        assertTrue(finalNewline.contains("-same [no newline]"));
        assertTrue(finalNewline.contains("+same [LF]"));
    }

    @Test void stalledBodiesCannotOutliveRequestDeadline() throws Exception {
        for (int status : List.of(503, 200)) {
            CountDownLatch release = new CountDownLatch(1);
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try {
                    exchange.sendResponseHeaders(status, 0);
                    exchange.getResponseBody().flush();
                    release.await(6, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } finally {
                    exchange.close();
                }
            });
            server.start();
            try {
                URI local = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
                HttpRequest request = HttpRequest.newBuilder(local).GET().build();
                HttpClient client = HttpClient.newHttpClient();
                long start = System.nanoTime();
                if (status == 503) {
                    assertEquals(503, JdkReadTransport.send(client, request, Duration.ofSeconds(2)).statusCode());
                } else {
                    assertThrows(HttpTimeoutException.class,
                            () -> JdkReadTransport.send(client, request, Duration.ofSeconds(1)));
                }
                assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofSeconds(4)) < 0);
            } finally {
                release.countDown();
                server.stop(0);
            }
        }
    }

    private static String percentEncode(String text) {
        StringBuilder out = new StringBuilder();
        for (byte value : text.getBytes(StandardCharsets.UTF_8)) {
            out.append(String.format("%%%02X", value & 0xff));
        }
        return out.toString();
    }
}
