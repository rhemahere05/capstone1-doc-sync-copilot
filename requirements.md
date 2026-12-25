# Requirements: EPMEDUAI-3405

## 1. Source and provenance

- **Issue key:** EPMEDUAI-3405
- **Summary:** Enable Non-Fiction book filtering using existing Fiction filter categories and options
- **Source:** https://jiraeu.epam.com/browse/EPMEDUAI-3405
- **Retrieval date:** 2026-12-25 (summary and description retrieved through Jira MCP)
- **Requirements date:** 2026-12-25
- **Inputs:** Retrieved Jira story and subsequent user clarification answers.
- **Status:** Requirements only; application implementation is not authorized by this task.

The Jira story defines the product feature. Pipeline requirements below come from user clarifications, not from the story. This document paraphrases the source and records the clarified behavior; it does not claim to reproduce the description verbatim.

## 2. Scope and boundaries

### Product scope: Non-Fiction filtering

Provide Fiction-equivalent filtering for Non-Fiction browse/search results, reusing existing Fiction UI and query components where available. Include labels, ordering, controls, immediate application, selection behavior, pagination/sorting parity, selected-filter chips, URL persistence, and clear/reset controls.

**Business value:** Improve discoverability, reduce frustration and decision fatigue, and support engagement and potential conversion. Conversion improvement is a hypothesis to validate through analytics, not a guaranteed acceptance outcome.

**Preconditions:** A Non-Fiction results view exists; Fiction filtering is available as a reference; catalog attributes support format, language, publication date, and average review rating, with missing-data handling defined below.

**Affected areas:** Listing UI, catalog queries/API, data indexing, and product regression tests. Catalog browsing is public and read-only; this feature does not introduce catalog mutation or customer authentication.

### Capstone 1 scope: Automated Documentation Sync

Treat Jira ingestion, documentation synchronization, tests, and PR delivery as a separate workflow. Ingest the selected Jira issue, maintain traceable requirements/documentation, validate changes, and deliver eligible documentation changes through a PR. Pipeline behavior must not be confused with customer-facing filtering behavior.

No application code, dependency changes, commits, or PR creation are part of the current document-authoring task. The pipeline must not fabricate documentation when a repository has no commits or no target documentation. Creating this file is an explicit user-directed authoring action, not an automated empty-repository sync run.

## 3. Functional requirements

### Product requirements

| ID | Requirement |
| --- | --- |
| P-FR-01 | Non-Fiction results expose Book Format, Language, Publication Date, and Customer Reviews filters. |
| P-FR-02 | Options match the story and existing Fiction labels/values exactly; category and option ordering and controls match Fiction. Resolve any conflict with the existing implementation before implementation. |
| P-FR-03 | Apply filters immediately when a selection changes; do not require a separate Apply action. |
| P-FR-04 | Use AND logic across categories. Support multi-select with OR logic within a category only if Fiction supports it; otherwise match Fiction's single-select behavior. |
| P-FR-05 | Every returned item remains Non-Fiction and satisfies all active category predicates. Filtering must not expose Fiction results. |
| P-FR-06 | Match Fiction pagination and sorting behavior, including behavior when filters change, while ensuring results and counts reflect active filters. |
| P-FR-07 | Provide selected-filter chips, URL persistence, and individual-clear/all-clear/reset controls with Fiction-equivalent behavior. Restoring a URL restores valid selections and the corresponding results. |
| P-FR-08 | Keep items with a missing attribute eligible when its filter is inactive; exclude them when that attribute's filter is active. Other active filters still apply. |
| P-FR-09 | Publication-date filtering uses UTC, consistent inclusive bounds, and excludes future dates from date-filtered results. All windows in a request use the same reference time. |
| P-FR-10 | Customer Reviews filtering uses raw average ratings and inclusive thresholds (>= 4.0 or >= 3.0), unless Fiction explicitly defines a different calculation. |
| P-FR-11 | Normalize supported catalog filter inputs and ignore invalid/unsupported inputs without failing browsing. Invalid values must not become active predicates or active chips; preserve other valid selections. |
| P-FR-12 | Distinguish an empty catalog, zero filter matches, and a failed request; preserve active selections in all three states and allow adjustment/clearing. A failed request must not be presented as zero matches. |

#### Required option sets

| Category | Options |
| --- | --- |
| Book Format | hardcover, paperback, eBook, audiobook |
| Language | English, Spanish, French, German |
| Publication Date | last 30 days, last 6 months, last year |
| Customer Reviews | 4-stars and above, 3-stars and above |

### Pipeline requirements

| ID | Requirement |
| --- | --- |
| C-FR-01 | Validate issue keys and repository identifiers before issuing requests; reject malformed identifiers rather than repairing or silently ignoring them. |
| C-FR-02 | Retrieve Jira summary and description using read-scoped PAT/OAuth access and record issue identity, source, and retrieval date in documentation. Never invent unavailable source content. |
| C-FR-03 | Keep source-story requirements separate from clarification-derived pipeline requirements and retain a Q&A log and acceptance criteria. |
| C-FR-04 | Synchronize only designated target documentation. A repository with no commits or no target docs produces a reported no-op without fabricated docs, commits, or PRs. |
| C-FR-05 | Use a least-privilege GitHub token for the configured repository and required PR workflow; no unrelated repository or administrative access is required. |
| C-FR-06 | Validate eligible changes and use a PR delivery workflow rather than an unreviewed direct merge. Exact target docs, trigger, branches, and PR policies remain open decisions. |
| C-FR-07 | Report missing or inaccessible Jira issues/repositories distinctly from empty repositories and transport failures. Do not overwrite docs with fabricated content after failed retrieval. |

## 4. Non-functional requirements

| ID | Requirement |
| --- | --- |
| NFR-01 | Public catalog requests are read-only. Jira credentials are read-scoped; GitHub credentials use least privilege. Never commit secrets or API tokens to Git. |
| NFR-02 | Exclude/redact token values, authentication headers, cookies, and authentication query parameters from requirements.md, logs, errors, and generated artifacts, including URLs and nested failure details. Non-secret requirement descriptions may name credential types. |
| NFR-03 | Fail fast on HTTP 401 and 403 without retry. Permission-hidden 403 responses use the external state "Not Found / inaccessible" without revealing hidden resource existence. |
| NFR-04 | Retry HTTP 429, HTTP 5xx, and timeouts up to three retries after the initial attempt, using exponential backoff and jitter. Honor Retry-After when supplied. After exhaustion, report failure rather than an empty result. |
| NFR-05 | Do not retry malformed inputs or HTTP 404. Other network failures must produce a distinct failure state; broader retry eligibility must be explicitly configured rather than assumed. |
| NFR-06 | Product UI and query behavior remain consistent with Fiction. Reuse must not regress Fiction filtering, pagination, sorting, or selection behavior. |
| NFR-07 | Validate with automated product and pipeline tests, including boundary/error cases. Use `mvn test` to build and test this repository. No tests have been executed as part of this requirements-only task. |
| NFR-08 | Preserve provenance and distinguish confirmed requirements from open decisions. Do not claim measured latency, availability, conversion improvements, or successful pipeline execution without evidence. |

## 5. Q&A log

Answers consolidate the fourteen original questions into the six groups supplied by the user.

| Original questions | Topic | Confirmed answer |
| --- | --- | --- |
| 1 | Scope and boundary | Separate the product feature from Capstone 1 Automated Documentation Sync: Jira ingestion, docs, tests, and PR workflow. |
| 2–4 | Source of truth, UI, combinations | Match existing Fiction labels, ordering, and controls. Apply immediately. Use OR within a category if Fiction supports multi-select, AND across categories. Include pagination/sorting parity, chips, URL persistence, and clear/reset controls. |
| 5–7 | Missing fields, dates, ratings | Missing attributes remain eligible when that filter is off and are excluded when active. Use UTC and consistent inclusive bounds; exclude future dates. Use raw rating averages unless Fiction specifies otherwise. |
| 8–9 | Auth and resilience | Public/read-only catalog. Read-scoped Jira PAT/OAuth and least-privilege GitHub token. Fail fast on 401/403; retry 429/5xx/timeouts up to three times with exponential backoff and jitter. |
| 10–11 | Secrets and validation | Redact tokens, headers, cookies, and auth query params from docs, logs, errors, and artifacts. Normalize/ignore invalid catalog filters; reject malformed issue keys/repo IDs. |
| 12–14 | Not Found, empty repos, result states | Treat 404 and permission-hidden 403 as "Not Found / inaccessible". No commits or no target docs means a no-op without fabricated docs. Distinguish empty catalog, zero matches, and failed requests; preserve active selections. |

## 6. Acceptance criteria

### Product feature

1. **Categories and options:** Given a Non-Fiction browse/search page, when it loads, all four categories and the exact option sets above are available with Fiction-equivalent ordering and controls.
2. **Format:** When hardcover is selected, only hardcover Non-Fiction books appear.
3. **Language:** When French is selected, only French-language Non-Fiction books appear.
4. **Dates:** When last 6 months is selected, only Non-Fiction books within the configured UTC inclusive window appear; dates after the reference time are excluded.
5. **Reviews:** When 4-stars and above is selected, only books with average rating >= 4.0 appear using raw values unless Fiction specifies otherwise; unrated books are excluded. The 3-star option applies the analogous threshold.
6. **Combination:** When eBook and Spanish are selected, every result matches both. Where Fiction allows multiple formats, selecting hardcover and eBook matches either format while retaining AND logic with other categories.
7. **Immediate change:** Changing last year to last 30 days immediately refreshes results using the new predicate and Fiction-equivalent pagination/sorting behavior.
8. **Missing attributes:** A book missing an attribute remains eligible with that category inactive, subject to other filters; activating the category excludes it.
9. **Selection controls and persistence:** Chips reflect valid selections, individual/all-clear/reset controls update results immediately, and a persisted URL restores valid selections and results consistently with Fiction.
10. **No matches:** A filter combination yielding zero matches shows a no-matches state, retains selections, and permits adjustment/clearing.
11. **Empty catalog and failure:** An empty underlying catalog and a failed request each show distinct states, neither is mislabeled as zero filter matches, and selections remain available.
12. **Invalid filters:** Invalid/unsupported catalog inputs are ignored after supported normalization; valid filters still apply, and invalid values do not appear as active chips or reach unsafe query execution.
13. **Regression:** Fiction filtering, ordering, controls, pagination, sorting, and selection behavior continue to work after component reuse.

### Capstone 1 pipeline

14. **Provenance:** Successful Jira ingestion records the correct issue key, summary, description-derived requirements, source, and actual retrieval date without secrets.
15. **Input rejection:** A malformed issue key or repository identifier is rejected before external requests, with a sanitized validation message.
16. **Authorization failure:** 401/403 ends processing without retry; a permission-hidden 403 is reported as "Not Found / inaccessible" without disclosing resource existence or credentials.
17. **Not Found:** 404 produces "Not Found / inaccessible", no retry, no fabricated source content, and no replacement of existing docs with failure content.
18. **Transient failure:** For 429/5xx/timeouts, no more than three retries follow the initial request, with exponential backoff and jitter; Retry-After is honored. Exhaustion reports a sanitized failure and does not deliver incomplete docs as a successful sync.
19. **Empty repository:** No commits or no target documentation produces a reported no-op without fabricated documents, commits, or PRs.
20. **Secret safety:** Credentials placed in headers, cookies, URLs, query params, or failure payloads are absent/redacted from documentation, logs, errors, and artifacts.
21. **Validation and delivery:** An eligible documentation change follows the configured tests and PR workflow; `mvn test` is the repository build/test command. The current task creates only this document.

## 7. Explicit edge-case rules

| Condition | Required behavior |
| --- | --- |
| Missing/null format, language, publication date, or rating | Keep eligible with corresponding filter off; exclude with it on. Never bypass other active predicates. |
| Exact lower/upper publication boundary | Include values at either bound, using UTC and a single reference time. |
| Future publication date | Exclude from publication-date filtered results; no global unfiltered-catalog exclusion is inferred. |
| Rating exactly 3.0 or 4.0 | Include at the corresponding inclusive threshold; do not round up sub-threshold values unless Fiction explicitly requires it. |
| Multiple options in one category | OR only where Fiction supports multi-select; otherwise match its single-select behavior. |
| Multiple active categories | AND across category predicates; results must remain Non-Fiction. |
| Unknown/malformed catalog filter or persisted URL value | Normalize supported forms; ignore invalid values and retain other valid selections. Do not activate invalid chips. |
| Underlying catalog has no books | Show a distinct empty-catalog message; preserve selections and clear/reset controls. |
| Catalog has books but none match | Show a distinct no-matches message; preserve selections and permit adjustment. |
| Catalog request fails | Show a distinct request-failure message, preserve selections, and do not interpret failure as an empty dataset. |
| HTTP 401 | Fail fast; show sanitized authentication failure; do not retry or expose credentials. |
| HTTP 403 | Fail fast; no retries. If permission hides existence, report "Not Found / inaccessible". |
| HTTP 404 for Jira issue/repository | Report "Not Found / inaccessible" without retry or fabricated content. |
| HTTP 429, 5xx, or timeout | Initial attempt plus at most three retries with exponential backoff and jitter; honor Retry-After; report failure on exhaustion. |
| Other network failure | Report sanitized transport failure, not Not Found or an empty repository; do not assume additional retry rules. |
| Repository has no commits | Report no-op; do not create docs, commits, or PRs during automated sync. |
| Repository has commits but no target docs | Report no-op; do not fabricate targets or create a PR. |
| Jira retrieval fails | Do not invent summary/description or replace existing target docs with error-derived requirements. |
| Secret appears in request/error data | Redact before formatting, logging, or emitting any artifact, including this document. |

## 8. Open implementation decisions

These are not authorization to guess or implement additional behavior:

- Locate and verify the existing Fiction implementation, including any conflict with the story's exact option labels, rating calculation, and multi-select behavior.
- Confirm whether last 6 months/last year mean calendar subtraction or fixed durations, and how date-only catalog values map to UTC boundaries. UTC and inclusivity are already mandatory.
- Confirm whether future-dated titles should also be excluded with no date filter; the date-filtered exclusion is mandatory.
- Define accepted catalog normalization forms, issue-key syntax for this Jira instance, and supported repository identifier forms.
- Configure retry base delay, delay cap, timeout values, jitter method, and any retryable network errors beyond the specified timeouts.
- Designate pipeline target docs, repository, trigger, branches, test scope, PR/update policy, and behavior for missing optional Jira fields or missing summary/description. Missing content must never be fabricated.
- Define exact UI/error message wording and any measurable performance or accessibility targets; no numeric service targets were supplied.
