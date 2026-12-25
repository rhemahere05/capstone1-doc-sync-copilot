## Summary

Capstone 1 adds a Java 17, CLI-first ports-and-adapters documentation sync pipeline. It defaults to preview and makes no remote writes on preview, no-op, or failure paths. Source issue EPMEDUAI-3405's Non-Fiction filtering specification remains product content, separate from the sync pipeline.

## Changes Made

- Add the root gate documents: `requirements.md`, `architecture.md`, `design-review.md`, and `impl-plan.md`.
- Add `.github` Copilot instructions, the narrow documentation-sync reviewer agent, and the validation skill.
- Implement the CLI, configuration and credential boundaries, read adapters, redaction, deterministic planning, validation, and retry policy in `src\main\java\com\example\docsync`.
- Gate 6: inspect layered encodings for secrets and block ambiguous managed-section edits.
- Gate 6: independently authorize endpoint origins and the trusted pipeline project; clean temporary test artifacts.
- Gate 6: verify repository evidence and unsafe ancestors; enforce an independent documentation allowlist.
- Gate 6: bound HTTP response handling and honor large `Retry-After` values.
- Gate 6: preserve nested wiki-list hierarchy and show line-ending and final-newline changes in previews.

## Test Evidence

Latest workspace run: `mvn test -o -s src\main\resources\docsync-maven-settings.xml -gs src\main\resources\docsync-maven-settings.xml` — **40 tests, 0 failures, 0 errors, 0 skipped**. It ran offline with a restricted environment and no live tokens. Fake ports and local HTTP fixtures cover successful previews, 404/hidden-403 **Not Found**, empty-repository and unchanged no-ops, no-write behavior, and synthetic secret-canary redaction.

## Known Limitations

- T11 PR publishing remains disabled pending coordinator and delivery-policy approval.
- No sanitized real-instance Jira Server/DC fixture is available; current fixtures are synthetic.
- Dependency advisories have not been independently verified.
- Fiction-parity product questions remain documented and are not resolved or validated by the sync layer.
- The GitHub all-ref profile requires real-instance verification. The trusted pipeline test workspace is not an isolation boundary for untrusted target code.

## Reviewer Checklist

- [ ] Verify no secrets or tokens are committed.
- [ ] Verify managed sections preserve human-owned content or block ambiguous edits.
- [ ] Verify `mvn test` passes offline without live tokens.
- [ ] Verify the PR scope is clean and limited to the documentation-sync work.
