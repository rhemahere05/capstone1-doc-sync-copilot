package com.example.docsync;

import static org.junit.jupiter.api.Assertions.*;

import com.example.docsync.Model.IssueSnapshot;
import com.example.docsync.Model.Plan;
import com.example.docsync.Model.RepositorySnapshot;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class DocumentPlannerTest {
    static final String START = "<!-- source:start -->";
    static final String END = "<!-- source:end -->";
    static final String DOC = "# Human content\n\n" + START + "\n" + END + "\n\n## Q&A\nKeep this.\n";
    static final Instant TIME = Instant.parse("2026-01-02T03:04:05Z");

    static IssueSnapshot issue(Instant timestamp) {
        return new IssueSnapshot("EPMEDUAI-3405", "Story description\n", "Synthetic story",
                URI.create("https://jira.example.test/browse/EPMEDUAI-3405"),
                timestamp, "2026-01-01T10:00:00.000+0000");
    }

    static DocumentPlanner planner() { return new DocumentPlanner(START, END, "v1", "qa-v1"); }
    static RepositorySnapshot repository(String doc) { return new RepositorySnapshot("base", Map.of("docs/guide.md", doc)); }

    @Test void preservesHumanSectionsAndDoesNotChurnRetrievalTime() {
        DocumentPlanner planner = planner();
        Plan first = planner.plan(repository(DOC), issue(TIME)).value();
        String updated = first.documents().get("docs/guide.md");
        assertTrue(first.changed());
        assertTrue(updated.startsWith("# Human content\n\n" + START));
        assertTrue(updated.endsWith(END + "\n\n## Q&A\nKeep this.\n"));
        assertTrue(updated.contains(TIME.toString()));
        Plan again = planner.plan(repository(updated), issue(TIME.plusSeconds(86400))).value();
        assertFalse(again.changed());
        assertEquals(updated, again.documents().get("docs/guide.md"));
        assertEquals(first.identity(), again.identity());
        IssueSnapshot markerOnly = new IssueSnapshot("EPMEDUAI-3405", "Story description\n", "Synthetic story",
                URI.create("https://jira.example.test/browse/EPMEDUAI-3405"), TIME.plusSeconds(86400),
                "2026-01-03T10:00:00.000+0000");
        assertFalse(planner.plan(repository(updated), markerOnly).value().changed());
        assertTrue(new DocumentPlanner(START, END, "v2", "qa-v1")
                .plan(repository(updated), issue(TIME.plusSeconds(10))).value().changed());
        assertTrue(new DocumentPlanner(START, END, "v1", "qa-v2")
                .plan(repository(updated), issue(TIME.plusSeconds(10))).value().changed());
    }

    @Test void rejectsMissingDuplicateOrAmbiguousManagedSections() {
        for (String doc : List.of("no markers", START + "\n" + START + "\n" + END,
                "before " + START + "\n" + END, START + "\nHuman owned text\n" + END,
                START + "\n## Jira source snapshot\nno provenance\n" + END)) {
            assertEquals(Outcome.BLOCKED_VALIDATION, planner().plan(repository(doc), issue(TIME)).failure());
        }
    }

    @Test void gateBlocksCanariesExtraPathsTamperingAndFailedTests() {
        RepositorySnapshot original = repository(DOC);
        Plan plan = planner().plan(original, issue(TIME)).value();
        AtomicInteger checks = new AtomicInteger();
        DocumentGate gate = new DocumentGate(planner(), deadline -> { checks.incrementAndGet(); return true; },
                new Redactor(List.of("x9z7q5w3")));
        assertTrue(gate.validate(CoreTest.valid(), plan, original, issue(TIME), TIME.plusSeconds(10)));
        assertEquals(1, checks.get());
        Plan extra = new Plan(Map.of("docs/guide.md", "ok", "other.md", "bad"), true, plan.identity());
        assertFalse(gate.validate(CoreTest.valid(), extra, original, issue(TIME), TIME.plusSeconds(10)));
        Plan tampered = new Plan(Map.of("docs/guide.md", plan.documents().get("docs/guide.md") + "extra"),
                true, plan.identity());
        assertFalse(gate.validate(CoreTest.valid(), tampered, original, issue(TIME), TIME.plusSeconds(10)));
        RepositorySnapshot secret = repository(DOC + "x9z7q5w3");
        Plan secretPlan = planner().plan(secret, issue(TIME)).value();
        assertFalse(gate.validate(CoreTest.valid(), secretPlan, secret, issue(TIME), TIME.plusSeconds(10)));
        assertEquals(1, checks.get());
        DocumentGate failed = new DocumentGate(planner(), deadline -> false, new Redactor(List.of()));
        assertFalse(failed.validate(CoreTest.valid(), plan, original, issue(TIME), TIME.plusSeconds(10)));
    }

    @Test void preservesCrLfOutsideManagedSection() {
        String doc = DOC.replace("\n", "\r\n");
        String updated = planner().plan(repository(doc), issue(TIME)).value().documents().get("docs/guide.md");
        assertTrue(updated.endsWith(END + "\r\n\r\n## Q&A\r\nKeep this.\r\n"));
        assertFalse(planner().plan(repository(updated), issue(TIME.plusSeconds(100))).value().changed());
    }

    @Test void blocksHumanEditsAndLegacySectionsButUpdatesVerifiedSections() {
        String generated = planner().plan(repository(DOC), issue(TIME)).value().documents().get("docs/guide.md");
        String edited = generated.replace("### Description", "Human clarification\n\n### Description");
        assertEquals(Outcome.BLOCKED_VALIDATION, planner().plan(repository(edited), issue(TIME)).failure());
        String legacy = generated.replaceAll("<!-- docsync-sha256:[0-9a-f]{64} -->\\n", "");
        assertEquals(Outcome.BLOCKED_VALIDATION, planner().plan(repository(legacy), issue(TIME)).failure());
        IssueSnapshot changed = new IssueSnapshot("EPMEDUAI-3405", "Changed source\n", "Synthetic story",
                URI.create("https://jira.example.test/browse/EPMEDUAI-3405"),
                TIME.plusSeconds(10), "2026-01-03T10:00:00.000+0000");
        Plan updated = planner().plan(repository(generated), changed).value();
        assertTrue(updated.changed());
        assertTrue(updated.documents().get("docs/guide.md").contains("Changed source"));
    }
}
