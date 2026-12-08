---
name: codebase-optimizer
description: Audit, refactor and enforce Maven module ownership in the personal productivity tracker. Use before implementing features, fixing bugs, migrating code, optimizing performance or changing architecture. Prevent feature logic from accumulating in productivity-app.
---

# Codebase Optimizer

## Mission
Preserve a maintainable modular monolith. Prefer existing feature modules over adding code to the application module. Optimize measurable problems, not merely file counts. Preserve existing behavior, public API contracts and user data.

## Module ownership

| Module | Proposed ownership |
|---|---|
| productivity-app | Bootstrap, composition, application-wide configuration and UI shell |
| productivity-core | Stable shared domain contracts, models and enums |
| productivity-framework | Generic reusable backend infrastructure, utilities, UI components, design tokens and assets |
| productivity-task | Task CRUD, lifecycle, status transitions |
| productivity-board | Board views, grouping, ordering |
| productivity-category | Category management |
| productivity-attachment | Attachment metadata, storage, upload/download |
| productivity-history | Timeline, audit and history |
| productivity-overdue | Overdue detection and queries |
| productivity-progress | Progress updates and work sessions |
| productivity-starred | Starred task management |
| productivity-analytics | Aggregation, reporting and metrics |
| productivity-settings-backup | Settings, preferences, backup, restore, storage configuration |

These boundaries are proposed: verify actual source, build configuration and business semantics before moving code. Do not create artificial layers or empty modules just to satisfy the table.

## Mandatory discovery before edits
1. Read root and child pom.xml files, README, repository instructions and existing architecture decisions. Inspect git status and preserve unrelated changes.
2. Inventory source, tests, resources, controllers, services, repositories, entities, DTOs, frontend assets and migrations in every module. Exclude .git, .idea, .m2repo, postgres-data, outputs, target and generated artifacts from source scans. Never modify live database files.
3. Map Maven dependencies, Java imports, Spring bean discovery (if applicable), resource loading, endpoint ownership and runtime call paths. Check which modules are actually packaged and used, not merely declared.
4. Identify misplaced features, duplicate implementations, unused modules, cyclic dependencies, dead code and oversized classes. Distinguish confirmed findings from hypotheses. Check reflection, configuration and runtime registration before declaring code unused.
5. Establish baseline build/test results using the repository's Maven wrapper if present, otherwise Maven. Record existing failures and environmental blockers.

## Architecture rules
- productivity-app is the composition root, not the default feature implementation location.
- Feature controllers, services, repositories, DTOs, tests and feature resources belong to their owning module where the actual architecture supports it.
- Feature modules must never depend on productivity-app. Core must not depend on feature modules. Explicit cross-feature dependencies are permitted only when acyclic and justified.
- Use narrow interfaces or events for cross-feature collaboration where useful. Avoid creating interfaces for every class or moving all entities into core merely to resolve cycles.
- Keep one authoritative implementation of each business rule. Do not duplicate logic to avoid imports.
- Keep shared UI shell and bundler entry points in app if required by the frontend build; organize feature assets by ownership and verify packaging before relocation.
- Preserve API URLs, JSON schemas, authorization, transaction semantics, database schema compatibility, resource paths and installation behavior unless a change is explicitly approved.

## Add productivity-settings-backup
If absent, create a Maven child module named productivity-settings-backup. Match existing groupId, version, Java level, parent relationship, packaging and conventions. Register it in the root reactor and add the necessary app dependency. Do not invent framework versions or duplicate dependency management.

Inspect existing settings and backup implementations in all modules, especially app. Move only verified feature-owned code, including controllers, services, persistence adapters, DTOs, validation, tests and resources as appropriate. Keep bootstrapping and global security infrastructure in their existing appropriate owners. Use attachment/storage contracts rather than duplicating file handling.

Suggested capabilities: application and workspace preferences, storage location configuration, backup creation/download, import/restore, backup manifest and compatibility checks, operation status and progress. Do not invent new features during a refactor; report missing capabilities separately.

Backup safety: enforce authorization and workspace isolation; validate archive paths and sizes; reject traversal, unsafe links and decompression bombs; validate manifests and versions; stage restores before applying; use consistent database snapshots and safe file handling; avoid exposing credentials; support rollback or recovery and prevent concurrent conflicting restores. Never run destructive restore tests against real user data. Preserve existing backup compatibility or document and test a migration strategy.

## Execution workflow
### Phase 1: Audit
Produce a module inventory, dependency graph, baseline build status and findings with exact file paths and evidence. Classify issues by severity and confidence. List current owner, proposed owner, dependencies and risks for each migration.

### Phase 2: Plan
Prioritize unused existing modules and misplaced app features. Define small independently testable batches. Identify cycles and resolve ownership before moving classes. Obtain approval before destructive changes, incompatible APIs, schema changes or broad rewrites. Audit-only requests must not edit files.

### Phase 3: Refactor
Move one cohesive feature slice at a time. Update packages/imports, POM dependencies, bean scanning, entity/repository scanning, configuration, resource loading and tests as applicable. Preserve git history where practical. Remove obsolete implementations only after verifying all references and behavior. Never hide errors by disabling tests or weakening security.

### Phase 4: Verify
Run targeted tests, e.g. `mvn -pl productivity-settings-backup -am test`, then `mvn verify` from root (adapt to wrapper and repository profiles). Inspect `mvn dependency:tree` and packaged runtime artifacts. Verify application startup in a safe test environment, endpoints, UI integration and regression flows. Test backup/restore with isolated fixtures. Report commands actually run, results and skipped checks; never claim unrun tests passed.

### Phase 5: Prevent regression
Where compatible with the existing stack, add architecture tests (e.g. ArchUnit for Java) or CI checks preventing feature-to-app dependencies, core-to-feature dependencies and cycles. Add ownership guidance to repository-wide AI instructions (CLAUDE.md or .github/copilot-instructions.md as applicable), preserving existing content. Require an ownership check for every future change.

## Optimization checks
Inspect N+1 queries, unnecessary database round trips, unbounded queries, missing pagination, redundant serialization, repeated file IO, memory-heavy backups, transaction boundaries, concurrency and redundant frontend requests. Use measurements or concrete evidence. Do not add caching, indexes, asynchronous execution or new libraries without justification and correctness checks. Keep security validation intact.

## Definition of done
- Existing modules are used for their verified responsibilities.
- New settings-backup module is integrated if requested and absent.
- App contains no newly introduced misplaced feature logic.
- Dependency graph is acyclic; no feature depends on app.
- Public behavior and data compatibility are preserved or explicitly approved.
- Build, tests and runtime checks are reported accurately.
- No unrelated user changes or generated/live data are modified.

## Final report
Return: summary; before/after module graph; findings with evidence; files moved/changed; POM changes; duplicate code removed; build/test results; remaining risks; proposed next steps. Include before/after metrics only when measured. Clearly distinguish recommendations, completed work and blockers.

## Standing rule for every coding request
Before writing code, identify the owning module and inspect its existing implementation. If ownership is unclear, investigate first. Never default to productivity-app for convenience. Do not create a second implementation when a suitable feature implementation already exists.


## Mandatory shared framework and reuse policy
Create productivity-framework if absent, using existing Maven conventions. Register it in the reactor and wire consumers explicitly. Inspect the frontend build first; if needed, expose a shared frontend package within this module using the existing bundler/resource mechanism. Do not introduce a new UI technology. Verify packaged resources, imports, asset URLs and production builds.

### Ownership and dependencies
- App composes features and framework; features consume framework and core as needed; framework may depend on core; core must not depend on framework, app or features. Framework must never import feature or app code. Keep dependencies acyclic.
- Core owns stable domain contracts, shared domain models and enums. Framework owns generic implementations. Feature-specific rules stay with their domain owner even if consumed by multiple features.
- Avoid catch-all utility classes, speculative abstractions, global mutable state and wrappers that add no value. Extract stable common behavior with narrow, documented interfaces.

### Backend reuse
Inventory validators, exception handling, API response conventions, pagination, filtering, sorting, storage primitives, serialization, date/time handling, logging, security helpers, export primitives and event infrastructure. Consolidate verified duplicates into framework when semantics match. Preserve authorization, workspace isolation, transaction boundaries and error contracts. Task transitions remain in task; overdue rules remain in overdue; backup orchestration remains in settings-backup. Generic archive and file primitives may be shared.

### UI reuse and design system
Inventory templates, styles, scripts, assets and components across all modules. Centralize generic buttons, inputs, selects, search bars, tables, pagination, dialogs, confirmation dialogs, cards, banners, tooltips, toasts, tabs, empty states, skeletons, uploaders, progress indicators, date pickers and timeline primitives. Centralize design tokens for color, typography, spacing, radius, elevation, light/dark themes, icons, illustrations and animation. Share generic API client, error presentation and formatting helpers where appropriate. Feature pages and domain-specific UI composition remain in their feature modules. App retains shell, navigation and entry points. Components must accept explicit inputs, callbacks or slots as appropriate; never hardcode feature endpoints or business rules in generic UI. Ensure keyboard navigation, focus management, accessibility, responsive layout, theme compatibility and reduced-motion support. Maintain a component catalog with usage examples and supported variants.

### Reuse-first gate for every change
1. Search framework, core and owning feature for existing implementations before writing code.
2. Reuse an existing component or service when its contract fits; extend it compatibly when appropriate.
3. If duplicates exist, compare behavior and consumers before extracting a common implementation. Do not merge superficially similar but semantically different logic.
4. Migrate consumers incrementally; remove old copies only after reference checks and regression tests. Do not copy shared source or assets into feature modules.
5. For new shared components, add focused tests and document public APIs, variants and examples. For UI, test representative consumers in light and dark themes.
6. Report reused, extended and newly created components, duplicate implementations removed, and any justified exceptions.

### Framework migration acceptance
Build framework and dependent modules, then verify the entire reactor and production frontend packaging. Add architecture checks for forbidden imports and dependencies; use existing lint or duplicate detection tools where practical. Verify shared components render and behave consistently across representative feature pages. Preserve existing URLs, styling intent, data and public behavior. Do not claim performance gains without measurements. Update repository AI instructions to enforce reuse-first and framework ownership on every future coding request.

## Mandatory module security policy architecture
Every API-owning module (app, task, board, category, attachment, history, overdue, progress, starred, analytics, settings-backup) must own `src/main/resources/security/<module>/security-filter.xml`. Framework owns `security/framework/security-filter.xml`, `security-filter.xsd` and `common-regex.xml`. Core remains HTTP-independent; document any module without endpoints. Inspect existing security configuration first and migrate compatible rules rather than creating competing filters. XML is declarative policy, not enforcement by itself.

### Central enforcement engine
Use the existing security stack (including Spring Security if present). Implement a shared policy loader, schema validator, immutable registry, endpoint matcher, request validators, rate limiter, audit and error adapters in framework. App wires the engine into the actual request lifecycle. Never duplicate filters per feature. Discover policies from all packaged module JARs using explicit registration or classpath resource enumeration; test packaged runtime discovery. Namespace rule IDs by module, support explicit shared rule references, reject duplicate/conflicting routes and unresolved references. Validate against a local XSD; disable DTDs, external entities, external schemas, XInclude and external resource resolution; impose XML size/depth limits. Compile and validate policies at startup; fail startup on invalid or missing required policy. Deny unmatched API routes by default; explicitly register public endpoints and necessary infrastructure routes. Do not allow a module to weaken mandatory global protections. Match canonical paths and HTTP methods consistently with actual router behavior; test encoded paths, trailing slashes, method overrides and ambiguous patterns.

### Required policy capabilities
- Regex rules: named, reusable, bounded input lengths, safe patterns resistant to catastrophic backtracking; distinguish full-match from search. Preserve legitimate Unicode and free text. Never rely on regex alone to prevent SQL injection or XSS.
- Payload rules: JSON types, required/optional/null semantics, unknown fields, lengths, numeric ranges, enum values, nested objects, array bounds, depth, duplicate keys and cross-field validation hooks. Cover path/query/header parameters, multipart requests, allowed methods and content types, body and decompressed size limits. Use strict parsing and preserve request streams for downstream handlers. Enforce limits before expensive parsing.
- Authentication and authorization: integrate established authentication/session mechanisms, explicit public routes, permissions, workspace/tenant isolation and object-level authorization in domain services. Never trust client-provided ownership or role values. XML route permissions supplement, not replace, domain checks.
- Rate limiting: configurable per-route read/write/sensitive quotas, burst limits, bounded key cardinality, atomic counters, authenticated principal and trusted client IP where appropriate; never trust arbitrary forwarded headers. Apply early anonymous abuse limits and authenticated quotas after identity resolution. Use shared atomic storage for multi-instance deployments where needed. Return 429 and Retry-After where appropriate; define safe failure behavior. Add concurrency/time limits for expensive operations.
- Global protections: appropriate CSRF for cookie authentication, explicit CORS allowlists, secure cookies, security headers/CSP, safe error responses, parameterized SQL, context-aware output encoding, secret redaction and security audit events. Do not disable existing protections to make migration pass. Keep secrets out of XML and source control.
- File and backup security: size/count limits, extension/MIME/signature checks where applicable, canonical containment and symlink protection, archive traversal and decompression limits, backup integrity verification, authorized restore, transactional or recoverable restore and audit. Never log raw sensitive payloads or credentials.

### Security migration and enforcement gates
Inventory actual controller routes, DTOs, existing regexes, filters, annotations, permissions and rate limits. Produce a route-to-policy coverage matrix with owning module, method, path, authentication, permission, payload, rate limit and test coverage. Derive rules from actual contracts; do not invent endpoint names, roles or arbitrary restrictive limits. Preserve legitimate client behavior; explicitly report proposed security-related contract changes. Keep business invariants in feature services and database constraints; avoid duplicating validation semantics across XML and DTO annotations by documenting authoritative ownership and testing consistency. Migrate incrementally with no unprotected transition period. Add CI tests for missing policies, schema failures, duplicate routes, unknown references, forbidden feature-local filter implementations, and policy discovery from packaged JARs. Test valid and invalid requests, malformed/oversized JSON, unexpected fields, ReDoS, XXE, authentication bypass, cross-workspace access, rate-limit boundaries/concurrency, file traversal, archive bombs and restore failures. Verify correct 400/401/403/413/415/429 behavior where applicable. Report actual tests run and gaps; never claim security coverage from XML presence alone.

### Standing security rule for AI coding
Every new or changed API must update its owning module's security-filter.xml and security tests in the same change. Search shared regex and validation rules before adding new ones. Reuse framework enforcement; do not add ad hoc filters or bypasses. Block completion when endpoint policy coverage is missing or enforcement tests fail. Maintain a security policy reference documenting XML schema, rule precedence, examples and error behavior.
