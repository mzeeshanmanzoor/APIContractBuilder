# Generative AI API Contract Builder

- **Developed By:** Zeeshan Manzoor
- **Version:** 1.0
- **GitHub Repository:** [View Source Code](https://github.com/mzeeshanmanzoor/ai-api-contract-builder)
- **Technology Stack:** Java 21 · Spring Boot 3.5.7 · Spring JDBC · SQL (H2 / PostgreSQL) · MongoDB (optional) · OpenAPI 3.0.3 · Swagger UI · Ollama / OpenAI-compatible AI
- **Target Outcome:** Greater than 10% improvement in backend documentation efficiency


A tool that scans Spring Boot controllers and Java DTOs, automatically generates API contracts, identifies contract changes, and keeps an immutable history of generated Swagger documentation. It supports local project directories and GitHub.com repositories without building or running the target application.

## Quick start

Already have Java 21 and Maven? Open the extracted folder containing pom.xml in IntelliJ, select Java 21, and run ContractBuilderApplication. Or use a terminal in that folder:

```powershell
mvn clean test
mvn spring-boot:run
```

Open [http://localhost:8090](http://localhost:8090) → Use included sample project → Generate contract → View Swagger. No Ollama, PostgreSQL, MongoDB, GitHub credential or target application startup is needed for this basic demo.

See [execution steps](#5-execution-steps) for the complete IntelliJ walkthrough and [Ollama setup](#7-enable-generative-ai-with-ollama) for optional AI.

## Table of contents

- [1. Project objective and scope](#1-project-objective-and-scope)
- [2. Complete feature inventory](#2-complete-feature-inventory)
- [3. Architecture and technology stack](#3-architecture-and-technology-stack)
- [4. Prerequisites](#4-prerequisites)
- [5. Execution steps](#5-execution-steps)
- [6. Using the application](#6-using-the-application)
- [7. Enable Generative AI with Ollama](#7-enable-generative-ai-with-ollama)
- [8. GitHub repository integration](#8-github-repository-integration)
- [9. SQL and MongoDB configuration](#9-sql-and-mongodb-configuration)
- [10. Configuration reference](#10-configuration-reference)
- [11. Management REST API](#11-management-rest-api)
- [12. Project structure](#12-project-structure)
- [13. Testing and demonstration](#13-testing-and-demonstration)
- [14. Troubleshooting](#14-troubleshooting)
- [15. Security, limitations, and upgrades](#15-security-limitations-and-upgrades)
- [16. Measuring the efficiency improvement](#16-measuring-the-efficiency-improvement)
- [17. Roadmap](#17-roadmap)

## 1. Project objective and scope

API consumers, frontend engineers, QA, and integration teams need correct documentation. Manually creating and updating Swagger contracts for changing Spring Boot APIs takes time and can cause mismatches between implementation and documentation.

The objective of this project is to reduce that manual effort through deterministic Java source analysis and optional Generative AI enrichment. The target is **greater than 10% improvement in the backend development time spent on API documentation and maintenance**, without sacrificing contract accuracy.

### What the application does

1. Reads Java source from a selected local directory or authorized GitHub branch.
2. Identifies controllers, HTTP operations, parameters, DTOs, response evidence, and supported security annotations.
3. Generates OpenAPI JSON and presents it in Swagger UI; also exports YAML.
4. Saves the contract and a structural change report in SQL, with an optional MongoDB mirror.
5. Rescans projects manually or periodically and creates a new revision when the source-derived contract changes.
6. Optionally uses an AI model to draft missing documentation, suggest validated examples, and provide review/test guidance.

No target application startup is required. The target's Maven/Gradle dependencies do not need to be installed. The builder itself requires Java and Maven to build.

### Intentionally out of scope

The builder is a read-only documentation utility. It does not generate or change target application source, commit Swagger files to repositories, execute target APIs, configure production security, or deploy applications. The simplified release has no user login, roles, approval submission, separate operational audit workflow, or GitHub pull request validation. **GitHub repository and branch scanning remains fully available.**

## 2. Complete feature inventory

### 2.1 Source discovery and project selection

| Feature | Implementation |
| --- | --- |
| Local directory scanning | Scan a local project, a module, or a Java source directory. Understands multi-module layouts and nested source trees. |
| Desktop folder chooser | Browse folder opens an operating-system-styled Java Swing directory chooser on the machine running the builder. Typed paths remain supported. |
| Read-only source processing | Reads Java files without compiling the target, invoking builds, executing code, running Git hooks, or modifying source files. |
| GitHub source scanning | Resolve a github.com repository by URL or owner/repository, load branches, optionally select a module, and scan a commit-pinned source archive. |
| Private repository access | Optional authorized read-only GitHub credential configured on the builder host, never in a scan request or repository URL. |
| Source provenance | Persist source kind, project path or repository, branch, module, latest checked commit and revision-producing commit. |
| Input and archive protection | Canonical directory validation, optional local root and repository allowlists, bounded archives, safe extraction, temporary cleanup, and controlled HTTPS GitHub hosts. |

The default source is local. It includes uncommitted Java files in the selected directory. A GitHub scan analyzes committed archive contents only; the selected branch and subdirectory are distinct project identities. No Git binary or GitHub token is needed for local scanning.

The local scanner walks Java files, preferring conventional source layouts and skipping common generated, test, VCS and build directories. It does not follow symlinked directories. For large projects, select a module rather than an entire monorepo.

### 2.2 Intelligent Java source analysis

The core scanner uses the Java Compiler API (JDK JavacTask) to parse an Abstract Syntax Tree (AST), not regular-expression-only matching. It indexes source types and performs syntax-level inference without target annotation processing, class loading, or full semantic dependency resolution.

| Supported area | Extracted documentation |
| --- | --- |
| Controller discovery | @RestController; @Controller with class-level or method-level @ResponseBody. |
| HTTP mapping | @GetMapping, @PostMapping, @PutMapping, @PatchMapping, @DeleteMapping, and explicit HTTP methods in @RequestMapping (including HEAD, OPTIONS and TRACE). |
| Route resolution | Class-level prefixes joined with method paths; array-valued routes, supported local static-final path constants, common literal media types and recognized media-type constants. |
| Request parameters | @PathVariable, @RequestParam, @RequestHeader, @CookieValue, explicit parameter names, required/optional flags and supported typed default values. |
| Request bodies | @RequestBody, associated Java type, required flag, supported validation constraints, consumes content types. |
| Responses | Return type, produces content types, supported status annotations and source evidence. |
| Existing annotations | Preserve supported explicit @Operation summaries/descriptions and @ApiResponse / @ApiResponses declarations. |
| Source warnings | Unresolved mappings, ambiguous or unsupported types, inferred path variables, missing status evidence and other known inference gaps. |

Example input:

```java
@RestController
@RequestMapping("/api/customers")
class CustomerController {

    @GetMapping("/{id}")
    public ResponseEntity<CustomerDto> getCustomer(
            @PathVariable Long id) {
        // Representative controller implementation.
        return ResponseEntity.ok(new CustomerDto(id, "Demo"));
    }
}

record CustomerDto(Long id, String name) {}
```

The generated operation is GET /api/customers/{id}, with a required integer/int64 path parameter, a documented response status inferred from the factory call, and a reusable CustomerDto schema. This example illustrates the analysis; the builder does not execute the method.

### 2.3 DTO and OpenAPI schema generation

- Generate reusable component schemas and local references for application DTOs and Java records.
- Recognize Java scalar types (strings, numbers, booleans, UUID, dates/date-time and other supported formats), enums, arrays, byte arrays, collections and maps.
- Resolve referenced source types and supported inheritance; bounded handling of generic specialization such as Envelope<OrderDto> versus Envelope<List<OrderDto>>.
- Unwrap common types including ResponseEntity, HttpEntity, Optional, CompletableFuture, CompletionStage and Mono. Collection-like Flux and Java collection types become arrays. Page/Slice schemas are approximations and produce review warnings.
- Interpret supported Jackson annotations such as JsonProperty, JsonIgnore, JsonIgnoreProperties and property access (read-only/write-only), and supported @Schema metadata.
- Extract common Bean Validation constraints (for example, NotNull, NotBlank, Size, Min, Max, DecimalMin, DecimalMax, Pattern and Email when supported).
- Handle recursive schemas through bounded references/approximations, with warnings where the source cannot be reliably interpreted.
- Treat exposed SQL entity classes and MongoDB document classes as Java data types. **There is no discovery of target database tables, relationships or collections through a database connection.**

### 2.4 Response and exception inference

- Extract literal @ResponseStatus declarations, ResponseEntity factory/build chains, and supported status constructors.
- Use explicit response annotations in addition to supported direct source evidence.
- Recognize direct ResponseStatusException throws and exact direct thrown exception matches against supported unscoped @RestControllerAdvice, @ControllerAdvice and controller-local @ExceptionHandler methods.
- Include response description, schema/media-type and status evidence, including the OpenAPI extension x-response-source where available.
- Ordinary return signatures default to HTTP 200 unless other supported evidence indicates otherwise; unresolved ResponseEntity status uses a default response with a warning rather than inventing a code.
- Respect no-body responses in supported cases (e.g. HTTP 204) and report inconsistencies during validation.

The analyzer does not execute control flow or service calls. Indirect business exceptions, filter behavior, dynamic return values, exception-handler precedence, conditional mapping and advice scope require human review.

### 2.5 Source-level API security documentation

This feature documents the **target API**, not authentication for the builder.

- Read explicit @SecurityScheme definitions for supported HTTP, bearer/JWT, Basic, API key, OAuth2 and OpenID Connect declarations.
- Read documented requirements from @SecurityRequirement and @OpenAPIDefinition; preserve explicit public/empty overrides.
- Capture literals in supported @PreAuthorize, @PostAuthorize, @Secured, @RolesAllowed, @PermitAll and @DenyAll annotations as x-security-evidence.
- Flag source-level filter-chain indicators for manual review instead of guessing URL authorization rules.
- Include documented security schemes/requirements in Swagger.

No user accounts, login, permission management, new security filters, or target authentication enforcement are created.

### 2.6 Swagger generation, examples and export

- Produce OpenAPI 3.0.3 JSON with API title, version, optional target server URL, paths, HTTP operations, operation IDs, component schemas, parameters, request bodies, responses and supported security metadata.
- Group operations by controller tags; use supported literal source documentation or generated summary fallback.
- Create fictional, deterministic JSON examples for supported request and response schemas. Respect supported constraints and read-only/write-only visibility; omit unsupported or unsatisfiable examples.
- Mark generated example provenance using x-example-source.
- Render each saved revision in a dedicated Swagger UI viewer. Download the exact saved JSON or YAML at any time.
- Serve the builder's own management API documentation at /swagger-ui/index.html, separately from generated target API contracts.
- Disable interactive API execution in the generated viewer and the builder Swagger UI. The target server URL is documentation metadata, not a scan target.

### 2.7 Automatic contract maintenance and revision history

- Register each local project by its canonical filesystem path. Register each remote project by normalized repository, branch and module.
- Save immutable numbered revisions, timestamps, endpoint counts, deterministic source-derived JSON, rendered/enriched OpenAPI JSON, change reports, warnings and AI status.
- Use a SHA-256 fingerprint of deterministic OpenAPI JSON to avoid duplicate structural snapshots. API metadata or source documentation changes may change the fingerprint even without a route change.
- Save a new structural revision only when the fingerprint changes; accepted new AI documentation can separately create a documentation-only revision while retaining the structural hash.
- Rescan saved projects on demand or use per-project watch settings. Local scheduled checks default to 60 seconds; GitHub branch requests are throttled to at least five minutes by default.
- On a GitHub scan, store the latest checked SHA independently of the revision commit. If the branch changes but the generated contract is unchanged, retain the same revision; when the commit, generation inputs and engine version match, reuse the snapshot without another archive download unless needed explicit AI work is requested.
- Keep the last successful contract if a later scan fails. Reject a scan with zero operations when a previous revision contained endpoints to guard against accidental loss.
- Compare any two stored revisions; inspect or export old contracts at any time.

Watch operates only while the builder is running. It updates builder storage, not Swagger files in the target repository. Scheduled scans never contact the model automatically.

### 2.8 Structural change detection

For saved-revision maintenance, the change engine compares deterministic contracts (not AI paraphrasing or synthetic examples) and groups differences into BREAKING, REVIEW and NON_BREAKING.

| Category | Examples |
| --- | --- |
| BREAKING | Removed HTTP operation, newly required parameter, previously optional parameter made required, request body becoming required, removed request media type, or removed documented response status. |
| REVIEW | Parameter removal/schema/default change, request/response content change, added response status, removed DTO field/schema, required DTO property changes, enum changes, source documentation, server, or documented security changes. |
| NON_BREAKING | Added operation, added optional parameter, added component schema, or added optional DTO property. |

Classification is deliberately conservative. A removed DTO field or changed enum may break real consumers but is marked REVIEW because request/response usage matters. A report is guidance, not consumer compatibility certification.

### 2.9 Validation and comparison with existing documentation

- Check supported OpenAPI 3.0.x structure: version and metadata, paths, path variable consistency, unique operation IDs, response codes/descriptions, no-body responses, local references, security requirement shape, and supported schema/example constraints.
- Show validation errors/warnings in the Validation & baseline tab. A generated draft may still be saved with validation warnings/errors; review it before sharing.
- Compare an existing OpenAPI 3.0.x JSON/YAML file with the selected saved rendered contract, including its documentation metadata. Use a file up to 2 MB; malformed files and invalid comparison inputs are reported/blocked.
- Parse uploaded documents as data only, with bounds and strict parsing checks. The comparison does not fetch external references or persist the uploaded file.
- Use existing service Swagger as a temporary comparison baseline, not a governance or approval workflow.

### 2.10 Optional runtime mappings verification

When you already have authorized access to a running target application's Spring Boot Actuator mappings export, upload the JSON (up to 2 MB) in the collapsed Compare runtime mappings section under Validation & baseline.

- Compare explicit MVC HTTP method/path pairs in the runtime export to the deterministic stored contract.
- Report matched operations, static-only operations, and runtime-only operations.
- Optionally filter runtime controller handlers by Java package prefix; static routes still represent the entire selected contract.
- Return MATCHED, DIFFERENCES, or INCONCLUSIVE as appropriate; bounded route lists and warning messages supplement the full counts.
- Do not connect to the target automatically, persist the raw uploaded export, or change the contract.

This is advisory exact-route matching. It does not verify servlet/context prefixes, aliases, runtime request conditions, implicit HTTP methods, authorization, response behavior, or WebFlux mappings. A runtime-only MVC handler is not necessarily a REST API.

### 2.11 Generative AI documentation and example enrichment

AI is **disabled by default**. Once configured, it adds documentation to the deterministic contract; the scanner remains the source of truth.

| AI capability | What it does |
| --- | --- |
| Summaries and descriptions | Draft short operation summaries and descriptions for missing documentation using bounded endpoint metadata. Preserve explicitly authored documentation. |
| AI example generation (separate opt-in) | Suggest fictional request/response examples using bounded schema outlines, validate the returned examples against supported constraints, keep deterministic examples when suggestions are rejected. |
| AI review and regression test ideas (separate opt-in) | Augment a deterministic review plan with evidence-linked impact descriptions, migration recommendations and test ideas. Suggestions must reference recognized finding IDs. They do not execute tests or modify the contract. |
| Background enrichment | Save the deterministic contract first, queue the requested job and display progress/status/cache hits in the dashboard. Swagger is available before the model finishes. |
| Provider connection test | Send a synthetic JSON request to test the configured provider without sending project metadata. |
| Reliable responses | Request JSON object output by default, allow a complete single JSON Markdown fence, validate structure/IDs, limit request/response sizes, retry eligible failures and enforce time budgets. |
| Safe fallback | Preserve the source-derived contract if AI is disabled, unavailable, malformed, truncated or times out. Valid partial output can be accepted without replacing safe deterministic remainder. |
| SQL AI cache | Store validated project-scoped documentation/example fragments with expiry and capacity bounds; reuse eligible fragments for unchanged input rather than repeatedly calling the model. |
| Stale job protection | Only enrich the latest saved revision and recheck it before publishing; do not overwrite a newer source revision with an outdated AI result. |

AI cannot add/remove endpoints, change methods, redefine request/response schemas or status codes, or override deterministic change classification. Drafts still need manual verification.

### 2.12 AI-assisted contract review

The AI review & tests tab first builds a rule-based review plan from the selected revision, source warnings, validation report and change findings. This works without any model. When AI review is enabled and explicitly selected, the advisor generates additional suggestions attached to known findings, using bounded evidence only.

Its output can help prioritize consumer migration, input validation, expected HTTP results and regression scenario design. It is an on-demand advisory review; no test code is executed and the review itself is not persisted as an approval record.

### 2.13 SQL persistence and optional MongoDB mirror

- Default H2 embedded file database: no external SQL setup is necessary.
- Optional PostgreSQL database profile for a persistent SQL server.
- SQL is authoritative for registered projects, revision history, structural and rendered contracts, diffs, warnings, provenance, and AI cache.
- Idempotent schema initialization/migrations add missing supported columns/tables without dropping previous contract data.
- Optional MongoDB snapshot mirror provides flexible document storage of generated OpenAPI JSON, change reports, warnings and source metadata.
- Mirror snapshots by projectId:revision with idempotent upsert; Mongo failure does not roll back the SQL contract.
- No access to the target project's SQL database or MongoDB is required.

### 2.14 Developer dashboard

The browser dashboard is served directly by Spring Boot; there is no separate frontend build or Node.js server. It provides:

- Source selector and scan form with title/version/server metadata.
- Local directory chooser, public/private GitHub branch selection, and optional remote module path.
- Saved projects, latest checked commit and revision provenance, manual rescan and watch toggle.
- Operation count, revision number, breaking and needs-review counts.
- Revision selector, Swagger view and JSON/YAML exports.
- Operations, Changes, Warnings, Validation & baseline, and AI review & tests tabs.
- AI documentation jobs, background progress, connection test, retry/enrich controls and safe diagnostics.
- Built-in basic and advanced source-only example projects.

## 3. Architecture and technology stack

| Layer | Technology / component |
| --- | --- |
| Language | Java 21 (full JDK required) |
| Backend | Spring Boot 3.5.7, Spring MVC, embedded HTTP server |
| Source parsing | Standard JDK compiler API, JavacTask AST |
| Persistence | Spring JDBC, H2 by default, PostgreSQL optional |
| Document storage | MongoDB synchronous Java driver, optional |
| Documentation | OpenAPI 3.0.3, Springdoc 2.8.13, Swagger UI |
| Serialization | Jackson JSON and YAML |
| Generative AI | Java HTTP client, configurable OpenAI-compatible chat-completions endpoint (e.g. Ollama) |
| Frontend | HTML, CSS, vanilla JavaScript |
| Scheduling | Spring @Scheduled watch plus bounded background AI worker |
| Build/test | Maven, JUnit 5, Spring Boot Test, MockMvc, JDK-only smoke tests |

```mermaid
flowchart TD
    Local["Local Java source"] --> Scan["JDK AST source scanner"]
    Repo["GitHub repository and branch"] --> Pin["Resolve commit SHA and safely extract Java-only archive"]
    Pin --> Scan
    Scan --> Raw["Deterministic OpenAPI contract"]
    Raw --> Quality["Validation and structural diff"]
    Quality --> SQL["SQL projects and immutable revisions"]
    SQL --> UI["Dashboard and Swagger / JSON / YAML"]
    SQL --> AI["Optional background AI enrichment"]
    AI --> Cache["Validated SQL AI draft cache"]
    AI -->|"Accepted documentation-only revision"| SQL
    SQL --> Mongo["Optional MongoDB snapshot mirror"]
    SQL --> Review["Optional AI-assisted review and test ideas"]
    UI --> Watch["Manual or scheduled rescan"]
    Watch --> Scan
```

### Key implementation classes

| Class / component | Responsibility |
| --- | --- |
| SourceScanner / ResponseAnalyzer | Java source indexing, mappings, DTO schemas, supported response/security evidence and warnings. |
| ContractQuality / ContractDiff / ReviewPlanner | Offline validation and example checks, structural change classification, deterministic review and test ideas. |
| GitHubCoordinates / GitHubTransport / RepositoryArchive | Normalize inputs, restrict requests/redirects, enforce archive and extraction limits. |
| LocalFolders / DesktopFolderPicker / GitHubSource | Canonical local directories, interactive folder selection and remote repository metadata/archive adapter. |
| ContractService | Register source, coordinate scans, fingerprints, revisions, transactions, watches and background AI publication. |
| ContractStore / schema.sql | SQL project and immutable revision persistence; compatible schema initialization. |
| ContractDocuments / RuntimeMappingCompare | JSON/YAML handling, imported baseline comparison and advisory runtime route reconciliation. |
| AiGateway / AiHttpTransport / AiResponseText | Shared bounded model protocol, timeouts, retries, JSON normalization and safe failure codes. |
| AiEnricher / AiCache / AiJobService | Documentation/example drafts, cache, bounded background jobs and stale-revision safeguards. |
| AiAdvisor | Optional evidence-linked review recommendations. |
| MongoArchive | Optional SQL-to-MongoDB snapshot mirror. |
| ContractController / AnalysisController / AiJobController | Management REST endpoints. |
| LocalOnlyFilter / ApiExceptionHandler | Loopback and Host/Origin protection and safe API errors. |

## 4. Prerequisites

| Requirement | Required? | Notes |
| --- | --- | --- |
| Java Development Kit 21 | Yes | Install a full JDK, not only a JRE. The scanner uses the compiler API. |
| Apache Maven 3.9+ | Yes for Maven commands | IntelliJ can use its bundled Maven; terminal commands require Maven available on PATH. Approved Maven artifact access is needed for initial dependency resolution. |
| IntelliJ IDEA | Recommended | Open as a Maven project; CE or Ultimate can run the Java main class. |
| Local Java Spring Boot source | For your own scan | Included sample sources are sufficient for a first test. |
| Ollama + compatible model | Optional | Needed only for local AI-generated drafts/advice. |
| GitHub network access and approved token | Optional | Public repos normally need no token; private repos require authorized read access. |
| PostgreSQL / MongoDB | Optional | Default H2 handles SQL persistence without external services. |
| Docker / Kubernetes / Node.js / target application runtime | No | Not required by the default workflow. |

Verify your Java and Maven installation in PowerShell or Command Prompt:

```powershell
java -version
javac -version
mvn -version
```

Expected: Java/Javac major version 21 and Maven reporting Java 21 as its runtime. If multiple JDKs are installed, check JAVA_HOME and the IntelliJ Project SDK and Maven runner JDK separately.

## 5. Execution steps

### 5.1 Run in IntelliJ IDEA (recommended)

1. Extract the complete project ZIP to a folder, e.g. C:\Projects\ai-api-contract-builder-java.
2. Open IntelliJ IDEA → File → Open. Select the extracted directory containing pom.xml (not the ZIP or the examples folder). Import it as a Maven project.
3. Open File → Project Structure → Project. Set Project SDK and language level to Java 21. If needed, install or select the JDK path.
4. Open Settings → Build, Execution, Deployment → Build Tools → Maven. Set the Maven runner JRE (and importer JDK where applicable) to Java 21. Reload the Maven project and allow dependencies to resolve.
5. Open src/main/java/com/contractbuilder/ContractBuilderApplication.java. Use the Run icon beside its main method, or create an Application/Spring Boot run configuration with main class com.contractbuilder.ContractBuilderApplication.
6. In Run → Edit Configurations, ensure the selected JRE is Java 21 and working directory is the Maven project root (the folder containing pom.xml). The relative example paths and H2 database path are resolved from the working directory.
7. For the first execution leave all optional environment variables unset. Start the application and wait for the Spring Boot startup log and HTTP port 8090.
8. Open **http://localhost:8090** in the same machine's browser. The dashboard opens directly without a username or password.
9. Click Use included sample project → Generate contract. Inspect the five sample operations and download JSON/YAML or View Swagger.

Optional configuration in IntelliJ: select the same run configuration and edit Environment variables (use Modify options if hidden). Add each variable name and value in the environment editor. Restart the application after changes. Variables set in an IntelliJ terminal generally do not affect an already-running process or a separately launched Run configuration.

### 5.2 Run from a Windows terminal

Open PowerShell in the project directory containing pom.xml:

```powershell
mvn clean test
mvn spring-boot:run
```

Alternatively, run the included batch file:

```powershell
.\run.bat
```

Use Ctrl+C to stop the terminal-launched application. On Linux/macOS use the equivalent Maven commands or:

```bash
sh run.sh
```

### 5.3 Build and run the executable JAR

```powershell
mvn clean package
java -jar target/ai-api-contract-builder-0.7.1.jar
```

Run from the project directory for the included source samples and default data path. Maven must finish successfully before launching the JAR. You may stop and restart without losing SQL snapshots; do not run two instances using the same database simultaneously.

### 5.4 Useful URLs

| URL | Purpose |
| --- | --- |
| http://localhost:8090 | Application dashboard |
| http://localhost:8090/swagger-ui/index.html | Management API Swagger UI (separate from generated target docs) |
| http://localhost:8090/v3/api-docs | Builder management OpenAPI JSON |
| http://localhost:8090/api/settings | Effective feature flags and AI timeout, retries, JSON mode, batch size and cache settings |
| http://localhost:8090/api/projects | Saved project list (JSON) |

Use View Swagger from the dashboard for the actual target contract. All these URLs refer to the builder, not the scanned project.

If port 8090 is already in use, set SERVER_PORT=8091 in the IntelliJ run configuration or in PowerShell:

```powershell
$env:SERVER_PORT = "8091"
mvn spring-boot:run
```

Then use http://localhost:8091.

## 6. Using the application

### 6.1 Scan a local project

1. Select Local repo / directory.
2. Click Browse folder… and choose the Spring Boot project root, or type a path such as C:\Projects\customer-service. If the chooser is behind the browser, switch to the chooser window. You can select a module root or src\main\java when the project is large.
3. Optionally provide API title, API version and target server URL (for example, Customer Service API, 1.0.0, http://localhost:8080). The server URL only becomes part of documentation; no HTTP request is made to it during scanning.
4. Optionally check Automatically scan for changes. Leave Draft documentation using configured AI unchecked for a deterministic-only first scan.
5. Click Generate contract.
6. Select the registered project in Saved projects and inspect the result.

The chooser opens on the builder host's interactive desktop, uses a Java Swing directory chooser (not a browser upload or a separate Windows Explorer process), and expires after approximately three minutes. On headless or remote servers enter the directory manually. The optional allowed-root restriction applies to typed and selected directories.

### 6.2 View and export documentation

1. Select a project and choose a Contract revision.
2. Open Operations to see HTTP methods, paths and documented response codes.
3. Click View Swagger for schemas, request/response details, examples, and security documentation.
4. Click Open JSON to inspect the exact saved specification; Download JSON or Download YAML to save it locally.
5. Review Warnings and Validation & baseline before publishing or sharing the generated contract.

### 6.3 Demonstrate automatic maintenance

1. Generate the included basic sample (or use a disposable local copy of your own project).
2. Scan again without changing source. The same structural revision should be retained.
3. Edit a local source mapping or add an operation in the sample; save the Java file.
4. Click Rescan, or enable watch and wait for the next scheduled check.
5. Select Changes and compare the previous and current revisions. A removed route is classified as breaking; an added route is non-breaking.
6. View the earlier revision in Swagger to verify its immutable history.

A failed scan preserves the last successful revision. Use the latest checked commit and saved revision timestamp to understand the difference between a check and a documentation change.

### 6.4 Compare an existing OpenAPI contract

1. Select the generated revision in the dashboard.
2. Open Validation & baseline and inspect offline validation errors/warnings.
3. Under Compare an existing contract, upload a JSON or YAML OpenAPI 3.0.x file (up to 2 MB).
4. Click Compare baseline and inspect the validation results and classified differences.
5. Resolve reported errors and review compatibility findings before sharing documentation.

Try the included advanced sample and upload examples/advanced-baseline.yaml. The baseline intentionally contains a retired GET /api/orders/legacy endpoint, so its removal should be reported as breaking.

### 6.5 Compare optional runtime mappings

If you already have authorized access to a target application's Actuator mappings JSON, save that export locally. In Validation & baseline, expand Compare runtime mappings (optional), choose the JSON file, optionally specify a package prefix, and click Compare runtime mappings.

Review any static-only or runtime-only operations and the inconclusive/limitation warnings. No target connection or Actuator configuration is required for ordinary static generation, and do not expose Actuator to a public network.

### 6.6 Generate review and test ideas

Select a saved revision → AI review & tests → Generate review & test plan. The deterministic review works even with AI disabled. When configured, check Include configured generative AI advice before generating. Review suggested impact and regression tests, and execute applicable tests yourself.

## 7. Enable Generative AI with Ollama

Ollama is an optional local Generative AI provider. You install it on your own machine; no AI model or Ollama executable is included in the ZIP. Basic Swagger generation does not depend on it.

### 7.1 Install and check Ollama

1. Install Ollama for Windows from its official distribution (or use your organization's approved installation).
2. Start Ollama. Open Windows PowerShell or an IntelliJ terminal and check:

```powershell
ollama --version
ollama list
```

3. If the configured model is not listed, download a model suitable for your machine. The following is the builder's default model name:

```powershell
ollama pull llama3.2
ollama list
```

If Ollama reports it is not running, start the Ollama application or use ollama serve if a server is not already listening. Do not start a second server when the port is occupied.

4. Check the local HTTP endpoint:

```powershell
Invoke-RestMethod http://localhost:11434/v1/models
```

Use the exact installed model name (including any tag if specified) in the builder configuration.

### 7.2 Configure AI in IntelliJ

Open Run → Edit Configurations and select ContractBuilderApplication. In Environment variables add these recommended starting values:

| Variable | Value |
| --- | --- |
| BUILDER_AI_ENABLED | true |
| BUILDER_AI_ENDPOINT | http://localhost:11434/v1/chat/completions |
| BUILDER_AI_MODEL | llama3.2 |
| BUILDER_AI_REVIEW_ENABLED | true |
| BUILDER_AI_EXAMPLES_ENABLED | false |
| BUILDER_AI_JSON_MODE | true |
| BUILDER_AI_TIMEOUT_SECONDS | 300 |
| BUILDER_AI_RETRIES | 1 |
| BUILDER_AI_BATCH_SIZE | 5 |
| BUILDER_AI_JOB_TIMEOUT_SECONDS | 1800 |
| BUILDER_AI_CACHE_ENABLED | true |

Set the model name to match your own installation. A local Ollama connection requires no API key; clear an old remote-provider key if necessary. Restart the builder after editing environment variables.

### 7.3 Configure AI from PowerShell instead

If starting from your terminal (not the IntelliJ Run button), set the variables in that same terminal:

```powershell
$env:BUILDER_AI_ENABLED = "true"
$env:BUILDER_AI_ENDPOINT = "http://localhost:11434/v1/chat/completions"
$env:BUILDER_AI_MODEL = "llama3.2"
$env:BUILDER_AI_REVIEW_ENABLED = "true"
$env:BUILDER_AI_EXAMPLES_ENABLED = "false"
$env:BUILDER_AI_JSON_MODE = "true"
$env:BUILDER_AI_TIMEOUT_SECONDS = "300"
$env:BUILDER_AI_RETRIES = "1"
$env:BUILDER_AI_BATCH_SIZE = "5"
$env:BUILDER_AI_JOB_TIMEOUT_SECONDS = "1800"
mvn spring-boot:run
```

### 7.4 Test and use AI

1. Visit /api/settings and confirm aiEnabled=true. Check aiTimeoutSeconds, aiBatchSize and aiJsonMode.
2. In the dashboard find AI documentation jobs and click Test AI connection. It sends a synthetic JSON request with no target project data.
3. On success, choose the included sample, check Draft documentation using configured AI (background) and click Generate contract.
4. The deterministic revision is available immediately. Monitor AI documentation jobs for queued/running state, progress counts, accepted drafts, cache hits and failure details.
5. When AI accepts new drafts, open the resulting saved revision. If a newer contract exists, stale AI work is discarded.
6. For an already saved project, select its latest revision and click Enrich with AI. Retry failed or partial AI enrichment when the provider is healthy.
7. If you also want AI-generated examples, set BUILDER_AI_EXAMPLES_ENABLED=true and restart. Treat generated content as fictional draft data and review it.

### 7.5 AI job results explained

| Status | Meaning |
| --- | --- |
| QUEUED / RUNNING | A background documentation job is waiting or processing. |
| ENRICHED | Valid new AI documentation/examples were accepted. |
| PARTIAL | Some AI drafts were accepted, others were rejected or left unprocessed. |
| NO_WORK | No eligible missing work or no new validated change to save; the saved revision is retained. |
| FAILED | AI could not complete; the deterministic contract is safe. |
| STALE | Newer revision exists; an older AI result cannot become latest. |
| DISABLED / NOT_REQUESTED | AI not enabled or not requested; generation remains deterministic. |

Recent job state exists in memory during the current builder session. Restarting interrupts active jobs, while saved contracts and validated AI cache remain in SQL. The worker is bounded (one active job and eight waiting); duplicate active requests for the same project/revision reuse the job. AI review is a separate on-demand request, not a background documentation job.

### 7.6 AI data and reliability

Default operation documentation sends bounded method, path and operation ID metadata, in batches of five up to 100 eligible operations per job. It does not send Java source bodies, DTO fields, target server URL, GitHub tokens or source archives. Endpoint names can still contain confidential information.

With optional AI examples enabled, the model also receives bounded eligible JSON schema outlines (field names, types, selected formats, constraints, and enum values; not authored example/default values or Java source bodies). Accepted examples must carry known target IDs and satisfy the supported schema checks. Unsupported examples are omitted or deterministic examples retained.

AI review sends bounded finding IDs, categories, priority, locations and aggregate counts. It does not send raw source bodies, raw payloads, repository URLs, GitHub credentials or contract values. Endpoint and DTO names can still be confidential.

The shared gateway uses complete-body timeouts, JSON-mode requests, strict JSON validation, recognized identifiers, response cap (1 MB), bounded prompts, retry for eligible errors and an overall work budget. Validated fragments are cached by project, endpoint/model, prompt version, input metadata and operation/schema fingerprint. This reduces repeated requests without accepting arbitrary unvalidated responses.

Use only your approved AI endpoint. If using an approved remote OpenAI-compatible provider, configure BUILDER_AI_ENDPOINT, BUILDER_AI_MODEL and, where required, BUILDER_AI_API_KEY. A native provider API with a different protocol is not supported directly. Do not disclose company source metadata to an unapproved service.

## 8. GitHub repository integration

### 8.1 Public GitHub repository

1. Choose GitHub repository in the Scan a project form.
2. Enter owner/repository or the repository home URL, e.g. https://github.com/your-org/your-service (replace with your authorized repository).
3. Click Load branches and choose the default/available branch, or type the exact name. Leaving it blank resolves the repository default. The builder loads up to 100 suggestions; manual branch entry is allowed.
4. If needed, enter an optional repository subdirectory such as services/customer-api. Use relative forward-slash paths.
5. Enter API metadata and click Generate contract.
6. Inspect the generated documentation and revision metadata. Optionally enable watch to check that saved branch over time.

A default-resolved project continues to watch its saved branch; it does not silently switch branches if the repository default is changed later.

### 8.2 Private GitHub repository

Use an organization-approved token authorized for the desired repository and read-only repository contents. The application does not need write access, PR access, or repository administration permissions. For private or enterprise-managed access, comply with the repository's approved authentication and organization policies.

In IntelliJ run configuration, set BUILDER_GITHUB_TOKEN to your authorized token using an approved secret mechanism; do not share or commit the value. Alternatively use PowerShell (enter the secret only locally):

```powershell
$secureToken = Read-Host "GitHub read-only token" -AsSecureString
$env:BUILDER_GITHUB_TOKEN = [System.Net.NetworkCredential]::new("", $secureToken).Password
Remove-Variable secureToken
mvn spring-boot:run
```

After stopping the builder, remove the token from the terminal environment:

```powershell
Remove-Item Env:BUILDER_GITHUB_TOKEN
```

Never include tokens in scan payloads, repository URLs, source files, screenshots or a shared IntelliJ run configuration. Optional BUILDER_GITHUB_ALLOWED_REPOSITORIES restricts scanning to comma-separated owner/repo entries. BUILDER_GITHUB_ENABLED=false disables remote scans while leaving local use available.

### 8.3 GitHub scan behavior and limits

The builder resolves branch metadata and downloads a commit-pinned archive via the GitHub REST API. It validates the archive and materializes only selected Java sources into a private temporary directory. A single controlled archive redirect to codeload.github.com is allowed without forwarding the bearer token. The workspace is cleaned up before successful contract persistence. No clone, Git hooks, submodule initialization, target build or write request is made.

- GitHub.com only. Self-hosted GitHub Enterprise, GitLab/Bitbucket and SSH checkout URLs are not implemented.
- Network access to api.github.com and codeload.github.com is needed. Organization/SSO access, tokens, rate limits or TLS trust policies may restrict requests.
- Archive limits: 40 MB compressed, 150 MB expanded, 50,000 entries, 10,000 Java files, 100 MB Java source, 2 MB per Java file. A subdirectory restricts extracted sources, not the initial archive size.
- Archive path containment, entry sizes, CRC and Windows-safe case-collision checks are enforced. Archive link entries are not recreated as links.
- Large repos should be checked out locally and scanned as a module. Git LFS pointers, external submodules and unsupported source formats are not resolved.
- Use approved TLS certificates/trust stores/proxies on corporate networks; never disable TLS verification to bypass a certificate error.

## 9. SQL and MongoDB configuration

### 9.1 Default H2 database: no setup needed

The application automatically starts with this embedded SQL configuration:

```text
JDBC URL: jdbc:h2:file:./data/contract-builder
Username: sa
Password: empty (trusted local H2 default)
```

The physical database is normally created as data/contract-builder.mv.db relative to the configured working directory. Stop the application before copying or backing up the data directory.

The authoritative SQL tables are:

| Table | Data stored |
| --- | --- |
| cb_project | Project ID, canonical path or remote URL, title, version, server URL, watch flag, scan/error timestamps, source kind, repository, branch, module, latest checked SHA and scanner version. |
| cb_snapshot | Project ID plus revision primary key, structural hash, created time, endpoint count, rendered OpenAPI JSON, deterministic baseline JSON, diff and warning JSON, AI status and source/commit provenance. |
| cb_ai_cache | SHA-256 key, stored timestamp and validated AI documentation/example draft JSON; no raw prompt/reply or credentials. |

schema.sql creates supported tables and adds missing compatible columns on startup. SQL transaction persistence happens before optional MongoDB mirroring. Legacy tables from previously delivered versions remain untouched and unused.

### 9.2 Optional PostgreSQL database

For persistent SQL on a separate PostgreSQL instance, create a database named api_contract_builder and a user with the required database/schema permissions to initialize and update builder tables. Have your DBA configure access if using a managed or corporate database.

In IntelliJ add these environment variables:

| Variable | Example |
| --- | --- |
| SPRING_PROFILES_ACTIVE | postgres |
| BUILDER_DB_URL | jdbc:postgresql://localhost:5432/api_contract_builder |
| BUILDER_DB_USERNAME | contract_builder |
| BUILDER_DB_PASSWORD | your locally supplied password |

Equivalent PowerShell setup:

```powershell
$env:SPRING_PROFILES_ACTIVE = "postgres"
$env:BUILDER_DB_URL = "jdbc:postgresql://localhost:5432/api_contract_builder"
$env:BUILDER_DB_USERNAME = "contract_builder"
$env:BUILDER_DB_PASSWORD = Read-Host "PostgreSQL password"
mvn spring-boot:run
```

The postgres Spring profile selects application-postgres.yml. Never commit passwords. The builder creates its tables, not the PostgreSQL database/server itself. Returning to H2 requires removing the active postgres profile and restarting. Switching databases does not automatically migrate your existing projects or history.

### 9.3 Optional MongoDB snapshot mirror

Start an authorized MongoDB instance first. In IntelliJ add:

| Variable | Example |
| --- | --- |
| BUILDER_MONGO_ENABLED | true |
| BUILDER_MONGO_URI | mongodb://localhost:27017 |
| BUILDER_MONGO_DATABASE | api_contract_builder |

Or use PowerShell:

```powershell
$env:BUILDER_MONGO_ENABLED = "true"
$env:BUILDER_MONGO_URI = "mongodb://localhost:27017"
$env:BUILDER_MONGO_DATABASE = "api_contract_builder"
mvn spring-boot:run
```

The builder mirrors the latest successfully saved SQL snapshot to the contract_snapshots collection, using a unique projectId:revision _id. Documents include endpoint count, structural hash, source/commit provenance, AI status, and OpenAPI/diff/warnings as JSON text; text preserves OpenAPI keys such as $ref.

Expected mirror statuses are DISABLED, MIRRORED or FAILED. If MongoDB is unavailable or exceeds document size limits, the SQL revision is safe. Rescan the latest project to retry. Historical revisions are not automatically backfilled. MongoDB is not required for the dashboard or Swagger downloads.

## 10. Configuration reference

The main configuration is src/main/resources/application.yml; PostgreSQL overrides are in application-postgres.yml. Prefer environment variables in your local run configuration rather than changing committed files. Restart after changes. Defaults below describe this release, not a requirement to set every variable.

### Application, local scan and GitHub

| Variable | Default | Purpose |
| --- | --- | --- |
| SERVER_PORT | 8090 | Spring Boot HTTP port. Keep server address on loopback. |
| BUILDER_ALLOWED_ROOT | blank | Optional allowed canonical local filesystem root, e.g. C:\Projects. |
| BUILDER_LOCAL_BROWSE_ENABLED | true | Enable interactive folder chooser. |
| BUILDER_WATCH_INTERVAL_MS | 60000 | Scheduled watch delay in milliseconds. |
| BUILDER_GITHUB_ENABLED | true | Enable repository/branch metadata and source scanning. |
| BUILDER_GITHUB_TOKEN | blank | Authorized process-local read-only credential. |
| BUILDER_GITHUB_ALLOWED_REPOSITORIES | blank | Optional comma-separated owner/repo allowlist. |
| BUILDER_GITHUB_API_VERSION | 2026-03-10 | Configured GitHub REST API version; adjust only if required for an approved supported API version. |
| BUILDER_GITHUB_WATCH_MINUTES | 5 | Minimum delay between GitHub watch attempts (clamped to 5–1440 minutes). |

### AI

| Variable | Default | Purpose |
| --- | --- | --- |
| BUILDER_AI_ENABLED | false | Enable the optional AI provider. |
| BUILDER_AI_ENDPOINT | http://localhost:11434/v1/chat/completions | OpenAI-compatible chat completion URL. |
| BUILDER_AI_MODEL | llama3.2 | Installed/provider-supported model name. |
| BUILDER_AI_API_KEY | blank | Provider key if required; not needed for local Ollama. |
| BUILDER_AI_REVIEW_ENABLED | false | Enable optional model review advice (also requires AI enabled). |
| BUILDER_AI_EXAMPLES_ENABLED | false | Enable optional validated model example generation. |
| BUILDER_AI_TIMEOUT_SECONDS | 300 | Request attempt timeout (5–900 seconds). |
| BUILDER_AI_RETRIES | 1 | Additional eligible retry attempts (0–2). |
| BUILDER_AI_JOB_TIMEOUT_SECONDS | 1800 | Work budget per enrichment/review (30–7200 seconds). |
| BUILDER_AI_JSON_MODE | true | Request JSON object output. |
| BUILDER_AI_BATCH_SIZE | 5 | Operations/examples/findings per request (1–10). |
| BUILDER_AI_MAX_OPERATIONS | 100 | Maximum eligible missing operation drafts per enrichment (1–500). |
| BUILDER_AI_MAX_EXAMPLES | 20 | Maximum eligible examples per enrichment (1–100). |
| BUILDER_AI_CACHE_ENABLED | true | Reuse validated fragments; disabling does not delete old cache rows. |
| BUILDER_AI_CACHE_MAX_ENTRIES | 5000 | Best-effort cache capacity (100–50000). |
| BUILDER_AI_CACHE_TTL_DAYS | 30 | Cache expiry (1–365 days). |

### Database

| Variable | Default | Purpose |
| --- | --- | --- |
| SPRING_PROFILES_ACTIVE | unset | Default H2; set postgres for external PostgreSQL. |
| BUILDER_DB_URL | jdbc:postgresql://localhost:5432/api_contract_builder | PostgreSQL profile JDBC URL. |
| BUILDER_DB_USERNAME | contract_builder | PostgreSQL profile account. |
| BUILDER_DB_PASSWORD | required with postgres profile | PostgreSQL password. |
| BUILDER_MONGO_ENABLED | false | Optional MongoDB mirroring. |
| BUILDER_MONGO_URI | mongodb://localhost:27017 | MongoDB connection URI. |
| BUILDER_MONGO_DATABASE | api_contract_builder | Mirror database name. |

## 11. Management REST API

All management APIs are served locally by the builder under /api. All JSON request bodies use Content-Type: application/json unless noted. For manual tools such as Postman, use the builder's loopback URL (e.g. localhost:8090), not a corporate target host. The Swagger UI is read-only; use the dashboard or authorized local HTTP client for management actions.

| Method | Path | Purpose |
| --- | --- | --- |
| GET | /api/settings | Effective feature/configuration flags (no credentials). |
| POST | /api/local/browse | Interactive local directory selection. Body: {"initialPath":""}; statuses SELECTED, CANCELLED, BUSY, REJECTED or UNAVAILABLE. |
| POST | /api/github/repository | Load repo metadata, default branch and branch suggestions. Body: {"repository":"owner/repo"}. |
| POST | /api/scan | Register/scan local or GitHub project. |
| GET | /api/projects | List projects. |
| GET | /api/projects/{id} | Project details. |
| POST | /api/projects/{id}/rescan | Rescan stored project. Body: {"ai":false}. |
| PUT | /api/projects/{id}/watch | Toggle periodic watch. Body: {"enabled":true}. |
| GET | /api/projects/{id}/versions | Saved revisions. |
| GET | /api/projects/{id}/versions/{revision} | Snapshot metadata, warnings and change report. |
| GET | /api/projects/{id}/openapi.json | Latest generated OpenAPI JSON. |
| GET | /api/projects/{id}/versions/{revision}/openapi.json | Exact revision JSON. |
| GET | /api/projects/{id}/versions/{revision}/openapi.yaml | Exact revision YAML download. |
| GET | /api/projects/{id}/compare?from=1&to=2 | Compare deterministic contracts. |
| GET | /api/projects/{id}/versions/{revision}/validation | Offline validation report. |
| POST | /api/projects/{id}/versions/{revision}/compare-baseline | Compare existing contract; multipart field file. |
| POST | /api/projects/{id}/versions/{revision}/runtime-mappings | Compare Actuator exports; multipart file, optional packagePrefix. |
| POST | /api/projects/{id}/versions/{revision}/review | Rule-based and optional AI review. Body: {"ai":false}. |
| POST | /api/ai/test | Synthetic AI connection probe. Body: {"requested":true}. |
| POST | /api/projects/{id}/versions/{revision}/ai-jobs | Queue AI job for latest revision. Body: {"requested":true}; HTTP 202. |
| GET | /api/ai/jobs | Recent in-session AI jobs. |
| GET | /api/ai/jobs/{id} | AI job status, result revision, progress and warnings. |

### 11.1 Scan a local project

POST http://localhost:8090/api/scan

```json
{
  "sourceType": "LOCAL",
  "path": "C:/Projects/customer-service",
  "title": "Customer Service API",
  "apiVersion": "1.0.0",
  "serverUrl": "http://localhost:8080",
  "watch": false,
  "ai": false
}
```

For JSON strings, forward slashes are convenient on Windows; alternatively escape backslashes as C:\\Projects\\customer-service. Local scanning is also the default when sourceType is omitted.

### 11.2 Scan a GitHub project

POST http://localhost:8090/api/scan

```json
{
  "sourceType": "GITHUB",
  "repository": "your-org/your-service",
  "branch": "main",
  "modulePath": "services/customer-service",
  "title": "Customer Service API",
  "apiVersion": "1.0.0",
  "serverUrl": "http://localhost:8080",
  "watch": false,
  "ai": false
}
```

Use an actual authorized repository, exact branch name and module path; omit or leave modulePath blank for the repository root. Do not include a local path or token in the remote request.

### 11.3 Read results and queue AI

Successful scan responses contain projectId, revision, changed, endpointCount, createdAt, aiStatus, mongoStatus, diff (breaking/review/nonBreaking/changes), warnings, openApiUrl, swaggerUrl and source fields. Remote scans also return repository, branch, module path, checked/revision SHA and archiveDownloadSkipped.

For example, using PowerShell:

```powershell
$root = "http://localhost:8090"
$scan = Invoke-RestMethod -Method Post -Uri "$root/api/scan" `
  -ContentType "application/json" `
  -Body (@{
    sourceType = "LOCAL"
    path = "examples/sample-service"
    title = "Customer Service API"
    apiVersion = "1.0.0"
    ai = $false
    watch = $false
  } | ConvertTo-Json)

$scan
Invoke-RestMethod "$root/api/projects/$($scan.projectId)/versions"
Invoke-WebRequest "$root$($scan.openApiUrl)" -OutFile "openapi.json"
```

For a background AI request (after configuring AI and ensuring the selected revision is the latest):

```powershell
$job = Invoke-RestMethod -Method Post `
  -Uri "$root/api/projects/$($scan.projectId)/versions/$($scan.revision)/ai-jobs" `
  -ContentType "application/json" -Body '{"requested":true}'
Invoke-RestMethod "$root/api/ai/jobs/$($job.id)"
```

Use the dashboard for ongoing progress rather than polling excessively. If a newer revision exists, use that revision. Scan/rescan also accept the legacy synchronous ai=true option, but the dashboard/background workflow is recommended for slow local models.

## 12. Project structure

```text
ai-api-contract-builder-java/
├── pom.xml
├── README.md
├── CHANGELOG.md
├── UPGRADE.md
├── run.bat
├── run.sh
├── src/
│   ├── main/
│   │   ├── java/com/contractbuilder/
│   │   │   ├── ContractBuilderApplication.java
│   │   │   ├── core/          # AST scanner, response/type analysis,
│   │   │   │                  # diff, validation, review, transport/archive helpers
│   │   │   ├── service/       # Scan orchestration, SQL store, GitHub,
│   │   │   │                  # AI gateway/jobs/cache/advisor, Mongo mirror
│   │   │   └── web/           # Management REST endpoints and local filter
│   │   └── resources/
│   │       ├── application.yml
│   │       ├── application-postgres.yml
│   │       ├── schema.sql
│   │       └── static/        # Dashboard and Swagger viewer
│   └── test/java/com/contractbuilder/
│       ├── core/
│       ├── service/
│       └── web/
├── examples/
│   ├── sample-service/        # Basic source-only sample
│   ├── advanced-service/      # Advanced source-only sample
│   ├── sample-openapi.json
│   ├── advanced-openapi.json
│   ├── advanced-openapi.yaml
│   └── advanced-baseline.yaml
├── scripts/                  # Dependency-free smoke tests and runners
└── .github/workflows/         # Optional builder project's own test workflow
```

When you run the project, data/ is created for default H2 storage and target/ for Maven build outputs. Neither is bundled. The example services are input fixtures, not independently runnable projects.

## 13. Testing and demonstration

### 13.1 Automated tests

Run the full Maven test suite:

```powershell
mvn clean test
```

Dependency-free core tests (full JDK, no Maven dependencies necessary):

```powershell
.\scripts\verify-core.bat
```

On Linux/macOS:

```bash
sh scripts/verify-core.sh
```

| Suite | Coverage |
| --- | --- |
| CoreSmokeTest / SourceScannerTest | Basic routes, DTOs, enums, parameter defaults, response status inference, changed contracts and parse failures. |
| AdvancedSmokeTest / AdvancedScannerTest | Advanced response/error evidence, schemas, security declarations, examples and validation. |
| GitHubSmokeTest / GitHubSourceTest | Repo coordinates, branch/commit resolution, mocked transport, archive safety and cleanup. |
| Milestone5SmokeTest | Folder constraints and deterministic review/test planning. |
| AiTransportSmokeTest / AiReliabilityTest | Local mock model HTTP/JSON protocol, fences, response limits, timeouts, retries, batch/cache and partial data. |
| RuntimeMappingSmokeTest | Exact route comparisons, static/runtime differences, package filtering and invalid/inconclusive inputs. |
| ContractApiTest / GitHubContractApiTest | MockMvc/H2 scanning, revision and diff APIs and mocked GitHub adapter. |
| SchemaMigrationTest | Additive SQL initialization, existing project data and AI cache. |
| AiJobApiTest | Background enrichment and concurrent revision safety. |
| SimplifiedApiTest | Direct unauthenticated local access, mocked desktop chooser, review, runtime comparison and absence of removed management modules. |

The optional builder CI workflow runs builder tests on push or manual dispatch; it is not a PR-validation feature for scanned repositories.

**Verification status for v0.7.1:** The six standalone smoke suites passed at release packaging; Java syntax, JavaScript syntax, dashboard references, POM/YAML and ZIP integrity were checked. Maven-dependent tests could not be executed in the packaging environment because Maven and cached Spring dependencies were unavailable. Verify full startup and integration tests in your own environment. Live Ollama, GitHub, PostgreSQL, MongoDB and desktop chooser behavior depend on the machine and credentials; no live credential or remote repository is bundled. This documentation update does not change the application's code.

### 13.2 End-to-end demonstration checklist

| Step | Action | Expected evidence |
| --- | --- | --- |
| 1 | Start the builder with no optional configuration. | Dashboard accessible directly on port 8090; H2 works without external DB. |
| 2 | Use included sample project, generate. | Five HTTP operations under /api/customers: GET list, GET by id, POST create, PUT update, DELETE. |
| 3 | View Swagger and download JSON/YAML. | Routes, schemas, supported defaults, examples and response descriptions; unresolved status warning may appear for update. |
| 4 | Rescan unchanged sample. | Same structural revision retained. |
| 5 | Change/add/remove a route in a disposable sample copy, rescan. | New revision and correct classified change; old contract still viewable. |
| 6 | Try advanced sample. | Five operations under /api/orders; GET /api/orders/{id} includes supported 200, 400, 403, 404 and 409 response evidence. Generics and documented security visible. |
| 7 | Upload examples/advanced-baseline.yaml against advanced sample. | Retired GET /api/orders/legacy is flagged as breaking. |
| 8 | Enable approved local Ollama, test connection and enrich latest. | AI job progress and valid drafts if the model succeeds; deterministic contract available regardless. |
| 9 | Generate AI review & tests. | Rule-based or model-assisted review and regression test ideas. |
| 10 | Select authorized GitHub project/branch and scan. | Pinned revision commit and latest checked commit are visible. |
| 11 | Optionally enable MongoDB and rescan. | SQL revision preserved and corresponding Mongo snapshot mirrored when connection succeeds. |

For a demo of the business goal, use multiple representative backend services and measure engineer time and verified output quality (see section 16).

## 14. Troubleshooting

| Symptom | What to check |
| --- | --- |
| ollama : The term 'ollama' is not recognized | Ensure Ollama is installed on this machine; close/reopen IntelliJ after installation so the terminal receives the updated PATH. In PowerShell use Get-Command ollama or where.exe ollama. If still unavailable, locate the real installed executable and add its containing directory to your user PATH using Windows Environment Variables. Avoid guessing a system path. Restart IntelliJ, run ollama list again, or check the HTTP endpoint directly. |
| Ollama running but AI disabled in UI | The running Spring Boot process needs BUILDER_AI_ENABLED=true. Set the variable in the actual IntelliJ run configuration, not merely a separate terminal; restart and verify /api/settings. |
| AI: failed / TIMEOUT / HttpTimeoutException | Test AI connection. Check model load time, available RAM, exact model name, and Ollama logs. Reduce BUILDER_AI_BATCH_SIZE to 2 or 3, and optionally use a supported smaller model. Raise BUILDER_AI_TIMEOUT_SECONDS within 5–900 and the job budget if necessary. Restart and retry only the latest revision. |
| JSON_PARSE / JsonParseException | Keep BUILDER_AI_JSON_MODE=true for a compatible Ollama endpoint, reduce batch size, confirm model returns structured JSON, and use Test AI connection. Complete single JSON fences are accepted; malformed, duplicated-key or trailing-text replies are rejected. |
| RESPONSE_SHAPE / TRUNCATED | The provider did not return the expected array or output was cut off. Use smaller batches, a supported model, and re-run enrichment; invalid fragments never replace valid contracts. |
| HTTP_400 or HTTP_422 from provider | Verify endpoint protocol and supported parameters. Only if the approved provider rejects response_format, try BUILDER_AI_JSON_MODE=false and verify strict JSON behavior with the connection probe. |
| HTTP_404 / wrong model | Check the full chat-completions endpoint and exact model from ollama list or /v1/models. Default is /v1/chat/completions, not Ollama native /api/generate. |
| CONNECTION / connection refused | Verify Ollama server is started and reachable at localhost:11434 from the builder host. Check host/port, network and provider URL. |
| BUSY / queue full | Another model job is processing or the bounded queue is full. Wait for completion, then retry. |
| AI: PARTIAL or NO_WORK | Inspect job details and warning messages. Retry on latest revision when there is missing work; NO_WORK can mean all eligible documentation was already authored. |
| AI: STALE | A newer revision was saved. Select the latest revision and request enrichment again. |
| GitHub 401/403/404 | Check correct repository/branch, approved read-only token authorization, organization/SSO restrictions and rate limits. Private repositories can appear not found when unauthenticated. Do not use URL-embedded credentials. |
| GitHub repository too large | Use a local checkout and smaller module scan; module selection alone does not shrink the initial downloaded archive. |
| Folder chooser unavailable | Run the builder on your interactive desktop, check BUILDER_LOCAL_BROWSE_ENABLED, switch to the chooser window, or type the path directly. |
| No operations found | Select correct root/module, check controller annotations and explicit supported HTTP mappings. The parser cannot resolve every custom/inherited/dynamic mapping. Check Warnings. A prior nonempty revision is protected against accidental zero-operation replacement. |
| Java version/build errors | Check java/javac/mvn -version, JAVA_HOME, IntelliJ Project SDK and Maven runner JDK; Maven dependencies require approved repository access. |
| Maven command not recognized | Use IntelliJ bundled Maven or install Maven and add its bin directory to PATH, then reopen terminal. |
| Port 8090 already occupied | Stop the other builder or set SERVER_PORT to an unused port and restart. |
| SQL database already in use | Stop the other builder instance; run only one process against the same DB. Never delete the DB merely to clear a lock; back up first. |
| PostgreSQL not connecting | Verify postgres profile, JDBC URL, database existence, account permissions and credentials. Default H2 does not need PostgreSQL. |
| MongoDB mirror failed | Verify MongoDB service, URI, network/auth and document size. SQL history is intact; rescan the latest project to retry. |
| Browser 403 / cross-origin issue | Access from the builder host at http://localhost:8090; loopback, Host and Origin checks deliberately deny unexpected/network requests. Use the correct configured port. Do not bypass the protection. |
| Company proxy or certificate issue | Use company-approved proxy and Java trust-store configuration, not insecure certificate bypass. |

For AI errors, the Warnings tab and AI documentation jobs provide safe diagnostics. A failed model request is not a failed deterministic scan; the Swagger contract remains accessible. Log output avoids raw model replies and credentials, but exported contracts and endpoint metadata should be treated as potentially sensitive.

## 15. Security, limitations, and upgrades

### Security and data handling

- Bind to loopback (127.0.0.1) by default. LocalOnlyFilter checks remote address, Host and Origin. This is a trusted local single-user utility without authentication; do not expose it on a network or weaken these protections.
- Configure an allowed root or GitHub repository allowlist to narrow access where necessary. Use read-only repository credentials and approved network/secret configuration.
- Input source is never compiled or executed. The builder writes to its own SQL storage and optional MongoDB only; local GitHub archive workspaces are transient.
- Do not commit tokens, passwords, model API keys, the H2 data directory, or confidential generated contracts. Review organizational data-disclosure rules before enabling AI, even if only sending endpoint/schema metadata.
- Optional runtime mappings and baseline files are processed in memory and not persisted by the comparison feature. Avoid exposing target Actuator endpoints publicly.

### Known limitations

- Syntax-level source analysis is not a runtime Spring mapping registry or full Java compiler semantic model. Custom/meta/inherited/interface annotations, property placeholders, conditional mappings, advanced regex patterns, WebFlux routes and dynamic configuration may be missed.
- Complex generics, runtime Jackson serializers/polymorphism, getter-only properties, Lombok generated code, validation groups and less common annotations require manual verification. Multipart/model attribute bindings may be flagged, not inferred.
- Inferred response/security information is evidence, not a runtime guarantee. Indirect exceptions, business logic and filter chains need consumer/integration tests.
- OpenAPI 3.0.x offline validation is a supported subset, not exhaustive specification certification. External references, Swagger 2.0 and OpenAPI 3.1 imports are not supported.
- Large scans are bounded to 10,000 Java files, 100 MB Java source, 2 MB/file; common test/build/generated directories and symlinks are excluded. The GitHub adapter has additional archive limits (section 8).
- AI-generated descriptions/examples and review suggestions are drafts. Model quality, model availability, throughput and host resources affect results. AI is optional and can fail safely.
- Watch stops when the builder stops. It is a single-instance scheduled scan mechanism, not a webhook or distributed execution platform.
- SQL history is authoritative; MongoDB mirrors latest successful snapshots and does not automatically backfill all past revisions.

### Upgrading while retaining existing history

1. Stop the old application.
2. Back up the entire old data/ directory (H2) or configured PostgreSQL database.
3. Extract the new project to a fresh location. Copy the backed-up data directory into the project root or retain your approved PostgreSQL configuration.
4. Reapply approved AI/GitHub/MongoDB environment variables. Remove obsolete builder security account variables from older releases; they are not used.
5. Run mvn clean test and start with the same Java 21 JDK. The schema is initialized idempotently. Existing project IDs and immutable contracts are preserved; old unused tables are not dropped.
6. Verify your saved projects, rescan and test the model. If migration fails, stop and restore the backup. Do not delete the database to force startup.

See UPGRADE.md for additional upgrade notes. Local source modifications made outside this release must be merged separately. No project data or credential is supplied in the ZIP.

## 16. Measuring the efficiency improvement

**Target outcome:** Greater than 10% reduction in engineer time spent on backend API documentation generation and maintenance. This is a target, not a measured claim.

Pilot the builder on representative small, medium and large Spring Boot projects. Define a comparable set of API documentation tasks, including first contract generation, later mapping/DTO change, validation, and review. Measure the engineer's active time for both manual and assisted approaches, including manual correction of AI drafts.

```text
Efficiency improvement (%) =
    (Manual documentation time - Assisted documentation time)
    / Manual documentation time × 100
```

Illustrative example (not an actual pilot measurement):

| Task | Manual minutes | Assisted minutes |
| --- | ---: | ---: |
| Extract controller routes and parameters | 20 | 12 |
| Model DTO schemas and response codes | 20 | 12 |
| Update Swagger after changes | 10 | 8 |
| Validate and review documentation | 10 | 13 |
| Total | 60 | 45 |

Illustrative improvement: (60 - 45) / 60 × 100 = 25%.

Record actual pilot data: service, number of operations, baseline time, assisted time, review/correction time, missing or incorrect operation/schema/response counts, classified change accuracy, AI failures, and reviewer feedback. Compare like-for-like tasks. Track both time saved and accuracy/completeness so automation does not transfer work to QA or API consumers.

## 17. Roadmap

The current release covers the core original workflow, with a local-first scan, optional GitHub source, reliable AI, validation/export and automatic maintenance. Future work stays aligned with API documentation accuracy and developer productivity.

| Stage | Focus | Status |
| --- | --- | --- |
| 1 | Local controller scanning and Swagger generation | Implemented |
| 2 | SQL/MongoDB snapshots, revisions, watch and change detection | Implemented |
| 3 | Advanced DTO/response/security evidence, examples, validation and YAML | Implemented |
| 4 | GitHub repositories/branches with pinned commits and local option retained | Implemented |
| 5 | Desktop folder selection and AI-assisted review/test ideas | Implemented |
| 6 | Reliable AI gateway, background jobs, diagnostics and cache | Implemented |
| 7 | Simplified workflow and optional runtime mapping reconciliation | Implemented |

