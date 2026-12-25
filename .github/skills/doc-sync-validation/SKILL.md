---
name: doc-sync-validation
description: Validate documentation-sync failure handling, no-op behavior, redaction, and safe diagnostics.
---

# Documentation sync validation

Use synthetic canaries, fake ports, and local HTTP fixtures; do not use live credentials. Follow repository instructions and the proposed safety contracts in `architecture.md` section 8.

- [ ] Issue/repository 404 and permission-hidden 403 report **Not Found / inaccessible**, do not reveal hidden existence, and are not retried. Distinguish an ordinary authentication/authorization failure and a missing target file in an accessible repository.
- [ ] A verified no-commit repository or verified absence of all designated target docs reports a no-op, with no fabricated docs, commits, PRs, or remote writes. Partial target absence, missing base in a nonempty repository, incomplete evidence, and transport failures block rather than masquerade as empty.
- [ ] Failed Jira retrieval preserves existing docs and causes no writes. Unchanged and preview paths also cause no remote writes.
- [ ] Inject synthetic secret canaries into source content, encoded URLs, nested errors, redirects, existing docs, and test output. Assert no canary or credential-derived fragment appears in documents, previews, logs, errors, or artifacts. Ambiguous credential-like content blocks preview and delivery without exposing it.
- [ ] Diagnostics contain only safe, allowlisted details; never print raw HTTP bodies or headers, cookies, redirect locations, parser excerpts, or exception causes. Secret-pattern scans alone do not prove safety.
- [ ] Run `mvn test` on the trusted pipeline project without live credentials. If target-repository tests are required, use the separate isolated environment in `architecture.md` section 8.6; otherwise report the gate blocked.

Report actual outcomes and unexecuted checks without exposing sensitive data. Pipeline checks do not certify EPMEDUAI-3405 product behavior.
