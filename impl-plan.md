# Capstone 1 implementation plan

## Scope and sequencing

Implement Automated Documentation Sync as a Java 17, Maven-built CLI modular monolith using ports and adapters. The product story is input to document, not authorization to implement Non-Fiction filtering. Preserve the separation between story-derived product requirements and approved pipeline clarifications in [requirements.md](requirements.md).

This is a plan, not production approval. The safeguards in [architecture.md](architecture.md), especially section 8, are proposed contracts; [design-review.md](design-review.md) findings remain open until approved and demonstrated. Do not start production implementation until the applicable approval decisions below are resolved. Work on contracts, fixtures and tests can proceed independently where it does not guess an unresolved policy.

**Priority:** P0 establishes safety and the preview path; P1 completes validated dry-run; P2 enables delivery only after its additional blockers are closed. Dependencies are task IDs, not inferred from row order. Modules are logical boundaries within one Maven project, not a requirement for separate Maven modules.

## Prioritized tasks

### T0 — Approve contracts and obtain safe fixtures (P0)

- **Dependencies:** None. **Parallel:** Inventory Jira and GitHub profiles, documentation ownership, runtime policy and product questions independently.
- Approve identifier syntax, endpoint/host and redirect policy, target paths and markers, missing-required/optional-field rules, size limits and configuration schema. Choose supported Jira deployment, API/auth and description profile using sanitized real-instance fixtures; define lossless supported wiki or ADF mappings. Pin the GitHub API evidence profile for refs, pagination and trees.
- Agree finite timeouts, retry/backoff/jitter and run/recovery budgets, test scope and isolation; separately approve delivery identity, branch/PR rules and a coordinator. Keep unapproved safeguards and product decisions visibly open.
- **Verify:** Review fixtures for secrets and story fidelity; record decision owners, evidence and remaining blockers. No live credentials in fixtures. Obtain approval before enabling each affected adapter or publication; no automated writes as a substitute for an unresolved decision.

### T1 — Define core ports, outcomes and orchestration (P0)

- **Dependencies:** None for provisional interfaces; T0 for finalized contracts. **Parallel:** T2–T6 may design against these interfaces once agreed.
- Create transport-independent request, sanitized snapshot, plan and typed-result models and ports for repository inspection, Jira reads, planning, validation, reporting and publication. Orchestrate validation → repository eligibility → Jira → safe model → plan → gates → preview or publication. Represent inaccessible, auth, invalid config, no commits, no targets, partial targets, invalid source, unchanged, failed gate, exhausted request, source drift and uncertain delivery distinctly.
- Default to preview; only explicitly enabled, coordinated delivery may invoke the write port. Never place credentials or raw response payloads in domain objects.
- **Verify:** JUnit fake-port tests assert call order and terminal result for each stop path, zero remote calls for invalid input, no Jira call after repo no-op, and zero publisher/writes for no-op, failure, unchanged and preview. Verify errors never become empty or success results.

### T2 — CLI, configuration and validation adapters (P0)

- **Dependencies:** T0, T1. **Parallel:** T3, T4, T5, T6.
- Parse non-secret inputs and expose stable sanitized result codes; prohibit token arguments and credential-bearing URLs. Validate issue/repository identifiers, HTTPS approved hosts, base branch, nonempty target allowlist, path traversal/case collisions, markers and finite budgets before networking. Reject malformed or unknown configuration according to the approved schema rather than repairing it. Restrict redirects and never forward credentials cross-host.
- **Verify:** Parameterized valid/invalid/boundary tests using fake remote ports prove zero requests on invalid input, safe error messages, preview default, and rejection of unsafe paths, hosts and URLs.

### T3 — Credential provider and least privilege (P0)

- **Dependencies:** T0, T1. **Parallel:** T2, T4, T5, T6.
- Obtain read-scoped Jira and repository-scoped GitHub credentials from approved environment/secret injection, only at adapter boundaries. Separate read-only preview permissions from publishing permissions where supported; never serialize credentials, pass them to test subprocesses, or put them in CLI arguments, URLs or generated artifacts.
- **Verify:** Fake provider tests cover missing credentials and scope/config failures without exposing values. Synthetic canaries confirm credentials do not enter domain objects, exceptions, logs or subprocess environments; ordinary tests require no live credentials.

### T4 — Redactor and safe reporter (P0)

- **Dependencies:** T0, T1; integrate T3 for known-secret suppression. **Parallel:** T2, T5, T6; required before emitting data from any adapter.
- Use allowlisted structured diagnostics; never emit raw bodies, headers, cookies, redirect locations, parser excerpts or exception causes. Remove authentication fields and URL userinfo/auth query parameters structurally and case-insensitively; suppress known secrets and bounded encoded forms, with conservative credential-like detection. Check existing and new docs, previews/diffs, diagnostics, test output, artifacts and commit/PR text. Block ambiguous findings without printing or rewriting human-owned content.
- **Verify:** Synthetic canaries in plain and encoded URLs/JSON, nested errors, wiki/ADF, macros, redirect data, retry messages, existing docs and subprocess output; assert neither secrets nor credential-derived fragments reach any sink. Verify suspected existing secrets block preview and delivery. Detection is defense in depth, not proof all secret formats are detectable.

### T5 — Shared HTTP classification and retry policy (P0)

- **Dependencies:** T0, T1; T4 for safe diagnostics. **Parallel:** T2, T3, T6.
- Centralize bounded connect/request timeouts and one retry owner: initial attempt plus at most three retries for 429, 5xx and timeouts only. Use approved capped exponential backoff and full jitter; parse delta-seconds and HTTP-date Retry-After with an injected UTC clock, never retry before a valid minimum, and defer if it exceeds the remaining deadline. Fail fast for 401/403/404; use non-disclosing inaccessible classification where required. Other network failures are distinct unless extra retry eligibility is explicitly approved. Include sleeps, tests and bounded reconciliation reads in the run deadline.
- Do not replay an uncertain write without T11 reconciliation; disable overlapping client/SDK retries.
- **Verify:** Deterministic clock/sleeper/random tests and local HTTP fixtures cover four-attempt maximum, fail-fast statuses including rate-limit 403, timeout, other network failure, both Retry-After formats, malformed values, deadline/cancellation and no nested retries. Check sanitized errors and no writes after budget exhaustion.

### T6 — Repository inspection read adapter (P0)

- **Dependencies:** T0, T1, T3, T4, T5. **Parallel:** T7 and T8 after their own prerequisites.
- Confirm access before evaluating refs. Distinguish missing configured base from a truly empty repository using complete commit-bearing branch/tag evidence under the approved GitHub profile; generic 404/409/422, incomplete pagination and contradictory evidence block rather than prove emptiness. Pin the base commit and inspect a complete tree, traversing truncated subtrees or blocking. Verify all allowlisted target paths and content at that snapshot.
- All targets absent is a no-op; partial absence blocks. Reject unsupported blobs, symlinks/submodules, invalid UTF-8, oversized files and ambiguous paths; do not treat path-level access errors as target absence.
- **Verify:** Local HTTP fixtures cover accessible empty repo, inaccessible repo, missing base with other refs, pagination, ambiguous 409, truncated tree, all/partial missing targets, invalid blobs and failed reads. Fake publisher asserts zero writes on every ineligible or uncertain case.

### T7 — Jira read adapter and source integrity (P1)

- **Dependencies:** T0, T1, T3, T4, T5. **Parallel:** T6, T8, T9.
- Fetch only required fields with read-only credentials after repository eligibility. Validate key, payload shape, required summary/description and approved optional fields; record safe source URL, actual UTC retrieval time and update marker when available. Enable only the explicitly approved deployment/API/description profile backed by sanitized fixtures; wiki and ADF are separate semantic adapters, not interchangeable JSON strings.
- Render approved constructs safely with bounded size/depth/node counts, escaped HTML/Markdown and safe links. Treat macros as inert and never fetch linked resources. Block unknown substantive content, malformed formats, mismatch or lossy conversion; do not invent missing content. Support a source drift recheck before publication.
- **Verify:** Local HTTP fixtures and unit tests cover auth/404, missing fields, mismatched key, malformed/oversized payloads, wiki escapes/expand/status, tables and nested lists, or approved ADF node/mark equivalents, unknown constructs, unsafe links, canaries and drift. Failed ingestion preserves existing docs and causes zero writes.

### T8 — Deterministic document planner (P1)

- **Dependencies:** T0, T1, T4; integration depends on T6 and T7. **Parallel:** T6, T7, T9.
- Build a sanitized model carrying source provenance, approved clarifications, Q&A, acceptance criteria, edge cases and open decisions. Update only agreed managed sections of existing allowlisted docs; preserve human-owned text. Block missing/duplicate markers, invalid encoding or ownership ambiguity rather than regenerate files.
- Compute deterministic candidate bytes and diff from the pinned base; include source snapshot, target paths, base and approved template/clarification versions in plan identity. Preserve an unchanged document snapshot's original date while recording the actual current retrieval time in the run result; changed snapshots use their actual retrieval date. Timestamp-only checks must not create PRs.
- **Verify:** Fake snapshots show byte-identical repeat plans and unchanged no-op, human-section preservation, truthful dates, source/template/clarification changes, invalid markers, no fabricated files and zero writes for blocked/unchanged plans. Assert product ambiguities remain documented, not resolved by the planner.

### T9 — Validation and test gates (P1)

- **Dependencies:** T0, T1, T4; end-to-end integration depends on T6–T8. **Parallel:** Gate design and fixture work can proceed with T6–T8.
- Validate structure, provenance, source fidelity, ownership, changed-path allowlist, secret safety and candidate scope before preview or delivery. Run `mvn test` on the trusted pipeline project without live credentials. If target-repository Maven execution is required, use a separate disposable sandbox/job with no credentials, host/home/Maven settings mounts, cloud metadata or publishing access, with restricted network/filesystem and finite CPU/time/output. If required isolation is unavailable, block rather than mark the gate passed.
- **Verify:** Unit tests with fake gates and local fixtures cover failed/missing gates, canary-bearing existing/candidate content, disallowed paths, timeout, no-op/no-write and sanitized test output. Verify the isolated job cannot reach secrets or publishing authority. Run `mvn test`; do not claim product UI behavior is certified by these pipeline checks.

### T10 — Preview integration and end-to-end acceptance (P1)

- **Dependencies:** T2–T9. **Parallel:** T11 design/fixture work may continue, but publication remains disabled.
- Wire the CLI through the read adapters, planner and gates to a sanitized preview with typed status and no remote mutation. Ensure every exit, including repository/Jira inaccessible, partial targets, source failure, validation failure and unchanged content, is unambiguous. No source instructions may expand scope or privileges.
- **Verify:** Run end-to-end scenarios against local HTTP fixtures and fake ports, asserting exact outcome, preserved docs, no remote writes, no token leakage and no timestamp-only diff. Run `mvn test` without live tokens. Record actual results rather than claiming success from the plan.

### T11 — Coordinated PR publisher and reconciliation (P2; blocked)

- **Dependencies:** T0, T3–T10 and explicit approval of the delivery contracts and coordinator below. **Parallel:** Write fake-server scenarios and review policy while blocked; do not enable publishing.
- Use stable canonical repository/base/issue identity and a dedicated branch, with a single-writer coordinator shared by all local and CI publishers. Detect lease loss. Verify base/head ancestry, exact head/base PR matches and branch history/changed paths; multiple PRs, unknown human changes, closed-unmerged PRs or base/source drift block. A merged PR requires a fresh reviewed cycle. Ref rechecks and non-force updates are not compare-and-swap; never force-push, directly merge or delete unknown branches.
- Publish only the validated doc tree/commit; journal sanitized stage and ref/tree identities outside target docs. On a lost response reconcile ref → commit parent/tree/paths → exact PR before any replay. If completion or absence is uncertain, report `UNCERTAIN_DELIVERY`; bound all recovery by the shared deadline/read budget. Never report a partial write as success or automatically clean it up.
- **Verify:** Fake coordinator and local HTTP fixtures simulate simultaneous writers, lease loss, human ref edits, base force-push, duplicate/closed/merged PRs, source drift, lost responses at every write, branch-without-PR recovery, repeat runs and exhausted recovery. Assert no force update, unauthorized deletion, duplicate PR or write after uncertainty; preserve human content. Run `mvn test`.

### T12 — Minimal GitHub agent, skill and hook for Gate 5 (P1 design; enablement blocked)

- **Dependencies:** T0 for Gate 5 acceptance/runtime decision; T1, T4 and T9 for enforceable checks. **Parallel:** Draft proposed instructions with T6–T10. T11 remains independently blocked.
- Gate 5 is not defined in the three source documents or current repository instructions. Confirm its required behavior, supported host/runtime, invocation and approval criteria before claiming compliance or installing enforcement. The following is the minimal **proposed** addition, not an assertion that it satisfies an unspecified gate:
  - `.github/agents/doc-sync-review.agent.md`: one narrowly scoped reviewer directing inspection of documentation fidelity, managed paths, redaction and `mvn test`; it does not publish or access secrets.
  - `.github/skills/doc-sync-validation/SKILL.md`: one reusable checklist for the same checks, explicit no-op/no-write cases and reporting failures without secret values; refer to existing repository instructions rather than duplicate policies.
  - `.github/hooks/` configuration and only the helper strictly required by the confirmed host: one supported pre-action hook that invokes the agreed local validation and blocks the gated action on failure. Select the event, schema and fail-closed behavior only after confirming platform support; do not assume hooks run in every environment or treat them as the sole security boundary. Do not create a placeholder hook that appears to enforce a gate.
- **Verify:** Validate agent/skill front matter and hook configuration against the selected host, invoke the agent and skill, and exercise both passing and intentionally failing hook paths without credentials. Confirm skipped/unavailable hooks are reported and that CI/application gates remain independently authoritative. Run `mvn test` when implementation or test files change.

## Dependency and parallel-work view

`T0 → T2–T9` supplies approved contracts; `T1` supplies shared ports. After interface agreement, configuration, credential, redaction and HTTP work can proceed in parallel; T6/T7 depend on the shared credentials, safe reporting and HTTP policy. T8 can be developed with fake snapshots while adapters are built. T9 gate design can proceed alongside them. `T2–T9 → T10 → T11` is the preview-to-delivery critical path. T12's content can be drafted in parallel, but its activation depends on the confirmed Gate 5 contract and the checks it invokes.

No task's parallel status authorizes guessing a blocked contract or weakening the dependency on safe output and no-write behavior.

## Blocked and deferred decisions

| Item | Required decision or evidence | Effect until resolved |
| --- | --- | --- |
| Production approval | Approve applicable section 8 safeguards and demonstrate design-review exit evidence. | No production implementation approval; documentation and safe fixture preparation only. |
| Fiction parity | Locate existing Fiction behavior; reconcile labels/order, controls, multi-select, rating calculation, pagination/sorting, and date-window/date-only/future-date semantics. | Preserve explicit questions in docs; product owners, not the sync pipeline, verify P-FR and regression behavior. |
| Jira profile | Confirm actual Server/DC or Cloud API version, auth, payload field types and sanitized real-instance fixtures, including wiki macros or ADF equivalents. Approve missing-field and supported-format policy. | Do not enable a guessed or lossy adapter/profile; unsupported content blocks sync. |
| Config and ownership | Approve identifier forms, hosts/redirects, repo/base, target allowlist, managed markers, limits, optional fields, trigger and unknown-field behavior. | Fail validation or block affected work; no fabricated targets or partial-target delivery. |
| PR concurrency and lifecycle | Choose a shared single-publisher coordinator or one controlled publisher; approve identity, branch ownership, reviewer, closed/merged PR, reconciliation and cleanup rules. | Preview only; no local or CI delivery until coordination covers every publisher and is tested. |
| Resilience budgets | Approve finite timeout, backoff/cap, deadline and recovery limits and malformed Retry-After fallback. | Do not enable delivery with missing/unbounded settings; never retry before valid Retry-After. |
| Target-test trust | Decide whether target tests are required, and approve a genuinely isolated sandbox/job and separate trusted publisher. | If required isolation is unavailable, block the gate; never run untrusted Maven with publishing secrets. |
| Gate 5 | Define acceptance criteria, execution host, hook event/schema, failure semantics and evidence. | Proposed agent/skill/hook are not a verified Gate 5 implementation; no enforcement claim. |

## Completion criteria

Preview is complete only when approved read/format profiles, typed outcomes, deterministic preservation, redaction and no-write paths are demonstrated with fake ports and local HTTP fixtures, and `mvn test` passes. Delivery is complete only after the remaining approvals, isolated validation and coordinated publisher/reconciliation tests pass; a PR is submitted for human review, never represented as merged. Product acceptance remains separate and requires evidence from the product implementation and Fiction regression tests.
