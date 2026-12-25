package com.example.docsync;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MavenTestCheck implements DocumentGate.TestCheck {
    private final Path project;
    private final Clock clock;

    public MavenTestCheck(Path project, Clock clock) {
        this.project = project;
        this.clock = clock;
    }

    public boolean validProject() {
        try {
            Path root = project.toRealPath();
            return Files.isRegularFile(root.resolve("pom.xml")) && isRunningPipeline(root);
        } catch (IOException | SecurityException ex) {
            return false;
        }
    }

    @Override public boolean run(Instant deadline) {
        Process process = null;
        try {
            Path root = project.toRealPath();
            if (!validProject()) return false;
            long millis = Duration.between(clock.instant(), deadline).toMillis();
            if (millis <= 0) return false;
            Path settings = root.resolve("src").resolve("main").resolve("resources").resolve("docsync-maven-settings.xml");
            if (!Files.isRegularFile(settings)
                    || !Files.readString(settings).strip().equals("<settings xmlns=\"http://maven.apache.org/SETTINGS/1.0.0\"/>")) {
                return false;
            }
            String executable = System.getProperty("os.name").startsWith("Windows") ? "mvn.cmd" : "mvn";
            ProcessBuilder builder = new ProcessBuilder(executable, "-B", "-q", "--settings", settings.toString(),
                    "--global-settings", settings.toString(), "test").directory(root.toFile()).redirectErrorStream(true);
            var environment = builder.environment();
            var original = System.getenv();
            environment.clear();
            for (String name : List.of("PATH", "JAVA_HOME", "SystemRoot", "WINDIR", "TEMP", "TMP")) {
                if (original.containsKey(name)) environment.put(name, original.get(name));
            }
            process = builder.start();
            Process running = process;
            AtomicBoolean output = new AtomicBoolean();
            AtomicBoolean readFailed = new AtomicBoolean();
            Thread drain = new Thread(() -> {
                try (InputStream stream = running.getInputStream()) {
                    byte[] buffer = new byte[4096];
                    while (stream.read(buffer) != -1) output.set(true);
                } catch (IOException ex) {
                    readFailed.set(true);
                }
            }, "docsync-test-output");
            drain.setDaemon(true);
            drain.start();
            millis = Duration.between(clock.instant(), deadline).toMillis();
            if (millis <= 0 || !process.waitFor(millis, TimeUnit.MILLISECONDS)) {
                stop(process);
                return false;
            }
            drain.join(Math.max(1, Math.min(1_000, Duration.between(clock.instant(), deadline).toMillis())));
            return !drain.isAlive() && !readFailed.get() && !output.get()
                    && process.exitValue() == 0 && clock.instant().isBefore(deadline);
        } catch (IOException | IllegalArgumentException ex) {
            return false;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (process != null && process.isAlive()) stop(process);
        }
    }

    private boolean isRunningPipeline(Path root) {
        try {
            Path source = Path.of(MavenTestCheck.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                    .toRealPath();
            Path target = root.resolve("target").toRealPath();
            if (Files.isRegularFile(source)) return source.getParent().equals(target);
            return source.equals(target.resolve("classes").toRealPath());
        } catch (IOException | java.net.URISyntaxException | SecurityException ex) {
            return false;
        }
    }

    private void stop(Process process) {
        process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }
}
