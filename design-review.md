# Design Review: Automated Documentation Sync

- **Reviewed artifact:** [architecture.md](architecture.md)
- **Requirements:** [requirements.md](requirements.md), supporting EPMEDUAI-3405
- **Review date:** 2026-12-25
- **Verdict:** **Not ready for production implementation approval.** The modular-monolith direction is reasonable; the original design describes safety intentions rather than executable safety contracts. Several failure paths could corrupt documentation, leak credentials or produce duplicate/partial deliveries.
- **Action taken:** Documentation-only amendments applied to architecture.md. No source code, dependencies, Git staging, commits or PRs changed. Design amendments are not evidence of implementation or passing tests.

## 1. Severity and findings

**High:** Potential secret disclosure, silent content corruption, unsafe remote writes or false-success/no-op classification. **Medium:** Reliability, operability or scope ambiguity that materially weakens guarantees. **Low:** Nonblocking presentation/maintenance gaps.

### F01 — High: Jira format handling is a hand-wave, not a parser design

**Flaw:** “Normalize text/structured descriptions” collapses distinct formats. Server/DC commonly returns wiki-markup strings; Cloud API v3 commonly returns ADF, but deployment alone does not determine every API response format. Jackson parses JSON, not Jira semantics. The fetched story includes expand/status-style syntax in its source conventions; dropping macros, tables or nested lists can erase acceptance criteria.

**Mitigation applied:** Architecture 8.1 requires an explicit deployment/API/format profile, separate wiki/ADF normalizers, schema validation, versioned semantic mapping, inert macro handling, limits and fail-closed handling of unsupported substantive content. No blind format guessing, rendered-HTML execution, attachment fetching or lossy silent fallback.

**Exit evidence:** Sanitized real-instance fixtures plus malformed payload, nested ADF, wiki escapes, expand/status, tables, links, unknown nodes and content-fidelity tests. Confirm the actual Jira profile before enabling it; dual-format support is not assumed.

### F02 — High: “Optimistic concurrency” does not define an atomic write contract

**Flaw:** Read-before-write SHA checks are not atomic. GitHub non-force ref updates are not expected-old-SHA compare-and-swap. Two CLI/CI writers can race, and a human can change refs between validation and publishing. A branch prefix does not establish ownership.

**Mitigation applied:** Architecture 8.3 requires stable identity, enforced single-publisher coordination across all delivery entry points, exact head/base PR lookup, verified history/paths, non-force descendant updates and blocking on unknown/human changes. Local delivery remains disabled until coordination is enforceable; base drift invalidates the current plan.

**Exit evidence:** Concurrent-writer, lease-loss, human-ref-edit and base-force-push tests demonstrate no force overwrite or duplicate PR. Choose a real coordinator or one controlled publisher; a local lock or CI-only group alone is insufficient across both environments.

### F03 — High: Partial GitHub writes are nontransactional and retries can duplicate them

**Flaw:** A timeout may occur after a commit, ref or PR was created. Unconditional retry can create duplicate PRs or attach changes to the wrong branch. “Deterministic commit” is insufficient when parent/timestamps and server responses vary. Cleanup by prefix/author is dangerous.

**Mitigation applied:** Architecture 8.3 defines a sanitized stage journal, ref → commit/tree/history → exact PR reconciliation sequence, explicit uncertain delivery, bounded recovery and no automatic branch deletion. Stable publication identity differs from diagnostic run ID. Unknown completion prevents another write.

**Exit evidence:** Lost-response injection after each publication stage, branch-without-PR recovery, duplicate PR detection, repeat invocation and partial-write reporting. Prove bounded recovery and preservation of human content.

### F04 — High: Empty repository, missing base, missing file and inaccessible content are different states

**Flaw:** A contents/ref 404 or generic 409 can be misclassified as an empty repository. Repository metadata does not provide a reliable generic commit count. Truncated trees/pagination can hide existing docs. Partial target absence is unspecified.

**Mitigation applied:** Architecture 8.2 requires access verification, supported commit/ref evidence, base-ref distinction, complete pinned tree traversal and separate outcomes. No commits requires positive provider evidence; all targets absent yields no-op; some absent blocks. An empty allowlist is invalid. A missing configured branch in a nonempty repository is a configuration failure.

**Exit evidence:** Accessible empty repo, inaccessible repo, missing base with another populated branch/tag, ambiguous 409, truncated tree, path-level permission failure, all-missing and partially missing targets. Confirm exact GitHub profile semantics; ambiguous evidence blocks instead of pretending success.

### F05 — High: Redaction is not a token regex, and errors are an output channel

**Flaw:** Opaque Jira/OAuth tokens, encoded query keys/values, nested errors, parser excerpts, redirects and debug stacks evade naive scanners. Secrets can already exist in human-owned docs or leak in previews, PR text and test output. Pattern scans are not proof of absence.

**Mitigation applied:** Architecture 8.4 specifies allowlisted reports, structural header/cookie/URL removal, complete known-secret suppression with bounded escaped forms, conservative detectors and checks across every sink. Raw exceptions/HTTP diagnostics are prohibited. Suspected existing secrets block preview and delivery without silently rewriting human-owned sections.

**Exit evidence:** Synthetic canaries across plain/encoded URLs, JSON, wiki/ADF content, errors, redirects, retry messages, existing docs and subprocess output. No value or credential-derived fragment may be emitted. Define operational handling for ambiguous findings without printing them.

### F06 — High: An “isolated workspace” is not a sandbox

**Flaw:** Maven executes repository plugins/extensions and arbitrary code. A temporary checkout with environment scrubbing can still read host files, Maven settings, metadata services or tokens accessible elsewhere. Running target tests in the publisher process defeats the trust boundary.

**Mitigation applied:** Architecture 8.6 distinguishes trusted pipeline tests from optional target execution and requires a separate disposable sandbox/job with no credentials/host mounts, restricted network and resource budgets. Privileged publication is separate from untrusted PR checks. Missing isolation blocks the required gate.

**Exit evidence:** Pipeline `mvn test` needs no live credentials. Target test isolation denies publishing access, host secrets and metadata access, bounds output/time and cannot promote untrusted input to privileged delivery. No mock-library dependency is inherently required.

### F07 — Medium: Retry rules have no finite wall-clock or nested-retry contract

**Flaw:** Four attempts can still hang indefinitely with unbounded timeouts or repeated reconciliation. Shortening a large Retry-After and retrying early violates rate limits. GitHub secondary-limit 403 conflicts with common retry advice but the user explicitly requires fail-fast 403.

**Mitigation applied:** Architecture 8.5 defines finite required timing settings, full jitter, one retry owner, at most four attempts, run deadline including sleeps/tests/recovery and a finite reconciliation-read budget. Valid Retry-After is honored or causes deferral when the deadline cannot accommodate it. 403 remains fail-fast.

**Exit evidence:** Deterministic clock/randomness tests for deadline exhaustion, date/delta Retry-After, malformed values, cancellation, nested retry suppression and 403 rate-limit handling. Numeric budgets still need approval.

### F08 — Medium: Source integrity and date-only churn are underspecified

**Flaw:** A Jira snapshot can change between planning and publishing. Preserving a previous “retrieval date” without distinguishing snapshot identity from the current check can falsify provenance. Template/Q&A changes can be missed by a content-only identity.

**Mitigation applied:** Architecture 8.1 requires source snapshot validation and drift checks; assumption 4 distinguishes actual retrieval time from retained unchanged document snapshot date. Plan identity includes source, base, targets and approved template/clarification versions.

**Exit evidence:** Unchanged repeated runs create no PR; changed source or clarification/template triggers a new plan; source drift blocks the current plan; recorded timestamps remain truthful. Cross-system atomicity is explicitly not promised.

### F09 — Medium: Missing fields and managed-section ownership lack blocking rules

**Flaw:** Missing description, malformed encoding, duplicate markers or unsupported blobs can cause wholesale regeneration or silent loss. Missing-file no-op must not authorize fabrication of new targets.

**Mitigation applied:** Architecture 8.1 proposes blocking blank/missing required content; 8.2 validates ordinary text blobs and ambiguous paths/sections. Existing managed-section policy remains fail-closed. Optional fields must have an explicit schema without fabricated defaults.

**Exit evidence:** Null/blank/malformed source, marker absence/duplicates, non-UTF-8, symlink/submodule and oversized target tests preserve all existing docs and produce zero remote writes. Approve required-field and marker policy before implementation.

### F10 — Medium: Product acceptance and pipeline validation have different owners

**Flaw:** A successful doc-sync test does not prove Fiction filtering parity or date/rating correctness. Pipeline failure should not be conflated with product UI failure.

**Mitigation applied:** Architecture 8.6 assigns pipeline behavior/documentation fidelity to pipeline tests and P-FR/product regression validation to product owners. Keep the user-requested combined requirements.md with its existing separated scopes; an unsolicited document split is unnecessary.

**Exit evidence:** Test plan maps pipeline checks to C-FR/applicable NFRs and names product acceptance as external evidence, not something the pipeline claims to certify.

### F11 — Medium: Configuration and publication identity remain implementation blockers

**Flaw:** Allowed repo/issue forms, hosts, branch conventions, markers and budgets are still open. Guessing permissive regexes or URLs can enable traversal, credential-bearing requests or inconsistent identity. PR titles and branch names are not ownership proof.

**Mitigation applied:** Sections 3 and 8 require validated allowlists, canonical identities, safe paths and explicit delivery configuration; section 6 retains operational decisions rather than making up a repository, branch or API contract. Redirect credentials may not cross hosts.

**Exit evidence:** Approved schema with unknown-field handling, identifier forms, endpoint/redirect policy, targets, markers, branches, reviewers, lease mechanism and timing settings. Invalid config fails before remote calls.

### F12 — Low: The original diagram can be mistaken for a complete failure-state machine

**Flaw:** Representative arrows omit partial target absence, unsupported format, source drift, lease loss and uncertain delivery. All look like generic failure unless implementation uses typed states.

**Mitigation applied:** Diagram remains a component/data-flow view, explicitly nonexhaustive. Section 8 supplies authoritative contracts and typed result distinctions, including NO_COMMITS, NO_TARGET_DOCS and UNCERTAIN_DELIVERY. Add a detailed state-machine diagram when contracts are approved if needed; do not infer transitions from absent arrows.

**Exit evidence:** Every identified terminal path maps to a tested, sanitized result; no failure is reported as unchanged, empty or PR success.

## 2. Agreed design decisions

“Agreed” here means already confirmed by the user in requirements.md, not invented by this review:

1. Product filtering and Capstone 1 documentation pipeline are separate scopes.
2. Jira access is read-scoped PAT/OAuth; GitHub access is least privilege; no secrets or tokens are committed.
3. Tokens, headers, cookies and auth query parameters are excluded/redacted from docs, logs, errors and artifacts.
4. Malformed pipeline issue/repo IDs are rejected; catalog-filter normalization belongs to the separate product scope.
5. 401/403 fail fast; 404 and permission-hidden 403 are Not Found/inaccessible.
6. 429/5xx/timeouts get at most three retries after the initial attempt with exponential backoff/jitter; requirements.md also requires honoring Retry-After.
7. No commits or no target docs means a reported no-op without fabricated docs, commits or PRs.
8. Eligible changes go through validation and PR delivery, not direct unreviewed merge. Repository testing uses `mvn test`.
9. This task edits design documents only; application code remains untouched.

**Review-endorsed recommendations, not user-approved decisions:** CLI-first ports/adapters, dry-run default, explicit format adapters, single controlled publisher/shared coordinator, managed sections, REST publication, fail-closed partial targets/unsupported content, sandboxed target testing and bounded recovery. These were added as proposed architecture safeguards. Actual deployment, numeric budgets, schema, branch names and coordinator remain open.

## 3. Exact architecture edits applied

Use section anchors rather than volatile line numbers. The following describes the actual amendments, not a future patch plan:

| Location | Exact change applied | Findings |
| --- | --- | --- |
| Header | Added review-status link and explicit nonapproval until section 8 prerequisites are resolved/tested. | All |
| Section 3, step 3 | Replaced generic repo inspection with evidence-based no-commit/all-target-absence rules; partial targets, missing branch and ambiguous responses block. | F04, F09 |
| Section 3, step 5 | Replaced generic normalization with configured wiki/ADF adapters, type validation, unsupported-content blocking and sink-level redaction. | F01, F05 |
| Section 3, step 9 | Replaced generic optimistic publishing with enforced single-publisher coordination and explicit no-CAS/no-force/base-drift rules. | F02, F03 |
| HTTP table, uncertain-write row | Required ref/commit/tree/PR reconciliation and shared bounded recovery/deadline before write replay. | F03, F07 |
| Section 5, External APIs and Execution rows | Added profile-pinned adapters, preview-only local mode until coordination, and actual sandbox/trust boundary. | F01, F02, F06 |
| Section 5, final secret-handling bullet | Made pre-parse/post-render sink checks mandatory and blocked unsafe preview as well as delivery. | F05 |
| Section 6, assumption 4 | Distinguished current run retrieval time from retained unchanged source-snapshot date and included template/Q&A version identity. | F08 |
| Section 6, Jira/PR/retry decision rows | Made deployment approval, coordinator selection and deadline/Retry-After budgets explicit delivery prerequisites. | F01, F02, F07, F11 |
| Added section 8.1 | Detailed Jira profiles, wiki/ADF semantics, inert macros, safe rendering/limits, required-content policy and source drift. | F01, F08, F09 |
| Added section 8.2 | Defined access/ref/tree evidence, pagination/truncation handling, all-versus-partial target absence and safe text-target checks. | F04, F09 |
| Added section 8.3 | Defined stable publication/plan identity, coordinator, verified branch/PR history, non-force updates, journal and partial-write reconciliation. | F02, F03, F11 |
| Added section 8.4 | Defined output allowlist, structural/encoded secret handling, every artifact sink and synthetic-canary gates. | F05 |
| Added section 8.5 | Defined finite timing/recovery settings, single retry owner, cancellation, Retry-After and fail-fast rate-limit 403. | F07 |
| Added section 8.6 | Defined test responsibility, credential-free pipeline tests, actual sandbox controls and adverse-path coverage. | F06, F10, F12 |

## 4. Approval gates and residual risk

Do not treat documentation amendments as closed engineering findings. High findings remain open until the contracts are implemented and demonstrated in tests. Before production implementation approval:

- Confirm actual Jira API/auth/profile and semantic fixture coverage.
- Approve target/config/marker/missing-field contracts and complete-tree empty-repo evidence.
- Select an enforceable publishing coordinator and approve ref/PR ownership/recovery policy.
- Approve finite retry/deadline/recovery values and target-test sandbox/trust boundaries.
- Define redaction test coverage and manual handling for ambiguous secrets/uncertain writes.

Residual risks remain: unknown secret formats, nontransactional GitHub writes, human/external ref races and cross-system source drift. The design reduces their consequences by blocking, preserving content and requiring review; it does not promise perfect redaction, exactly-once remote effects or a distributed transaction.

No tests were run for this documentation-only review. Static document diagnostics are not architecture approval or production verification.
