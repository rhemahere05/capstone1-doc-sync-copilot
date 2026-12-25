# Changelog

## [Unreleased]

### Added

- Java 17/Maven preview-first documentation-sync CLI, ports and adapters, and synthetic fixture tests.
- Requirements, architecture, design review, implementation plan, and Copilot review and validation guidance.

### Fixed

- Gate 6 safety findings covering encoded-secret detection, managed-section ownership, trusted endpoint and project policies, temporary test artifacts, repository evidence and path allowlists, bounded HTTP and retry handling, wiki-list fidelity, and preview line endings.

### Limitations / Deferred

- T11 publishing remains disabled pending coordinator and delivery-policy approval.
- Jira Server/DC real-instance sanitized fixtures and GitHub all-ref profile verification remain outstanding; Jira tests use synthetic fixtures.
- Dependency advisories have not been independently verified.
- Open Fiction-parity questions remain product decisions; pipeline tests do not certify product behavior.
