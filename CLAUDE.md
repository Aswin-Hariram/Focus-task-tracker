# Focus Modular Monolith Engineering Guide

## 1. Architecture & Module Ownership
This repository is a multi-module Spring Boot modular monolith organized as an acyclic dependency DAG:

- **`productivity-core`**: Pure domain building blocks (`BaseEntity`, domain exceptions, constants, `Workspace` tenant context, narrow SPI ports `AccountPort`, `ExportArchivePort`, `TaskTrashSummaryPort`, `WorkspacePreferencesPort`). Must NEVER depend on `jakarta.servlet`, `spring-web`, `productivity-framework`, feature modules, or `productivity-app`.
- **`productivity-framework`**: Single source of truth for centralized HTTP security enforcement (`SecurityPolicyLoader`, `SecurityPolicyRegistry`, `SecurityPolicyEnforcementFilter`, `SecurityPolicyStartupVerifier`, `RateLimitingFilter`, `CsrfProtectionFilter`, `SecurityHeadersFilter`, `WorkspaceAccess`, `JwtService`, `SecurityUtils`), shared ports/DTOs, `GlobalExceptionHandler`, `CsvSanitizer`, and shared UI design tokens/components (`static/css/tokens.css`, `components.css`, `datepicker.*`, `selection-flow.*`, `focus-theme.js`, `framework-ui.js`, `images/icons.svg`, `templates/fragments/ui-components.html`, `download-menu.html`). Must NEVER depend on `productivity-app` or any feature module.
- **Feature Modules**:
  - `productivity-category`: Category domain, search, icons, `/categories/**`.
  - `productivity-task`: Task CRUD, timers, task search (`TaskSearch`), CSV/Excel exports (`TaskExportData`, `TaskCsvExport`, `TaskExcelExport`), trash cleanup (`TrashController`, `TrashFileCleanup`), `/tasks/**`, `/trash/**`.
  - `productivity-attachment`: Attachments and reference links (`/tasks/{id}/attachments*`, `/tasks/{id}/links*`).
  - `productivity-progress`: Progress timeline updates & progress attachments (`/tasks/{id}/progress*`).
  - `productivity-board`, `productivity-starred`, `productivity-overdue`, `productivity-history`, `productivity-analytics`: Feature slices with optional visibility toggles (`focus.modules.*`).
  - `productivity-settings-backup`: Workspace preferences, local storage configuration, full JSON/ZIP backup & restore, `/settings/**`, `/tasks/{id}/storage-materials`.
- **`productivity-app`**: Application bootstrap, database/Flyway migrations, workspace provisioning/auth shell (`Accounts`, `AuthController`, `DashboardController`, `GlobalWebAdvice`, `MaintenanceController`), and shell assets (`layout.html`, `dashboard.html`, `auth.html`, `instructions.html`, `error*.html`). Must NOT absorb domain logic, controllers, or feature UI assets.

## 2. Mandatory Reuse-First Gate
1. Before creating new UI components, tokens, buttons, modals, security utilities, or cross-module helpers, check `productivity-framework` (`UI-COMPONENT-CATALOG.md`, `tokens.css`, `components.css`, `ui-components.html`) and `productivity-core` first.
2. Never duplicate CSS design tokens, dark-theme rules, static images, or Servlet `Filter` classes in feature modules or `productivity-app`.
3. Communicate across sibling feature modules exclusively through core/framework SPI ports (`TaskAttachmentPort`, `TaskTimelinePort`, `TaskTrashPort`, `TaskSpreadsheetPort`, `AccountPort`, `ExportArchivePort`, `WorkspacePreferencesPort`).

## 3. Mandatory `security-filter.xml` Policy Rules
- Every API-owning module must maintain `src/main/resources/security/<module>/security-filter.xml` validated against `classpath:security/security-filter.xsd`.
- **Every new or modified `@RequestMapping` / `@GetMapping` / `@PostMapping` endpoint MUST declare an explicit `<endpoint>` policy** in its owning module's `security-filter.xml` (methods, auth, CSRF mode, path-var/param/header regexes, content-types, max-body-bytes, JSON payload-rules, rate-limiting, cache-control).
- Application startup (`SecurityPolicyStartupVerifier`) and `ArchitectureBoundariesTest` fail automatically if any endpoint lacks an explicit policy or is declared in the wrong module.

## 4. Verification Commands
- Offline full build & test (standard tests):
  `mvn -Dmaven.repo.local=.m2repo -o test -Dtest='!AccountArchiveRoundTripTest'`
- Optional module toggle verification:
  `mvn -Dmaven.repo.local=.m2repo -o test-compile -Dwithout-board`
- Full PostgreSQL backup round-trip test (requires host process fork outside sandbox):
  `mvn -Dmaven.repo.local=.m2repo -o -pl productivity-app -am -Dtest=AccountArchiveRoundTripTest test`
