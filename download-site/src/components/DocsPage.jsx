import React, { useEffect, useMemo, useState } from 'react';
import {
  Activity,
  AppWindow,
  ArrowLeft,
  BarChart3,
  BookOpen,
  CalendarClock,
  Check,
  ChevronLeft,
  ChevronRight,
  Copy,
  Database,
  FolderKanban,
  History,
  KeyRound,
  LayoutDashboard,
  ListChecks,
  Maximize,
  Monitor,
  Moon,
  RefreshCw,
  Search,
  Server,
  Settings,
  SlidersHorizontal,
  Star,
  Sun,
  Tags,
  Trash2,
} from 'lucide-react';
import { appVersion } from '../platforms';
import { docsScreenshots } from '../docsScreenshots';

const DOC_SECTIONS = [
  { id: 'overview', label: 'Overview & Architecture', Icon: BookOpen },
  { id: 'auth', label: 'Sign In & Accounts', Icon: BookOpen },
  { id: 'dashboard', label: 'Dashboard', Icon: LayoutDashboard },
  { id: 'board', label: 'Daily Board', Icon: FolderKanban },
  { id: 'tasks', label: 'Tasks', Icon: ListChecks },
  { id: 'progress', label: 'Progress, Timer & Files', Icon: Activity },
  { id: 'attachments', label: 'Attachments & Links', Icon: Tags },
  { id: 'history', label: 'History', Icon: History },
  { id: 'categories', label: 'Categories', Icon: Tags },
  { id: 'remember', label: 'Remember & Vault', Icon: KeyRound },
  { id: 'leave-work', label: 'Leave & Work', Icon: CalendarClock },
  { id: 'analytics', label: 'Analytics', Icon: BarChart3 },
  { id: 'starred', label: 'Starred', Icon: Star },
  { id: 'overdue', label: 'Overdue', Icon: CalendarClock },
  { id: 'trash', label: 'Trash & Recovery', Icon: Trash2 },
  { id: 'settings', label: 'Settings & Backup', Icon: Settings },
  { id: 'instructions', label: 'In-App Instructions', Icon: BookOpen },
  { id: 'tray', label: 'System Tray', Icon: AppWindow },
  { id: 'windows-service', label: 'Windows Service', Icon: Monitor },
  { id: 'unix-service', label: 'macOS & Linux CLI', Icon: Server },
  { id: 'updates', label: 'Updates & Rollback', Icon: RefreshCw },
  { id: 'config', label: 'Configuration', Icon: SlidersHorizontal },
  { id: 'maintenance', label: 'Maintenance & Ports', Icon: Server },
  { id: 'uninstall', label: 'Uninstall', Icon: Trash2 },
];

const MODULES = [
  {
    id: 'auth',
    Icon: BookOpen,
    title: 'Sign In, Registration & Account Restore',
    subtitle: 'Create isolated local accounts or restore directly from a backup ZIP.',
    overview: 'Focus supports multiple independent local accounts. Open /register to create a fresh workspace, /login to sign in, or /restore-account to import a user directly from a backup ZIP.',
    items: [
      { label: 'Create Account', text: 'Each new account gets its own isolated PostgreSQL schema and dedicated workspace folder.' },
      { label: 'Restore User Picker & Conflict Check', text: 'Choose which user to import from a multi-user backup ZIP, check for existing email conflicts, and choose a restore folder via the native folder picker.' },
    ],
  },
  {
    id: 'dashboard',
    Icon: LayoutDashboard,
    title: 'Dashboard',
    subtitle: 'Your daily command center for planned, active, completed, and overdue work.',
    overview: 'The Dashboard gives you an instant snapshot of the selected date alongside a live monthly calendar, four summary metric cards, and a quick-action table for today’s tasks.',
    items: [
      { label: 'Calendar Date Picker', text: 'Click any date to inspect planned and completed work for that day, or click Today to jump back.' },
      { label: 'Summary Metric Cards', text: 'Four clickable cards show Tasks, In progress, Completed, and Overdue totals and jump directly to the matching filtered view.' },
      { label: 'Work Table & Quick Actions', text: 'Inspect category, status, priority, time spent, and due date inline. Use the row menu (⋯) to edit, start work, or jump to View board →.' },
      { label: 'Top Bar Controls & Popups', text: 'Includes global workspace search (⌘K / Ctrl+K), light/dark theme prompt, daily Work Location Check-In dialog, global confirmation prompt, and + New task.' },
    ],
  },
  {
    id: 'board',
    Icon: FolderKanban,
    title: 'Daily Board',
    subtitle: 'Three-column Kanban workflow with date navigation and live active timers.',
    overview: 'Use the Daily Board to execute your day visually. Move tasks cleanly across Yet to start, In progress, and Completed and blocked while keeping active work timers visible at the top.',
    items: [
      { label: 'Active Timers Panel', text: 'Displays every running work session across your tasks. Add a task to the timer, pause, or stop without leaving the board.' },
      { label: 'Filters & Date Navigation', text: 'Filter by category (All categories), step day-by-day with < / >, jump to Today, or inspect the board As of a specific time.' },
      { label: 'Kanban Columns', text: 'Each card displays category, priority, iteration tag, due date, time tracked, status, and an Update task dropdown for fast edits.' },
      { label: 'Drag, Move Dates & Completion', text: 'Reorder cards, move tasks between columns, or move tasks across dates directly on the board. Completion transitions are handled and recorded automatically in History.' },
    ],
  },
  {
    id: 'tasks',
    Icon: ListChecks,
    title: 'Tasks',
    subtitle: 'Create, search, filter, prioritize, edit, archive, and manage all tasks in one list.',
    overview: 'The Tasks page is the full directory of every task in your workspace. Use it to create tasks, bulk-review priorities and deadlines, and drill into any task’s details.',
    items: [
      { label: 'Creating a Task (+ New task)', text: 'Enter a title, Markdown description with preview, category (or quick-create one inline), priority (Low / Medium / High), planned date, and optional due date.' },
      { label: 'Default Sort & Search', text: 'Tasks default to Planned date (Desc) with options for Planned date (Asc), Recent Activity, Newest first, Best match, and Due date (Asc/Desc). Includes live search preview and Ctrl/⌘+K global search.' },
      { label: 'Task Iterations', text: 'Split evolving work across numbered iterations with per-iteration reference links, deletion preview, and safe removal.' },
      { label: 'Inline Row Actions', text: 'Open a task to view its Progress Timeline, star it, update status/date, archive completed work, inspect storage materials, or move to Trash.' },
    ],
  },
  {
    id: 'progress',
    Icon: Activity,
    title: 'Progress Timeline, Work Sessions & Files',
    subtitle: 'Track task updates, reminders, live timer sessions, local attachments, and reference links.',
    overview: 'Every task has a rich detail workspace combining a chronological Progress Timeline, built-in work session timer, local file attachments, and validated reference links.',
    items: [
      { label: 'Work Sessions & Live Timer', text: 'Start, pause, or stop the built-in task timer with live status polling and Active Timers sync. Elapsed minutes roll into Analytics automatically.' },
      { label: 'Progress Updates & Reminders', text: 'Add, edit, or delete timestamped updates, edit activity/event entries, and add dedicated reminder notes. Latest progress and iteration removal checks keep timelines accurate.' },
      { label: 'Local File Attachments', text: 'Attach files to a task or a specific progress update. Files are type-validated, stored under storage/workspaces/<account-id>/, and can be downloaded, renamed in place, or deleted.' },
      { label: 'Validated Reference Links', text: 'Add, edit, or remove http:// and https:// reference links right alongside your task notes and iterations.' },
    ],
  },
  {
    id: 'attachments',
    Icon: Tags,
    title: 'Attachments & Reference Links',
    subtitle: 'Keep supporting files, uploads, and validated URLs organized with every task and update.',
    overview: 'Focus stores all attached files locally inside your workspace folder — never on an external server — and keeps reference links validated and editable right alongside your work.',
    items: [
      { label: 'Upload & Drag-and-Drop', text: 'Attach PDF, PNG, JPG, XLSX, DOCX, TXT, and other supported file types during task creation, on task details, or directly on a progress update.' },
      { label: 'Rename, Download & Delete', text: 'Download attachments directly, rename files in place without re-uploading, or remove attachments cleanly when no longer needed.' },
      { label: 'Validated Reference Links', text: 'Add http:// or https:// URLs (docs, tickets, PRs, specs) to tasks, updates, or specific iterations — edit or delete them anytime.' },
      { label: 'Storage Limit & Per-Task View', text: 'Configure the maximum file upload limit in Settings, view all task materials via storage materials, and back up every file inside the full backup ZIP.' },
    ],
  },
  {
    id: 'history',
    Icon: History,
    title: 'History',
    subtitle: 'Chronological audit trail of completed tasks, status transitions, and updates.',
    overview: 'History keeps a permanent record of everything you worked on, when statuses changed, and what notes you wrote — ideal for daily standups, weekly reviews, and retrospectives.',
    items: [
      { label: 'Activity Timeline & Work Summary', text: 'View completed tasks with full retained progress timelines, plus the dedicated Work Summary view (/history/work-summary).' },
      { label: 'Search & Date Narrowing', text: 'Defaults to the current month’s start and end dates. Search historical entries by keyword or adjust the date range and category anytime.' },
      { label: 'Completed Context Preserved', text: 'Closing or archiving a task never wipes its updates, attachments, or reference links.' },
    ],
  },
  {
    id: 'categories',
    Icon: Tags,
    title: 'Categories',
    subtitle: 'Organize tasks by project or area of work with custom colors and icons.',
    overview: 'Categories group related work across your entire Focus workspace so you can filter instantly and see where your time goes inside Analytics.',
    items: [
      { label: 'Create, Quick-Create & Toggle', text: 'Create categories from Categories or inline via Quick-create inside New Task. Give each a color and icon, and toggle active/disabled without deleting existing tasks.' },
      { label: 'Workspace-Wide Filtering', text: 'Every category automatically powers the filter dropdowns on Tasks, Daily Board, History, and Analytics.' },
      { label: 'Time Breakdown', text: 'Analytics aggregates logged task timer sessions by category so you see effort distribution across projects.' },
    ],
  },
  {
    id: 'remember',
    Icon: KeyRound,
    title: 'Remember & Secure Vault',
    subtitle: 'Personal knowledge base for notes, checklists, runnable procedures, date reminders, and zero-knowledge encrypted secrets.',
    overview: 'Remember organizes long-lived reference notes, structured checklists, code snippets, dates, attachments, and executable runbooks alongside a client-side AES-256-GCM encrypted Secure vault.',
    items: [
      { label: 'Library, Search & Shortcuts', text: 'Browse All items, Pinned, Upcoming, Collections, Archived, Trash, and Secure vault with grid/list toggle. Search with type:procedure, tag:prod, collection:"Name", and is:pinned, or use shortcuts (Ctrl/⌘+K, N, /, Alt+↑/↓, Ctrl/⌘+Z, Ctrl/⌘+S, Esc).' },
      { label: 'Block-Based Editor', text: 'Compose rich items from Markdown notes, checklists with progress bars, code blocks, links, dates, key/value fields, dividers, sections, password blocks, and nested items with drag-and-drop or keyboard reordering, undo/redo, and autosave.' },
      { label: 'Runnable Procedures & Reminders', text: 'Execute step-by-step runbooks with prerequisites, optional steps, progress tracking, completion notes, run history, and linked tasks. Due date blocks send browser desktop notifications when permitted.' },
      { label: 'Zero-Knowledge Secure Vault', text: 'Encrypt passwords, secure notes, API keys, cards, and files (up to 10 MB each, 25 per entry) locally with AES-256-GCM before saving. Includes password generator, strength meter, clipboard auto-clear, 10-minute auto-lock, passphrase re-keying, encrypted JSON backup export, and type-to-confirm RESET.' },
      { label: 'Pin Vault Items Safely', text: 'Pin secrets in Secure vault so they appear in All items → Pinned highlights and Pinned. Only a non-secret pin flag is stored; viewing a title or password always requires the master passphrase.' },
      { label: 'Attachments & In-App Preview', text: 'Attach and preview images, PDFs, audio, video, text, and CSV/Markdown tables directly inside Focus.' },
    ],
  },
  {
    id: 'leave-work',
    Icon: CalendarClock,
    title: 'Leave & Work Management',
    subtitle: 'Log Office / WFH days, check in & out, track leave requests and balances, and export PDFs.',
    overview: 'Manage attendance and leave right alongside your daily tasks — switch your current work location from the top bar, check out or re-check in on the same day, or review the full monthly calendar here.',
    items: [
      { label: 'Check-In, Check-Out & Same-Day Re-check-in', text: 'Log Office / WFH from the top bar or Leave & Work. Check out from the top bar or Work Location popup, and use Re-check in to resume the same day with cumulative duration tracking.' },
      { label: '9:00 PM Reminder & Auto Check-Out', text: 'If a check-in is still open at 9:00 PM, Focus sends a reminder with Still working (snooze) and Check out now options. Unacknowledged open check-ins auto check out at 9:05 PM.' },
      { label: 'Working Days & Holidays (Auto-Save)', text: 'Includes day pill toggles, built-in Tamil Nadu public holidays (2026–2027), Company vs. Optional rules, structured holiday list, bulk line-numbered editor, and dedicated light/dark banners. Settings auto-save on change with inline status and unsaved-change protection.' },
      { label: 'Daily Check-In Reminder Default', text: 'Defaults to ON at 09:00 AM and prompts on or after the configured time whenever today’s location is unrecorded.' },
      { label: 'Leave Requests & PDF Export', text: 'Submit leave requests, track approvals/decisions, inspect day updates, manage running balances, and export any date range as a printable PDF attendance report.' },
    ],
  },
  {
    id: 'analytics',
    Icon: BarChart3,
    title: 'Analytics',
    subtitle: 'Measure completion trends, task status breakdowns, and time worked by category.',
    overview: 'Turn your daily tasks and logged timer sessions into clear productivity insights across any custom date range.',
    items: [
      { label: 'Date-Range Filtering', text: 'Inspect weekly, monthly, or custom date windows to compare completed tasks, activity volume, and hours worked.' },
      { label: 'Status Breakdown Charts', text: 'Visual charts show how work splits across Yet to start, In progress, Completed, and Overdue.' },
      { label: 'Category Time Distribution', text: 'See exactly which categories receive the most work-session time.' },
      { label: 'CSV & Excel (.xlsx) Export', text: 'Export both Analytics summaries and full task lists as CSV or Excel (.xlsx) spreadsheets.' },
    ],
  },
  {
    id: 'starred',
    Icon: Star,
    title: 'Starred',
    subtitle: 'Quick-access list of your pinned high-priority or recurring tasks.',
    overview: 'Pin important tasks with the star toggle from any list or board so they stay one click away in your Starred view.',
    items: [
      { label: 'Instant Pinning & Unstar', text: 'Toggle stars on or off (or quickly unstar directly from the Starred list) without altering a task’s status or planned date.' },
      { label: 'Focused Execution', text: 'Keep key priorities visible above everyday backlog items.' },
    ],
  },
  {
    id: 'overdue',
    Icon: CalendarClock,
    title: 'Overdue',
    subtitle: 'Every unfinished task past its deadline collected in one place.',
    overview: 'Focus automatically gathers unfinished tasks whose due date has passed so nothing slips through the cracks.',
    items: [
      { label: 'Oldest First', text: 'Review overdue tasks prioritized so you can reschedule, update, or close them fast.' },
      { label: 'Dashboard Sync', text: 'Total overdue count stays synced live with the red metric card on your Dashboard.' },
    ],
  },
  {
    id: 'trash',
    Icon: Trash2,
    title: 'Trash & Recovery',
    subtitle: 'Safely restore accidentally deleted tasks with full history intact.',
    overview: 'Deleted tasks move to Trash with dedicated Preview, Review, and Trash Activity views before permanent removal.',
    items: [
      { label: 'Safe Restore', text: 'Recover deleted tasks along with their progress timeline, attachments, and reference links.' },
      { label: 'Permanent Cleanup', text: 'Permanently delete items only when you’re certain you no longer need them.' },
    ],
  },
  {
    id: 'instructions',
    Icon: BookOpen,
    title: 'In-App Instructions',
    subtitle: 'Built-in OS-specific setup and usage guide available offline at /instructions.',
    overview: 'Focus ships with a dedicated Instructions page inside the sidebar so you can look up platform setup, updates, and workflows offline.',
    items: [
      { label: 'OS Switcher', text: 'Quickly toggle between Windows, Mac, and Linux instructions directly in the app.' },
      { label: 'Sidebar Access', text: 'Click Instructions near the bottom of the left workspace sidebar.' },
    ],
  },
];

const ENV_VARS = [
  { name: 'SERVER_PORT', def: '8484', purpose: 'HTTP port where Focus is served locally.' },
  { name: 'APP_STORAGE_ROOT', def: './storage', purpose: 'Root directory for attachments and exported files.' },
  { name: 'APP_STORAGE_DEFAULT_LOCATION', def: '${user.home}/Documents', purpose: 'Default workspace folder shown when creating or resetting storage.' },
  { name: 'APP_POSTGRES_DATA_DIR', def: './postgres-data', purpose: 'Directory for the bundled PostgreSQL database.' },
  { name: 'EMBEDDED_POSTGRES_PORT', def: '5436', purpose: 'Local port used by the bundled PostgreSQL server.' },
  { name: 'APP_SEED_DEMO_DATA', def: 'false', purpose: 'Set to true before first launch to seed sample records.' },
  { name: 'APP_EMBEDDED_POSTGRES_ENABLED', def: 'true', purpose: 'Disable when connecting to an external PostgreSQL database.' },
  { name: 'DB_URL / DB_USERNAME / DB_PASSWORD / DB_DRIVER', def: 'unset / org.postgresql.Driver', purpose: 'External PostgreSQL connection settings (bypasses bundled DB).' },
  { name: 'SESSION_COOKIE_SECURE', def: 'false', purpose: 'Mark session and JWT cookies as HTTPS-only when serving behind TLS.' },
  { name: 'APP_SECURITY_CSRF_ENABLED', def: 'true', purpose: 'Enable or disable CSRF protection for state-changing requests.' },
  { name: 'APP_SECURITY_JWT_SECRET', def: 'empty', purpose: 'Optional explicit signing secret for JWT cookies.' },
  { name: 'APP_SECURITY_JWT_EXPIRATION_SECONDS', def: '86400', purpose: 'JWT cookie lifetime in seconds (default 24 hours).' },
];

function DocsImageCarousel({ images: slides = [] }) {
  const [index, setIndex] = useState(0);

  if (!slides.length) return null;
  const active = slides[index] || slides[0];
  const hasMultiple = slides.length > 1;

  function prev() {
    setIndex((i) => (i - 1 + slides.length) % slides.length);
  }

  function next() {
    setIndex((i) => (i + 1) % slides.length);
  }

  return (
    <figure
      className="docs-module-figure"
      onKeyDown={hasMultiple ? (e) => {
        if (e.key === 'ArrowLeft') { e.preventDefault(); prev(); }
        else if (e.key === 'ArrowRight') { e.preventDefault(); next(); }
      } : undefined}
    >
      <div className="docs-carousel-stage">
        <a className="docs-module-shot" href={active.src} target="_blank" rel="noopener noreferrer">
          <img src={active.src} width="1920" height="1205" alt={active.alt} loading="lazy" />
          <span className="docs-zoom-pill">
            <Maximize size={13} aria-hidden="true" /> Full size
          </span>
        </a>
        {hasMultiple && (
          <>
            <button
              type="button"
              className="docs-carousel-arrow prev"
              aria-label="Previous image"
              onClick={prev}
            >
              <ChevronLeft size={18} aria-hidden="true" />
            </button>
            <button
              type="button"
              className="docs-carousel-arrow next"
              aria-label="Next image"
              onClick={next}
            >
              <ChevronRight size={18} aria-hidden="true" />
            </button>
          </>
        )}
      </div>
      {(hasMultiple || active.caption) && (
        <figcaption className="docs-carousel-bar">
          <span className="docs-carousel-caption">{active.caption || ''}</span>
          {hasMultiple && (
            <div className="docs-carousel-controls">
              <div className="docs-carousel-dots" role="tablist" aria-label="Choose screenshot">
                {slides.map((slide, i) => (
                  <button
                    type="button"
                    key={slide.src + i}
                    role="tab"
                    aria-selected={i === index}
                    aria-label={`Screenshot ${i + 1} of ${slides.length}`}
                    className={i === index ? 'docs-carousel-dot active' : 'docs-carousel-dot'}
                    onClick={() => setIndex(i)}
                  />
                ))}
              </div>
              <span className="docs-carousel-counter">{index + 1} / {slides.length}</span>
            </div>
          )}
        </figcaption>
      )}
    </figure>
  );
}

function CodeBlock({ code }) {
  const [copied, setCopied] = useState(false);

  async function handleCopy() {
    try {
      await navigator.clipboard.writeText(code);
      setCopied(true);
      setTimeout(() => setCopied(false), 2000);
    } catch {
      setCopied(false);
    }
  }

  return (
    <div className="docs-code-block">
      <pre><code>{code}</code></pre>
      <button type="button" onClick={handleCopy} aria-label="Copy command">
        {copied ? <Check size={14} aria-hidden="true" /> : <Copy size={14} aria-hidden="true" />}
        <span>{copied ? 'Copied' : 'Copy'}</span>
      </button>
    </div>
  );
}

export default function DocsPage({ onBack }) {
  const [query, setQuery] = useState('');
  const [activeId, setActiveId] = useState('overview');
  const [theme, setTheme] = useState(() => {
    const attr = document.documentElement.getAttribute('data-theme');
    if (attr === 'dark' || attr === 'light') return attr;
    return window.matchMedia?.('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
  });

  function toggleTheme() {
    const next = theme === 'dark' ? 'light' : 'dark';
    document.documentElement.classList.add('theme-transition');
    document.documentElement.setAttribute('data-theme', next);
    try {
      localStorage.setItem('focus-download-theme', next);
    } catch {
      // Ignore storage restrictions.
    }
    setTheme(next);
    window.setTimeout(() => {
      document.documentElement.classList.remove('theme-transition');
    }, 240);
  }

  useEffect(() => {
    const prevTitle = document.title;
    document.title = 'Complete User Guide · Focus';
    window.scrollTo(0, 0);
    return () => {
      document.title = prevTitle;
    };
  }, []);

  useEffect(() => {
    if (typeof IntersectionObserver === 'undefined') return;
    const targets = DOC_SECTIONS
      .map(({ id }) => document.getElementById(`doc-${id}`))
      .filter(Boolean);
    if (!targets.length) return;
    const observer = new IntersectionObserver(
      (entries) => {
        const visible = entries
          .filter((e) => e.isIntersecting)
          .sort((a, b) => a.boundingClientRect.top - b.boundingClientRect.top);
        if (visible.length) {
          setActiveId(visible[0].target.id.replace(/^doc-/, ''));
        }
      },
      { rootMargin: '-90px 0px -65% 0px', threshold: [0, 0.2] }
    );
    targets.forEach((el) => observer.observe(el));
    return () => observer.disconnect();
  }, []);

  const visibleSections = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return DOC_SECTIONS;
    return DOC_SECTIONS.filter((sec) => sec.label.toLowerCase().includes(q));
  }, [query]);

  function jumpTo(id) {
    setActiveId(id);
    const el = document.getElementById(`doc-${id}`);
    if (el) {
      const y = Math.max(0, Math.round(el.getBoundingClientRect().top + window.scrollY - 82));
      window.scrollTo({ top: y, behavior: 'smooth' });
    }
  }

  return (
    <div className="docs-page">
      <header className="site-header docs-header">
        <div className="wrap header-content">
          <a className="brand" href="#top" onClick={(e) => { e.preventDefault(); onBack(); }}>
            <img src="./focus-logo.svg" alt="" width="30" height="30" /> Focus
          </a>
          <span className="docs-header-badge">
            <BookOpen size={13} aria-hidden="true" /> User Guide · v{appVersion}
          </span>
          <div className="docs-header-actions">
            <button
              type="button"
              className="docs-theme-toggle"
              onClick={toggleTheme}
              aria-label={theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme'}
              title={theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme'}
            >
              {theme === 'dark' ? <Sun size={16} aria-hidden="true" /> : <Moon size={16} aria-hidden="true" />}
            </button>
            <button type="button" className="admin-back-btn" onClick={onBack}>
              <ArrowLeft size={16} aria-hidden="true" /> Back to Downloads
            </button>
          </div>
        </div>
      </header>

      <div className="wrap docs-layout">
        <aside className="docs-sidebar" aria-label="Documentation navigation">
          <div className="docs-search">
            <Search size={15} aria-hidden="true" />
            <input
              type="search"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Escape' && query) setQuery('');
              }}
              placeholder="Filter topics…"
              aria-label="Filter documentation topics"
            />
          </div>
          <nav className="docs-nav">
            {visibleSections.length ? visibleSections.map(({ id, label, Icon }) => (
              <button
                type="button"
                key={id}
                className={activeId === id ? 'docs-nav-item active' : 'docs-nav-item'}
                aria-current={activeId === id ? 'location' : undefined}
                onClick={() => jumpTo(id)}
              >
                <Icon size={16} aria-hidden="true" />
                <span>{label}</span>
              </button>
            )) : (
              <p className="docs-nav-empty">No matching topics.</p>
            )}
          </nav>
        </aside>

        <main className="docs-content">
          <div className="docs-intro">
            <span className="guide-badge">
              <BookOpen size={14} aria-hidden="true" /> Complete User Guide
            </span>
            <h1>Focus <span>Documentation</span></h1>
            <p className="section-copy">
              Every module, screen, workflow, tray control, background service, updater, setting, and configuration option in Focus v{appVersion} — explained in detail with screenshots.
            </p>
          </div>

          <section id="doc-overview" className="docs-card">
            <div className="docs-card-head">
              <span className="docs-icon-box"><Database size={20} aria-hidden="true" /></span>
              <div>
                <h2>Overview &amp; Local Architecture</h2>
                <p>How Focus runs privately on your computer with zero cloud dependency.</p>
              </div>
            </div>
            <ul className="docs-list">
              <li><strong>Local Web Workspace:</strong> Once started, Focus serves its interface at <code>http://localhost:8484</code> in your default browser.</li>
              <li><strong>Bundled PostgreSQL:</strong> Native PostgreSQL binaries run locally on port <code>5436</code> and start/stop automatically with Focus — no Docker or separate DB install required.</li>
              <li><strong>Isolated Storage:</strong> Database files live in <code>postgres-data/</code> and user attachments/exports live separately under <code>storage/workspaces/&lt;account-id&gt;/</code>.</li>
              <li><strong>Accounts &amp; Workspaces:</strong> Visit <code>/register</code> to create an account or <code>/login</code> to sign in. Each account gets its own isolated PostgreSQL schema and storage directory.</li>
            </ul>
          </section>

          {MODULES.map(({ id, Icon, title, subtitle, overview, items }) => (
            <section id={`doc-${id}`} className="docs-card" key={id}>
              <div className="docs-card-head">
                <span className="docs-icon-box"><Icon size={20} aria-hidden="true" /></span>
                <div>
                  <h2>{title}</h2>
                  <p>{subtitle}</p>
                </div>
              </div>
              <DocsImageCarousel images={docsScreenshots[id]} />
              <p className="docs-p">{overview}</p>
              <div className="docs-detail-grid">
                {items.map((item) => (
                  <article className="docs-mini-card" key={item.label}>
                    <h3>{item.label}</h3>
                    <p>{item.text}</p>
                  </article>
                ))}
              </div>
            </section>
          ))}

          <section id="doc-tray" className="docs-card">
            <div className="docs-card-head">
              <span className="docs-icon-box"><AppWindow size={20} aria-hidden="true" /></span>
              <div>
                <h2>System Tray &amp; Menu Bar</h2>
                <p>Quick desktop controls without opening a terminal.</p>
              </div>
            </div>
            <ul className="docs-list">
              <li><strong>Open Focus:</strong> Launches <code>http://localhost:8484</code> straight in your browser.</li>
              <li><strong>Service Status:</strong> Shows whether the local Focus backend and bundled database are running.</li>
              <li><strong>Check for Updates:</strong> Triggers the updater check to inspect and install newer releases safely.</li>
              <li><strong>Restart / Stop Service:</strong> Cleanly restarts or stops the background service from the tray menu.</li>
              <li><strong>Uninstall Focus… (macOS):</strong> Stops background services and moves the app to Trash while preserving all tasks, files, and database records.</li>
            </ul>
          </section>

          <section id="doc-windows-service" className="docs-card">
            <div className="docs-card-head">
              <span className="docs-icon-box"><Monitor size={20} aria-hidden="true" /></span>
              <div>
                <h2>Windows Service</h2>
                <p>Background service powered by WinSW (<code>FocusTracker</code>).</p>
              </div>
            </div>
            <p className="docs-p">
              On Windows, Focus installs as a background service (<code>FocusTracker</code>) running under <code>NT AUTHORITY\LocalService</code>, starting automatically on boot even before user login:
            </p>
            <CodeBlock code={`.\\bin\\windows\\focus.bat install\n.\\bin\\windows\\focus.bat start\n.\\bin\\windows\\focus.bat stop\n.\\bin\\windows\\focus.bat refresh\n.\\bin\\windows\\focus.bat status\n.\\bin\\windows\\focus.bat backup\n.\\bin\\windows\\focus.bat unregister\n.\\bin\\windows\\focus.bat uninstall`} />
            <p className="docs-p">Toggle optional modules for the Windows service:</p>
            <CodeBlock code={`.\\bin\\windows\\focus.bat modules list\n.\\bin\\windows\\focus.bat modules hide board\n.\\bin\\windows\\focus.bat modules show board`} />
          </section>

          <section id="doc-unix-service" className="docs-card">
            <div className="docs-card-head">
              <span className="docs-icon-box"><Server size={20} aria-hidden="true" /></span>
              <div>
                <h2>macOS &amp; Linux Services / CLI</h2>
                <p>Manage <code>launchd</code> (macOS) and <code>systemd</code> (Linux) services.</p>
              </div>
            </div>
            <p className="docs-p"><strong>macOS CLI controller (<code>launchd</code> LaunchAgent):</strong></p>
            <CodeBlock code={`./bin/mac/focus {run|start|stop|restart|status|logs|update|uninstall}`} />
            <p className="docs-p"><strong>Linux CLI &amp; <code>systemd</code> user service:</strong></p>
            <CodeBlock code={`./bin/linux/focus {run|start|stop|restart|status|logs|update|uninstall}\n\n# Or from the repository root:\n./focus.sh {install|start|stop|refresh|status|logs|update|uninstall}`} />
          </section>

          <section id="doc-updates" className="docs-card">
            <div className="docs-card-head">
              <span className="docs-icon-box"><RefreshCw size={20} aria-hidden="true" /></span>
              <div>
                <h2>Updates &amp; Rollback</h2>
                <p>Safe upgrades with automatic backup and one-command rollback.</p>
              </div>
            </div>
            <p className="docs-p">
              Updaters validate the new JAR before replacing the running build and keep the previous version backed up so you can revert instantly if needed.
            </p>
            <p className="docs-p"><strong>macOS (<code>Focus-Update</code> or script):</strong></p>
            <CodeBlock code={`./bin/mac/update\n./bin/mac/update --file /path/to/focus.jar\n./bin/mac/update --url https://releases.example.com/focus-1.1.0.jar\n./bin/mac/update --rollback`} />
            <p className="docs-p"><strong>Linux:</strong></p>
            <CodeBlock code={`./bin/linux/update\n./bin/linux/update --file /tmp/focus-new.jar\n./bin/linux/update --rollback`} />
            <p className="docs-p"><strong>Windows:</strong> Run <code>bin\\windows\\update.ps1</code> in PowerShell (includes JAR validation, backup/rollback, and UAC elevation).</p>
          </section>

          <section id="doc-settings" className="docs-card">
            <div className="docs-card-head">
              <span className="docs-icon-box"><Settings size={20} aria-hidden="true" /></span>
              <div>
                <h2>Settings, Data &amp; Backup</h2>
                <p>Workspace folder, full ZIP backup/restore, CSV/Excel exports, theme, and modules.</p>
              </div>
            </div>
            <DocsImageCarousel images={docsScreenshots.settings} />
            <ul className="docs-list">
              <li><strong>General (Workspace Folder):</strong> View, copy, open in Finder/Explorer, browse via native folder picker, edit, or reset the local folder where Focus stores task files.</li>
              <li><strong>Download Full Backup (ZIP):</strong> Save all account records, Trash, attachments, exports, and workspace files in one portable ZIP.</li>
              <li><strong>Restore Backup:</strong> Import or replace data from a backup ZIP with multi-user selection, conflict checking, and progress tracking.</li>
              <li><strong>Export Data (CSV &amp; Excel):</strong> Export tasks and analytics with progress history, links, and attachment details as <strong>CSV</strong> or <strong>Excel (.xlsx)</strong>.</li>
              <li><strong>Application, Upload Limit &amp; Preferences:</strong> Configure light/dark theme, maximum upload file size limit, workspace preferences, runtime options, and daily work-log rules.</li>
              <li><strong>Reset &amp; Optional Modules:</strong> Clear workspace data when needed or toggle optional modules (<code>board</code>, <code>starred</code>, <code>overdue</code>, <code>history</code>, <code>analytics</code>) via CLI.</li>
            </ul>
            <CodeBlock code={`# Linux module toggles:\n./focus.sh modules list\n./focus.sh modules hide analytics\n./focus.sh modules show analytics`} />
          </section>

          <section id="doc-config" className="docs-card">
            <div className="docs-card-head">
              <span className="docs-icon-box"><SlidersHorizontal size={20} aria-hidden="true" /></span>
              <div>
                <h2>Configuration Variables</h2>
                <p>Customize ports, directories, and external databases.</p>
              </div>
            </div>
            <div className="docs-table-wrap">
              <table className="docs-table">
                <thead>
                  <tr>
                    <th>Variable</th>
                    <th>Default</th>
                    <th>Purpose</th>
                  </tr>
                </thead>
                <tbody>
                  {ENV_VARS.map((row) => (
                    <tr key={row.name}>
                      <td><code>{row.name}</code></td>
                      <td><code>{row.def}</code></td>
                      <td>{row.purpose}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </section>

          <section id="doc-maintenance" className="docs-card">
            <div className="docs-card-head">
              <span className="docs-icon-box"><Server size={20} aria-hidden="true" /></span>
              <div>
                <h2>Maintenance, Tray Setup &amp; Port Helpers</h2>
                <p>Utility scripts for keeping Focus running smoothly on every OS.</p>
              </div>
            </div>
            <ul className="docs-list">
              <li><strong>In-App Instructions &amp; macOS DMG:</strong> Focus includes a built-in <code>/instructions</code> reference page with OS tabs and a direct macOS DMG download link inside the app.</li>
              <li><strong>Maintenance Mode Page:</strong> Built-in <code>/maintenance</code> watch &amp; notice page automatically shown while updates or restarts are running.</li>
              <li><strong>macOS Tray Service:</strong> Install or manage the menu bar tray companion separately via <code>bin/mac/install-tray.sh</code> and <code>bin/mac/tray-service.sh</code> (powered by <code>FocusTray.java</code>).</li>
              <li><strong>Maintenance Scripts:</strong> Run <code>scripts/maintenance.sh</code> (macOS/Linux) or <code>bin/windows/maintenance.ps1</code> (Windows) for routine diagnostics and cleanup.</li>
              <li><strong>Free Occupied Port 8484:</strong> If another process holds port <code>8484</code>, run <code>scripts/free-focus-port.sh</code> — or launch with a custom <code>SERVER_PORT</code> / <code>EMBEDDED_POSTGRES_PORT</code>.</li>
              <li><strong>Reference Guides in Repo:</strong> Additional platform command sheets are included in <code>bin/windows/BATCH-COMMANDS.md</code> and <code>bin/windows/README.md</code>.</li>
            </ul>
            <CodeBlock code={`# Free port 8484 (macOS/Linux):\nbash scripts/free-focus-port.sh\n\n# Run maintenance helper:\nbash scripts/maintenance.sh`} />
          </section>

          <section id="doc-uninstall" className="docs-card">
            <div className="docs-card-head">
              <span className="docs-icon-box"><Trash2 size={20} aria-hidden="true" /></span>
              <div>
                <h2>Uninstall Safely</h2>
                <p>Remove the app without losing your workspace data.</p>
              </div>
            </div>
            <p className="docs-p">
              Standard uninstall removes services, app bundles, and logs while <strong>preserving your database and attachments</strong>. Pass <code>--purge</code> only if you want to permanently delete all workspace data.
            </p>
            <CodeBlock code={`# macOS:\n./bin/mac/uninstall           # keeps user data\n./bin/mac/uninstall --purge   # removes all data\n\n# Linux:\n./bin/linux/uninstall         # keeps user data\n./bin/linux/uninstall --purge --force`} />
          </section>
        </main>
      </div>
    </div>
  );
}
