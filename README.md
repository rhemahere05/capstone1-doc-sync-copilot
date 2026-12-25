# Documentation sync

The project targets Java 17 and Maven. Run `mvn test` for the pipeline's credential-free unit and local HTTP fixture tests.

The current CLI entry point is `com.example.docsync.Main`. It requires paired options `--issue`, `--repo` (owner/name), `--endpoint` (HTTPS API origin), `--host` (approved host), `--base`, one or more `--target` paths, and positive `--timeout-ms`, `--deadline-ms`, `--backoff-ms`, and `--backoff-cap-ms` values. Identifiers and paths use a conservative subset until the deployment contracts are approved. Never put credentials in arguments or URLs. The GitHub read adapter obtains its token at request time from `DOCSYNC_GITHUB_READ_TOKEN`; ordinary tests use no live credentials.

This is a read-only foundation, not a complete sync: Jira ingestion, document planning, validation gates, coordinated publication, and a shared end-to-end deadline remain future work. Eligible repositories currently stop with `BLOCKED_SOURCE`, and delivery is disabled. A missing base is considered empty only if accessible repository metadata and both successful, unpaginated empty branch and tag ref responses provide positive evidence; ambiguous responses block. Truncated trees also block. The actual provider profile, target ownership rules, timing budgets, and coordinator still require approval and real sanitized fixtures; see `impl-plan.md` and `architecture.md` section 8.

Diagnostics report fixed status categories rather than raw HTTP details. Secret detection is conservative and does not guarantee discovery of every possible secret format. Pipeline tests do not establish EPMEDUAI-3405 product acceptance.
