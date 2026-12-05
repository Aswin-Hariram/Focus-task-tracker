# Daily Board — Enterprise Architecture Decision Record (ADR) & Implementation Roadmap

**Document Type:** Architecture Decision Record & Phased Roadmap  
**Module Scope:** `productivity-board` + Cross-Module Coordination (`productivity-task`, `productivity-category`, `productivity-progress`, `productivity-attachment`, `productivity-overdue`, `productivity-starred`, `productivity-history`, `productivity-analytics`, `productivity-app`)  
**Stack Constraints:** Java 17, Spring Boot, Server-rendered Thymeleaf, Bootstrap 5, Vanilla JavaScript, Lucide Icons (see [custom_enterprise_ui_guidelines.md](custom_enterprise_ui_guidelines.md) and [project_plan.md](project_plan.md))

---

## 1. Context & Enterprise Architecture Principles

The **Daily Board** (`/board`) is an operational Kanban projection over Focus's persistent task, progress, attachment, and category records. From an enterprise customer perspective, every enhancement on `/board` must preserve **single-source-of-truth coordination**, **auditability**, **predictable validation**, and **accessible usability** across all modules.

### Non-Negotiable Cross-Module Invariants

1. **Single Canonical Write Paths:** `/board` must never introduce board-only task creation, editing, deletion, archiving, starring, or timer pipelines. Every mutation delegates to the owning domain service and canonical controller contracts:
   - **Task CRUD & Lifecycle:** `TaskController` (`GET /tasks/new`, `GET /tasks/{id}/edit`, `POST /tasks/save`, `POST /tasks/{id}/duplicate`, `POST /tasks/{id}/archive`, `POST /tasks/{id}/star`, `POST /tasks/{id}/delete`, `POST /tasks/{id}/undo-delete`, `POST /tasks/complete-selected`) backed by `TaskService`.
   - **Status, Board Placement & Progress:** `POST /tasks/{id}/progress` (`TaskController.addProgress` -> `TaskService.placeOnBoard` / `ProgressService.add` / `AttachmentService`) and `POST /board/tasks/{id}/move` (`BoardController`).
   - **Timers:** `POST /tasks/{id}/timer/start`, `/pause`, `/stop`, and `GET /tasks/timer/active` (`TaskController` -> `TaskService`).
   - **Categories:** `CategoryService.findActive()` for active dropdowns/filters.
2. **Zero Duplicate Persistent State in `productivity-board`:** `BoardService` and `BoardController` remain stateless projection/orchestration layers over `Task`, `TaskActivity`, `ProgressUpdate`, `TaskIteration`, and `Attachment` data so `/dashboard`, `/tasks`, `/overdue`, `/starred`, `/history`, and `/analytics` stay 100% synchronized.
3. **Mandatory Audit Trail & Validation Parity:** Every status change, creation, completion, reopen, rollback, reschedule, or timer stop must pass domain validation (`name <= 140`, `deadline >= plannedDate`, active `category`) and emit accurate `TaskActivity` records (`CREATED`, `STATUS_CHANGED`, `COMPLETED`, `DELETED`).
4. **Shared UI Components & Progressive Enhancement:** Reuse Bootstrap 5 + Vanilla JS shared components (`#progressUpdateModal` via `window.promptProgressUpdate`—including `#boardStatusOptions` for unified forward and backward data capture—`#focusConfirmModal` via `window.focusConfirm`, `window.showToast`, `FilterMemory`, `window.captureTimerNote`, `window.syncGlobalTimer`) rather than page-specific forks or external JS frameworks.
5. **Enterprise Concurrency & Accessibility:** Preserve deterministic sorted pessimistic locking (`TreeSet` + `findAllByIdForUpdate`), `expectedStatus` optimistic guards, CSRF enforcement, and WCAG 2.1 AA keyboard/screen-reader parity.

---

## 2. Complete 50-Decision Matrix (`D-01` – `D-50`)

| ID | Topic | Customer Decision | Canonical Module / Endpoint Coordination | Target Phase |
|---|---|---|---|---|
| `D-01` | Inline quick-add on board | **Adopt via shared modal** | Reuse `TaskForm` + `POST /tasks/save` (pre-fill `status`, `plannedDate`, `category`); emits `TaskActivity.CREATED`. | Phase 1 |
| `D-02` | Quick reschedule from card | **Adopt** | Add card `...` actions (*Move to tomorrow*, *Pick date*) calling canonical `TaskService` date update (`deadline >= plannedDate`, resets `boardPosition`). | Phase 1 |
| `D-03` | Bulk rollover triage | **Adopt** | Toolbar *Reschedule rolled-over* -> `#focusConfirmModal` -> single transactional `TaskService` batch method; syncs `/overdue` & `/dashboard`. | Phase 2 |
| `D-04` | Rollover badge on non-today views | **Keep current rule** | Keep `Rolled over` badge on `selectedDate == today` (`findForBoardWithRollover`) so past/future views stay faithful to `plannedDate`. | Keep as-is |
| `D-05` | Unscheduled backlog drawer | **Defer** | Requires making `Task.plannedDate` optional in `productivity-task`, `/tasks`, `/dashboard`, and `/overdue` first. | Phase 4 |
| `D-06` | Recurring tasks on board | **Defer** | Must be owned by `productivity-task` domain so `/tasks`, `/board`, `/history`, and `/analytics` consume generated tasks uniformly. | Phase 4 |
| `D-07` | Duplicate / clone task from card | **Adopt** | Wire card `...` *Duplicate task* to canonical `POST /tasks/{id}/duplicate` with `redirectUrl` back to `/board`. | Phase 1 |
| `D-08` | Archive task from card | **Adopt** | Wire card `...` *Archive task* to canonical `POST /tasks/{id}/archive` with confirmation; preserves `/history` & `/analytics`. | Phase 1 |
| `D-09` | In-board text search | **Adopt** | Filter board cards by `name`, `description`, `category` using `TaskService.search` conventions without mutating `boardPosition`. | Phase 2 |
| `D-10` | Priority filter | **Adopt** | Add `Priority` filter (`HIGH`/`MEDIUM`/`LOW`) matching `/tasks` and persisted in `FilterMemory`. | Phase 2 |
| `D-11` | Quick-filter chips (`Starred`, `Overdue`, `Rolled over`) | **Adopt** | Reuse `Task.isOverdue()`, `Task.isStarred()`, and rollover criteria from `productivity-overdue` / `productivity-starred`. | Phase 2 |
| `D-12` | Hide Completed / Isolate Blocked toggle | **Adopt** | Client-side visibility toggles in `Completed` column header persisted in `FilterMemory`; counts remain accurate. | Phase 2 |
| `D-13` | Multi-category filter | **Defer** | Keep single-select category dropdown aligned with `/tasks`, `/history`, and `/analytics` until global multi-select filter rollout. | Phase 4 |
| `D-14` | Sort selector & *Reset manual order* | **Adopt** | Support Manual (`boardPosition`), Priority, Deadline, Time spent; *Reset order* clears `boardPosition` via `TaskService`. | Phase 2 |
| `D-15` | Keyboard quick-find (`/`) | **Adopt** | Pressing `/` outside inputs/modals focuses the board search/filter input (`Ctrl/Cmd + K` remains global search). | Phase 2 |
| `D-16` | Multi-day / Week board toggle | **Defer** | `/dashboard` already owns the weekly overview; `/board` stays focused on single-day execution. | Phase 4 |
| `D-17` | Star / unstar on cards | **Adopt** | Card star toggle calls canonical `POST /tasks/{id}/star`; keeps `/starred` synchronized. | Phase 1 |
| `D-18` | Attachment, link & progress counts on cards | **Adopt** | Populate `Task.attachmentCount` & `progressUpdateCount` in `BoardService` using `AttachmentRepository` & `ProgressUpdateRepository`. | Phase 1 |
| `D-19` | Iteration badge on reopened cards | **Adopt** | Render `Iter #N` pill on cards when `task.iteration > 1`, matching `/tasks/{id}` & `/history`. | Phase 1 |
| `D-20` | Preview latest progress / completion / block note | **Adopt** | Render concise 1-line snippet from `ProgressUpdate` / `completionNote` without breaking card height limits. | Phase 1 |
| `D-21` | Subtasks / granular % vs. fixed `0/50/100%` | **Defer** | Requires subtask model in `productivity-task` first; avoid board-only percentages that diverge from `/tasks`. | Phase 4 |
| `D-22` | Estimated duration & capacity budget | **Defer to `productivity-task`** | Add `estimatedMinutes` on `Task` (`TaskForm` / `/tasks/save`) first; `/board` & `/analytics` then project it. | Phase 4 |
| `D-23` | Inline editing vs. shared Quick-Edit modal | **Adopt shared Quick-Edit modal** | Reuse `TaskForm` + `POST /tasks/save` validation (`name`, `category`, `priority`, `deadline`, `plannedDate`) instead of ad-hoc PATCH endpoints. | Phase 1 |
| `D-24` | Compact / Standard card density toggle | **Adopt** | User preference in `FilterMemory`/`localStorage` toggling compact card CSS class on `.kanban`. | Phase 2 |
| `D-25` | Separate `Blocked/Closed` column vs. shared 3rd column | **Keep 3 columns + visual separation/filter** | Preserve `TaskStatus.getBoardColumn()` 3-column grid; distinguish `BLOCKED` visually and add a column filter/sub-group toggle. | Phase 2 |
| `D-26` | Work-In-Progress (WIP) limits | **Adopt soft warning** | Optional threshold in Settings; highlights `In progress` badge when exceeded without hard-blocking urgent work. | Phase 3 |
| `D-27` | Custom board columns / statuses | **Reject for v1** | `TaskStatus` enum underpins `/overdue`, `/analytics`, `/history`, and DB triggers; custom columns would fragment reporting. | Rejected |
| `D-28` | Swimlanes by Category or Priority | **Adopt optional grouping** | Read-only horizontal grouping inside columns over `BoardService` results (manual drag disabled while grouped). | Phase 2 |
| `D-29` | Configurable quick-drag vs. note modal | **Adopt user preference** | Setting for *Skip progress modal on drag*; still submits `POST /tasks/{id}/progress` with default note + `TaskActivity`. | Phase 3 |
| `D-30` | Dedicated blocker reason prompt for `BLOCKED` | **Adopt** | Customize `#progressUpdateModal` label/placeholder when `moveStatus == BLOCKED`; saves through unified `ProgressService`. | Phase 3 |
| `D-31` | Touch / mobile drag-and-drop fallback | **Adopt** | Pointer-event drag or touch-accessible *Move to column* quick controls invoking `placeOnBoard`. | Phase 2 |
| `D-32` | Keyboard cross-column move (`ArrowLeft`/`ArrowRight`) | **Adopt** | Extend `.drag-handle` keydown handler to invoke `promptBoardUpdate` toward adjacent columns. | Phase 2 |
| `D-33` | `aria-live` move & timer announcements | **Adopt** | Add polite `aria-live` region in `board.html` announcing moves, reorders, and column counts for screen readers. | Phase 2 |
| `D-34` | Multi-select & batch operations | **Adopt aligned with `/tasks`** | Multi-card selection invoking shared batch endpoints (`/tasks/complete-selected`, batch archive/reschedule). | Phase 3 |
| `D-35` | Edge auto-scroll during drag | **Adopt** | Smooth container/window auto-scrolling in `board.js` when pointer approaches edges during drag. | Phase 2 |
| `D-36` | One-click primary stage advance button | **Adopt** | Subtle quick-advance button (*Start* / *Complete*) routed through `promptBoardUpdate` alongside dropdown. | Phase 2 |
| `D-37` | Start timer directly on `YET_TO_START` | **Adopt via `TaskService.startTimer`** | `TaskService.startTimer` atomically transitions `YET_TO_START -> IN_PROGRESS` (logging `STATUS_CHANGED`), syncing `/board`, `/tasks`, and topbar. | Phase 3 |
| `D-38` | Single-active-timer policy toggle | **Adopt in Settings + `TaskService`** | Workspace setting *"Single active timer (auto-pause others)"* enforced inside `TaskService.startTimer` across all modules. | Phase 3 |
| `D-39` | Pomodoro / countdown mode | **Defer to global timer** | Must live in global topbar timer (`app.js`) + `TaskService` so sessions survive navigation off `/board`. | Phase 4 |
| `D-40` | Manual time logging from board | **Reuse canonical session modal/link** | Route to shared timer session modal or `/tasks/{id}` timer log endpoint rather than duplicating time-entry logic. | Phase 3 |
| `D-41` | Show *Today's time* vs. *Total time* on cards | **Adopt** | Use `Task.timerDailySeconds` & `TaskService.timerDayBaseSeconds` to display today's time alongside total time on rolled-over cards. | Phase 1 |
| `D-42` | Board Focus Mode | **Adopt** | Client-side Focus toggle minimizing non-active columns/cards to spotlight active timed work. | Phase 2 |
| `D-43` | Idle / forgotten timer alert | **Adopt globally** | Implemented in global timer poller (`app.js` + `TaskService`) so alerts trigger across all pages. | Phase 3 |
| `D-44` | Restore/update `board-stats-card` | **Adopt updated strip** | Re-enable stats strip in `board.html` showing `Total`, `In progress`, `Completed`, `Blocked`, and `Time today` aligned with `/analytics`. | Phase 2 |
| `D-45` | Uniform Undo for reorders & backward moves | **Adopt** | Extend toast Undo to within-column reorders and `REOPEN` moves (explicitly excluding destructive `REMOVE_COMPLETION`). | Phase 3 |
| `D-46` | Cross-tab real-time sync | **Adopt** | `BroadcastChannel` + `visibilitychange` refresh across `/board`, `/tasks`, `/tasks/{id}`, and global timer actions. | Phase 3 |
| `D-47` | One-click *Refresh* in conflict toast | **Adopt** | Add *Refresh board* action button inside `showToast` when `BoardMoveRejectedException` returns HTTP `400`. | Phase 1 |
| `D-48` | Surface progress reminders on cards | **Adopt** | Display latest active `ProgressUpdate.reminder` badge/tooltip from `productivity-progress` on board cards. | Phase 1 |
| `D-49` | Copy / export daily standup summary | **Adopt** | Read-only formatter over `BoardService.board(selectedDate, selectedCategory)` copying Done / In Progress / Blocked / Time Logged. | Phase 2 |
| `D-50` | Keyboard shortcut cheat-sheet (`?`) | **Adopt** | Lightweight Bootstrap modal listing board & global keyboard shortcuts. | Phase 2 |
| `D-51` | Collect full progress data on backward moves (after mode selection) | **Adopt** | Route backward moves through `#progressUpdateModal` (`window.promptProgressUpdate` + `#boardStatusOptions`) via `sendFocusUpload` -> `POST /tasks/{id}/progress`, capturing `description`, `reminder`, `recordedAt`, files, and links identically to forward moves. | Phase 0 |

---

## 3. Phased Implementation Roadmap

### Phase 0 — Baseline Integrity & Defect Remediation (Prerequisites)
> Resolve existing defects and dead code before adding new board capabilities.

- **Fix `DEF-02` (`BLOCKED` backward move & stacked modals):**
  - In `board.js` (`confirmBackwardMove` and `.board-status-action` click/submit handlers), treat `BLOCKED` separately from `COMPLETED`: do not send `completionTransition=REOPEN` when `expectedStatus === 'BLOCKED'`, and ensure clicking `Status -> In progress` does not open both `#boardReverseMoveModal` and `#progressUpdateModal`.
  - Add unit/integration tests covering `BLOCKED -> IN_PROGRESS` and `BLOCKED -> YET_TO_START` via both drag-and-drop and dropdown.
- **Unify backward-move data capture with forward moves (`D-51`):**
  - Remove the data-less divergence in `board.js` (`promptBoardUpdate` -> `confirmBackwardMove` / `#boardReverseMoveModal`) and route backward moves through `#progressUpdateModal` (`window.promptProgressUpdate`), which already includes `#boardStatusOptions` (`REOPEN` vs. `REMOVE_COMPLETION` with `rollbackStatuses` validation) in `fragments/layout.html` and `app.js`.
  - Ensure that after selecting the backward mode (`REOPEN` / `REMOVE_COMPLETION` for `COMPLETED`, or standard move back for `IN_PROGRESS` / `BLOCKED`), the user can optionally capture the exact same fields as forward moves (`description`, `reminder`, `recordedAt`, files, and reference links) and submit via `sendFocusUpload` (`FormData`) to `POST /tasks/{id}/progress`.
  - Verify `TaskController.addProgress` + `TaskService.placeOnBoard` audit/timeline behavior when optional progress data accompanies a backward move:
    - For `REOPEN`, `IN_PROGRESS -> YET_TO_START`, and `BLOCKED -> IN_PROGRESS / YET_TO_START`: link the saved `ProgressUpdate` (and its attachments/links) to the new `STATUS_CHANGED` `TaskActivity`.
    - For `REMOVE_COMPLETION`: perform `rollBackStatus` first so old post-cutoff completion/status events are cleared, then persist the newly captured move-back note/resources cleanly against the restored task state.
  - Retire the redundant `#boardReverseMoveModal` markup/handler once `#progressUpdateModal` handles all directions uniformly (preventing duplicate/stacked modal bugs).
- **Clean up `BoardService` & `board.html` technical debt:**
  - Wire the already-injected `AttachmentRepository` and `ProgressUpdateRepository` in `BoardService` to populate `Task.attachmentCount` and `Task.progressUpdateCount` (or formalize a lightweight board card view DTO).
  - Resolve the commented-out `.board-stats-card` block in `board.html` ahead of Phase 2's updated daily summary strip.

---

### Phase 1 — Core Cross-Module Coordination & Shared Actions
> Eliminate every reason users leave `/board` for routine task actions while keeping **one canonical backend flow per action**.

1. **Shared Task Create & Quick-Edit Modal Fragment (`D-01`, `D-23`):**
   - Extract the form fields from `/tasks/new` & `/tasks/{id}/edit` (`TaskForm`) into a reusable Thymeleaf modal/fragment backed by `POST /tasks/save`.
   - Clicking `+ Task` on any board column (or *Quick edit* in the card `...` menu) opens the shared form pre-populated with `status`, `plannedDate`, and `category`, honoring all `TaskService.save()` validations and `CREATED` activity rules.
2. **Card Actions Delegating to Canonical Endpoints (`D-02`, `D-07`, `D-08`, `D-17`):**
   - **Star toggle:** `POST /tasks/{id}/star` (AJAX/form parity with `/tasks` & `/starred`).
   - **Archive:** `POST /tasks/{id}/archive` in card `...` menu with confirmation modal.
   - **Duplicate:** `POST /tasks/{id}/duplicate` in card `...` menu returning to `/board?date=...&category=...`.
   - **Quick Reschedule:** *Move to tomorrow* / *Pick date* calling a canonical `TaskService.reschedule(id, newDate)` endpoint that validates `deadline >= newDate`, clears old `boardPosition`, and writes `TaskActivity`.
3. **Rich Canonical Card Metadata (`D-18`, `D-19`, `D-20`, `D-41`, `D-48`):**
   - Surface attachment/link/progress counts, `Iter #N` pill (`iteration > 1`), active `ProgressUpdate.reminder` indicator, latest note/completion/block snippet, and *Today's time* vs. *Total time* (`timerDayBaseSeconds` + `TimerDailySeconds`).
4. **Conflict Recovery UX (`D-47`):**
   - Update `board.js` error toast on `BoardMoveRejectedException` (`400`) to include an inline *Refresh board* button (`window.location.reload()`).

---

### Phase 2 — Enterprise UX, Accessibility & Daily Triage
> Improve high-volume daily planning, keyboard/mobile accessibility, and standup readiness.

1. **Board Filtering, Search, Grouping & Density (`D-09`, `D-10`, `D-11`, `D-12`, `D-14`, `D-15`, `D-24`, `D-25`, `D-28`):**
   - Toolbar upgrades: keyword search (`/` shortcut), `Priority` filter, quick chips (*Starred*, *Overdue*, *Rolled over*), *Sort* selector (*Manual*, *Priority*, *Deadline*, *Time spent*) + *Reset order*, *Group by* (*None*, *Category*, *Priority*), and *Compact/Standard* density toggle—persisted in `FilterMemory`.
   - `Completed` column header toggles: *Hide completed* and *Blocked only* filter + distinct visual framing for `BLOCKED` cards.
2. **Daily Overview Strip & Focus/Standup Tools (`D-03`, `D-42`, `D-44`, `D-49`):**
   - Re-enable `.board-stats-card` with `Total`, `In progress`, `Completed`, `Blocked`, and `Time logged today`.
   - Add *Bulk reschedule rolled-over tasks* with `#focusConfirmModal`.
   - Add *Focus mode* toggle (spotlighting active timed/in-progress work) and *Copy daily summary* (Markdown/text standup export from `BoardService`).
3. **Accessibility, Touch & Keyboard Parity (`D-31`, `D-32`, `D-33`, `D-35`, `D-36`, `D-50`):**
   - Add `ArrowLeft`/`ArrowRight` cross-column moves on `.drag-handle`, polite `aria-live` move announcements, `?` shortcut modal, smooth edge auto-scrolling during drag, subtle quick-advance buttons (*Start* / *Complete*), and touch/pointer drag fallback + mobile column-move controls.

---

### Phase 3 — Real-Time Sync, Uniform Undo & Policy Governance
> Harden multi-tab reliability, timer consistency, and enterprise workspace configuration.

1. **Multi-Tab Sync & Uniform Undo (`D-45`, `D-46`):**
   - Broadcast task/timer mutations across browser tabs via `BroadcastChannel` (with `visibilitychange` fallback) to refresh `/board` before stale drags occur.
   - Support Undo toasts for within-column reorders and backward `REOPEN` transitions (keeping `REMOVE_COMPLETION` explicitly non-undoable with clear warning copy).
2. **Unified Timer Policies & Blocker Prompting (`D-29`, `D-30`, `D-37`, `D-38`, `D-40`, `D-43`):**
   - Allow starting a timer on `YET_TO_START` tasks via atomic `TaskService.startTimer` auto-transition to `IN_PROGRESS`.
   - Add workspace Settings policies (persisted in `DataManagementController`/settings & read globally):
     - *WIP limit on In Progress* (`D-26`, soft warning).
     - *Single active timer mode* (`D-38`, enforced in `TaskService.startTimer`).
     - *Skip progress modal on quick drag* (`D-29`, still auditing via `POST /tasks/{id}/progress`).
   - Adapt `#progressUpdateModal` wording for `BLOCKED` (`D-30`), link/reuse canonical session editing (`D-40`), and add global long-running timer reminders (`D-43`).
3. **Batch Selection Parity (`D-34`):**
   - Enable multi-card selection on `/board` delegating to `/tasks/complete-selected` and shared batch reschedule/archive actions.

---

### Phase 4 — Domain-First Deferred Capabilities (Gated on `productivity-task`)
> Implement only after core `Task` domain, database schema (Flyway), and `/tasks` + `/analytics` support are designed:

- Optional `plannedDate` / Unscheduled Backlog (`D-05`)
- Recurring Task Rules (`D-06`)
- Task `estimatedMinutes` & Capacity Planning (`D-22`)
- Subtasks / Checklists replacing fixed `0%/50%/100%` (`D-21`)
- Countdown / Pomodoro Global Timer Mode (`D-39`)
- Multi-category filter (`D-13`) & Multi-day board (`D-16`)

---

## 4. Verification Strategy

- Every Phase 0–3 deliverable must keep all existing module suites green (`productivity-board`, `productivity-task`, `productivity-progress`, `productivity-attachment`, `productivity-app`) and extend automated coverage for the board QA matrix (`BRD-001`–`BRD-100`).
- New cross-module endpoints/modal flows must include:
  - CSRF & input-validation negative tests (`400`/`403`/`404`).
  - `TaskActivity` & `TaskIteration` audit verification on both H2 and PostgreSQL (including `task_activity_trigger` compatibility).
  - Keyboard-only, dark theme, and `768×1024` / `390×844` responsive browser checks per [custom_enterprise_ui_guidelines.md](custom_enterprise_ui_guidelines.md).
