# Documentation sync

The project targets Java 17 and Maven. Run `mvn test` for the pipeline's credential-free unit and local HTTP fixture tests.

The CLI entry point is `com.example.docsync.Main`. It requires paired options `--issue`, `--repo` (owner/name), `--endpoint` (HTTPS GitHub API origin), `--host` (approved GitHub host), `--base`, one or more `--target` paths, and positive `--timeout-ms`, `--deadline-ms`, `--backoff-ms`, and `--backoff-cap-ms` values. Also provide `--jira-endpoint` (HTTPS Jira origin), `--jira-host`, `--jira-profile server-dc-v2-wiki`, `--managed-start`, `--managed-end`, `--template-version`, `--clarifications-version`, and `--pipeline-dir` (the trusted pipeline project's root). Markers must be distinct standalone HTML comments, for example `<!-- source:start -->` and `<!-- source:end -->`. Both markers must already exist in every target; keep human-owned Q&A and other protected content outside them.

Identifiers and paths use a conservative subset until deployment contracts are approved. Never put credentials in arguments or URLs. The read adapters obtain bearer credentials at request time from `DOCSYNC_GITHUB_READ_TOKEN` and `DOCSYNC_JIRA_READ_TOKEN`; ordinary tests use synthetic fixtures and no live credentials.

Preview reads the existing targets and Jira issue, changes only the explicitly marked sections in memory, and reports a sanitized diff and the actual UTC retrieval time. Unchanged content retains its prior document snapshot time and source update marker, preventing timestamp-only diffs; the run reports its current retrieval time separately. No-op, failure, and preview paths make no remote writes. Delivery remains disabled.

The wiki renderer supports a restricted Server/DC v2 profile: paragraphs, headings, lists, simple emphasis, HTTPS links without query parameters, header-first tables, code blocks, and selected inert expand/status macros. Unsupported or ambiguous markup blocks the run. The profile has synthetic test fixtures, not a verified raw response fixture from the real Jira instance; validate that profile before production use.

For a changed preview, the gate checks paths, ownership, source fidelity and secret safety, then runs `mvn test` with quiet output and empty Maven settings against the trusted pipeline project that supplied the running classes or JAR. The subprocess receives a restricted environment without the adapter credentials; any output or test failure blocks the preview without printing it. This is not a sandbox for untrusted target repositories; target tests require the separate isolation described in `architecture.md` section 8.6.

A missing base is considered empty only if accessible repository metadata and both successful, unpaginated empty branch and tag ref responses provide positive evidence; ambiguous responses block. Truncated trees also block. The actual provider profile, target ownership rules, timing budgets, and delivery coordinator still require approval and real sanitized fixtures; see `impl-plan.md` and `architecture.md` section 8.

Diagnostics report fixed status categories rather than raw HTTP details. Secret detection is conservative and does not guarantee discovery of every possible secret format. Pipeline tests do not establish EPMEDUAI-3405 product acceptance.
