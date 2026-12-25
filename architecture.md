# Architecture: Automated Documentation Sync

- **Supporting issue:** EPMEDUAI-3405 — Enable Non-Fiction book filtering using existing Fiction filter categories and options
- **Architecture date:** 2026-12-25
- **Requirements source:** [requirements.md](requirements.md), based on Jira MCP retrieval dated 2026-12-25 and user clarifications.
- **Status:** Proposed architecture only; no application implementation, dependency changes, commits, or PR creation are authorized by this task.
- **Review status:** Revised after [design-review.md](design-review.md). Not production-approved: the delivery prerequisites in section 8 must be resolved and tested first. Review safeguards are recommendations, not new user-approved requirements.

## 1. Recommendation and rationale

Use a **CLI-first modular monolith with ports and adapters**, executed as a short-lived Java process locally or in CI. A single orchestration service coordinates Jira ingestion, repository inspection, safe document transformation, validation, and GitHub PR delivery. Keep domain policies independent of HTTP, GitHub payloads, and CLI parsing.

This fits the current Java 17/Maven skeleton and the small, sequential workflow. It offers testable failure paths without requiring microservices, a database, queue, or always-on server. Explicit gates ensure that inaccessible resources, missing target docs, failed validation, or exhausted retries cannot become fabricated documentation or successful deliveries.

**Separate concerns:** EPMEDUAI-3405 is product content to document, not catalog functionality to implement in this pipeline. Preserve Fiction-parity requirements, product acceptance criteria, clarification answers, and open product decisions as content. Do not add a catalog service or infer that documentation tests prove the product works.

**Recommended initial mode:** Plan/dry-run by default; require an explicit delivery option to publish an approved, validated change through a PR. This is a proposed safety default, not an already implemented capability.

## 2. Component and data-flow diagram

```mermaid
flowchart TD
    Caller[Local CLI or CI job] --> Entry[CLI adapter]
    Config[Non-secret configuration] --> Entry
    Vault[Environment or CI secret store] --> Credentials[Credential provider]
    Entry --> Validate[Validate identifiers and configuration]
    Validate -->|Invalid| Invalid[Validation failure - no external requests]
    Validate --> Orchestrator[Sync orchestration service]
    Orchestrator --> Repo[GitHub repository inspection adapter]
    Credentials -.-> Repo
    Repo <--> GitHub[GitHub REST API]
    Repo -->|404 or permission-hidden 403| Missing[Not Found / inaccessible - stop]
    Repo -->|No commits or no target docs| Empty[Reported no-op - no writes or PR]
    Repo -->|Eligible snapshot| JiraAdapter[Jira ingestion adapter]
    Credentials -.-> JiraAdapter
    JiraAdapter <--> Jira[Jira read API]
    JiraAdapter -->|404 or permission-hidden 403| Missing
    JiraAdapter -->|Successful response| Safe[Redact and validate source content]
    Safe --> Model[Sanitized issue snapshot plus approved clarifications]
    Model --> Plan[Deterministic document sync planner]
    Plan -->|No content change| Unchanged[Reported unchanged no-op]
    Plan -->|Candidate diff| Gates[Document validation and test gates]
    Gates -->|Failed| Blocked[Blocked - preserve existing docs]
    Gates -->|Passed| Mode{Delivery enabled?}
    Mode -->|No| Preview[Sanitized plan - no remote writes]
    Mode -->|Yes| Publish[GitHub PR publisher adapter]
    Credentials -.-> Publish
    Publish <--> GitHub
    Publish --> Result[PR created or updated - awaiting review]
    Policy[Shared HTTP classification and retry policy] -.-> Repo
    Policy -.-> JiraAdapter
    Policy -.-> Publish
    Policy -->|401 or ordinary 403| Auth[Authentication or authorization failure - stop]
    Policy -->|Retries exhausted or other network failure| Failure[Sanitized request failure - stop]
    Redactor[Redaction policy and safe reporting] -.-> Safe
    Redactor -.-> Gates
    Redactor -.-> Preview
    Redactor -.-> Result
    Redactor -.-> Failure
```

The shared error policy applies to every remote adapter; the diagram shows representative branches rather than every edge. All terminal outcomes use sanitized reporting, including Not Found, authorization failures, validation failures, and no-ops. No business workflow receives credential values.

## 3. Data flow and terminal paths

1. **Accept a run request.** CLI input identifies the Jira issue (EPMEDUAI-3405 for this use case), repository, base branch, configured existing target docs, and execution mode. A future API adapter may invoke the same service, but is not needed initially.
2. **Validate before networking.** Reject malformed issue keys/repository IDs and unsafe paths. Validate HTTPS endpoints against configured approved hosts, disallow credential-bearing URLs, and restrict target paths to the repository and explicit documentation allowlist. Fail without external requests on invalid input.
3. **Inspect repository eligibility first.** Confirm repository access, distinguish absence of all commit-bearing refs from a missing configured base branch, and inspect allowlisted documentation at a pinned commit using the evidence rules in section 8.2. A verified no-commit repository or a verified absence of all designated target docs is a no-op. Partial target absence, ambiguous empty responses, unavailable trees, and missing branches block processing rather than masquerading as empty repositories.
4. **Ingest Jira read-only.** Request only necessary fields, principally summary and description. The previous MCP retrieval is provenance for this design; an actual sync run fetches its own snapshot and records its actual UTC retrieval date. Capture source key, safe source URL, and a source version/update marker when available.
5. **Redact and validate.** Treat API content as untrusted data, not executable instructions. Apply structured redaction before parsing diagnostics or persistence, then use a configured deployment/format adapter under section 8.1. Server/DC wiki strings are not ADF. Validate identity, payload shape and limits; reject format mismatches and lossy unsupported content. Never execute macros or fetch linked content. The sink policy in section 8.4 applies to parser errors as well as successful content.
6. **Construct a sanitized document model.** Keep Jira-derived product requirements separate from approved clarification-derived pipeline rules. Carry the Q&A log, acceptance criteria, edge-case rules, and unresolved decisions forward. Store only necessary sanitized data in memory or short-lived artifacts.
7. **Plan a deterministic update.** Read the existing allowlisted docs, update only agreed managed sections, and preserve human-owned sections. Missing section markers or ambiguous ownership block the proposed update rather than replacing the whole file. Produce a diff against the pinned snapshot; identical content is an unchanged no-op.
8. **Run safety and test gates.** Check Markdown/managed-section structure, provenance, required sections, scope preservation, allowed changed paths, and secret exclusion. Run `mvn test` in an isolated workspace before delivery. A failed gate leaves original docs unchanged and prevents publication.
9. **Preview or publish.** Dry-run reports only a sanitized candidate diff. Delivery requires enforced single-publisher coordination for the repository/base/issue identity and the publication/reconciliation contract in section 8.3. Never directly merge, force-push, delete/recreate a conflicting branch, or assume a ref update is compare-and-swap. Base drift or human edits block the current plan; no unbounded re-plan loop is permitted.
10. **Report a typed result.** Distinguish invalid input, authentication/authorization failure, Not Found/inaccessible, no commits, no target docs, unchanged content, missing/invalid source, test failure, transient request exhaustion, preview, and PR delivery. A PR result means submitted for review, not merged or deployed.

### HTTP and retry rules

| Condition | Pipeline behavior |
| --- | --- |
| 401 | Fail fast as authentication failure; do not retry. |
| 403 | Fail fast; permission-hidden responses use **Not Found / inaccessible**. If the provider cannot safely distinguish, use the non-disclosing inaccessible classification. |
| 404 on issue/repository | **Not Found / inaccessible**, no retry, no fabricated source or replacement docs. A missing target file in a confirmed accessible repository is evaluated as target absence, not repository absence. |
| 429, 5xx, timeout | Initial attempt plus at most three retries; exponential backoff with jitter, honoring Retry-After when present. On exhaustion, report request failure, not empty data. |
| Other network failure | Sanitized transport failure; do not assume retry eligibility beyond the confirmed policy. |
| Error/timeout during a remote write | Reconcile actual refs, commit/tree identity, and PR head/base under section 8.3 before any retry. Unknown completion yields uncertain delivery, not an unconditional replay. All reads/writes share the run deadline and bounded recovery budget in section 8.5. |

An empty-repository no-op requires positive evidence from a successful repository inspection. Existing docs remain intact on Jira failure. A partial publication failure may leave a branch or commit; record sanitized reconciliation information, do not report success, and do not delete resources not proven to be owned by this run.

## 4. Key components and responsibilities

All component names below are conceptual, not existing classes.

| Component | Responsibility and boundary |
| --- | --- |
| CLI adapter | Parse non-secret inputs; expose plan/delivery modes and stable result codes. No business rules or tokens in command-line arguments. |
| Sync orchestration service | Enforce stage ordering and gates; coordinate ports; prevent writes on no-op/error paths. |
| Configuration validator | Validate identifiers, hosts, branch and documentation policies, timeouts, and allowed paths before remote work. |
| Credential provider | Supply Jira read credentials and repository-scoped GitHub permissions only to adapters; exclude values from serialization and diagnostic output. |
| Jira source port/adapter | Retrieve necessary fields, classify API responses, normalize provider-specific formats, and produce source provenance. |
| Repository inspection port/adapter | Confirm access, commits, base ref, existing targets, and snapshot identity without mutating repository state. |
| Redactor and safe reporter | Remove credentials from source text, URLs, nested errors, logs, previews, commit/PR text, and artifacts. Do not log raw HTTP bodies or headers. |
| Sanitized document model | Represent source identity/content, approved clarifications, traceability, and open questions independently of transport payloads. |
| Document sync planner | Compute deterministic managed-section updates and diffs; preserve human-authored content; detect unchanged results. |
| Validation/test gate | Check content, secret safety, ownership, changed-path allowlist, and Maven tests; block unsafe delivery. |
| PR publisher port/adapter | Publish validated documentation only, handle optimistic concurrency and duplicate detection, and submit for review without merging. |
| HTTP resilience policy | Centralize status classification, bounded retries, timeouts, jitter, Retry-After handling, and write reconciliation. |
| Run result/report | Emit sanitized stage/status, issue/repository identifiers, attempt counts, no-op reason, and safe PR reference. Never imply a failed run succeeded. |

## 5. Technology choices and boundaries

| Area | Recommendation |
| --- | --- |
| Runtime/build | Keep existing **Java 17**, UTF-8, and **Maven**. Current build uses compiler plugin 3.13.0 and Surefire 3.2.5; tests use JUnit Jupiter 5.10.2. |
| Application shape | Single executable CLI application with internal ports/adapters; no Spring/server requirement initially. CLI packaging and parser library remain to be selected. |
| External APIs | Jira REST read adapter with explicitly configured deployment and description format (section 8.1); GitHub REST repository/tree/ref/commit/PR adapter (sections 8.2–8.3). Pin supported API behavior and test fixtures. No MCP runtime dependency is required. |
| HTTP/JSON | Prefer JDK `HttpClient` for bounded requests; propose Jackson for typed JSON decoding. No production HTTP/JSON dependency has been added; versions must be selected and security-reviewed before implementation. |
| Document generation | Deterministic Markdown templates plus explicit managed sections; avoid a generative model in the initial pipeline. If introduced later, treat its output as untrusted and require the same validation/review gates. |
| Repository changes | Prefer GitHub APIs for documentation-only publication with snapshot/SHA checks. Use an ephemeral checkout for validation; Git transport may be substituted if the agreed workflow needs it. |
| Testing | JUnit tests with fake ports, injectable clock/sleeper/randomness, and local HTTP fixtures for retry/auth/format behavior. `mvn test` is the mandated command; never require live tokens for ordinary unit tests. |
| Execution | Local CLI preview first; delivery only after single-publisher coordination is configured. Run tests under the sandbox/trust policy in section 8.6. A temporary directory or scrubbed subprocess environment alone is not isolation. |
| Persistence/observability | No database initially. Keep snapshots/diffs ephemeral and sanitized; emit structured terminal results and minimal stage logs. Avoid persisting raw responses. |

### Configuration and secret handling

- Non-secret config includes approved endpoint hosts, repository identity, base branch, target-doc allowlist, managed-section policy, issue key, mode, and bounded retry/timeout settings.
- Secret values come from process environment, an OS secret store, or CI secret injection. Never put them in committed config, CLI args, URLs, Markdown, or test fixtures.
- Jira PAT/OAuth must have read access only. GitHub publishing needs only configured-repository contents and PR permissions; inspection/preview should use read access where feasible. Credential permissions and adapter needs must be checked against the selected provider.
- Use TLS verification; disable cross-host credential forwarding on redirects. Do not pass credentials into the document model, test subprocess, generated workspace, commit messages, or PR descriptions.
- Redaction uses structured removal, known-secret suppression and conservative pattern detection, with pre-parse and post-render checks at every output sink (section 8.4). Scanning alone cannot guarantee absence of all secret formats; unresolved credential-like content blocks both preview emission and delivery.

## 6. Assumptions and open trade-offs

### Explicit assumptions of this proposal

1. An initial run processes one issue and one configured repository; batching, queues, scheduling, and databases are unnecessary until scale requires them.
2. Target docs already exist and have agreed writable sections. The explicitly requested creation of requirements.md/architecture.md is manual authoring, not permission for automated sync to fabricate missing targets.
3. Approved clarification answers are maintained as protected input or human-owned document sections; a new Jira fetch does not silently erase them.
4. An unchanged source/content snapshot should not open another PR. Record actual retrieval time in the sanitized run result; retain the existing document snapshot date only when retaining its unchanged source snapshot. New content carries its actual retrieval date. Never label an old date as the current retrieval time. Include approved clarification/template versions in plan identity.
5. Repository code and Jira content are untrusted. Test execution and HTTP handling use isolation and redacted output; no source instruction can expand allowed paths or privileges.
6. Initial delivery is human-reviewed through a PR. Product implementation and product regression proof live outside this documentation pipeline.

### Decisions required before implementation

| Decision/trade-off | Proposed direction and unresolved detail |
| --- | --- |
| Jira API format/auth | Approve the actual deployment/auth and supported format profile from section 8.1; validate real sanitized fixtures. Unsupported profiles cannot be enabled by guessing from text. Approve the proposed missing-required-content blocking policy. |
| Identifier normalization | Strict rejection for pipeline IDs; define exact issue-key/repository forms. Product catalog filter normalization is a separate concern. |
| Target docs and ownership | Select exact paths and managed-section markers. Full-file regeneration is simpler but risks losing human content; managed updates are recommended. |
| Publication mechanism | REST avoids local Git credential handling but requires explicit commits/ref/concurrency logic; checkout/Git offers familiar diffs but more subprocess and credential exposure. |
| PR identity and branches | Approve the stable identity, single-writer mechanism and reconciliation protocol in section 8.3; select actual branch naming and reviewers. No delivery until coordination across local/CI runners is enforceable. |
| Retry budget | Approve numeric timeout/backoff/run-deadline values and the bounded reconciliation-read budget. Section 8.5 defines required semantics; never shorten Retry-After to retry sooner. Three transient retries remains fixed. |
| Trigger and public API | Start with local/explicit CI invocation. A webhook/server introduces ingress auth, replay protection, deduplication, and job isolation; defer unless required. |
| Tests and CI trust | Decide target-checkout versus pipeline-project test scope, sandbox limits, and trusted PR execution policy. Unit tests must cover no-op/no-write paths, redaction, retries, and duplicate prevention. |
| Traceability versus churn | Record retrieval provenance for changed snapshots, preserve approved Q&A, and avoid timestamp-only PRs; agree schema and source-version handling. |
| Product ambiguities | Fiction labels/multi-select/rating behavior and date-window semantics remain open in requirements.md; retain them explicitly rather than choosing product behavior in the sync layer. |
| Performance and retention | Agree payload limits, workspace cleanup, artifact retention, and any latency/availability targets. No measured service guarantees are claimed. |

## 7. Requirements coverage and validation plan

- **C-FR-01 / NFR-05:** Pre-network identifier/config validation and distinct error classification.
- **C-FR-02–03 / NFR-08:** Jira read ingestion, sanitized provenance, protected Q&A, separate product/pipeline requirements.
- **C-FR-04 / C-FR-07:** Positive repository eligibility checks; explicit Not Found, no-commit, and no-target-doc paths with no writes.
- **C-FR-05–06 / NFR-01:** Least-privilege adapters, gated publication, human-reviewed PRs.
- **NFR-02–04:** Cross-cutting redaction, fail-fast auth, bounded transient retries and safe reconciliation.
- **NFR-07:** Test the planner, result states, source normalization, secret exclusion, retry counts, human-section preservation, and remote no-write assertions using `mvn test`.

This document proposes architecture only. Mermaid is documentation, not application code. No build/test run or successful pipeline execution is claimed for this authoring task.

## 8. Review-required safety contracts

These contracts close design gaps identified in design-review.md. They are proposed safeguards; actual deployment settings and delivery coordination still require approval and tests.

### 8.1 Jira deployment, parsing and source integrity

- Configure deployment, API version, authentication flow, and description profile explicitly. Server/DC commonly returns wiki-markup description strings; Cloud API v3 commonly returns ADF objects, while other API/profile combinations may return strings. Deployment alone does not prove the field format. Validate the expected type/schema and reject mismatches instead of guessing.
- Keep separate wiki-string and ADF-tree normalizers feeding a common safe document model. JSON decoding is not semantic ADF parsing; Jackson alone is not a renderer. Initially enable only the profile verified against the actual Jira instance; dual-format support requires independent fixture coverage.
- For ADF, define a versioned node/mark mapping for paragraphs, headings, lists, tables, code, links and text. Handle mentions with approved display text rather than fetching profiles. For wiki markup, define mappings for corresponding constructs and escaped delimiters, including expand/status macros used by this story. Macros are inert content: never execute them or fetch attachments, includes, remote links or rendered HTML.
- Unknown semantic nodes/macros, malformed ASTs, unsupported tables or loss of substantive text block sync with a sanitized unsupported-content result. Do not silently drop acceptance criteria or substitute fabricated text. Nonessential formatting degradation needs an explicit approved policy and visible warning.
- Escape raw HTML and unsafe Markdown delimiters; allow only approved link schemes and redact URLs. Set input-byte, AST-depth, node-count and output-size limits. Parser diagnostics expose location/category, not raw text fragments.
- Proposed required-content policy: blank/null summary or description, mismatched key, invalid payload or unsupported format blocks delivery and preserves docs. Optional fields may be absent without fabricated defaults. Define the optional-field schema before implementation.
- Pin a validated issue snapshot with key, source update marker when available, normalized content identity and retrieval time. Recheck for source drift before publication; if changed, stop the current plan. No claim of atomic consistency across Jira and GitHub is made.

### 8.2 Repository eligibility and target-file evidence

1. Confirm repository metadata access first. 404 or permission-hidden 403 means inaccessible; 401/403 never retries. Repository metadata size or a missing base-ref response is not proof of no commits.
2. Resolve the configured base ref. If it is missing, inspect the provider's commit/ref evidence with complete pagination and supported empty-repository semantics. A default-branch commit or another commit-bearing branch/tag proves the repository is not empty; a missing configured base then yields a configuration failure.
3. Declare NO_COMMITS only with explicit supported provider evidence and successful access checks, including absence of commit-bearing refs. Generic 404/409/422 responses, transient errors, incomplete pagination or contradictory evidence yield blocked/unknown state, not a no-op. Pin and test the exact GitHub API profile; do not invent a commit-count field in repository metadata.
4. With a valid base commit, inspect the complete tree for configured target paths. A truncated recursive tree must be completed by subtree traversal, or processing blocks. Path-level 404 alone is insufficient: verify absence in the pinned tree so inaccessible content is not confused with a missing file.
5. An empty target allowlist is invalid config. If all designated targets are absent in a verified tree, return NO_TARGET_DOCS without writes. If only some are absent, block as partial target mismatch pending explicit policy; do not fabricate missing files or silently deliver a subset.
6. Targets must be ordinary supported text blobs, within byte limits, with validated UTF-8 and section ownership. Reject symlinks, submodules, traversal, case-colliding paths and ambiguous markers. Any retrieval failure blocks rather than declaring absence.

### 8.3 GitHub publication, concurrency and partial writes

- Define a stable publication identity from canonical repository ID, base branch and issue key; use a stable dedicated branch for that identity. A random run ID may identify diagnostics but must not create a new branch/PR on every retry. Define plan identity from source snapshot, approved clarification/template versions, target paths, base commit and candidate content.
- Delivery requires a single-writer coordinator shared by every publisher for that identity. A local file lock does not coordinate CI; CI-only concurrency does not coordinate arbitrary local delivery. Until a single controlled publisher or shared coordinator is selected, local runs remain preview-only. Detect lease loss and stop publishing.
- Ref rechecks are not atomic expected-old-SHA checks. GitHub non-force ref updates prevent non-fast-forward replacement but are not compare-and-swap. Serialization reduces bot races; human/ref races still require graph and ownership checks and must never be hidden by force updates.
- Preflight reads the base/head refs and all matching PRs filtered by repository, exact head branch and base. Zero/one match is eligible; multiple matches block. An existing branch requires verified expected parent/tree/changed-path history and known publication state, not just a prefix, author, title or editable marker. Any unknown/human changes block. A closed unmerged PR blocks pending an explicit policy; do not silently reopen it. A merged PR requires a fresh reviewed publication cycle against the current base.
- Build one tree/commit containing only approved documentation changes; update/create the dedicated ref without force. For an existing verified bot branch, the new commit descends from the observed branch head. Base drift after validation stops the plan; incompatible ancestry or human edits require manual resolution, not a rebase-and-force workaround. Preserve the base branch untouched.
- Maintain a sanitized publication journal outside target docs containing identity, observed base/head, candidate tree, returned commit SHA and stage. It supports recovery but is not proof of remote completion. No secret-bearing request bodies are persisted.
- Reconcile uncertain writes in order: read current ref, inspect commit parent/tree and changed paths, then query exact head/base PRs. If the intended commit is reachable and the expected single PR exists, report its verified state. If the ref advanced with unknown content, stop. If a commit/ref exists without a PR, attempt PR creation only after confirming absence; a lost PR-create response must be queried before replay. If absence/completion cannot be established, report UNCERTAIN_DELIVERY without another write.
- Recovery is bounded by section 8.5; do not automatically delete branches or orphan commits. Partial writes are not transactional and may remain for manual reconciliation. Branch cleanup and PR-close/reopen rules require separate approval. Tests must cover simultaneous runs, humans editing refs, lost responses at each write, base force-push, duplicate PRs and repeat invocation.

### 8.4 Redaction and output-sink contract

- Prefer allowlisted structured reporting: stage, normalized status, request correlation ID when safe and attempt count. Never emit raw response bodies, headers, exception causes/stack traces, parser excerpts or redirect Location values. Disabled debug logging must not be a bypass.
- Remove authentication headers and all cookies structurally. Suppress complete known credential values plus bounded URL/JSON-escaped forms. Parse URLs and query keys case-insensitively; remove credential-bearing userinfo and authentication parameters before formatting, including encoded keys/values. Do not rely on one token regex or repeated unbounded decoding.
- Conservative detectors include PAT/token families, bearer/basic credentials, JWTs, private keys and secret assignments. Jira/OAuth tokens can be opaque, so known-secret suppression and output minimization remain essential. Unknown credential-like content blocks output pending review; never claim regex scanning proves safety.
- Apply checks to both new and existing target content, rendered docs, candidate diffs, commit/PR text, run results, test output, diagnostics and stored artifacts. An existing human-owned secret blocks publication/preview; do not automatically rewrite protected sections or print the suspected value.
- Test with synthetic canaries in source text, encoded URLs, JSON, macros, parser failures, redirects, retry messages and subprocess output. Assert no canary or credential-derived fragment reaches any sink. Treat detection ambiguity as a block, not a warning that still publishes.

### 8.5 Bounded resilience and deadline semantics

- Three retries means at most four attempts per eligible logical request, not three retries per nested layer. Disable overlapping SDK/client retries. Only 429/5xx/timeouts are confirmed retryable; 401/403/404 and validation errors fail fast.
- Require validated finite connect/request timeouts, backoff base/cap, full-jitter policy, total run deadline and reconciliation-read limit before delivery. Numeric values remain open; absence of settings must not imply infinite waits.
- Use capped exponential backoff with jitter. Parse Retry-After as delta seconds or HTTP date using a UTC clock; never retry before its valid minimum delay. If it exceeds the remaining run deadline, stop/defer with a rate-limit result instead of truncating it and retrying early. Malformed values use the configured fallback policy.
- Include sleeps, reconciliation reads and test execution in the run deadline; cancellation or budget exhaustion stops further writes. Reconciliation GETs have their own attempt caps but also consume the shared finite recovery-read limit. Write retries require conclusive reconciliation first.
- GitHub secondary-rate-limit 403 remains fail-fast under the user's confirmed policy, even if the provider suggests waiting. Changing that behavior requires an explicit requirements change.

### 8.6 Test isolation and responsibility boundary

- Pipeline tests validate C-FR requirements, applicable pipeline NFRs, documentation fidelity and preservation of product criteria. Product owners validate P-FR behavior and Fiction regressions; the sync pipeline does not certify catalog functionality. Keep requirements.md as the explicitly requested combined document with separate scopes.
- Run `mvn test` against the trusted pipeline project without live credentials using fake ports/local fixtures. Mocking libraries are optional; JUnit and a local fixture server can suffice. Select dependencies only when implementation warrants them and security-review chosen versions.
- Executing Maven from a target repository executes its plugins/extensions and potentially arbitrary code. Do not run it in the credential-bearing CLI host. If required, use a separate disposable sandbox/job with no tokens, cloud metadata, host/home/Maven settings mounts or publishing access, restricted network/filesystem, and finite CPU/time/output budgets. Environment scrubbing alone is insufficient.
- CI checks on PRs receive no Jira/publishing secrets and cannot trigger privileged delivery from untrusted input. Use a separate trusted publishing stage. If sandbox/trust controls are unavailable, block the required test gate; do not report unexecuted tests as passed.
- Gate coverage includes semantic fixtures for the story's wiki macros/ADF equivalents, complete-tree eligibility, partial target absence, secret canaries, bounded retries, branch races, lost-write responses, unchanged no-ops and zero remote writes on all blocked paths. Approval requires demonstrated tests, not just documented intent.

