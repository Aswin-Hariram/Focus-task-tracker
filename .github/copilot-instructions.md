# GitHub Copilot Repository Instructions

Follow the modular monolith rules defined in [CLAUDE.md](../CLAUDE.md):

1. **Strict Module Placement**: Place every domain model, service, controller, template, static asset, and test inside its owning feature module (`category`, `task`, `attachment`, `progress`, `board`, `starred`, `overdue`, `history`, `analytics`, `settings-backup`). Keep `productivity-app` strictly limited to application startup, Flyway migrations, account authentication, and dashboard shell.
2. **Framework-First Reuse**: Use `productivity-core` for domain abstractions/ports and `productivity-framework` for HTTP security, exception handling, CSV sanitization, design tokens (`tokens.css`), UI components (`components.css`, `ui-components.html`, `framework-ui.js`), and cross-feature ports. Never add Servlet `Filter` beans outside `productivity-framework`.
3. **Mandatory Security Policies**: Whenever adding or changing any controller endpoint, add/update its `<endpoint>` policy in `src/main/resources/security/<module>/security-filter.xml` (using regex rules, `payload-rule`, `content-types`, `max-body-bytes`, `local-only`, and `rate-limit-ref` as applicable).
4. **Automated Gates**: Verify every change against `ArchitectureBoundariesTest`, `SecurityPolicyLoaderTest`, `SecurityEnforcementIntegrationTest`, and `SecurityIntegrationTest`.
