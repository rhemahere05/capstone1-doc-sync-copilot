package com.example.docsync;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MavenTestCheck implements DocumentGate.TestCheck {
    @FunctionalInterface interface WorkspaceRunner {
        boolean run(Path workspace, Instant deadline) throws IOException, InterruptedException;
    }

    private final Path project;
    private final Path trustedProject;
    private final Clock clock;
    private final WorkspaceRunner runner;

    public MavenTestCheck(Path project, Path trustedProject, Clock clock) {
        this(project, trustedProject, clock, null);
    }

    MavenTestCheck(Path project, Path trustedProject, Clock clock, WorkspaceRunner runner) {
        this.project = project;
        this.trustedProject = trustedProject;
        this.clock = clock;
        this.runner = runner == null ? this::runMaven : runner;
    }

    public boolean validProject() {
        try {
            trustedRoot();
            return true;
        } catch (IOException | SecurityException ex) {
            return false;
        }
    }

    private Path trustedRoot() throws IOException {
        if (project == null || trustedProject == null) throw new IOException("Missing trusted project");
        Path root = project.toRealPath();
        if (!root.equals(trustedProject.toRealPath())
                || !Files.isRegularFile(root.resolve("pom.xml"), LinkOption.NOFOLLOW_LINKS)
                || !Files.isDirectory(root.resolve("src"), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Untrusted project");
        }
        return root;
    }

    @Override public boolean run(Instant deadline) {
        Path workspace = null;
        boolean passed = false;
        boolean cleaned = true;
        try {
            if (!clock.instant().isBefore(deadline)) return false;
            Path root = trustedRoot();
            workspace = Files.createTempDirectory("docsync-check-");
            Files.copy(root.resolve("pom.xml"), workspace.resolve("pom.xml"));
            copySources(root.resolve("src"), workspace.resolve("src"));
            passed = runner.run(workspace, deadline);
        } catch (IOException | IllegalArgumentException | SecurityException ex) {
            passed = false;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally {
            if (workspace != null) {
                try {
                    deleteWorkspace(workspace);
                } catch (IOException | SecurityException ex) {
                    cleaned = false;
                }
            }
        }
        return passed && cleaned;
    }

    private void copySources(Path source, Path target) throws IOException {
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Files.createDirectory(target.resolve(source.relativize(dir)));
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (!attrs.isRegularFile()) throw new IOException("Unsupported project file");
                Files.copy(file, target.resolve(source.relativize(file)));
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private void deleteWorkspace(Path workspace) throws IOException {
        Files.walkFileTree(workspace, new SimpleFileVisitor<>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path dir, IOException error) throws IOException {
                if (error != null) throw error;
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private boolean runMaven(Path root, Instant deadline) throws IOException, InterruptedException {
        Path settings = root.resolve("src").resolve("main").resolve("resources").resolve("docsync-maven-settings.xml");
        if (!Files.isRegularFile(settings, LinkOption.NOFOLLOW_LINKS)
                || !Files.readString(settings).strip().equals("<settings xmlns=\"http://maven.apache.org/SETTINGS/1.0.0\"/>")) {
            return false;
        }
        String executable = System.getProperty("os.name").startsWith("Windows") ? "mvn.cmd" : "mvn";
        ProcessBuilder builder = new ProcessBuilder(executable, "-B", "-q", "-o", "--settings", settings.toString(),
                "--global-settings", settings.toString(), "test").directory(root.toFile()).redirectErrorStream(true);
        var environment = builder.environment();
        var original = System.getenv();
        environment.clear();
        for (String name : List.of("PATH", "JAVA_HOME", "SystemRoot", "WINDIR", "TEMP", "TMP")) {
            if (original.containsKey(name)) environment.put(name, original.get(name));
        }
        Process process = builder.start();
        try {
            AtomicBoolean output = new AtomicBoolean();
            AtomicBoolean readFailed = new AtomicBoolean();
            Thread drain = new Thread(() -> {
                try (InputStream stream = process.getInputStream()) {
                    byte[] buffer = new byte[4096];
                    while (stream.read(buffer) != -1) output.set(true);
                } catch (IOException ex) {
                    readFailed.set(true);
                }
            }, "docsync-test-output");
            drain.setDaemon(true);
            drain.start();
            long millis = Duration.between(clock.instant(), deadline).toMillis();
            if (millis <= 0 || !process.waitFor(millis, TimeUnit.MILLISECONDS)) return false;
            drain.join(Math.max(1, Math.min(1_000, Duration.between(clock.instant(), deadline).toMillis())));
            return !drain.isAlive() && !readFailed.get() && !output.get()
                    && process.exitValue() == 0 && clock.instant().isBefore(deadline);
        } finally {
            if (process.isAlive()) {
                process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        }
    }
}
