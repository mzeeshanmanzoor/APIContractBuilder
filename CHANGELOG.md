# Version 0.7.1 — Simplified contract builder

- Removed Spring Security/user accounts, authentication, user roles, approval requests, baseline approvals, separate operational audit history, and all associated dashboard elements and APIs.
- Removed target GitHub PR validation module, PR endpoints, PR-specific SQL initialization, gate clients, tests and target repository workflow template.
- Kept local/GitHub branch scanning, folder chooser, Swagger generation, automatic rescans, revision history, existing-contract comparison, AI documentation/examples/review, background jobs/cache, SQL and optional MongoDB.
- Kept useful runtime mapping reconciliation as an optional section of existing validation, not a separate workflow.
- Old SQL tables from previous releases are left untouched for non-destructive migration; no data is deleted. Existing saved contracts and cache remain compatible.
- Six core smoke suites passed; Maven-dependent integration tests remain for local execution.

The base is Milestone 6 with relevant documentation-verification functionality from Milestone 7. Earlier release notes below are historical; removed features are not part of 0.7.1.

# Version 0.6.0 — Milestone 6 (reliable AI, background jobs and CI)

- Fixed the hard-coded 60-second timeout and introduced a shared bounded AI HTTP/JSON gateway, configurable 300-second timeout, retries, complete-fence handling, strict parsing, and safe diagnostics.
- Added small operation/example/finding batches and safe partial completion, with configurable per-job time and item limits.
- Added project-scoped SQL cache for validated AI draft fragments; revalidate on reads, expire/prune on writes.
- Dashboard saves deterministic contracts first, then queues explicitly requested AI work on a bounded background worker. Shows progress, cache hits, status, failure reasons, and result revision. Stale jobs cannot publish over a newer revision.
- Added a synthetic Test AI connection probe and retry button on latest revisions. Shared gateway also supports existing AI review and PR advice.
- Added Python CI gate client with expected base/head SHA checks, builder CI workflow and target repository PR workflow template. Must be configured and installed by the repository owner; no GitHub writes or live deployment performed.
- Five dependency-free Java smoke tests and CI client mock tests passed. Java syntax/DOM/POM/YAML checks passed; real Spring Boot build, full JUnit tests, live Ollama/GitHub/Actions and database integrations still require local verification.

# Version 0.5.0 — Milestone 5 (folder selection, PR validation and AI review)

- Retained local and GitHub scanning, revision history, SQL and optional MongoDB.
- Added a desktop directory picker with manual path fallback and allowed-root validation.
- Added read-only PR validation, pinned base/head sources, freshness recheck and independent strict/permissive gate.
- Added SQL report history plus JSON and Markdown reports, and a PowerShell gate client.
- Added deterministic review and regression-test planning for saved revisions and PR diffs.
- Added optional generative AI review, recognized finding IDs, bounded evidence and local fallback. AI cannot alter contracts or gate decisions.
- Added dashboard PR validation and AI review tabs, core smoke checks and mock API test.
- No GitHub checks/comments or automated workflow installed; full Spring/Maven build, live GitHub and AI calls, Windows chooser and rendered dashboard need local verification.

# Version 0.4.0 — Milestone 4 (dual-source integration)

- Kept the local repository/directory option and backward-compatible local scan requests.
- Added GitHub.com repository selection, branch lookup/manual entry, optional source-module selection, public repository access and private-repository read-only credential configuration.
- Added immutable commit-pinned archive downloads using the GitHub REST API; validated inputs and redirects, bounded streaming size, safe ZIP extraction, CRC/size verification and temporary workspace cleanup.
- Added source provenance to project and revision records and optional Mongo mirror; idempotent SQL additions preserve previous local data.
- Added branch/module-separated project IDs and same-commit reuse; new commits with unchanged contract preserve revision and update latest checked SHA. GitHub branch watch polling is throttled separately.
- Added dashboard source choice, branch loading, commit display/links and latest-checked versus revision provenance.
- Added mock adapter/transport and SQL migration tests, dependency-free GitHub archive smoke test. Original and advanced regressions pass.
- GitHub PR/CI automation is not included yet. Live GitHub requests, full Maven/Spring build and database integration require local verification.

# Version 0.3.0 — Milestone 3
Advanced response/exception/security evidence, generic DTOs, examples, offline validation, YAML export, uploaded baseline comparison and advanced sample.

# Version 0.2.0 — Milestones 1–2
Local source scanner, Swagger, SQL revisions, diffs, watches, dashboard, optional AI/Mongo mirror.
