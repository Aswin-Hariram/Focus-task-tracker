# `productivity-framework` UI Component Catalog

Shared presentation layer powering every Focus feature module with a single design-token and theme source of truth.

## 1. Design Tokens & Themes (`static/css/tokens.css`)
- **Typography:** `--font-sans` (`Inter`), scale `--text-xs` through `--text-7xl`, semantic `--page-title-*`, `--section-heading-*`, `--stat-value-size`.
- **Light & Dark Surfaces:** `--color-canvas`, `--color-surface`, `--color-sidebar`, `--color-sidebar-hover`, `--color-text`, `--color-secondary`, `--color-muted`, `--color-border`, mapped automatically to Bootstrap 5 (`--bs-*`) variables for both `:root` and `[data-theme="dark"]` / `prefers-color-scheme: dark`.
- **Status & Semantic Colors:** `--color-primary`, `--color-primary-hover`, `--color-success`, `--color-warning`, `--color-danger`.
- **Motion & Accessibility:** `--motion-fast`..`--motion-medium`, `--ease-standard`, `--focus-ring`, and `@media (prefers-reduced-motion: reduce)` overrides.

## 2. Shared CSS Components
- `static/css/components.css`: Global layout reset, `.tabular-nums`, `.focus-confirm-modal`, `.confirm-icon-badge`, `.framework-empty-state`, file drop zones, sortable placeholders, shared drag feedback, and reduced-motion overrides.
- `static/css/datepicker.css`: Enterprise date & datetime calendar picker with dark-mode support.
- `static/css/selection-flow.css`: Tab and pill highlight anchoring helpers.

## 3. Shared JavaScript Modules
- `static/js/focus-theme.js`: Theme initialization (`auto` / `light` / `dark`), `window.FocusTheme.set(...)`, workspace preference sync to `/settings/preferences`.
- `static/js/framework-ui.js`: Exposes `window.FocusFramework` (`csrfToken()`, `csrfHeader()`, `fetchWithCsrf()`, `formatBytes()`).
- `FocusFramework.bindFileDrop(target, onFiles, highlight = target)` passes dropped files to the existing upload flow.
- `FocusFramework.bindSortable(root, options)` handles reordering and moves between lists. Supply item, zone, and list selectors plus `itemKey`, `canStart`, and `onMove`. The returned function cancels an active drag.
- `static/js/datepicker.js` & `static/js/selection-flow.js`: Interactive picker and segmented-control behavior.

## 4. Shared Thymeleaf Fragments & SVG Library
- `templates/fragments/ui-components.html`: `pageHeader(title, subtitle)`, `emptyState(title, message)`, `statusBadge(status)`, `metricCard(label, value, detail)`.
- `templates/fragments/download-menu.html`: Unified CSV / Excel export dropdown trigger.
- `static/images/icons.svg`, `focus-logo.svg`, `stat-waves.svg`, `landscape-banner.svg`, `evening-theme-preview.svg`, `milestone-mountain.svg`.
