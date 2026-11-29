---
name: enterprise-motion
description: Implement, audit, or refine smooth, accessible website motion, microinteractions, page transitions, dialogs, menus, layout changes, task boards, analytics, and theme switching while preserving existing UI and functionality. Use for animation polish, motion consistency, or animation performance issues.
---

# Enterprise Motion

## Objective
Deliver subtle, responsive, minimalist enterprise motion. Preserve existing layouts, typography, colors, features, business logic, APIs, and accessibility. Do not redesign the interface or add dependencies without justification.

## Workflow
1. Inspect repository instructions, framework, styles, component lifecycle, existing animation utilities, and tests. Identify persistent navigation and dynamic content. Reuse existing conventions.
2. Inventory interactions and identify abrupt changes, flicker, layout shifts, duplicate animations, and missing exit transitions.
3. Establish or extend shared motion tokens. Prefer native CSS and Web Animations API; use framework-native transitions where already available. For Spring Boot/Thymeleaf, use existing static CSS/JS structure.
4. Implement shared primitives first, then integrate component by component. Preserve keyboard interaction, focus management, semantics, and existing behavior.
5. Run available tests and build checks. If browser tooling is available, verify light/dark themes, mobile/desktop, rapid repeated interactions, reduced motion, and performance. Report checks actually performed and limitations.

## Motion tokens
Use existing equivalent tokens where available; otherwise establish these defaults:

```css
:root {
  --motion-instant: 80ms;
  --motion-fast: 150ms;
  --motion-normal: 200ms;
  --motion-medium: 250ms;
  --motion-slow: 350ms;
  --ease-standard: cubic-bezier(.2,0,0,1);
  --ease-enter: cubic-bezier(0,0,.2,1);
  --ease-exit: cubic-bezier(.4,0,1,1);
  --ease-layout: cubic-bezier(.4,0,.2,1);
}
```

Use 4–8px movement for ordinary UI entrances, scale .97–1 for dialogs, and faster exits than entrances. Avoid routine transitions over 400ms.

## Component rules
| Component | Behavior | Duration |
|---|---|---|
| Buttons | Color feedback; optional .98 press scale | 120–150ms |
| Inputs | Border/focus transition; visible focus immediately | 150ms |
| Dropdowns | Fade + 4px translation; reverse on close | 180ms |
| Tooltips | Subtle fade; separate hover delay | 120ms |
| Dialogs | Fade + 8px translation + .97 scale | 250ms enter / 150ms exit |
| Backdrops | Opacity only | 200ms |
| Sidebar | Smooth expansion; stable content | 250–350ms |
| Tabs | Active indicator movement | 200ms |
| Page content | Fade + 6px translation; persistent shell stays stable | 250ms |
| Tables/lists | Hover color; animate changed rows only | 120–200ms |
| Accordion | Smooth expansion; manage hidden content focus | 250ms |
| Toasts | Fade + slide; no delayed announcements | 250ms |
| Checkbox/toggle | Check reveal/thumb movement | 150–180ms |
| Progress/charts | Interpolate changed values only | 250–400ms |
| Star action | Small one-shot scale/color feedback | 180ms |
| Theme | Scoped color transitions; no initial flash | 200ms |

## Dynamic interactions
- Use FLIP (First, Last, Invert, Play) or existing layout animation primitives for task reordering and status changes. Measure positions before and after mutation, batch reads/writes, and animate transforms. Cancel stale animations when interrupted.
- Keep search input focus and scroll position stable; debounce network requests separately from animation. Avoid stale responses and replaying entire lists.
- Animate timeline insertions locally; keep status and work-session entries distinct.
- Keep timer digits stable with tabular numerals; derive elapsed time from timestamps, not animation frames.
- Keep loading placeholders dimensionally stable. Avoid infinite decorative motion and disable shimmer for reduced motion.
- For server-rendered navigation, progressively enhance with View Transition API only where supported; retain normal navigation fallback. Do not delay navigation just to animate.

## Lifecycle and accessibility
- Use explicit opening/open/closing/closed states or existing framework equivalents. Finish exit motion before hiding/removing visuals; prevent hidden content from receiving focus or pointer input. Handle animation cancellation, rapid toggles, and reduced-motion completion without relying solely on transitionend.
- Preserve dialog focus trapping, Escape behavior, focus restoration, keyboard navigation, and screen-reader announcements. Never delay essential feedback for animation.
- Apply reduced-motion rules to motion-owned classes and disable JS-driven movement when matchMedia('(prefers-reduced-motion: reduce)') matches. Keep functional state changes immediate; do not globally disable unrelated animations without auditing them.

```css
@media (prefers-reduced-motion: reduce) {
  .motion-enter, .motion-exit, .motion-transition {
    animation-duration: 0.01ms !important;
    animation-iteration-count: 1 !important;
    transition-duration: 0.01ms !important;
    scroll-behavior: auto !important;
  }
}
```

Adapt these selectors to actual components and ensure all motion paths are covered.

## Performance and visual restrictions
Prefer transform and opacity. Use width/height only for necessary layout changes; profile them. Avoid transition: all, excessive shadows/blur, repeated forced layout, permanent will-change, exaggerated hover elevation, bounce, rotation, parallax, and unnecessary stagger. Use requestAnimationFrame or Web Animations API for dynamic movement. Target 60 FPS where hardware permits; do not claim measured performance without profiling.

## Acceptance criteria
- Existing functionality and visual identity remain intact.
- Motion tokens are shared and component timings consistent.
- Entrances, exits, interruptions, and repeated interactions behave correctly.
- No new flicker, unexpected layout shift, focus loss, or hidden interactive content.
- Reduced-motion behavior works for CSS and JS paths.
- Persistent navigation stays stable; unrelated updates do not replay animations.
- Existing build/tests pass or failures are documented.

## Final report
Summarize changed files, reusable utilities, integrated components, tests and browser checks performed, remaining limitations, and any decisions requiring user review. Do not claim unperformed validation.
