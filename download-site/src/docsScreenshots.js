export const docsScreenshots = {
  auth: [
    { src: './features/auth-register.jpg', alt: 'Focus Create Account screen in light theme.', caption: 'Create a new isolated account with password validation' },
    { src: './features/auth-restore.jpg', alt: 'Focus Restore from Backup screen in light theme.', caption: 'Restore an entire account directly from a backup ZIP' },
  ],
  dashboard: [
    { src: './features/dashboard-demo.jpg', alt: 'Focus Dashboard showing greeting banner, monthly calendar, 4 summary metric cards, and daily task table.', caption: 'Dashboard overview with calendar, metrics, and daily task table' },
    { src: './features/popup-work-location.jpg', alt: 'Focus Work Location Check-In popup asking Where are you working today?', caption: 'Daily Work Location Check-In popup (Office, WFH, Others)' },
    { src: './features/popup-theme-prompt.jpg', alt: 'Focus Theme Prompt dialog asking Do you want to use Dark Mode?', caption: 'Morning / Evening theme switch suggestion dialog' },
    { src: './features/popup-confirm.jpg', alt: 'Focus Confirm Action dialog asking Are you sure you want to proceed?', caption: 'Global confirmation popup for destructive actions' },
  ],
  board: [
    { src: './features/board-demo.jpg', alt: 'Focus Daily Board showing Active timers bar, category and date filters, and three Kanban columns.' },
  ],
  tasks: [
    { src: './features/tasks-demo.jpg', alt: 'Focus Tasks page with search bar, filters, and Planned date (Desc) default sort.', caption: 'Searchable Tasks list with Planned date (Desc) default sort' },
    { src: './features/tasks-new-demo.jpg', alt: 'Focus Create task form with description, Markdown preview, category, priority, dates, and Supporting Materials panel.', caption: 'Create task form with Markdown preview, files, and links' },
    { src: './features/popup-quick-category.jpg', alt: 'Focus Create Category quick modal inside Create Task with icon picker and color accent selector.', caption: 'Inline Quick-Create Category popup inside New / Edit Task' },
  ],
  progress: [
    { src: './features/progress-demo.jpg', alt: 'Focus task detail page showing Progress Timeline, task timer work session controls, notes, attachments, and reference links.', caption: 'Task detail workspace with Progress Timeline, timer, and materials' },
    { src: './features/popup-progress-update.jpg', alt: 'Focus Log progress update modal with Markdown preview, Things to remember, date/time, attachments, and links.', caption: 'Log Progress Update popup with Markdown, date/time, files, and links' },
  ],
  attachments: [
    { src: './features/tasks-new-demo.jpg', alt: 'Supporting Materials panel on Create Task showing drag-and-drop Files upload and Links tab.', caption: 'Attach files or add links while creating a task' },
    { src: './features/progress-demo.jpg', alt: 'Task details showing notes, attached files, and reference links panel.', caption: 'Manage attachments and links inside task details' },
    { src: './features/popup-file-upload.jpg', alt: 'Focus Upload files modal showing selected file count, size, Cancel upload, and Start upload button.', caption: 'File Upload progress popup' },
  ],
  history: [
    { src: './features/history-demo.jpg', alt: 'Focus History page showing current month default date range and searchable activity timeline.', caption: 'Activity timeline defaulted to current month start and end dates' },
  ],
  categories: [
    { src: './features/categories-demo.jpg', alt: 'Focus Categories page displaying color-coded categories with icons.', caption: 'Categories directory with status tabs and search' },
    { src: './features/popup-category-dialog.jpg', alt: 'Focus Create Category modal with 50 searchable icons and color accent picker.', caption: 'Create / Edit Category popup with 50 icons and color picker' },
  ],
  remember: [
    { src: './features/remember-demo.jpg', alt: 'Focus Remember library in light theme showing view tabs, metric cards, search/filter bar, and pinned highlights.', caption: 'Remember library with views, stats, search, and pinned highlights' },
    { src: './features/remember-collections-demo.jpg', alt: 'Focus Remember Collections view showing stacked collection cards.', caption: 'Organize notes, checklists, and runbooks into collections' },
    { src: './features/remember-editor-demo.jpg', alt: 'Focus Remember block-based editor open in Edit mode on a runbook item.', caption: 'Block-based editor with notes, checklists, procedures, and dates' },
    { src: './features/popup-remember-picker.jpg', alt: 'Focus Add a block picker dialog inside the Remember editor.', caption: 'Block picker dialog (/) for inserting structured content' },
    { src: './features/remember-vault-locked-demo.jpg', alt: 'Focus Secure vault locked screen showing AES-256-GCM encryption badges and master passphrase prompt.', caption: 'Zero-knowledge Secure vault protected by your master passphrase' },
    { src: './features/remember-vault-demo.jpg', alt: 'Focus Secure vault unlocked showing encrypted secret cards, pinning, and encrypted file storage.', caption: 'Unlocked Secure vault with masked secrets, pinning, and encrypted files' },
    { src: './features/popup-remember-vault-entry.jpg', alt: 'Focus New secret modal with type selector, password generator, strength meter, and encrypted file dropzone.', caption: 'Add or edit AES-256-GCM encrypted secrets and files' },
  ],
  'leave-work': [
    { src: './features/leave-work-demo.jpg', alt: 'Focus Leave and Work Management overview with monthly calendar, work location totals, and leave balances.', caption: 'Monthly calendar, work location totals, and leave balances' },
    { src: './features/leave-work-settings-light.jpg', alt: 'Focus Leave and Work Management Settings showing Working Days & Holidays card with illustrated banners and auto-save.', caption: 'Working Days & Holidays settings with illustrated banners and auto-save' },
    { src: './features/popup-leave-day.jpg', alt: 'Focus Update Work & Leave day popup with Office, WFH, Leave, Non-working, and Other options.', caption: 'Update Work & Leave day popup' },
    { src: './features/popup-leave-balance.jpg', alt: 'Focus Leave Balance breakdown popup showing Annual, Sick, and Casual leave bars.', caption: 'Leave Balance details popup' },
    { src: './features/popup-leave-request.jpg', alt: 'Focus New Leave Request popup with request type, dates, half-day toggle, and balance preview.', caption: 'New Leave Request popup' },
  ],
  analytics: [
    { src: './features/analytics-demo.jpg', alt: 'Focus Analytics page showing date-range filters, activity totals, status chart, and category time breakdown.' },
  ],
  starred: [
    { src: './features/starred-demo.jpg', alt: 'Focus Starred tasks page in light theme.' },
  ],
  overdue: [
    { src: './features/overdue-demo.jpg', alt: 'Focus Overdue tasks page in light theme.' },
  ],
  trash: [
    { src: './features/trash-demo.jpg', alt: 'Focus Trash and recovery page in light theme showing deleted tasks summary, filters, and empty state.' },
  ],
  instructions: [
    { src: './features/instructions-win-demo.jpg', alt: 'Focus Instructions page showing Windows setup tab.', caption: 'Windows setup & service commands' },
    { src: './features/instructions-mac-demo.jpg', alt: 'Focus Instructions page showing Mac setup tab.', caption: 'macOS DMG, source run, and upgrade guide' },
    { src: './features/instructions-linux-demo.jpg', alt: 'Focus Instructions page showing Linux setup tab.', caption: 'Linux setup and update instructions' },
  ],
  settings: [
    { src: './features/settings-general-demo.jpg', alt: 'Focus Settings General & Data Backup view in light theme.', caption: 'Workspace folder path, Download full backup (ZIP), and Restore backup' },
    { src: './features/settings-backup-demo.jpg', alt: 'Focus Settings Data & Backup and CSV/Excel exports in light theme.', caption: 'Restore options and CSV / Excel data exports' },
    { src: './features/popup-sign-out.jpg', alt: 'Focus Sign out confirmation dialog.', caption: 'Sign out of Focus? confirmation popup' },
    { src: './features/popup-reset-app.jpg', alt: 'Focus Reset app confirmation modal warning about permanent deletion.', caption: 'Reset app? confirmation popup' },
  ],
};
