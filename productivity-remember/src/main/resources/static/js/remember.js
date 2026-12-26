(() => {
  const byId = id => document.getElementById(`remember-${id}`);
  const root = document.getElementById('remember');
  if (!root) return;

  const editor = byId('editor');
  const search = byId('search');
  const searchClear = byId('search-clear');
  const picker = byId('picker');
  const confirmDialog = byId('confirm');
  const collectionDialog = byId('collection-dialog');
  const shortcutsDialog = byId('shortcuts');
  const runDialog = byId('run');
  const vaultDialog = byId('vault-dialog');
  const vaultRekeyDialog = byId('vault-rekey-dialog');
  const statusWrap = byId('status-wrap');
  const statusText = byId('status');

  function closeFilePreview() {
    window.FocusFilePreview?.close();
  }

  function previewFile(options) {
    return window.FocusFilePreview?.open(options);
  }

  function previewAttachment(file) {
    const downloadUrl = `${root.dataset.url}/attachments/download?id=${encodeURIComponent(file.id)}`;
    const revealUrl = `${root.dataset.url}/attachments/reveal?id=${encodeURIComponent(file.id)}`;
    previewFile({
      name: file.fileName,
      contentType: file.contentType,
      sizeBytes: file.sizeBytes,
      sourceLabel: 'Attachment',
      url: downloadUrl,
      downloadUrl,
      revealUrl
    });
  }

  const SVG_PATHS = {
    grid: '<rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="3" width="7" height="7" rx="1"/><rect x="3" y="14" width="7" height="7" rx="1"/><rect x="14" y="14" width="7" height="7" rx="1"/>',
    pin: '<path d="M12 17v5M9 10.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24V16a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V7a1 1 0 0 1 1-1 2 2 0 0 0 0-4H8a2 2 0 0 0 0 4 1 1 0 0 1 1 1z"/>',
    calendar: '<rect x="3" y="4" width="18" height="18" rx="2"/><line x1="16" y1="2" x2="16" y2="6"/><line x1="8" y1="2" x2="8" y2="6"/><line x1="3" y1="10" x2="21" y2="10"/>',
    folder: '<path d="M4 20h16a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.93a2 2 0 0 1-1.66-.9l-.82-1.2A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13c0 1.1.9 2 2 2Z"/>',
    clock: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
    archive: '<rect x="2" y="4" width="20" height="5" rx="1"/><path d="M4 9v9a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9M10 13h4"/>',
    trash: '<path d="M4 7h16M9 7V4h6v3M7 7l1 13h8l1-13M10 11v5M14 11v5"/>',
    shield: '<path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z"/><path d="m9 12 2 2 4-4"/>',
    lock: '<rect x="3" y="11" width="18" height="11" rx="2"/><path d="M7 11V7a5 5 0 0 1 10 0v4"/>',
    plus: '<path d="M12 5v14M5 12h14"/>',
    check: '<polyline points="20 6 9 17 4 12"/>',
    'check-circle': '<path d="M22 11.08V12a10 10 0 1 1-5.93-9.14"/><polyline points="22 4 12 14.01 9 11.01"/>',
    'check-square': '<rect x="3" y="3" width="18" height="18" rx="2"/><path d="m8 12 3 3 5-6"/>',
    copy: '<rect width="14" height="14" x="8" y="8" rx="2"/><path d="M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2"/>',
    edit: '<path d="M12 20H5a1 1 0 0 1-1-1v-7l9-9 5 5-9 9H4M14 4l5 5"/>',
    link: '<path d="M10 13a5 5 0 0 0 7 0l2-2a5 5 0 0 0-7-7l-1 1M14 11a5 5 0 0 0-7 0l-2 2a5 5 0 0 0 7 7l1-1"/>',
    'external-link': '<path d="M13 5h6v6m0-6-8 8m6 0v5a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V8a1 1 0 0 1 1-1h5"/>',
    code: '<polyline points="16 18 22 12 16 6"/><polyline points="8 6 2 12 8 18"/>',
    'file-text': '<path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><polyline points="14 2 14 8 20 8"/><line x1="16" y1="13" x2="8" y2="13"/><line x1="16" y1="17" x2="8" y2="17"/>',
    layers: '<path d="m12 3 9 5-9 5-9-5 9-5Zm-9 9 9 5 9-5M3 16l9 5 9-5"/>',
    play: '<polygon points="6 4 20 12 6 20 6 4"/>',
    list: '<line x1="8" y1="6" x2="21" y2="6"/><line x1="8" y1="12" x2="21" y2="12"/><line x1="8" y1="18" x2="21" y2="18"/><line x1="3" y1="6" x2="3.01" y2="6"/><line x1="3" y1="12" x2="3.01" y2="12"/><line x1="3" y1="18" x2="3.01" y2="18"/>',
    user: '<path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2"/><circle cx="12" cy="7" r="4"/>',
    mail: '<rect x="2" y="4" width="20" height="16" rx="2"/><path d="m22 7-8.97 5.7a1.94 1.94 0 0 1-2.06 0L2 7"/>',
    phone: '<path d="M22 16.92v3a2 2 0 0 1-2.18 2 19.79 19.79 0 0 1-8.63-3.07 19.5 19.5 0 0 1-6-6 19.79 19.79 0 0 1-3.07-8.67A2 2 0 0 1 4.11 2h3a2 2 0 0 1 2 1.72 12.84 12.84 0 0 0 .7 2.81 2 2 0 0 1-.45 2.11L8.09 9.91a16 16 0 0 0 6 6l1.27-1.27a2 2 0 0 1 2.11-.45 12.84 12.84 0 0 0 2.81.7A2 2 0 0 1 22 16.92z"/>',
    warning: '<path d="m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3Z"/><line x1="12" y1="9" x2="12" y2="13"/><line x1="12" y1="17" x2="12.01" y2="17"/>',
    table: '<rect x="3" y="3" width="18" height="18" rx="2"/><path d="M3 9h18M3 15h18M9 3v18"/>',
    pin_map: '<path d="M20 10c0 5-8 11-8 11S4 15 4 10a8 8 0 0 1 16 0Z"/><circle cx="12" cy="10" r="2.5"/>',
    hash: '<line x1="4" y1="9" x2="20" y2="9"/><line x1="4" y1="15" x2="20" y2="15"/><line x1="10" y1="3" x2="8" y2="21"/><line x1="16" y1="3" x2="14" y2="21"/>',
    minus: '<line x1="5" y1="12" x2="19" y2="12"/>',
    'arrow-up': '<path d="m18 15-6-6-6 6"/>',
    'arrow-down': '<path d="m6 9 6 6 6-6"/>',
    'arrow-left': '<path d="M19 12H5M11 6l-6 6 6 6"/>',
    'chevron-right': '<path d="m9 18 6-6-6-6"/>',
    undo: '<path d="M3 7v6h6"/><path d="M21 17a9 9 0 0 0-9-9 9 9 0 0 0-6 2.3L3 13"/>',
    redo: '<path d="M21 7v6h-6"/><path d="M3 17a9 9 0 0 1 9-9 9 9 0 0 1 6 2.3l3 2.7"/>',
    restore: '<path d="M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8"/><path d="M3 3v5h5"/>',
    grip: '<circle cx="9" cy="6" r="1.3"/><circle cx="15" cy="6" r="1.3"/><circle cx="9" cy="12" r="1.3"/><circle cx="15" cy="12" r="1.3"/><circle cx="9" cy="18" r="1.3"/><circle cx="15" cy="18" r="1.3"/>',
    tag: '<path d="M20 13 13 20 4 11V4h7l9 9Z"/><circle cx="8.5" cy="8.5" r="1"/>',
    book: '<path d="M12 6c-3-2-6-3-10-2v15c4-1 7 0 10 2 3-2 6-3 10-2V4c-4-1-7 0-10 2Zm0 0v15"/>',
    paperclip: '<path d="m21.44 11.05-9.19 9.19a6 6 0 0 1-8.49-8.49l8.57-8.57A4 4 0 1 1 18 8.84l-8.59 8.57a2 2 0 0 1-2.83-2.83l8.49-8.48"/>',
    upload: '<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><polyline points="17 8 12 3 7 8"/><line x1="12" y1="3" x2="12" y2="15"/>',
    download: '<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><polyline points="7 10 12 15 17 10"/><line x1="12" y1="15" x2="12" y2="3"/>',
    key: '<circle cx="7.5" cy="15.5" r="5.5"/><path d="m21 2-9.6 9.6M15.5 7.5l3 3L22 7l-3-3"/>',
    eye: '<path d="M2 12s3-7 10-7 10 7 10 7-3 7-10 7-10-7-10-7Z"/><circle cx="12" cy="12" r="3"/>',
    'eye-off': '<path d="M9.88 9.88a3 3 0 1 0 4.24 4.24"/><path d="M10.73 5.08A10.43 10.43 0 0 1 12 5c7 0 10 7 10 7a13.16 13.16 0 0 1-1.67 2.68"/><path d="M6.61 6.61A13.526 13.526 0 0 0 2 12s3 7 10 7a9.74 9.74 0 0 0 5.39-1.61"/><line x1="2" y1="2" x2="22" y2="22"/>',
    alert: '<circle cx="12" cy="12" r="9"/><line x1="12" y1="8" x2="12" y2="12"/><line x1="12" y1="16" x2="12.01" y2="16"/>',
    search: '<circle cx="11" cy="11" r="7"/><path d="m20 20-4-4"/>',
    close: '<path d="m6 6 12 12M18 6 6 18"/>',
    paperclip: '<path d="m21.44 11.05-9.19 9.19a6 6 0 0 1-8.49-8.49l8.57-8.57A4 4 0 1 1 18 8.84l-8.59 8.57a2 2 0 0 1-2.83-2.83l8.49-8.48"/>',
    download: '<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><polyline points="7 10 12 15 17 10"/><line x1="12" y1="15" x2="12" y2="3"/>',
    upload: '<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><polyline points="17 8 12 3 7 8"/><line x1="12" y1="3" x2="12" y2="15"/>',
    'upload-cloud': '<path d="M4 14.9A7 7 0 1 1 15.71 8h1.79a4.5 4.5 0 0 1 2.5 8.242"/><path d="M12 12v9"/><path d="m16 16-4-4-4 4"/>'
  };

  const BLOCK_META = {
    text: { label: 'Text', desc: 'Notes & descriptions', icon: 'file-text', color: '#64748b' },
    checklist: { label: 'Checklist', desc: 'Interactive to-do list', icon: 'check-square', color: '#0891b2' },
    procedure: { label: 'Procedure', desc: 'Step-by-step guide', icon: 'list', color: '#2563eb' },
    step: { label: 'Step', desc: 'Single step inside a procedure', icon: 'list', color: '#3b82f6' },
    section: { label: 'Section', desc: 'Group related blocks', icon: 'layers', color: '#7c3aed' },
    date: { label: 'Date', desc: 'Important upcoming date', icon: 'calendar', color: '#16a34a' },
    link: { label: 'Link', desc: 'HTTP/HTTPS reference URL', icon: 'link', color: '#2563eb' },
    file: { label: 'File', desc: 'Attach a document or image', icon: 'paperclip', color: '#0ea5e9' },
    code: { label: 'Code', desc: 'Commands or snippets', icon: 'code', color: '#0f172a' },
    warning: { label: 'Warning', desc: 'Important caution callout', icon: 'warning', color: '#d97706' },
    table: { label: 'Table', desc: 'Structured CSV / pipe table', icon: 'table', color: '#0d9488' },
    contact: { label: 'Contact', desc: 'Person, email, or phone', icon: 'user', color: '#9333ea' },
    fields: { label: 'Fields', desc: 'Field name & value input boxes', icon: 'list', color: '#0284c7' },
    password: { label: 'Password', desc: 'Locked secret from Secure vault', icon: 'lock', color: '#dc2626' },
    location: { label: 'Location', desc: 'Address or place details', icon: 'pin_map', color: '#e11d48' },
    number: { label: 'Number', desc: 'Key value, ID, or metric', icon: 'hash', color: '#4f46e5' },
    divider: { label: 'Divider', desc: 'Visual horizontal break', icon: 'minus', color: '#64748b' }
  };

  const types = Object.fromEntries(Object.entries(BLOCK_META).map(([k, v]) => [k, v.label]));
  const containers = new Set(['section', 'procedure', 'step']);
  const NAV_PRIMARY = [
    { key: 'All items', icon: 'book' },
    { key: 'Pinned', icon: 'pin' },
    { key: 'Upcoming', icon: 'calendar' },
    { key: 'Collections', icon: 'folder' }
  ];
  const NAV_SECONDARY = [
    { key: 'Archived', icon: 'archive' },
    { key: 'Trash', icon: 'trash' },
    { key: 'Secure vault', icon: 'lock' }
  ];

  const LAYOUT_KEY = 'focus-remember-layout';

  function loadLayout() {
    try {
      const saved = localStorage.getItem(LAYOUT_KEY);
      return saved ? saved === 'list' : false;
    } catch { return false; }
  }
  function persistLayout() {
    try { localStorage.setItem(LAYOUT_KEY, listView ? 'list' : 'grid'); } catch { /* ignore */ }
  }

  let library;
  let searchTimer;
  let resultLimit = 48;
  let libraryLoad = 0;
  let libraryAbort;
  let mutatingItems = new Set();
  let editorOpen = 0;
  let item;
  let view = 'All items';
  let collection = '';
  let listView = loadLayout();
  let dirty = false;
  let timer;
  let inFlight;
  let saveConflict = false;
  let runNotesDirty = false;
  let insertion;
  let dragged;
  let undo = [];
  let redo = [];
  let collapsed = new Set();
  let editorMode = 'view';
  let itemAttachments = [];
  let attachmentsItemId = null;

  function formatBytes(bytes) {
    if (!Number.isFinite(bytes) || bytes < 1024) return `${bytes || 0} B`;
    if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  }

  async function loadAttachments(targetId) {
    attachmentsItemId = targetId;
    itemAttachments = [];
    if (!targetId || (item && item.revision === -1)) return;
    try {
      const list = await request(`attachments?itemId=${encodeURIComponent(targetId)}`);
      if (attachmentsItemId === targetId && item?.id === targetId) {
        itemAttachments = Array.isArray(list) ? list : [];
        const listEl = editor.querySelector('#remember-attachments-list');
        const countEl = editor.querySelector('#remember-attachments-count');
        if (countEl) countEl.textContent = String(itemAttachments.length);
        if (listEl) renderAttachmentRows(listEl);
        if (item.blocks.some(b => b.type === 'file')) renderEditorPreserveScroll();
      }
    } catch (error) {
      toast(error.message || 'Could not load attachments.', 'error');
    }
  }

  function getFileBadgeMeta(fileName = '', contentType = '') {
    const ext = (fileName.includes('.') ? fileName.split('.').pop() : '').toLowerCase().slice(0, 5);
    const mime = (contentType || '').toLowerCase();
    if (ext === 'pdf' || mime.includes('pdf')) return { kind: 'pdf', label: 'PDF', icon: 'file-text' };
    if (['png', 'jpg', 'jpeg', 'gif', 'webp', 'svg', 'bmp', 'ico'].includes(ext) || mime.startsWith('image/')) {
      return { kind: 'image', label: ext ? ext.toUpperCase() : 'IMG', icon: 'image' };
    }
    if (['xls', 'xlsx', 'csv', 'ods'].includes(ext) || mime.includes('spreadsheet') || mime.includes('excel') || mime.includes('csv')) {
      return { kind: 'sheet', label: ext ? ext.toUpperCase() : 'XLS', icon: 'table' };
    }
    if (['doc', 'docx', 'odt', 'rtf', 'txt', 'md'].includes(ext) || mime.includes('word') || mime.startsWith('text/plain')) {
      return { kind: 'doc', label: ext ? ext.toUpperCase() : 'DOC', icon: 'file-text' };
    }
    if (['zip', 'tar', 'gz', 'rar', '7z'].includes(ext) || mime.includes('zip') || mime.includes('compressed')) {
      return { kind: 'archive', label: ext ? ext.toUpperCase() : 'ZIP', icon: 'archive' };
    }
    if (['json', 'xml', 'yaml', 'yml', 'js', 'ts', 'sql', 'sh', 'py', 'java', 'html', 'css'].includes(ext)) {
      return { kind: 'code', label: ext.toUpperCase(), icon: 'code' };
    }
    return { kind: 'other', label: ext ? ext.toUpperCase() : 'FILE', icon: 'paperclip' };
  }

  function buildAttachmentRow(file, { onDelete, onReplace, deleteTitle } = {}) {
    const row = node('div', '', 'attachment-row remember-file-row');
    const badgeMeta = getFileBadgeMeta(file.fileName, file.contentType);
    const typeBadge = node('span', '', `task-editor-file-type remember-file-type is-${badgeMeta.kind}`);
    typeBadge.setAttribute('aria-hidden', 'true');
    typeBadge.dataset.filename = file.fileName || '';
    typeBadge.dataset.contentType = file.contentType || '';
    typeBadge.append(node('span', badgeMeta.label, 'remember-file-ext'));

    const info = node('div', '', 'attachment-name');
    const nameEl = node('button', file.fileName, 'attachment-filename attachment-filename-btn');
    nameEl.type = 'button';
    nameEl.title = `Preview ${file.fileName}`;
    nameEl.addEventListener('click', () => previewAttachment(file));
    const metaEl = node('div', '', 'remember-file-meta');
    metaEl.append(node('span', badgeMeta.label, `remember-file-kind-pill is-${badgeMeta.kind}`));
    metaEl.append(node('span', formatBytes(file.sizeBytes), 'remember-file-size'));
    if (file.createdAt) {
      metaEl.append(node('span', `Uploaded ${formatDate(file.createdAt)}`, 'remember-file-date'));
    }
    info.append(nameEl, metaEl);

    const actions = node('div', '', 'inline-actions remember-file-actions');
    const previewBtn = node('button', '', 'icon-button preview-action');
    previewBtn.type = 'button';
    previewBtn.title = 'Preview file';
    previewBtn.setAttribute('aria-label', `Preview ${file.fileName}`);
    previewBtn.append(svg('eye'));
    previewBtn.addEventListener('click', () => previewAttachment(file));
    actions.append(previewBtn);

    const revealBtn = node('button', '', 'icon-button reveal-action');
    revealBtn.type = 'button';
    revealBtn.title = 'Show in Finder / Explorer';
    revealBtn.setAttribute('aria-label', `Show ${file.fileName} in folder`);
    revealBtn.dataset.openExplorer = `${root.dataset.url}/attachments/reveal?id=${encodeURIComponent(file.id)}`;
    revealBtn.append(svg('folder'));
    actions.append(revealBtn);

    const dl = node('a', '', 'icon-button download-action');
    dl.href = `${root.dataset.url}/attachments/download?id=${encodeURIComponent(file.id)}`;
    dl.title = 'Download attachment';
    dl.setAttribute('aria-label', `Download ${file.fileName}`);
    dl.append(svg('download'));
    actions.append(dl);

    if (onReplace) {
      const repBtn = node('button', '', 'icon-button replace-action');
      repBtn.type = 'button';
      repBtn.title = 'Replace file';
      repBtn.setAttribute('aria-label', `Replace ${file.fileName}`);
      repBtn.append(svg('upload'));
      repBtn.addEventListener('click', onReplace);
      actions.append(repBtn);
    }

    if (onDelete) {
      const delBtn = node('button', '', 'icon-button delete-action');
      delBtn.type = 'button';
      delBtn.title = deleteTitle || 'Delete attachment';
      delBtn.setAttribute('aria-label', `Remove ${file.fileName}`);
      delBtn.append(svg('trash'));
      delBtn.addEventListener('click', onDelete);
      actions.append(delBtn);
    }

    row.append(typeBadge, info, actions);
    return row;
  }

  function renderAttachmentRows(container) {
    container.replaceChildren();
    const emptyEl = editor.querySelector('#remember-attachments-empty');
    if (emptyEl) emptyEl.hidden = itemAttachments.length > 0;
    container.hidden = itemAttachments.length === 0;
    for (const file of itemAttachments) {
      container.append(buildAttachmentRow(file, {
        onDelete: async () => {
          const ok = await confirmAction({
            title: `Delete "${file.fileName}"?`,
            message: 'Permanently delete this attachment? This action cannot be undone.',
            confirmLabel: 'Delete',
            danger: true
          });
          if (!ok) return;
          try {
            await request('attachments/delete', { id: file.id });
            itemAttachments = itemAttachments.filter(a => a.id !== file.id);
            const countEl = editor.querySelector('#remember-attachments-count');
            if (countEl) countEl.textContent = String(itemAttachments.length);
            const linkedBlocks = item.blocks.filter(b => b.type === 'file' && b.body === file.id);
            if (linkedBlocks.length) {
              checkpoint();
              for (const lb of linkedBlocks) lb.body = '';
              changed();
              renderEditorPreserveScroll();
            } else {
              renderAttachmentRows(container);
            }
            toast('File removed', 'success');
          } catch (error) {
            toast(error.message || 'Could not delete file.', 'error');
          }
        }
      }));
    }
  }

  async function uploadAttachments(files) {
    if (!files || !files.length || !item) return;
    if (item.revision === -1 || dirty) {
      dirty = true;
      const saved = await save();
      if (!saved || item.revision === -1) {
        toast('Save this item with a valid title before attaching files.', 'error');
        return;
      }
    }
    const maxBytes = 10 * 1024 * 1024;
    let uploaded = 0;
    for (const file of files) {
      if (file.size === 0) {
        toast(`"${file.name}" is empty and was skipped.`, 'error');
        continue;
      }
      if (file.size > maxBytes) {
        toast(`"${file.name}" exceeds the 10 MB limit.`, 'error');
        continue;
      }
      const fd = new FormData();
      fd.append('itemId', item.id);
      fd.append('file', file);
      try {
        const headers = { Accept: 'application/json' };
        const token = csrfToken();
        if (token) headers['X-CSRF-TOKEN'] = token;
        const response = await fetch(`${root.dataset.url}/attachments`, {
          method: 'POST',
          headers,
          body: fd,
          credentials: 'same-origin'
        });
        if (!response.ok) {
          const detail = await response.json().catch(() => ({}));
          throw new Error(detail.message || `Upload failed (${response.status}).`);
        }
        const meta = await response.json();
        itemAttachments.unshift(meta);
        uploaded++;
      } catch (error) {
        toast(error.message || `Failed to upload "${file.name}".`, 'error');
      }
    }
    const listEl = editor.querySelector('#remember-attachments-list');
    const countEl = editor.querySelector('#remember-attachments-count');
    if (countEl) countEl.textContent = String(itemAttachments.length);
    if (listEl) renderAttachmentRows(listEl);
    if (uploaded > 0) {
      toast(`Uploaded ${uploaded} file${uploaded === 1 ? '' : 's'}`, 'success');
    }
  }

  function svg(name, className = '') {
    const el = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    el.setAttribute('viewBox', '0 0 24 24');
    el.setAttribute('aria-hidden', 'true');
    if (className) el.setAttribute('class', className);
    el.innerHTML = SVG_PATHS[name] || SVG_PATHS['file-text'];
    return el;
  }

  function node(tag, label, className) {
    const element = document.createElement(tag);
    if (label !== undefined && label !== '') element.textContent = label;
    if (className) element.className = className;
    return element;
  }

  function button(label, action, style = 'btn-outline-secondary', iconName) {
    const element = node('button', '', `btn btn-sm ${style}`);
    element.type = 'button';
    if (iconName) element.append(svg(iconName));
    if (label) element.append(node('span', label));
    element.addEventListener('click', action);
    return element;
  }

  function iconButton(iconName, title, action, extraClass = '') {
    const element = node('button', '', `remember-card-action-btn ${extraClass}`.trim());
    element.type = 'button';
    element.title = title;
    element.setAttribute('aria-label', title);
    element.append(svg(iconName));
    element.addEventListener('click', event => {
      event.stopPropagation();
      action(event);
    });
    return element;
  }

  function toast(message, tone = 'info', { announce = true } = {}) {
    const stack = byId('toasts');
    if (!stack) return;
    while (stack.childElementCount >= 4) stack.firstElementChild.remove();
    const el = node('div', '', `remember-toast ${tone === 'success' ? 'is-success' : tone === 'error' ? 'is-error' : ''}`);
    if (announce) el.setAttribute('role', tone === 'error' ? 'alert' : 'status');
    else el.setAttribute('aria-hidden', 'true');
    const closeBtn = node('button', '', 'remember-toast-close');
    closeBtn.type = 'button';
    closeBtn.setAttribute('aria-label', 'Dismiss notification');
    closeBtn.textContent = '×';
    closeBtn.addEventListener('click', () => el.remove());
    el.append(svg(tone === 'success' ? 'check' : tone === 'error' ? 'alert' : 'check-circle'), node('span', message), closeBtn);
    stack.append(el);
    setTimeout(() => { el.remove(); }, tone === 'error' ? 5000 : 3200);
  }

  function status(message, state = 'saved') {
    statusText.textContent = message;
    statusText.setAttribute('role', state === 'error' ? 'alert' : 'status');
    statusWrap.hidden = !message;
    statusWrap.classList.remove('is-saving', 'is-dirty', 'is-error');
    if (state === 'saving') statusWrap.classList.add('is-saving');
    if (state === 'dirty') statusWrap.classList.add('is-dirty');
    if (state === 'error') statusWrap.classList.add('is-error');
  }

  function confirmAction({ title, message, confirmLabel = 'Confirm', danger = true }) {
    return new Promise(resolve => {
      const opener = document.activeElement;
      const ok = byId('confirm-ok');
      const cancel = byId('confirm-cancel');
      const badge = byId('confirm-badge');
      byId('confirm-title').textContent = title;
      byId('confirm-message').textContent = message;
      ok.textContent = confirmLabel;
      ok.className = `btn btn-sm px-3 ${danger ? 'btn-danger' : 'btn-primary'}`;
      badge.className = `confirm-icon-badge mx-auto mb-3 ${danger ? '' : 'confirm-icon-modify'}`;
      const finish = value => {
        ok.removeEventListener('click', onOk);
        cancel.removeEventListener('click', onCancel);
        confirmDialog.removeEventListener('cancel', onCancel);
        if (confirmDialog.open) confirmDialog.close();
        if (opener?.isConnected && opener.focus) opener.focus();
        resolve(value);
      };
      const onOk = () => finish(true);
      const onCancel = () => finish(false);
      ok.addEventListener('click', onOk);
      cancel.addEventListener('click', onCancel);
      confirmDialog.addEventListener('cancel', onCancel, { once: true });
      if (!confirmDialog.open) confirmDialog.showModal();
      cancel.focus();
    });
  }

  function openCollectionModal(oldName) {
    const opener = document.activeElement;
    const input = byId('collection-input');
    const err = byId('collection-error');
    const form = byId('collection-form');
    const saveBtn = byId('collection-save');
    byId('collection-dialog-title').textContent = oldName ? 'Rename collection' : 'New collection';
    byId('collection-dialog-desc').textContent = oldName
      ? 'All items in this collection will move to the new name.'
      : 'Group related notes, checklists, and procedures together.';
    saveBtn.textContent = oldName ? 'Rename' : 'Create';
    saveBtn.disabled = false;
    input.value = oldName || '';
    err.hidden = true;
    err.textContent = '';

    input.oninput = () => {
      if (!err.hidden) {
        err.hidden = true;
        err.textContent = '';
      }
    };

    const close = () => {
      collectionDialog.removeEventListener('cancel', onCancel);
      if (collectionDialog.open) collectionDialog.close();
      form.onsubmit = null;
      input.oninput = null;
      saveBtn.disabled = false;
      if (opener?.isConnected && opener.focus) opener.focus();
    };
    const onCancel = event => {
      event.preventDefault();
      close();
    };
    collectionDialog.addEventListener('cancel', onCancel);
    byId('collection-close').onclick = close;
    byId('collection-cancel').onclick = close;
    form.onsubmit = async event => {
      event.preventDefault();
      err.hidden = true;
      err.textContent = '';
      const nextName = input.value.trim();
      if (!nextName) {
        err.textContent = 'Enter a collection name.';
        err.hidden = false;
        input.focus();
        return;
      }
      saveBtn.disabled = true;
      try {
        if (oldName) {
          await request('collections/rename', { oldName, newName: nextName });
          const idx = library.collections.indexOf(oldName);
          if (idx >= 0) library.collections[idx] = nextName;
          await loadLibrary();
          if (collection === oldName) collection = nextName;
          toast(`Renamed to "${nextName}"`, 'success');
        } else {
          await request('collections', { name: nextName });
          if (!library.collections.includes(nextName)) library.collections.push(nextName);
          toast(`Created "${nextName}"`, 'success');
        }
        library.collections.sort((a, b) => a.localeCompare(b));
        close();
        renderLibrary();
      } catch (error) {
        err.textContent = error.message;
        err.hidden = false;
        saveBtn.disabled = false;
        input.focus();
      }
    };
    if (!collectionDialog.open) collectionDialog.showModal();
    input.focus();
    input.select();
  }

  function csrfToken() {
    const meta = document.querySelector('meta[name="_csrf"]');
    if (meta?.content) return meta.content;
    const matchCookie = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
    return matchCookie ? decodeURIComponent(matchCookie[1]) : '';
  }

  async function request(path, body, signal) {
    const options = {
      headers: { Accept: 'application/json' },
      cache: 'no-store',
      credentials: 'same-origin'
    };
    if (signal) options.signal = signal;
    if (body !== undefined) {
      options.method = 'POST';
      options.headers['Content-Type'] = 'application/json';
      const token = csrfToken();
      if (token) options.headers['X-CSRF-TOKEN'] = token;
      options.body = JSON.stringify(body);
    }
    const response = await fetch(`${root.dataset.url}/${path}`, options);
    if (!response.ok) {
      const detail = await response.json().catch(() => ({}));
      const error = new Error(detail.detail || detail.message || `Request failed (${response.status}).`);
      error.status = response.status;
      throw error;
    }
    return response.status === 204 ? null : response.json();
  }

  function today() {
    const now = new Date();
    return [now.getFullYear(), String(now.getMonth() + 1).padStart(2, '0'),
      String(now.getDate()).padStart(2, '0')].join('-');
  }

  function formatDate(value) {
    if (!value) return '';
    const d = new Date(value.length === 10 ? `${value}T00:00:00` : value);
    if (Number.isNaN(d.getTime())) return value;
    return d.toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric' });
  }

  function formatDateTime(value) {
    if (!value) return '';
    const d = new Date(value);
    if (Number.isNaN(d.getTime())) return String(value).slice(0, 16);
    return d.toLocaleString(undefined, { day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' });
  }

  function dates(entry) {
    const now = today();
    return entry.blocks.filter(block => block.type === 'date' && block.body && block.body >= now);
  }

  function syncLayoutButtons() {
    const gridBtn = byId('layout-grid');
    const listBtn = byId('layout-list');
    gridBtn.classList.toggle('active', !listView);
    gridBtn.setAttribute('aria-pressed', String(!listView));
    listBtn.classList.toggle('active', listView);
    listBtn.setAttribute('aria-pressed', String(listView));
  }

  function searchTerms() {
    return (search.value.trim().toLowerCase().match(/(?:[^\s"]+|"[^"]*")+/g) || [])
      .map(term => term.replaceAll('"', ''));
  }

  function blockMatches(block, term) {
    if (term.startsWith('type:')) {
      const type = term.slice(5);
      return block.type === type || types[block.type]?.toLowerCase() === type;
    }
    return block.type !== 'divider' && [block.title, block.body].some(value => value.toLowerCase().includes(term));
  }

  function match(entry) {
    const terms = searchTerms();
    const kind = byId('filter').value;
    if (kind && !entry.blocks.some(block => block.type === kind)) return false;
    return terms.every(term => {
      if (term.startsWith('type:')) return entry.blocks.some(block => blockMatches(block, term));
      if (term.startsWith('collection:')) return entry.collection?.toLowerCase() === term.slice(11);
      if (term.startsWith('tag:')) {
        const needle = term.slice(4);
        return entry.tags.toLowerCase().split(',').some(tag => tag.trim().includes(needle));
      }
      if (term === 'is:pinned') return entry.pinned;
      return [entry.title, entry.description, entry.tags, entry.collection]
        .some(value => value?.toLowerCase().includes(term)) || entry.blocks.some(block => blockMatches(block, term));
    });
  }

  async function loadLibrary() {
    const load = ++libraryLoad;
    if (libraryAbort) libraryAbort.abort();
    libraryAbort = new AbortController();
    const parameters = new URLSearchParams({ summary: 'true' });
    for (const term of searchTerms().filter(term => !/^(type|collection|tag|is):/.test(term))) {
      parameters.append('term', term);
    }
    try {
      const data = await request(`items?${parameters}`, undefined, libraryAbort.signal);
      if (load === libraryLoad) library = data;
    } catch (error) {
      if (error.name !== 'AbortError') throw error;
    }
  }

  async function readItem(entry) {
    const data = await request(`items?itemId=${encodeURIComponent(entry.id)}`);
    if (!data.items.length) throw new Error('This item was deleted in another window.');
    return data.items[0];
  }

  async function navigate(next, selectedCollection = '') {
    if (item && !await closeEditor()) return;
    editorOpen++;
    view = next;
    collection = selectedCollection;
    search.value = '';
    searchClear.hidden = true;
    byId('filter').value = '';
    resultLimit = 48;
    renderLibrary();
    refreshSearch();
  }

  async function mutateItem(entry, changes, successMessage) {
    if (mutatingItems.has(entry.id)) return;
    mutatingItems.add(entry.id);
    try {
      const full = await readItem(entry);
      const payload = { ...full, revision: entry.revision, ...changes };
      const result = await request('items', payload);
      libraryLoad++;
      const updated = { ...payload, revision: result.revision, updatedAt: new Date().toISOString() };
      const idx = library.items.findIndex(e => e.id === updated.id);
      if (idx >= 0) library.items[idx] = updated;
      if (successMessage) toast(successMessage, 'success');
      renderLibrary();
    } catch (error) {
      toast(error.message, 'error', { announce: false });
      status(error.message, 'error');
    } finally {
      mutatingItems.delete(entry.id);
    }
  }

  async function duplicateItem(entry) {
    try {
      entry = await readItem(entry);
    } catch (error) {
      toast(error.message, 'error');
      return;
    }
    const ids = new Map();
    const copyBlocks = entry.blocks.map(b => {
      const id = crypto.randomUUID();
      ids.set(b.id, id);
      return { ...b, id, parentId: b.parentId ? ids.get(b.parentId) ?? null : null,
        requiredStepId: ids.get(b.requiredStepId) ?? null, remindAt: null };
    });
    const copy = {
      id: crypto.randomUUID(),
      title: `${entry.title} (copy)`.slice(0, 160),
      description: entry.description,
      collection: entry.collection,
      tags: entry.tags,
      state: 'active',
      pinned: false,
      sourceTaskId: null,
      linkedTaskIds: [],
      revision: -1,
      blocks: copyBlocks
    };
    try {
      const result = await request('items', copy);
      const now = new Date().toISOString();
      libraryLoad++;
      library.items.unshift({ ...copy, revision: result.revision, createdAt: now, updatedAt: now });
      toast('Item duplicated', 'success');
      renderLibrary();
    } catch (error) {
      toast(error.message, 'error');
    }
  }

  async function deleteItemForever(entry) {
    const ok = await confirmAction({
      title: 'Delete permanently?',
      message: `"${entry.title}" and all of its blocks and procedure runs will be deleted forever.`,
      confirmLabel: 'Delete forever',
      danger: true
    });
    if (!ok) return;
    try {
      await request('items/delete', { id: entry.id, revision: entry.revision });
      library.items = library.items.filter(e => e.id !== entry.id);
      toast('Item permanently deleted', 'success');
      renderLibrary();
    } catch (error) {
      toast(error.message, 'error');
    }
  }

  function renderEmptyState(icon, tone, title, desc, actionBtn) {
    const box = node('div', '', 'remember-empty');
    const iconBox = node('div', '', `remember-empty-icon ${tone || ''}`);
    iconBox.append(svg(icon));
    box.append(iconBox, node('h3', title), node('p', desc));
    if (actionBtn) box.append(actionBtn);
    return box;
  }

  function relativeTime(value) {
    if (!value) return '';
    const d = new Date(value.length === 10 ? `${value}T00:00:00` : value);
    if (Number.isNaN(d.getTime())) return String(value);
    const diffMs = Date.now() - d.getTime();
    if (diffMs < 0) return formatDate(value);
    const mins = Math.floor(diffMs / 60000);
    if (mins < 1) return 'Updated just now';
    if (mins < 60) return `Updated ${mins}m ago`;
    const hours = Math.floor(mins / 60);
    if (hours < 24) return `Updated ${hours}h ago`;
    const days = Math.floor(hours / 24);
    if (days < 30) return `Updated ${days}d ago`;
    return `Updated ${formatDate(value)}`;
  }

  function calendarMonthDay(dateStr) {
    const d = new Date(dateStr.length === 10 ? `${dateStr}T00:00:00` : dateStr);
    if (Number.isNaN(d.getTime())) return { month: 'DATE', day: '—', full: dateStr || '' };
    return {
      month: d.toLocaleDateString('en-US', { month: 'short' }).toUpperCase(),
      day: String(d.getDate()),
      full: d.toLocaleDateString('en-US', { month: 'short', day: 'numeric', year: 'numeric' })
    };
  }

  function daysUntilLabel(dateStr) {
    const now = new Date();
    const startToday = new Date(now.getFullYear(), now.getMonth(), now.getDate());
    const d = new Date(dateStr.length === 10 ? `${dateStr}T00:00:00` : dateStr);
    if (Number.isNaN(d.getTime())) return { text: '', tone: '' };
    const startTarget = new Date(d.getFullYear(), d.getMonth(), d.getDate());
    const diffDays = Math.round((startTarget - startToday) / 86400000);
    if (diffDays === 0) return { text: 'Today', tone: 'is-today' };
    if (diffDays === 1) return { text: 'Tomorrow', tone: 'is-soon' };
    if (diffDays > 1) return { text: `In ${diffDays} days`, tone: diffDays <= 7 ? 'is-soon' : '' };
    return { text: `${Math.abs(diffDays)}d ago`, tone: 'is-past' };
  }

  function activeRunFor(itemId, procId) {
    const runs = library?.activeRuns || [];
    return runs.find(r => r.itemId === itemId && (!procId || r.procedureId === procId)) || null;
  }

  function classifyCardKind(entry) {
    const blks = entry.blocks || [];
    if (blks.some(b => b.type === 'procedure')) return 'procedure';
    if (blks.some(b => b.type === 'checklist' && b.body && b.body.trim())) return 'checklist';
    if (blks.some(b => b.type === 'code' && b.body && b.body.trim())) return 'code';
    if (dates(entry).length > 0) return 'date';
    return 'note';
  }

  function buildCardEyebrow(iconName, label, statusText = '', statusTone = '') {
    const row = node('div', '', 'remember-card-eyebrow-row');
    const eyebrow = node('span', '', `remember-card-eyebrow ${statusTone ? `is-${statusTone}` : ''}`);
    eyebrow.append(svg(iconName), node('span', label));
    row.append(eyebrow);
    if (statusText) {
      const pill = node('span', '', `remember-status-pill is-${statusTone || 'active'}`);
      pill.append(node('span', '', 'remember-status-pill-dot'), node('span', statusText));
      row.append(pill);
    }
    return row;
  }

  function buildCardTagPills(entry, { includeCollection = true, maxTags = 3 } = {}) {
    const pills = node('div', '', 'remember-card-pills');
    if (includeCollection && entry.collection && !collection) {
      const slug = entry.collection.toLowerCase().replace(/\s+/g, '-');
      const b = node('span', `#${slug}`, 'remember-pill is-collection');
      b.title = `Collection: ${entry.collection}`;
      pills.append(b);
    }
    if (entry.tags) {
      const allTags = entry.tags.split(',').map(t => t.trim()).filter(Boolean);
      for (const tag of allTags.slice(0, maxTags)) {
        const b = node('span', `#${tag}`, 'remember-pill is-tag');
        pills.append(b);
      }
      if (allTags.length > maxTags) {
        pills.append(node('span', `+${allTags.length - maxTags}`, 'remember-pill is-muted'));
      }
    }
    const linkedIds = getLinkedTaskIds(entry);
    for (const tid of linkedIds.slice(0, 2)) {
      const t = node('span', `#task-${tid}`, 'remember-pill is-task');
      pills.append(t);
    }
    if (entry.state === 'archived') {
      pills.append(node('span', 'Archived', 'remember-badge remember-badge-state-archived'));
    }
    if (entry.state === 'trash') {
      pills.append(node('span', 'In Trash', 'remember-badge remember-badge-state-trash'));
    }
    return pills;
  }

  function buildCardActions(entry) {
    const actions = node('div', '', 'remember-card-actions');
    if (entry.state === 'active') {
      actions.append(iconButton('pin', entry.pinned ? 'Unpin' : 'Pin',
        () => mutateItem(entry, { pinned: !entry.pinned }, entry.pinned ? 'Unpinned' : 'Pinned'),
        entry.pinned ? 'is-active' : ''));
      actions.append(iconButton('copy', 'Duplicate item', () => duplicateItem(entry)));
      actions.append(iconButton('archive', 'Archive item', () => mutateItem(entry, { state: 'archived' }, 'Moved to Archive')));
      actions.append(iconButton('trash', 'Move to Trash', async () => {
        const ok = await confirmAction({
          title: 'Move to Trash?',
          message: `"${entry.title}" will be moved to Trash. You can restore it later.`,
          confirmLabel: 'Move to Trash',
          danger: true
        });
        if (ok) await mutateItem(entry, { state: 'trash' }, 'Moved to Trash');
      }, 'is-danger'));
    } else if (entry.state === 'archived') {
      actions.append(iconButton('restore', 'Restore item', () => mutateItem(entry, { state: 'active' }, 'Item restored')));
      actions.append(iconButton('trash', 'Move to Trash', () => mutateItem(entry, { state: 'trash' }, 'Moved to Trash'), 'is-danger'));
    } else {
      actions.append(iconButton('restore', 'Restore item', () => mutateItem(entry, { state: 'active' }, 'Item restored')));
      actions.append(iconButton('trash', 'Delete permanently', () => deleteItemForever(entry), 'is-danger'));
    }
    return actions;
  }

  function buildTitleButton(entry, openEntry) {
    const titleBtn = node('button', '', 'remember-card-title remember-card-title-btn');
    titleBtn.type = 'button';
    const firstQueryTerm = searchTerms().find(t => !/^(type|collection|tag|is):/.test(t));
    if (firstQueryTerm && entry.title.toLowerCase().includes(firstQueryTerm)) {
      const idx = entry.title.toLowerCase().indexOf(firstQueryTerm);
      titleBtn.append(
        document.createTextNode(entry.title.slice(0, idx)),
        node('mark', entry.title.slice(idx, idx + firstQueryTerm.length), 'remember-mark'),
        document.createTextNode(entry.title.slice(idx + firstQueryTerm.length))
      );
    } else {
      titleBtn.textContent = entry.title;
    }
    titleBtn.addEventListener('click', event => {
      event.stopPropagation();
      openEntry();
    });
    return titleBtn;
  }

  function buildItemCard(entry, matched, opts = {}) {
    const kind = classifyCardKind(entry);
    const useRich = opts.forceRich || !listView;
    const card = node('article', '', `remember-card remember-card-clickable ${useRich ? `is-rich is-kind-${kind}` : ''} ${opts.spanWide && kind === 'procedure' ? 'is-span-2' : ''}`);
    const openEntry = () => open(entry, matched?.id);
    card.addEventListener('click', event => {
      if (event.target.closest('button, a, input')) return;
      openEntry();
    });

    if (!useRich) {
      // Compact list row layout
      const main = node('div', '', 'remember-card-main');
      const top = node('div', '', 'remember-card-top');
      top.append(buildTitleButton(entry, openEntry));
      main.append(top);
      if (entry.description) {
        main.append(node('p', entry.description, 'remember-card-desc'));
      }
      if (matched) {
        const body = matched.body;
        const term = searchTerms().find(value => !/^(type|collection|tag|is):/.test(value) &&
          body.toLowerCase().includes(value));
        const offset = term ? Math.max(0, body.toLowerCase().indexOf(term) - 24) : 0;
        const snippet = term || !matched.title
          ? `${offset ? '…' : ''}${body.slice(offset, offset + 90)}${body.length > offset + 90 ? '…' : ''}`
          : matched.title;
        const path = [matched.title || types[matched.type]];
        let parent = matched.parentId;
        while (parent && path.length < 8) {
          const ancestor = entry.blocks.find(block => block.id === parent);
          if (!ancestor) break;
          path.unshift(ancestor.title || types[ancestor.type]);
          parent = ancestor.parentId;
        }
        const context = path.join(' › ');
        main.append(node('div', snippet && snippet !== context ? `${context}: ${snippet}` : context, 'remember-card-match'));
      }
      const pills = buildCardTagPills(entry, { includeCollection: true, maxTags: 2 });
      if (pills.childElementCount) main.append(pills);

      const footer = node('div', '', 'remember-card-footer');
      const blockCount = entry.blocks.length;
      const countLabel = blockCount === 0 ? 'Empty draft' : `${blockCount} block${blockCount === 1 ? '' : 's'}`;
      const meta = node('span', `${countLabel} · ${formatDate(entry.updatedAt)}`, 'remember-card-meta');
      footer.append(meta, buildCardActions(entry));
      card.append(main, footer);
      return card;
    }

    // Rich Bento Card Layout (Grid view & Pinned highlights)
    const bodyWrap = node('div', '', 'remember-card-body-rich');
    const procBlock = entry.blocks.find(b => b.type === 'procedure');
    const activeRun = procBlock ? activeRunFor(entry.id, procBlock.id) : null;

    // Eyebrow header
    if (kind === 'procedure') {
      const label = entry.pinned ? 'Pinned · Runbook' : 'Runbook · Procedure';
      bodyWrap.append(buildCardEyebrow(entry.pinned ? 'pin' : 'play', label,
        activeRun ? 'Active Procedure' : '', activeRun ? 'success' : ''));
    } else if (kind === 'checklist') {
      bodyWrap.append(buildCardEyebrow('check-square', entry.pinned ? 'Pinned · Checklist' : 'Checklist · Guide', '', 'info'));
    } else if (kind === 'code') {
      bodyWrap.append(buildCardEyebrow('code', entry.pinned ? 'Pinned · Code Snippet' : 'Code Snippet', '', 'slate'));
    } else if (kind === 'date') {
      bodyWrap.append(buildCardEyebrow('calendar', entry.pinned ? 'Pinned · Event' : 'Upcoming Event', '', 'purple'));
    } else {
      const hasTasks = getLinkedTaskIds(entry).length > 0;
      bodyWrap.append(buildCardEyebrow(entry.pinned ? 'pin' : 'file-text',
        entry.pinned ? 'Pinned · Note' : (hasTasks ? 'Note · Task Reference' : 'Note'), '', 'amber'));
    }

    // Title & description
    bodyWrap.append(buildTitleButton(entry, openEntry));
    if (entry.description) {
      bodyWrap.append(node('p', entry.description, 'remember-card-desc'));
    }

    // Search match snippet
    if (matched && matched.body) {
      const body = matched.body;
      const term = searchTerms().find(value => !/^(type|collection|tag|is):/.test(value) &&
        body.toLowerCase().includes(value));
      const offset = term ? Math.max(0, body.toLowerCase().indexOf(term) - 24) : 0;
      const snippet = `${offset ? '…' : ''}${body.slice(offset, offset + 90)}${body.length > offset + 90 ? '…' : ''}`;
      bodyWrap.append(node('div', snippet, 'remember-card-match'));
    }

    // Kind-specific rich preview body
    if (kind === 'procedure' && procBlock) {
      const directSteps = entry.blocks.filter(b => b.type === 'step' && b.parentId === procBlock.id);
      const steps = directSteps.length ? directSteps : entry.blocks.filter(b => b.type === 'step');

      if (steps.length > 0) {
        const stepper = node('div', '', 'remember-runbook-stepper');
        const flow = node('div', '', 'remember-runbook-flow');
        steps.slice(0, 3).forEach((step, idx) => {
          const chip = node('span', '', 'remember-runbook-step');
          const stepLabel = `${idx + 1}. ${step.title || 'Step'}`;
          chip.title = stepLabel;
          chip.append(node('span', stepLabel));
          flow.append(chip);
        });
        if (steps.length > 3) {
          flow.append(node('span', `+${steps.length - 3} more step${steps.length - 3 === 1 ? '' : 's'}`, 'remember-runbook-more'));
        }
        stepper.append(flow);
        bodyWrap.append(stepper);
      }

      const codeBlock = entry.blocks.find(b => b.type === 'code' && b.body && b.body.trim());
      if (codeBlock) {
        const parsed = parseCodeBlock(codeBlock.body);
        const previewLine = (parsed.code || codeBlock.body).trim().split('\n')[0].slice(0, 120);
        if (previewLine) {
          const cmd = node('pre', '', 'remember-card-code-line');
          cmd.append(node('code', previewLine));
          bodyWrap.append(cmd);
        }
      }
    } else if (kind === 'checklist') {
      const checkBlocks = entry.blocks.filter(b => b.type === 'checklist' && b.body);
      const allLines = [];
      for (const cb of checkBlocks) {
        for (const line of cb.body.split('\n')) {
          const text = line.replace(/^\[(?:x| )\]\s*/i, '').trim();
          if (!text) continue;
          allLines.push({ done: /^\[x\]/i.test(line), text });
        }
      }
      if (allLines.length > 0) {
        const doneCount = allLines.filter(l => l.done).length;
        const remaining = allLines.length - doneCount;
        const pct = Math.round((doneCount / allLines.length) * 100);
        const list = node('ul', '', 'remember-card-checklist');
        for (const itemLine of allLines.slice(0, 4)) {
          const li = node('li', '', `remember-card-check-row ${itemLine.done ? 'is-done' : ''}`);
          const box = node('span', '', `remember-mini-checkbox ${itemLine.done ? 'is-checked' : ''}`);
          if (itemLine.done) box.append(svg('check'));
          li.append(box, node('span', itemLine.text, 'remember-card-check-text'));
          list.append(li);
        }
        const metaRow = node('div', '', 'remember-card-progress-meta');
        metaRow.append(
          node('span', `${remaining} remaining`),
          node('span', `${pct}% complete`)
        );
        const track = node('div', '', 'remember-card-progress-track');
        const fill = node('div', '', 'remember-card-progress-fill');
        fill.style.width = `${pct}%`;
        track.append(fill);
        bodyWrap.append(list, metaRow, track);
      }
    } else if (kind === 'code') {
      const codeBlock = entry.blocks.find(b => b.type === 'code' && b.body && b.body.trim());
      if (codeBlock) {
        const parsed = parseCodeBlock(codeBlock.body);
        const rawCode = (parsed.code || codeBlock.body).trim();
        const snippetText = rawCode.split('\n').slice(0, 4).join('\n').slice(0, 260);
        const pre = node('pre', '', 'remember-card-code-box');
        pre.append(node('code', snippetText));
        bodyWrap.append(pre);

        const ctaRow = node('div', '', 'remember-card-cta-row');
        const copyBtn = button('Copy snippet', async () => {
          try {
            await navigator.clipboard.writeText(rawCode);
            toast('Snippet copied to clipboard', 'success');
          } catch {
            toast('Open item to copy snippet', 'info');
          }
        }, 'btn-outline-secondary btn-sm', 'copy');
        const openBtn = button('Open', () => open(entry, codeBlock.id), 'btn-outline-secondary btn-sm', 'external-link');
        ctaRow.append(copyBtn, openBtn);
        bodyWrap.append(ctaRow);
      }
    } else if (kind === 'date') {
      const nextDate = dates(entry).sort((a, b) => a.body.localeCompare(b.body))[0];
      if (nextDate) {
        const cal = calendarMonthDay(nextDate.body);
        const countdown = daysUntilLabel(nextDate.body);
        const dateBox = node('div', '', 'remember-card-event-box');
        const tile = node('div', '', `remember-cal-tile ${countdown.tone}`);
        tile.append(node('span', cal.month, 'remember-cal-month'), node('span', cal.day, 'remember-cal-day'));
        const info = node('div', '', 'remember-cal-info');
        const timePart = nextDate.remindAt ? ` · ${new Date(nextDate.remindAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}` : '';
        info.append(
          node('strong', `${cal.full.toUpperCase()}${timePart}`, 'remember-cal-date'),
          node('span', countdown.text || nextDate.title || 'Upcoming date', `remember-cal-countdown ${countdown.tone}`)
        );
        dateBox.append(tile, info);
        bodyWrap.append(dateBox);
      }
    }

    // Bottom pill row + footer
    const footer = node('div', '', 'remember-card-footer is-rich');
    const pills = buildCardTagPills(entry, { includeCollection: true, maxTags: 3 });
    const rightMeta = node('div', '', 'remember-card-footer-right');
    rightMeta.append(node('span', relativeTime(entry.updatedAt), 'remember-card-meta'));
    const actions = buildCardActions(entry);
    actions.classList.add('is-hover-reveal');
    rightMeta.append(actions);
    footer.append(pills, rightMeta);

    card.append(bodyWrap, footer);
    return card;
  }

  function buildPinnedVaultCard(vEntry) {
    const card = node('article', '', 'remember-card is-rich');
    card.dataset.pinnedVaultId = vEntry.id;
    const bodyWrap = node('div', '', 'remember-card-body');
    const eyebrowText = vEntry.locked ? 'Pinned · Locked Vault Secret' : `Pinned · Vault ${vEntry.type || 'secret'}`;
    bodyWrap.append(buildCardEyebrow(vEntry.locked ? 'lock' : 'shield', eyebrowText, '', vEntry.locked ? 'slate' : 'purple'));

    const title = node('h3', vEntry.locked ? 'Protected vault secret' : (vEntry.title || 'Untitled secret'), 'remember-card-title');
    bodyWrap.append(title);

    const desc = node(
      'p',
      vEntry.locked
        ? 'Unlock Secure vault with your master passphrase to view the title and password.'
        : (vEntry.username ? `Username: ${vEntry.username}` : 'Password hidden — unlock or open in Secure vault to view.'),
      'remember-card-desc'
    );
    bodyWrap.append(desc);

    const footer = node('div', '', 'remember-card-footer');
    const meta = node('span', vEntry.updatedAt ? formatDate(vEntry.updatedAt.slice(0, 10)) : 'Secure vault', 'remember-card-meta');
    const actions = node('div', '', 'remember-card-actions');

    const unpinBtn = iconButton('pin', 'Unpin', async () => {
      try {
        await window.RememberVault?.togglePin?.(vEntry.id, false);
        renderLibrary();
      } catch (error) {
        toast(error.message || 'Could not unpin secret.', 'error');
      }
    }, 'is-active');

    if (vEntry.locked) {
      const unlockBtn = button('Unlock to view', async () => {
        const ok = await window.RememberVault?.promptUnlock?.(
          'Unlock Secure vault',
          'Enter your master passphrase to reveal this pinned secret.'
        );
        if (ok) renderLibrary();
      }, 'btn-primary btn-sm', 'lock');
      footer.append(meta, actions);
      actions.append(unlockBtn, unpinBtn);
    } else {
      const copyBtn = iconButton('copy', 'Copy secret', async () => {
        const full = window.RememberVault?.getEntry?.(vEntry.id);
        if (!full) {
          toast('Unlock Secure vault first.', 'error');
          return;
        }
        await window.RememberVault.copySecret(full.secret || '', 'Secret', true);
      });
      const openBtn = button('View in Vault', async () => {
        const ok = await window.RememberVault?.promptUnlock?.(
          'Confirm master passphrase',
          'Re-enter your master passphrase to view this password in Secure vault.'
        );
        if (ok) navigate('Secure vault');
      }, 'btn-outline-primary btn-sm', 'eye');
      footer.append(meta, actions);
      actions.append(openBtn, copyBtn, unpinBtn);
    }

    card.append(bodyWrap, footer);
    return card;
  }

  function renderLibrary() {
    syncLayoutButtons();
    const active = library.items.filter(entry => entry.state === 'active');
    const pinned = active.filter(entry => entry.pinned);
    const pinnedVault = window.RememberVault?.getPinnedSummaries?.() || [];
    const totalPinned = pinned.length + pinnedVault.length;
    const archived = library.items.filter(entry => entry.state === 'archived');
    const trashed = library.items.filter(entry => entry.state === 'trash');
    const upcoming = active.flatMap(entry => dates(entry).map(block => ({ entry, block })))
      .sort((a, b) => a.block.body.localeCompare(b.block.body));

    const counts = {
      'All items': active.length,
      Pinned: totalPinned,
      Upcoming: upcoming.length,
      Collections: library.collections.length,
      Archived: archived.length,
      Trash: trashed.length
    };

    const nav = byId('nav');
    const makeNavBtn = ({ key, icon }) => {
      const activeBtn = key === view && !collection;
      const btn = node('button', '', `remember-nav-btn ${activeBtn ? 'is-active' : ''}`);
      btn.type = 'button';
      if (activeBtn) btn.setAttribute('aria-current', 'page');
      btn.title = key;
      btn.append(svg(icon), node('span', key, 'remember-nav-label'));
      if (key === 'Secure vault' && window.RememberVault?.isUnlocked?.()) {
        const dot = node('span', '', 'remember-vault-dot');
        dot.title = 'Unlocked';
        btn.append(dot);
      }
      if (counts[key] !== undefined) {
        btn.append(node('span', String(counts[key]), `remember-nav-count ${counts[key] === 0 ? 'is-zero' : ''}`));
      }
      btn.addEventListener('click', () => navigate(key));
      return btn;
    };
    nav.replaceChildren(
      ...NAV_PRIMARY.map(makeNavBtn),
      node('span', '', 'remember-nav-divider'),
      ...NAV_SECONDARY.map(makeNavBtn)
    );

    const statDefs = [
      { count: active.length, label: 'Saved items', note: 'Active notes & guides', icon: 'book', cardTone: 'metric-card-blue', iconTone: 'icon-box-blue', target: 'All items' },
      { count: totalPinned, label: 'Pinned', note: 'Quick-access highlights', icon: 'pin', cardTone: 'metric-card-amber', iconTone: 'icon-box-amber', target: 'Pinned' },
      { count: upcoming.length, label: 'Upcoming dates', note: 'Scheduled reminders', icon: 'calendar', cardTone: 'metric-card-green', iconTone: 'icon-box-green', target: 'Upcoming' },
      { count: library.collections.length, label: 'Collections', note: 'Organized folders', icon: 'folder', cardTone: 'metric-card-purple', iconTone: 'icon-box-purple', target: 'Collections' }
    ];
    const statsEl = byId('stats');
    statsEl.hidden = view === 'Secure vault';
    const newHeroBtn = byId('new');
    if (newHeroBtn) newHeroBtn.hidden = view === 'Secure vault';
    statsEl.replaceChildren(...statDefs.map(def => {
      const isSelected = def.target === view && !collection;
      const stat = node('button', '', `metric-card ${def.cardTone} surface remember-metric-btn ${isSelected ? 'is-active' : ''}`);
      stat.type = 'button';
      stat.setAttribute('aria-pressed', String(isSelected));
      stat.addEventListener('click', () => navigate(def.target));
      const top = node('div', '', 'metric-card-top');
      const iconBox = node('div', '', `metric-icon-box ${def.iconTone}`);
      iconBox.append(svg(def.icon));
      top.append(iconBox);
      const body = node('div', '', 'metric-card-body');
      body.append(
        node('span', def.label, 'metric-card-label'),
        node('div', String(def.count), 'metric-card-value'),
        node('div', def.note, 'metric-card-note')
      );
      stat.append(top, body);
      return stat;
    }));

    const banner = byId('view-banner');
    const overview = byId('overview');
    const resultsHeader = byId('results-header');
    const results = byId('results');
    const collections = byId('collections');
    const toolbar = document.querySelector('.remember-toolbar');
    banner.replaceChildren();
    overview.replaceChildren();
    resultsHeader.replaceChildren();
    resultsHeader.hidden = true;
    results.replaceChildren();
    collections.replaceChildren();
    collections.hidden = view !== 'Collections' || Boolean(collection);
    if (toolbar) toolbar.hidden = !collections.hidden || view === 'Secure vault';
    const activeFilters = byId('active-filters');
    if (activeFilters) {
      activeFilters.replaceChildren();
      const qVal = search.value.trim();
      const typeVal = byId('filter').value;
      if (!toolbar?.hidden && (qVal || typeVal)) {
        activeFilters.hidden = false;
        const rawTokens = qVal ? (qVal.match(/(?:[^\s"]+|"[^"]*")+/g) || []) : [];
        const operatorTokens = rawTokens.filter(t => /^(type|tag|collection|is):/i.test(t));
        const plainTokens = rawTokens.filter(t => !/^(type|tag|collection|is):/i.test(t));
        const removeToken = tokenToRemove => {
          const next = rawTokens.filter(t => t !== tokenToRemove).join(' ');
          search.value = next;
          searchClear.hidden = !next;
          resultLimit = 48;
          renderLibrary();
          refreshSearch();
        };
        if (plainTokens.length) {
          const plainStr = plainTokens.join(' ');
          const chip = node('button', `Search: "${plainStr}" ×`, 'remember-filter-chip');
          chip.type = 'button';
          chip.addEventListener('click', () => {
            const next = operatorTokens.join(' ');
            search.value = next;
            searchClear.hidden = !next;
            resultLimit = 48;
            renderLibrary();
            refreshSearch();
          });
          activeFilters.append(chip);
        }
        for (const tok of operatorTokens) {
          const chip = node('button', `${tok} ×`, 'remember-filter-chip');
          chip.type = 'button';
          chip.addEventListener('click', () => removeToken(tok));
          activeFilters.append(chip);
        }
        if (typeVal) {
          const chip = node('button', `Type: ${types[typeVal] || typeVal} ×`, 'remember-filter-chip');
          chip.type = 'button';
          chip.addEventListener('click', () => {
            byId('filter').value = '';
            renderLibrary();
          });
          activeFilters.append(chip);
        }
        if (activeFilters.childElementCount > 1) {
          const clearAll = node('button', 'Clear all', 'remember-filter-chip is-clear');
          clearAll.type = 'button';
          clearAll.addEventListener('click', () => {
            search.value = '';
            searchClear.hidden = true;
            byId('filter').value = '';
            resultLimit = 48;
            renderLibrary();
            refreshSearch();
          });
          activeFilters.append(clearAll);
        }
      } else {
        activeFilters.hidden = true;
      }
    }
    results.classList.toggle('is-list', listView);

    // Collection banner
    if (collection) {
      const b = node('div', '', 'remember-view-banner');
      const info = node('div', '', 'remember-view-banner-info');
      const iconBox = node('span', '', 'remember-collection-icon');
      iconBox.append(svg('folder'));
      const text = node('div');
      const collCount = active.filter(e => e.collection === collection).length;
      text.append(node('h2', collection), node('p', `${collCount} saved item${collCount === 1 ? '' : 's'} in this collection`));
      info.append(iconBox, text);
      const btns = node('div', '', 'remember-actions');
      btns.append(
        button('New item', () => open(null), 'btn-primary', 'plus'),
        button('All collections', () => navigate('Collections'), 'btn-outline-secondary', 'arrow-left'),
        button('Rename', () => openCollectionModal(collection), 'btn-outline-secondary', 'edit'),
        button('Delete', async () => {
          const ok = await confirmAction({
            title: `Delete "${collection}"?`,
            message: 'Items in this collection will be kept and moved to "No collection".',
            confirmLabel: 'Delete collection',
            danger: true
          });
          if (!ok) return;
          try {
            await request('collections/delete', { name: collection });
            await loadLibrary();
            toast(`Deleted "${collection}"`, 'success');
            navigate('Collections');
          } catch (error) {
            toast(error.message, 'error');
          }
        }, 'btn-outline-danger', 'trash')
      );
      b.append(info, btns);
      banner.append(b);
    }

    // Trash banner
    if (view === 'Trash' && trashed.length > 0) {
      const b = node('div', '', 'remember-view-banner is-danger');
      const info = node('div', '', 'remember-view-banner-info');
      const text = node('div');
      text.append(node('h2', 'Trash'), node('p', `${trashed.length} item${trashed.length === 1 ? '' : 's'} in Trash. Restore or permanently delete them.`));
      info.append(text);
      const emptyBtn = button('Empty Trash', async () => {
        const ok = await confirmAction({
          title: 'Empty Trash?',
          message: `Permanently delete all ${trashed.length} item${trashed.length === 1 ? '' : 's'} in Trash? This cannot be undone.`,
          confirmLabel: 'Empty Trash',
          danger: true
        });
        if (!ok) return;
        try {
          await request('trash/empty', { items: trashed.map(({ id, revision }) => ({ id, revision })) });
          await loadLibrary();
          toast('Trash emptied', 'success');
          renderLibrary();
        } catch (error) {
          toast(error.message, 'error');
        }
      }, 'btn-danger', 'trash');
      b.append(info, emptyBtn);
      banner.append(b);
    }

    // Collections directory view
    if (!collections.hidden) {
      const formWrap = node('div', '', 'remember-collection-create-wrap');
      const form = node('form', '', 'remember-collection-create');
      form.noValidate = true;
      const nameInput = node('input', '', 'form-control form-control-sm');
      nameInput.type = 'text';
      nameInput.placeholder = 'New collection name (e.g. Runbooks, Architecture, Personal)…';
      nameInput.setAttribute('aria-label', 'Collection name');
      nameInput.maxLength = 80;
      const createBtn = node('button', '', 'btn btn-primary btn-sm');
      createBtn.type = 'submit';
      createBtn.append(svg('plus'), node('span', 'Create collection'));
      const errorMsg = node('p', '', 'small text-danger mt-2 mb-0 px-1');
      errorMsg.setAttribute('role', 'alert');
      errorMsg.hidden = true;
      const nameWrap = node('div', '', 'remember-input-wrap');
      nameWrap.append(svg('folder', 'remember-input-icon'), nameInput);
      form.append(nameWrap, createBtn);
      form.addEventListener('submit', async event => {
        event.preventDefault();
        errorMsg.hidden = true;
        errorMsg.textContent = '';
        const value = nameInput.value.trim();
        if (!value) {
          errorMsg.textContent = 'Enter a collection name.';
          errorMsg.hidden = false;
          nameInput.focus();
          return;
        }
        createBtn.disabled = true;
        try {
          await request('collections', { name: value });
          if (!library.collections.includes(value)) library.collections.push(value);
          library.collections.sort((a, b) => a.localeCompare(b));
          toast(`Created "${value}"`, 'success');
          renderLibrary();
        } catch (error) {
          errorMsg.textContent = error.message || 'Could not create collection.';
          errorMsg.hidden = false;
          toast(errorMsg.textContent, 'error');
          createBtn.disabled = false;
          nameInput.focus();
        }
      });
      nameInput.addEventListener('input', () => {
        if (!errorMsg.hidden) errorMsg.hidden = true;
      });
      formWrap.append(form, errorMsg);
      collections.append(formWrap);

      if (!library.collections.length) {
        collections.append(renderEmptyState('folder', 'is-purple', 'No collections yet',
          'Use the field above to create your first collection and organize related items.'));
        return;
      }

      const grid = node('div', '', 'remember-grid remember-collection-grid');
      for (const name of library.collections) {
        const members = active.filter(entry => entry.collection === name);
        const count = members.length;
        const procCount = members.filter(m => m.blocks?.some(b => b.type === 'procedure')).length;
        const activeProcCount = members.filter(m => activeRunFor(m.id)).length;
        const latestUpdated = members.map(m => m.updatedAt).filter(Boolean).sort().pop();

        const card = node('article', '', 'remember-card is-rich remember-collection-stack-card');
        card.addEventListener('click', event => {
          if (event.target.closest('button')) return;
          navigate('Collections', name);
        });

        const topRow = node('div', '', 'remember-card-eyebrow-row');
        const eyebrow = node('span', '', 'remember-card-eyebrow is-purple');
        eyebrow.append(svg('folder'), node('span', 'Collection Stack'));
        const acts = node('div', '', 'remember-card-actions is-hover-reveal');
        acts.append(
          iconButton('edit', `Rename ${name}`, () => openCollectionModal(name)),
          iconButton('trash', `Delete ${name}`, async () => {
            const ok = await confirmAction({
              title: `Delete "${name}"?`,
              message: `Items inside "${name}" will be kept and moved to "No collection".`,
              confirmLabel: 'Delete',
              danger: true
            });
            if (!ok) return;
            try {
              await request('collections/delete', { name });
              await loadLibrary();
              toast(`Deleted "${name}"`, 'success');
              renderLibrary();
            } catch (error) {
              toast(error.message, 'error');
            }
          }, 'is-danger')
        );
        topRow.append(eyebrow, acts);

        const titleBtn = node('button', name, 'remember-card-title remember-card-title-btn');
        titleBtn.type = 'button';
        titleBtn.addEventListener('click', event => {
          event.stopPropagation();
          navigate('Collections', name);
        });

        const summaryParts = [`${count} item${count === 1 ? '' : 's'}`];
        if (activeProcCount > 0) summaryParts.push(`${activeProcCount} active runbook${activeProcCount === 1 ? '' : 's'}`);
        else if (procCount > 0) summaryParts.push(`${procCount} procedure${procCount === 1 ? '' : 's'}`);
        const summary = node('p', summaryParts.join(' · '), 'remember-card-desc');

        const stack = node('div', '', 'remember-stack-preview');
        const previewMembers = members.slice(0, 3);
        if (previewMembers.length === 0) {
          stack.append(node('div', 'Empty collection — click to add items', 'remember-stack-empty'));
        } else {
          previewMembers.forEach((m, idx) => {
            const mKind = classifyCardKind(m);
            const iconName = mKind === 'procedure' ? 'play' : mKind === 'checklist' ? 'check-square'
              : mKind === 'code' ? 'code' : mKind === 'date' ? 'calendar' : 'file-text';
            const sheet = node('div', '', `remember-stack-sheet is-depth-${idx}`);
            sheet.append(svg(iconName), node('span', m.title));
            stack.append(sheet);
          });
        }

        const footer = node('div', '', 'remember-card-footer is-rich');
        const pills = node('div', '', 'remember-card-pills');
        const slug = name.toLowerCase().replace(/\s+/g, '-');
        pills.append(node('span', `#${slug}`, 'remember-pill is-collection'));
        const tagSet = new Set();
        for (const m of members) {
          (m.tags || '').split(',').map(t => t.trim()).filter(Boolean).forEach(t => tagSet.add(t));
        }
        [...tagSet].slice(0, 2).forEach(tag => pills.append(node('span', `#${tag}`, 'remember-pill is-tag')));
        pills.append(node('span', `${count} item${count === 1 ? '' : 's'}`, 'remember-pill is-muted'));
        footer.append(pills, node('span', latestUpdated ? relativeTime(latestUpdated) : 'Empty', 'remember-card-meta'));

        card.append(topRow, titleBtn, summary, stack, footer);
        grid.append(card);
      }
      collections.append(grid);
      return;
    }

    // Secure vault view
    if (view === 'Secure vault') {
      if (window.RememberVault) {
        window.RememberVault.render(results, {
          request,
          svg,
          toast,
          confirmAction,
          iconButton,
          csrfToken,
          baseUrl: root.dataset.url,
          previewFile,
          closeFilePreview,
          getCollections: () => [...(library?.collections || [])],
          getItems: () => (library?.items || [])
            .filter(entry => entry.state !== 'trash')
            .map(entry => ({ id: entry.id, title: entry.title || 'Untitled item', collection: entry.collection || '' }))
            .sort((a, b) => a.title.localeCompare(b.title)),
          openItem: itemId => {
            const target = library?.items?.find(entry => entry.id === itemId);
            if (target) open(target);
          }
        });
      } else {
        results.append(renderEmptyState('lock', 'is-slate', 'Secure vault unavailable',
          'Reload the page to initialize client-side encryption.',
          button('Back to All items', () => navigate('All items'), 'btn-primary', 'arrow-left')));
      }
      return;
    }

    // Upcoming dates view
    if (view === 'Upcoming') {
      const filteredUpcoming = upcoming.filter(({ entry }) => match(entry));
      if (!filteredUpcoming.length) {
        results.append(renderEmptyState('calendar', 'is-green', 'No upcoming dates',
          'Add a Date block to any item to track important deadlines, renewals, and reminders here.'));
        return;
      }
      results.classList.remove('is-list');
      for (const { entry, block } of filteredUpcoming) {
        const cal = calendarMonthDay(block.body);
        const countdown = daysUntilLabel(block.body);
        const card = node('article', '', 'remember-card is-rich is-kind-date remember-card-clickable');
        card.addEventListener('click', event => {
          if (event.target.closest('button')) return;
          open(entry, block.id);
        });
        const bodyWrap = node('div', '', 'remember-card-body-rich');
        bodyWrap.append(buildCardEyebrow('calendar', 'Upcoming Event', countdown.text === 'Today' ? 'Today' : '', countdown.text === 'Today' ? 'warning' : 'purple'));

        const dateBox = node('div', '', 'remember-card-event-box');
        const tile = node('div', '', `remember-cal-tile ${countdown.tone}`);
        tile.append(node('span', cal.month, 'remember-cal-month'), node('span', cal.day, 'remember-cal-day'));
        const info = node('div', '', 'remember-cal-info');
        const timePart = block.remindAt ? ` · ${new Date(block.remindAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}` : '';
        info.append(
          node('strong', `${cal.full.toUpperCase()}${timePart}`, 'remember-cal-date'),
          node('span', countdown.text || 'Scheduled', `remember-cal-countdown ${countdown.tone}`)
        );
        dateBox.append(tile, info);
        bodyWrap.append(dateBox);

        const titleBtn = node('button', block.title || entry.title, 'remember-card-title remember-card-title-btn');
        titleBtn.type = 'button';
        titleBtn.addEventListener('click', event => {
          event.stopPropagation();
          open(entry, block.id);
        });
        bodyWrap.append(titleBtn, node('p', entry.description || `From: ${entry.title}`, 'remember-card-desc'));

        const footer = node('div', '', 'remember-card-footer is-rich');
        footer.append(buildCardTagPills(entry, { includeCollection: true, maxTags: 2 }),
          node('span', relativeTime(entry.updatedAt), 'remember-card-meta'));
        card.append(bodyWrap, footer);
        results.append(card);
      }
      return;
    }

    // Standard item list/grid views
    let entries = view === 'Archived' ? archived
      : view === 'Trash' ? trashed : active;
    if (view === 'Pinned') entries = pinned;
    if (collection) entries = entries.filter(entry => entry.collection === collection);

    const sort = byId('sort').value;
    entries = entries.filter(match).sort((a, b) => {
      if (sort === 'title') return (a.title || '').localeCompare(b.title || '');
      if (sort === 'titleDesc') return (b.title || '').localeCompare(a.title || '');
      if (sort === 'blocks') return (b.blocks?.length || 0) - (a.blocks?.length || 0);
      return String(b[sort] || '').localeCompare(String(a[sort] || ''));
    });

    if (view === 'All items' && !search.value.trim() && !byId('filter').value && !collection && totalPinned > 0) {
      const secHeader = node('div', '', 'remember-section-header');
      const secTitle = node('h2', '', 'remember-section-title');
      secTitle.append(svg('pin'), node('span', 'Pinned highlights'));
      secHeader.append(secTitle, node('span', `${totalPinned}`, 'remember-section-count'));
      const grid = node('div', '', 'remember-grid remember-bento-grid');
      const pinnedCards = [
        ...pinned.map(p => buildItemCard(p, null, { forceRich: true, spanWide: true })),
        ...pinnedVault.map(v => buildPinnedVaultCard(v))
      ];
      for (const cardEl of pinnedCards.slice(0, 6)) {
        grid.append(cardEl);
      }
      overview.append(secHeader, grid);
    }

    if (!collection) {
      resultsHeader.hidden = false;
      const hTitle = node('h2', '', 'remember-section-title');
      hTitle.append(svg(NAV_PRIMARY.concat(NAV_SECONDARY).find(n => n.key === view)?.icon || 'book'),
        node('span', view));
      resultsHeader.append(hTitle, node('span', `${view === 'Pinned' ? entries.length + pinnedVault.length : entries.length}`, 'remember-section-count'));
    }

    const terms = searchTerms().filter(term => !/^(collection|tag|is):/.test(term));
    if (view === 'Pinned' && pinnedVault.length > 0 && !search.value.trim() && !byId('filter').value) {
      for (const vEntry of pinnedVault) {
        results.append(buildPinnedVaultCard(vEntry));
      }
    }
    for (const entry of entries.slice(0, resultLimit)) {
      const matched = entry.blocks.find(block => terms.some(term => blockMatches(block, term)));
      results.append(buildItemCard(entry, matched));
    }

    if (entries.length > resultLimit) {
      results.append(button('Show more items', () => {
        resultLimit += 48;
        renderLibrary();
      }, 'btn-outline-primary'));
    }

    if (!entries.length && !(view === 'Pinned' && pinnedVault.length > 0)) {
      const hasFilters = Boolean(search.value.trim() || byId('filter').value);
      if (hasFilters) {
        results.append(renderEmptyState('search', 'is-amber', 'No matching items',
          'Try adjusting your search query or clearing the block type filter.',
          button('Clear filters', () => {
            search.value = '';
            searchClear.hidden = true;
            byId('filter').value = '';
            resultLimit = 48;
            renderLibrary();
            refreshSearch();
          }, 'btn-primary')));
      } else {
        const msg = collection ? `No items in "${collection}" yet.` : `No items in ${view.toLowerCase()}.`;
        results.append(renderEmptyState(
          view === 'Trash' ? 'trash' : view === 'Archived' ? 'archive' : 'book',
          view === 'Pinned' ? 'is-amber' : 'is-slate',
          msg,
          view === 'All items' || collection ? 'Create your first item to capture notes, checklists, links, or procedures.' : 'Items will appear here as you organize your library.',
          (view === 'All items' || collection) ? button('New item', () => open(null), 'btn-primary', 'plus') : null
        ));
      }
    }
  }

  async function open(entry, blockId, options = {}) {
    if (item && !await closeEditor()) return;
    const opening = ++editorOpen;
    if (entry) {
      try {
        entry = await readItem(entry);
      } catch (error) {
        toast(error.message, 'error');
        return;
      }
    }
    if (opening !== editorOpen) return;
    item = entry ? structuredClone(entry) : {
      id: crypto.randomUUID(), title: 'Untitled item', description: '', collection: collection || null,
      tags: '', state: 'active', pinned: view === 'Pinned', sourceTaskId: null, linkedTaskIds: [], revision: -1,
      blocks: view === 'Upcoming' ? [{
        id: crypto.randomUUID(), parentId: null, type: 'date', title: 'Upcoming date', body: today(),
        optionalStep: false, requiredStepId: null, remindAt: null
      }] : []
    };
    undo = [];
    redo = [];
    collapsed = new Set();
    editorMode = entry ? 'view' : 'edit';
    dirty = false;
    saveConflict = false;
    byId('library').hidden = true;
    editor.hidden = false;
    renderEditor();
    loadAttachments(item.id);
    status(entry ? '' : 'Ready to edit', 'saved');
    if (options.openRuns) {
      const proc = item.blocks.find(b => b.id === options.openRuns && b.type === 'procedure');
      if (proc) showRuns(proc);
    } else if (blockId) {
      const block = document.getElementById(`remember-block-${blockId}`);
      if (block) {
        if ('open' in block) block.open = true;
        block.scrollIntoView({ block: 'center', behavior: 'smooth' });
        if (editorMode === 'edit') block.querySelector('summary')?.focus();
      }
    } else if (editorMode === 'edit') {
      const titleInput = editor.querySelector('.remember-editor-title-input');
      titleInput?.focus();
      if (!entry) titleInput?.select();
    }
  }

  function snapshot() {
    const { revision, ...editable } = item;
    return structuredClone(editable);
  }

  function checkpoint() {
    undo.push(snapshot());
    if (undo.length > 50) undo.shift();
    redo.length = 0;
    syncHistoryButtons();
  }

  function restore(from, to) {
    if (!from.length) return;
    to.push(snapshot());
    item = { ...from.pop(), revision: item.revision };
    changed();
    renderEditorPreserveScroll();
  }

  function syncHistoryButtons() {
    const undoBtn = byId('undo');
    const redoBtn = byId('redo');
    if (undoBtn) undoBtn.disabled = !undo.length;
    if (redoBtn) redoBtn.disabled = !redo.length;
  }

  function changed() {
    dirty = true;
    status('Unsaved changes…', 'dirty');
    clearTimeout(timer);
    timer = setTimeout(save, 650);
  }

  async function save() {
    if (inFlight) await inFlight;
    if (!item || !dirty) return true;
    if (saveConflict) return false;
    const linkedIds = getLinkedTaskIds(item);
    if (linkedIds.some(id => !/^[1-9]\d{0,18}$/.test(id))) {
      status('Enter a valid linked task ID.', 'error');
      return false;
    }
    setLinkedTaskIds(item, linkedIds);
    if (!item.title.trim()) {
      status('Give this item a title to save it.', 'error');
      return false;
    }
    const invalidBlock = item.blocks.find(b => {
      if (!b.body || !b.body.trim()) return false;
      if (b.type === 'date') return !/^\d{4}-\d{2}-\d{2}$/.test(b.body.trim());
      if (b.type === 'link') {
        try {
          const u = new URL(b.body.trim());
          return (u.protocol !== 'http:' && u.protocol !== 'https:') || !u.hostname;
        } catch { return true; }
      }
      return false;
    });
    if (invalidBlock) {
      status(invalidBlock.type === 'link' ? 'Finish entering a valid HTTP/HTTPS link to save.' : 'Finish entering a valid date to save.', 'dirty');
      return false;
    }
    clearTimeout(timer);
    dirty = false;
    const current = { ...snapshot(), title: item.title.trim(), revision: item.revision };
    status('Saving…', 'saving');
    inFlight = request('items', current).then(result => {
      item.revision = result.revision;
      libraryLoad++;
      const now = new Date().toISOString();
      const saved = { ...current, revision: result.revision, updatedAt: now };
      saved.createdAt ||= now;
      const index = library.items.findIndex(entry => entry.id === saved.id);
      if (index < 0) library.items.unshift(saved);
      else library.items[index] = saved;
      if (!dirty) {
        const t = new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
        status(`All changes saved · ${t}`, 'saved');
      }
      return true;
    }).catch(error => {
      dirty = true;
      if (error.status === 409) {
        saveConflict = true;
        renderEditorPreserveScroll();
        const banner = editor.querySelector('.remember-conflict-banner');
        banner?.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
        toast('This item changed in another window. Review options at the top.', 'error', { announce: false });
      }
      status(`Could not save: ${error.message}`, 'error');
      return false;
    });
    const success = await inFlight;
    inFlight = null;
    return success;
  }

  async function closeEditor() {
    if (!await save() || dirty) {
      if (item && !saveConflict) {
        if (!item.title.trim()) {
          const titleInput = editor.querySelector('.remember-editor-title-input');
          titleInput?.classList.add('is-invalid');
          titleInput?.focus();
          const discard = await confirmAction({
            title: 'Discard draft?',
            message: 'This item cannot be saved without a title. Discard your unsaved draft?',
            confirmLabel: 'Discard draft',
            danger: true
          });
          if (discard) {
            clearTimeout(timer);
            dirty = false;
            item = null;
            editor.hidden = true;
            byId('library').hidden = false;
            status('');
            renderLibrary();
            return true;
          }
        } else {
          const invalidEl = editor.querySelector('.is-invalid');
          invalidEl?.focus();
          toast('Fix highlighted fields before closing.', 'error');
        }
      }
      return false;
    }
    clearTimeout(timer);
    item = null;
    editor.hidden = true;
    byId('library').hidden = false;
    status('');
    renderLibrary();
    return true;
  }

  function field(label, target, property, { type = 'text', length, choices, className = '', placeholder = '', icon = '', hint = '' } = {}) {
    const wrapper = node('label', '', 'd-block');
    if (label) {
      const labelEl = node('span', '', 'remember-field-label');
      if (icon && type === 'textarea') labelEl.append(svg(icon));
      labelEl.append(document.createTextNode(label));
      wrapper.append(labelEl);
    }
    const input = node(choices ? 'select' : type === 'textarea' ? 'textarea' : 'input', '',
      `${choices ? 'form-select' : 'form-control'} ${className}`.trim());
    if (choices) {
      for (const [value, name] of choices) input.add(new Option(name, value));
    } else if (type === 'textarea') {
      input.rows = 3;
    } else {
      input.type = type;
    }
    if (length) input.maxLength = length;
    if (placeholder) input.placeholder = placeholder;
    input.value = target[property] ?? '';
    let editing = false;
    input.addEventListener('blur', () => { editing = false; });
    input.addEventListener('input', () => {
      if (!editing) checkpoint();
      editing = !choices;
      target[property] = ((choices || property === 'sourceTaskId') && !input.value.trim()) ? null : input.value;
      changed();
    });
    if (icon && type !== 'textarea') {
      const inputWrap = node('div', '', 'remember-input-wrap');
      inputWrap.append(svg(icon, 'remember-input-icon'), input);
      wrapper.append(inputWrap);
    } else {
      wrapper.append(input);
    }
    if (hint) wrapper.append(node('small', hint, 'remember-field-hint'));
    return wrapper;
  }

  function allowed(parent, type) {
    if (!parent || parent.type === 'section') return type !== 'step';
    if (parent.type === 'procedure') return type === 'step';
    return type !== 'procedure';
  }

  function children(parentId) {
    return item.blocks.filter(block => block.parentId === parentId);
  }

  function subtree(block) {
    return [block, ...children(block.id).flatMap(subtree)];
  }

  function flatten(parentId = null) {
    return children(parentId).flatMap(subtree);
  }

  function move(block, offset) {
    const siblings = children(block.parentId);
    const adjacent = siblings[siblings.indexOf(block) + offset];
    if (!adjacent) return;
    reorder(block, adjacent, offset > 0);
  }

  function reorder(block, adjacent, after = false) {
    if (block === adjacent || block.parentId !== adjacent.parentId) return;
    const previous = item.blocks;
    const reordered = [...item.blocks];
    reordered.splice(reordered.indexOf(block), 1);
    reordered.splice(reordered.indexOf(adjacent) + Number(after), 0, block);
    item.blocks = reordered;
    const flattened = flatten();
    const positions = new Map(flattened.map((entry, index) => [entry.id, index]));
    if (flattened.some((entry, index) => entry.requiredStepId && positions.get(entry.requiredStepId) >= index)) {
      item.blocks = previous;
      toast('Keep each prerequisite before the step that requires it.', 'error');
      return;
    }
    item.blocks = previous;
    checkpoint();
    item.blocks = flattened;
    changed();
    renderEditorPreserveScroll();
  }

  function duplicate(block) {
    if (item.blocks.length + subtree(block).length > 500) {
      toast('Block limit reached (500).', 'error');
      return;
    }
    checkpoint();
    const ids = new Map();
    const copies = subtree(block).map(entry => {
      const id = crypto.randomUUID();
      ids.set(entry.id, id);
      return { ...entry, id, parentId: ids.get(entry.parentId) ?? entry.parentId,
        requiredStepId: ids.get(entry.requiredStepId) ?? entry.requiredStepId, remindAt: null };
    });
    const index = item.blocks.indexOf(subtree(block).at(-1));
    item.blocks.splice(index + 1, 0, ...copies);
    changed();
    renderEditorPreserveScroll();
    toast('Block duplicated', 'success');
  }

  function showPicker(parent, after) {
    let depth = 0;
    let current = parent;
    while (current) {
      depth++;
      current = item.blocks.find(block => block.id === current.parentId);
    }
    if (depth >= 8 || item.blocks.length >= 500) {
      toast('Maximum block or nesting limit reached.', 'error');
      return;
    }
    insertion = { parent, after };
    const opener = document.activeElement;
    byId('picker-search').value = '';
    renderPicker();
    if (!picker.open) {
      picker.addEventListener('close', () => {
        if (opener?.isConnected && opener.focus) opener.focus();
      }, { once: true });
      picker.showModal();
    }
    byId('picker-search').focus();
  }

  const PICKER_GROUPS = [
    ['Content', ['text', 'checklist', 'fields', 'password', 'code', 'warning', 'table', 'number']],
    ['Reference', ['date', 'link', 'file', 'contact', 'location']],
    ['Structure', ['section', 'procedure', 'step', 'divider']]
  ];

  function renderPicker() {
    const query = byId('picker-search').value.trim().toLowerCase().replace(/^\//, '');
    const container = byId('picker-options');
    container.replaceChildren();
    let total = 0;
    for (const [groupName, keys] of PICKER_GROUPS) {
      const items = keys
        .filter(type => BLOCK_META[type] && allowed(insertion.parent, type))
        .map(type => [type, BLOCK_META[type]])
        .filter(([, meta]) => meta.label.toLowerCase().includes(query) || meta.desc.toLowerCase().includes(query));
      if (!items.length) continue;
      total += items.length;
      if (!query) {
        const label = node('p', groupName, 'remember-picker-group-label');
        container.append(label);
      }
      for (const [type, meta] of items) {
        const btn = node('button', '', 'remember-picker-item');
        btn.type = 'button';
        const iconBox = node('span', '', 'remember-picker-icon');
        iconBox.style.setProperty('--picker-accent', meta.color);
        iconBox.append(svg(meta.icon));
        const text = node('span');
        text.append(node('strong', meta.label), node('small', meta.desc));
        btn.append(iconBox, text);
        btn.addEventListener('click', () => addBlock(type));
        container.append(btn);
      }
    }
    if (!total) {
      const empty = node('p', 'No matching block types.', 'text-muted small mb-0');
      empty.style.gridColumn = '1 / -1';
      container.append(empty);
    }
  }

  function addBlock(type) {
    const { parent, after } = insertion;
    const block = {
      id: crypto.randomUUID(),
      parentId: parent?.id ?? null,
      type,
      title: '',
      body: '',
      optionalStep: false,
      requiredStepId: null,
      remindAt: null
    };
    checkpoint();
    if (after) item.blocks.splice(item.blocks.indexOf(subtree(after).at(-1)) + 1, 0, block);
    else if (after === null) item.blocks.unshift(block);
    else item.blocks.push(block);
    item.blocks = flatten();
    picker.close();
    changed();
    renderEditorPreserveScroll();
    const el = document.getElementById(`remember-block-${block.id}`);
    el?.scrollIntoView({ block: 'center', behavior: 'smooth' });
    el?.querySelector('input, textarea')?.focus();
  }

  async function showRuns(procedure) {
    const itemId = item.id;
    const procedureId = procedure.id;
    const linkedIds = getLinkedTaskIds(item);
    let taskId = linkedIds[0] || null;
    let notesGuard = async () => true;
    const cancelRun = async event => {
      event.preventDefault();
      if (await notesGuard()) runDialog.close();
    };
    const path = `runs?itemId=${itemId}&procedureId=${procedureId}`;

    function setHeader(title, subtitle) {
      const header = node('div', '', 'remember-dialog-header');
      const heading = node('div', '', 'focus-dialog-heading');
      const iconBox = node('span', '', 'focus-dialog-icon remember-icon-blue');
      iconBox.append(svg('play'));
      const copy = node('div');
      const h2 = node('h2', title, 'remember-dialog-title');
      h2.id = 'remember-run-title';
      copy.append(h2);
      if (subtitle) copy.append(node('p', subtitle, 'remember-dialog-subtitle'));
      heading.append(iconBox, copy);
      const closeBtn = node('button', '', 'icon-button remember-dialog-close');
      closeBtn.type = 'button';
      closeBtn.setAttribute('aria-label', 'Close');
      closeBtn.append(svg('close'));
      closeBtn.addEventListener('click', cancelRun);
      header.append(heading, closeBtn);
      return header;
    }

    async function history() {
      if (!await notesGuard()) return;
      notesGuard = async () => true;
      runNotesDirty = false;
      const body = node('div', '', 'remember-dialog-body');
      const message = node('p', '', 'small text-muted mt-2 mb-0');
      message.setAttribute('role', 'status');
      const start = button('Start new run', async () => {
        const hasActiveRun = Boolean(runDialog.querySelector('[data-run-active="true"]'));
        if (hasActiveRun) {
          const ok = await confirmAction({
            title: 'Start another run?',
            message: 'There is already an in-progress run for this procedure. Start a new run anyway?',
            confirmLabel: 'Start new run',
            danger: false
          });
          if (!ok) return;
        }
        start.disabled = true;
        try {
          const created = await request('runs/start', { itemId, procedureId });
          const records = await request(path);
          const found = records.find(r => r.id === created.id);
          if (found) showRun(found);
          else history();
        } catch (error) {
          message.textContent = error.message;
          start.disabled = false;
        }
      }, 'btn-primary', 'play');
      body.append(start, message);
      runDialog.replaceChildren(setHeader(procedure.title || 'Procedure runs', 'Run this procedure step-by-step with a saved snapshot.'), body);
      try {
        const runs = await request(path);
        if (!runs.length) {
          message.textContent = 'No previous runs yet. Start your first run above.';
          return;
        }
        const list = node('div', '', 'mt-3');
        for (const run of runs) {
          const steps = run.snapshot.blocks.filter(b => b.type === 'step').length;
          const pct = steps ? Math.round((run.completedSteps / steps) * 100) : 0;
          const card = node('div', '', 'remember-run-card');
          if (!run.finishedAt) card.dataset.runActive = 'true';
          const info = node('div', '', 'flex-grow-1');
          const badge = node('span', run.finishedAt ? 'Completed' : 'In progress',
            `remember-badge ${run.finishedAt ? 'remember-badge-date' : 'remember-badge-proc'}`);
          const meta = node('div', `${formatDateTime(run.startedAt)} · ${run.completedSteps} / ${steps} steps (${pct}%)`, 'small text-muted mt-1');
          const miniTrack = node('div', '', 'remember-run-progress-track remember-run-mini-track');
          const miniFill = node('div', '', 'remember-run-progress-fill');
          miniFill.style.width = `${pct}%`;
          miniTrack.append(miniFill);
          info.append(badge, meta, miniTrack);
          const acts = node('div', '', 'remember-actions');
          acts.append(
            button(run.finishedAt ? 'View' : 'Resume', () => showRun(run), run.finishedAt ? 'btn-outline-secondary' : 'btn-primary'),
            iconButton('trash', 'Delete run', async () => {
              const ok = await confirmAction({
                title: 'Delete procedure run?',
                message: 'This run record and its notes will be permanently removed.',
                confirmLabel: 'Delete',
                danger: true
              });
              if (!ok) return;
              try {
                await request('runs/delete', { id: run.id });
                toast('Run deleted', 'success');
                history();
              } catch (error) {
                toast(error.message, 'error');
              }
            }, 'is-danger')
          );
          card.append(info, acts);
          list.append(card);
        }
        body.append(list);
      } catch (error) {
        message.textContent = error.message;
      }
    }

    function showRun(run) {
      const blocks = run.snapshot.blocks;
      const steps = blocks.filter(b => b.type === 'step');
      const total = steps.length;
      const skipped = new Set(run.skippedSteps || []);
      const pct = total ? Math.round((run.completedSteps / total) * 100) : 0;
      const body = node('div', '', 'remember-dialog-body');

      const progWrap = node('div', '', 'remember-run-progress-wrap');
      const progLabel = node('div', '', 'd-flex justify-content-between small fw-semibold');
      progLabel.append(node('span', `${run.completedSteps - skipped.size} completed · ${skipped.size} skipped · ${total} total`), node('span', `${pct}%`));
      const track = node('div', '', 'remember-run-progress-track');
      const fill = node('div', '', 'remember-run-progress-fill');
      fill.style.width = `${pct}%`;
      track.append(fill);
      progWrap.append(progLabel, track);
      body.append(progWrap);

      for (const [index, step] of steps.entries()) {
        const done = index < run.completedSteps;
        const section = node('details', '', `remember-run-step ${done ? 'is-done' : ''}`);
        section.open = index === run.completedSteps || (done && index === total - 1);
        const sum = node('summary');
        sum.append(svg(done && !skipped.has(step.id) ? 'check-circle' : 'clock'),
          node('span', `${index + 1}. ${step.title || 'Untitled step'}`));
        if (skipped.has(step.id)) sum.append(node('span', 'Skipped', 'remember-badge remember-badge-date is-today ms-auto'));
        else if (step.optionalStep) sum.append(node('span', 'Optional', 'remember-badge remember-badge-tag ms-auto'));
        section.append(sum);
        if (step.body) section.append(node('p', step.body, 'remember-run-content mt-2 mb-1'));
        const resources = parentId => {
          for (const resource of blocks.filter(b => b.parentId === parentId && b.type !== 'step')) {
            if (resource.title) section.append(node('strong', resource.title, 'd-block small mt-2'));
            if (resource.type === 'link' && /^https?:\/\//i.test(resource.body)) {
              const link = node('a', resource.body, 'd-block small');
              link.href = resource.body;
              link.target = '_blank';
              link.rel = 'noopener noreferrer';
              section.append(link);
            } else if (resource.type === 'file' && resource.body) {
              const meta = itemAttachments.find(a => a.id === resource.body);
              const link = node('a', meta ? `📎 ${meta.fileName} (${formatBytes(meta.sizeBytes)})` : '📎 Download attached file', 'd-block small');
              link.href = `${root.dataset.url}/attachments/download?id=${encodeURIComponent(resource.body)}`;
              section.append(link);
            } else if (resource.type === 'checklist' && resource.body) {
              const ul = node('ul', '', 'remember-run-checklist');
              for (const line of resource.body.split('\n')) {
                const text = line.replace(/^\[(?:x| )\]\s*/i, '').trim();
                if (!text) continue;
                const li = node('li', `${/^\[x\]/i.test(line) ? '☑' : '☐'} ${text}`);
                if (/^\[x\]/i.test(line)) li.className = 'text-muted text-decoration-line-through';
                ul.append(li);
              }
              section.append(ul);
            } else if (resource.type === 'table' && resource.body) {
              const tbl = node('div', '', 'remember-table-preview mt-1');
              renderTablePreview(resource.body, tbl);
              section.append(tbl);
            } else if (resource.body) {
              section.append(node(resource.type === 'code' ? 'pre' : 'p', resource.body, 'remember-run-content mb-1'));
            }
            resources(resource.id);
          }
        };
        resources(step.id);
        body.append(section);
      }

      const notesLabel = node('label', '', 'd-block mt-3');
      notesLabel.append(node('span', 'Completion notes', 'remember-field-label'));
      const notes = node('textarea', '', 'form-control form-control-sm');
      notes.rows = 3;
      notes.maxLength = 3000;
      notes.value = run.notes || '';
      runNotesDirty = false;
      notes.addEventListener('input', () => { runNotesDirty = notes.value !== (run.notes || ''); });
      notesGuard = () => notes.value === (run.notes || '') ? Promise.resolve(true) : confirmAction({
        title: 'Discard unsaved run notes?',
        message: 'Save your notes before leaving this run to keep them.',
        confirmLabel: 'Discard notes'
      });
      notes.placeholder = 'Record observations, blockers, or results…';
      notesLabel.append(notes);
      const message = node('p', '', 'small text-muted mt-2 mb-0');
      message.setAttribute('role', 'status');

      const actions = node('div', '', 'remember-actions mt-3 justify-content-between');
      const right = node('div', '', 'remember-actions');
      const persist = async (delta, skip = false) => {
        for (const control of actions.querySelectorAll('button')) control.disabled = true;
        notes.disabled = true;
        const completedSteps = Math.max(0, Math.min(total, run.completedSteps + delta));
        try {
          const saved = await request('runs', { id: run.id, revision: run.revision, completedSteps, notes: notes.value, skip });
          Object.assign(run, { revision: saved.revision, completedSteps, notes: notes.value, finishedAt: saved.finishedAt, skippedSteps: saved.skippedSteps });
          showRun(run);
          toast('Progress saved', 'success');
        } catch (error) {
          message.textContent = error.message;
          notes.disabled = false;
          for (const control of actions.querySelectorAll('button')) control.disabled = false;
        }
      };
      actions.append(button('Run history', history, 'btn-outline-secondary', 'arrow-left'));
      actions.append(button('Copy summary', async () => {
        const lines = [
          `${run.snapshot.procedure.title || 'Procedure'} — ${run.completedSteps}/${total} steps (${pct}%)`,
          `Status: ${run.finishedAt ? `Completed ${formatDateTime(run.finishedAt)}` : `In progress (started ${formatDateTime(run.startedAt)})`}`,
          ...steps.map((s, i) => `${i < run.completedSteps ? (skipped.has(s.id) ? '[SKIP]' : '[DONE]') : '[TODO]'} ${i + 1}. ${s.title || 'Untitled step'}`),
          ...(notes.value.trim() ? ['', `Notes: ${notes.value.trim()}`] : [])
        ];
        try {
          await navigator.clipboard.writeText(lines.join('\n'));
          toast('Run summary copied', 'success');
        } catch {
          toast('Clipboard unavailable', 'error');
        }
      }, 'btn-outline-secondary', 'copy'));
      actions.append(iconButton('trash', 'Delete run', async () => {
        const ok = await confirmAction({
          title: 'Delete procedure run?',
          message: 'This run record and its notes will be permanently removed.',
          confirmLabel: 'Delete',
          danger: true
        });
        if (!ok) return;
        try {
          await request('runs/delete', { id: run.id });
          toast('Run deleted', 'success');
          runNotesDirty = false;
          notesGuard = async () => true;
          history();
        } catch (error) {
          toast(error.message, 'error');
        }
      }, 'is-danger'));
      if (linkedIds.length) {
        let selectedTaskId = linkedIds[0];
        if (linkedIds.length > 1) {
          const select = node('select', '', 'form-select form-select-sm remember-run-task-select');
          select.setAttribute('aria-label', 'Choose linked task for focus timer');
          for (const id of linkedIds) {
            const cached = taskNameCache.get(id);
            const opt = node('option', cached ? `#${id} · ${cached}` : `Task #${id}`);
            opt.value = id;
            select.append(opt);
          }
          select.addEventListener('change', () => { selectedTaskId = select.value; });
          actions.append(select);
        }
        const timer = button('Start task focus timer', async () => {
          timer.disabled = true;
          try {
            const response = await fetch(`${root.dataset.tasks}/${selectedTaskId}/timer/start`, {
              method: 'POST', headers: { Accept: 'application/json', 'X-CSRF-TOKEN': csrfToken() }
            });
            if (!response.ok) {
              const error = await response.json().catch(() => ({}));
              throw new Error(error.error || 'Could not start the linked task timer.');
            }
            message.textContent = `Focus timer started on task #${selectedTaskId}.`;
            toast('Task focus timer started', 'success');
          } catch (error) {
            message.textContent = error.message;
            toast(error.message, 'error');
            timer.disabled = false;
          }
        }, 'btn-outline-secondary', 'clock');
        actions.append(timer);
      }
      right.append(button('Save notes', () => persist(0), 'btn-outline-secondary', 'check'));
      if (run.completedSteps > 0) right.append(button('Step back', () => persist(-1), 'btn-outline-secondary', 'undo'));
      if (run.completedSteps < total) {
        const next = steps[run.completedSteps];
        const complete = button('Complete next step', () => persist(1), 'btn-primary', 'check-circle');
        complete.disabled = skipped.has(next.requiredStepId);
        if (complete.disabled) message.textContent = 'Go back and complete the skipped prerequisite before continuing.';
        if (next.optionalStep) right.append(button('Skip optional step', () => persist(1, true)));
        right.append(complete);
      }
      actions.append(right);
      body.append(notesLabel, actions, message);

      runDialog.replaceChildren(
        setHeader(run.snapshot.procedure.title || 'Procedure',
          run.finishedAt ? `Completed ${formatDateTime(run.finishedAt)}` : `Started ${formatDateTime(run.startedAt)}`),
        body
      );
    }

    if (!await save() || dirty) return;
    const runOpener = document.activeElement;
    runDialog.addEventListener('cancel', cancelRun);
    runDialog.addEventListener('close', () => {
      runNotesDirty = false;
      runDialog.removeEventListener('cancel', cancelRun);
      if (runOpener?.isConnected && runOpener.focus) runOpener.focus();
    }, { once: true });
    if (!runDialog.open) runDialog.showModal();
    await history();
  }

  const CODE_LANGS = [
    ['', 'Plain text'],
    ['bash', 'Bash / Shell'],
    ['json', 'JSON'],
    ['sql', 'SQL'],
    ['javascript', 'JavaScript'],
    ['typescript', 'TypeScript'],
    ['java', 'Java'],
    ['python', 'Python'],
    ['html', 'HTML'],
    ['css', 'CSS'],
    ['yaml', 'YAML'],
    ['xml', 'XML']
  ];

  const CODE_LANG_LABEL = Object.fromEntries(CODE_LANGS.filter(([k]) => k).map(([k, v]) => [k, v]));

  function parseFieldsBlock(raw) {
    const text = String(raw || '').trim();
    if (!text) return [];
    try {
      const parsed = JSON.parse(text);
      if (Array.isArray(parsed)) {
        return parsed.map(entry => ({
          name: String(entry?.name ?? ''),
          value: String(entry?.value ?? '')
        }));
      }
    } catch { /* fallback to line parsing */ }
    return text.split(/\r?\n/).filter(line => line.trim()).map(line => {
      const idx = line.indexOf(':');
      if (idx === -1) return { name: line.trim(), value: '' };
      return { name: line.slice(0, idx).trim(), value: line.slice(idx + 1).trim() };
    });
  }

  function serializeFieldsBlock(rows) {
    const cleaned = rows
      .filter(r => (r.name || '').trim() || (r.value || '').trim())
      .map(r => ({ name: String(r.name ?? ''), value: String(r.value ?? '') }));
    return cleaned.length ? JSON.stringify(cleaned) : '';
  }

  function parseContactBlock(raw) {
    const text = String(raw || '');
    if (!text.trim()) return { email: '', phone: '', other: '' };
    let email = '';
    let phone = '';
    const otherLines = [];
    let inOther = false;
    for (const line of text.split(/\r?\n/)) {
      if (!inOther && /^Email:\s*/i.test(line) && !email) {
        email = line.replace(/^Email:\s*/i, '').trim();
      } else if (!inOther && /^Phone:\s*/i.test(line) && !phone) {
        phone = line.replace(/^Phone:\s*/i, '').trim();
      } else if (!inOther && /^Other:\s*/i.test(line)) {
        inOther = true;
        const rest = line.replace(/^Other:\s*/i, '');
        if (rest) otherLines.push(rest);
      } else {
        otherLines.push(line);
      }
    }
    return { email, phone, other: otherLines.join('\n').trim() };
  }

  function serializeContactBlock(email, phone, other) {
    const parts = [];
    if (email.trim()) parts.push(`Email: ${email.trim()}`);
    if (phone.trim()) parts.push(`Phone: ${phone.trim()}`);
    if (other.trim()) parts.push(`Other: ${other.trim()}`);
    return parts.join('\n');
  }

  function parseCodeBlock(raw) {
    const text = String(raw || '');
    const m = text.match(/^```([a-zA-Z0-9_+-]*)\r?\n([\s\S]*?)\r?\n?```$/);
    if (m) return { lang: m[1].toLowerCase(), code: m[2] };
    return { lang: '', code: text };
  }

  function serializeCodeBlock(lang, code) {
    const clean = String(code || '').replace(/\r\n/g, '\n');
    if (!lang) return clean;
    return `\`\`\`${lang}\n${clean}\n\`\`\``;
  }

  function formatCodeText(lang, code) {
    const src = String(code || '').replace(/\r\n/g, '\n');
    if (lang === 'json' || (!lang && /^\s*[{[]/.test(src))) {
      return JSON.stringify(JSON.parse(src), null, 2);
    }
    const lines = src.split('\n').map(l => l.replace(/\s+$/, ''));
    while (lines.length && !lines[0].trim()) lines.shift();
    while (lines.length && !lines[lines.length - 1].trim()) lines.pop();
    if (['javascript', 'typescript', 'java', 'css'].includes(lang)) {
      let depth = 0;
      return lines.map(line => {
        const trimmed = line.trim();
        if (!trimmed) return '';
        if (/^[}\])]/.test(trimmed)) depth = Math.max(0, depth - 1);
        const out = '  '.repeat(depth) + trimmed;
        const opens = (trimmed.match(/[{([]/g) || []).length;
        const closes = (trimmed.match(/[}\])]/g) || []).length;
        if (!/^[}\])]/.test(trimmed)) depth = Math.max(0, depth + opens - closes);
        else depth = Math.max(0, depth + opens - closes + 1);
        return out;
      }).join('\n');
    }
    return lines.join('\n').replace(/\n{3,}/g, '\n\n');
  }

  function highlightCodeElement(codeEl, lang, source) {
    const text = String(source || '');
    const escapeHtml = s => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
    if (!lang || lang === 'plaintext') {
      codeEl.textContent = text;
      return;
    }
    const tokens = [];
    const stash = (cls, val) => {
      const idx = tokens.push(`<span class="tok-${cls}">${escapeHtml(val)}</span>`) - 1;
      return `\u0000${idx}\u0000`;
    };
    let out = text;
    if (lang === 'json') {
      out = out
        .replace(/"(?:\\.|[^"\\])*"(?=\s*:)/g, m => stash('key', m))
        .replace(/"(?:\\.|[^"\\])*"/g, m => stash('str', m))
        .replace(/\b(?:true|false|null)\b/g, m => stash('kw', m))
        .replace(/\b-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?\b/g, m => stash('num', m));
    } else if (lang === 'html' || lang === 'xml') {
      out = out
        .replace(/<!--[\s\S]*?-->/g, m => stash('com', m))
        .replace(/"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'/g, m => stash('str', m))
        .replace(/<\/?[A-Za-z][A-Za-z0-9:-]*|\/>|>/g, m => stash('kw', m));
    } else if (lang === 'sql') {
      out = out
        .replace(/--[^\n]*|\/\*[\s\S]*?\*\//g, m => stash('com', m))
        .replace(/'(?:''|[^'])*'/g, m => stash('str', m))
        .replace(/\b(?:SELECT|FROM|WHERE|JOIN|LEFT|RIGHT|INNER|OUTER|ON|GROUP|BY|ORDER|ASC|DESC|LIMIT|OFFSET|INSERT|INTO|VALUES|UPDATE|SET|DELETE|CREATE|TABLE|ALTER|DROP|INDEX|AS|AND|OR|NOT|NULL|IS|IN|EXISTS|DISTINCT|COUNT|SUM|AVG|MIN|MAX|HAVING|UNION|CASE|WHEN|THEN|ELSE|END|PRIMARY|KEY|FOREIGN|REFERENCES|DEFAULT|TRUE|FALSE)\b/gi, m => stash('kw', m))
        .replace(/\b\d+(?:\.\d+)?\b/g, m => stash('num', m));
    } else {
      out = out
        .replace(/\/\/[^\n]*|\/\*[\s\S]*?\*\/|#[^\n]*/g, m => stash('com', m))
        .replace(/"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|`(?:\\.|[^`\\])*`/g, m => stash('str', m))
        .replace(/\b(?:const|let|var|function|return|if|else|for|while|do|switch|case|break|continue|class|extends|new|this|super|import|export|from|default|try|catch|finally|throw|async|await|public|private|protected|static|final|void|int|long|boolean|String|record|interface|implements|package|def|elif|except|with|lambda|yield|True|False|None|true|false|null|undefined|sudo|cd|echo|curl|grep|git|npm|mvn|docker|kubectl|export|source|chmod)\b/g, m => stash('kw', m))
        .replace(/\b\d+(?:\.\d+)?\b/g, m => stash('num', m));
    }
    codeEl.innerHTML = escapeHtml(out).replace(/\u0000(\d+)\u0000/g, (_, i) => tokens[Number(i)]);
  }

  function renderTablePreview(body, container) {
    const rawLines = body.split('\n').map(l => l.trim()).filter(Boolean);
    container.replaceChildren();
    if (!rawLines.length) return;
    const isSeparator = line => /^\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)+\|?$/.test(line);
    const lines = rawLines.filter(line => !isSeparator(line));
    if (!lines.length) return;
    const sep = lines[0].includes('|') ? '|' : lines[0].includes('\t') ? '\t' : ',';
    const parseRow = line => {
      if (sep === '|') {
        return line.replace(/^\||\|$/g, '').split('|').map(c => c.trim());
      }
      if (sep === '\t') return line.split('\t').map(c => c.trim());
      const cells = [];
      let current = '';
      let quoted = false;
      for (let i = 0; i < line.length; i++) {
        const ch = line[i];
        if (ch === '"') {
          if (quoted && line[i + 1] === '"') { current += '"'; i++; }
          else quoted = !quoted;
        } else if (ch === ',' && !quoted) {
          cells.push(current.trim());
          current = '';
        } else {
          current += ch;
        }
      }
      cells.push(current.trim());
      return cells;
    };
    const table = node('table', '', 'table table-sm table-bordered table-striped');
    const thead = node('thead');
    const hr = node('tr');
    for (const cell of parseRow(lines[0])) hr.append(node('th', cell));
    thead.append(hr);
    const tbody = node('tbody');
    for (const line of lines.slice(1)) {
      const tr = node('tr');
      for (const cell of parseRow(line)) tr.append(node('td', cell));
      tbody.append(tr);
    }
    table.append(thead, tbody);
    container.append(table);
  }

  function clearDropIndicators() {
    for (const el of editor.querySelectorAll('[data-drop]')) delete el.dataset.drop;
  }

  function wireDragAndDrop(block, targetEl, dragHandleEl) {
    dragHandleEl.draggable = true;
    dragHandleEl.addEventListener('dragstart', event => {
      dragged = block;
      event.dataTransfer.setData('text/plain', block.id);
      event.dataTransfer.effectAllowed = 'move';
      event.stopPropagation();
      requestAnimationFrame(() => targetEl.classList.add('is-dragging'));
    });
    dragHandleEl.addEventListener('dragend', () => {
      dragged = null;
      targetEl.classList.remove('is-dragging');
      clearDropIndicators();
    });
    targetEl.addEventListener('dragover', event => {
      if (!dragged || dragged === block || dragged.parentId !== block.parentId) return;
      event.preventDefault();
      event.stopPropagation();
      event.dataTransfer.dropEffect = 'move';
      const rect = targetEl.getBoundingClientRect();
      const position = event.clientY > rect.top + rect.height / 2 ? 'after' : 'before';
      if (targetEl.dataset.drop !== position) {
        clearDropIndicators();
        targetEl.dataset.drop = position;
      }
    });
    targetEl.addEventListener('dragleave', event => {
      if (!targetEl.contains(event.relatedTarget)) delete targetEl.dataset.drop;
    });
    targetEl.addEventListener('drop', event => {
      if (!dragged || dragged === block || dragged.parentId !== block.parentId) return;
      event.preventDefault();
      event.stopPropagation();
      const rect = targetEl.getBoundingClientRect();
      const after = targetEl.dataset.drop
        ? targetEl.dataset.drop === 'after'
        : event.clientY > rect.top + rect.height / 2;
      const source = dragged;
      dragged = null;
      targetEl.classList.remove('is-dragging');
      clearDropIndicators();
      reorder(source, block, after);
    });
  }

  function renderBlock(block) {
    const meta = BLOCK_META[block.type] || BLOCK_META.text;

    if (block.type === 'divider') {
      const bar = node('div', '', 'remember-divider-bar');
      bar.id = `remember-block-${block.id}`;
      const grip = node('span', '', 'remember-drag-handle');
      grip.setAttribute('aria-hidden', 'true');
      grip.append(svg('grip'));
      bar.append(grip, node('hr'),
        iconButton('arrow-up', 'Move up', () => move(block, -1)),
        iconButton('arrow-down', 'Move down', () => move(block, 1)),
        iconButton('plus', 'Insert block after', () => showPicker(item.blocks.find(e => e.id === block.parentId), block)),
        iconButton('trash', 'Delete divider', () => {
          checkpoint();
          item.blocks = item.blocks.filter(e => e.id !== block.id);
          changed();
          renderEditorPreserveScroll();
        }, 'is-danger'));
      wireDragAndDrop(block, bar, bar);
      return bar;
    }

    const details = node('details', '', 'remember-block');
    details.id = `remember-block-${block.id}`;
    details.dataset.blockType = block.type;
    details.open = !collapsed.has(block.id);
    details.addEventListener('toggle', () => {
      if (details.open) collapsed.delete(block.id);
      else collapsed.add(block.id);
    });
    details.addEventListener('keydown', event => {
      if (event.altKey && (event.key === 'ArrowUp' || event.key === 'ArrowDown')) {
        event.preventDefault();
        event.stopPropagation();
        move(block, event.key === 'ArrowUp' ? -1 : 1);
      }
    });

    const summary = node('summary', '', 'remember-block-summary');
    wireDragAndDrop(block, details, summary);

    const handle = node('span', '', 'remember-drag-handle');
    handle.setAttribute('aria-hidden', 'true');
    handle.append(svg('grip'));
    const iconBadge = node('span', '', 'remember-block-icon');
    iconBadge.style.setProperty('--block-accent', meta.color);
    iconBadge.append(svg(meta.icon));
    const titleSpan = node('span', block.title || meta.label, `remember-block-summary-text ${block.title ? '' : 'is-placeholder'}`.trim());
    const kindSpan = node('span', meta.label, 'remember-block-kind');
    summary.append(handle, iconBadge, titleSpan);
    if (block.type === 'date' && block.body) {
      summary.append(node('span', formatDate(block.body), `remember-badge remember-badge-date ${block.body === today() ? 'is-today' : ''}`));
    } else if (block.type === 'checklist' && block.body) {
      const cLines = block.body.split('\n').filter(l => l.replace(/^\[(?:x| )\]\s*/i, '').trim());
      if (cLines.length) {
        const cDone = cLines.filter(l => /^\[x\]/i.test(l)).length;
        summary.append(node('span', `${cDone}/${cLines.length}`, 'remember-section-count'));
      }
    } else if (block.type === 'file' && block.body) {
      const fMeta = itemAttachments.find(a => a.id === block.body);
      if (fMeta) summary.append(node('span', fMeta.fileName, 'remember-section-count'));
    } else if (block.type === 'password') {
      const badge = node('span', '', 'remember-section-count');
      badge.dataset.passwordBadgeId = block.id;
      const updateBadge = () => {
        const unlocked = Boolean(window.RememberVault?.isUnlocked?.());
        const linked = unlocked && block.body ? window.RememberVault.getEntry(block.body) : null;
        badge.textContent = !block.body ? 'Not linked' : unlocked ? (linked ? 'Linked' : 'Missing secret') : 'Locked';
      };
      badge._refreshPasswordBadge = updateBadge;
      updateBadge();
      summary.append(badge);
    } else if (containers.has(block.type)) {
      const nestedCount = children(block.id).length;
      if (nestedCount > 0) {
        const unit = block.type === 'procedure' ? (nestedCount === 1 ? 'step' : 'steps') : (nestedCount === 1 ? 'block' : 'blocks');
        summary.append(node('span', `${nestedCount} ${unit}`, 'remember-section-count'));
      }
    }
    summary.append(kindSpan);

    const headerActs = node('div', '', 'remember-block-header-actions');
    headerActs.append(
      iconButton('arrow-up', 'Move up', () => move(block, -1)),
      iconButton('arrow-down', 'Move down', () => move(block, 1)),
      iconButton('copy', 'Duplicate block', () => duplicate(block)),
      iconButton('file-text', 'Copy content', async () => {
        try {
          const text = block.type === 'password'
            ? [block.title || 'Protected password', 'Locked in Secure vault — unlock to view'].join('\n')
            : [block.title, block.body].filter(Boolean).join('\n');
          await navigator.clipboard.writeText(text);
          toast('Copied to clipboard', 'success');
        } catch {
          toast('Clipboard unavailable', 'error');
        }
      }),
      iconButton('plus', 'Insert block after', () => showPicker(item.blocks.find(e => e.id === block.parentId), block)),
      iconButton('trash', 'Delete block', async () => {
        const count = subtree(block).length;
        if (count > 1) {
          const ok = await confirmAction({
            title: `Delete ${meta.label.toLowerCase()}?`,
            message: `This will remove this block and ${count - 1} nested block${count - 1 === 1 ? '' : 's'}. You can still Undo.`,
            confirmLabel: 'Delete',
            danger: true
          });
          if (!ok) return;
        }
        checkpoint();
        const removed = new Set(subtree(block));
        const ids = new Set([...removed].map(entry => entry.id));
        item.blocks = item.blocks.filter(entry => !removed.has(entry));
        for (const entry of item.blocks) {
          if (ids.has(entry.requiredStepId)) entry.requiredStepId = null;
        }
        changed();
        renderEditorPreserveScroll();
      }, 'is-danger')
    );
    summary.append(headerActs, svg('chevron-right', 'remember-block-chevron'));
    details.append(summary);

    const bodyWrap = node('div', '', 'remember-block-body');

    const heading = field(`${meta.label} heading`, block, 'title', {
      length: 160,
      icon: meta.icon,
      className: 'remember-block-title-input',
      placeholder: block.type === 'step' ? 'e.g. Verify database backup…'
        : block.type === 'procedure' ? 'e.g. Production release runbook…'
        : `e.g. ${meta.label} heading…`,
      hint: 'Shown in the block header and search results.'
    });
    const headingInput = heading.querySelector('input');
    headingInput.setAttribute('aria-label', `${meta.label} title`);
    headingInput.addEventListener('input', () => {
      titleSpan.textContent = block.title || meta.label;
      titleSpan.classList.toggle('is-placeholder', !block.title);
      if (block.type === 'step') {
        const siblings = children(block.parentId).filter(entry => entry.type === 'step');
        const label = block.title || `Step ${siblings.indexOf(block) + 1}`;
        for (const option of editor.querySelectorAll(`option[value="${block.id}"]`)) {
          option.textContent = label;
        }
      }
    });
    bodyWrap.append(heading);
    if (block.type === 'step') {
      const options = node('div', '', 'remember-step-options');
      const label = node('label', '', 'form-check form-switch mb-0 remember-step-switch');
      const optional = node('input', '', 'form-check-input');
      optional.type = 'checkbox';
      optional.checked = Boolean(block.optionalStep);
      optional.addEventListener('change', () => {
        checkpoint();
        block.optionalStep = optional.checked;
        changed();
      });
      label.append(optional, node('span', 'Optional step', 'form-check-label'));
      const earlier = children(block.parentId);
      const prerequisites = earlier.slice(0, earlier.indexOf(block)).filter(entry => entry.type === 'step');
      const prereqField = field('Requires', block, 'requiredStepId', {
        className: 'form-select-sm',
        choices: [['', 'No prerequisite'], ...prerequisites.map((entry, index) => [entry.id, entry.title || `Step ${index + 1}`])]
      });
      prereqField.className = 'remember-step-prereq';
      options.append(label, prereqField);
      bodyWrap.append(options);
    }

    const labels = {
      date: 'Date', link: 'URL', checklist: 'Checklist items (one per line)',
      code: 'Code / Command', table: 'Rows (comma, tab, or | separated)', number: 'Value'
    };
    const placeholders = {
      text: 'Write notes, details, or context…',
      link: 'https://example.com',
      code: 'Paste a command, script, or snippet…',
      warning: 'Describe the caution or gotcha…',
      table: 'Name | Role | Team\nAlex | Engineer | Core',
      contact: 'Name, email, phone, or handle…',
      location: 'Address, building, or place name…',
      number: 'e.g. 42, $120, or account ID…',
      step: 'Describe what to do in this step…',
      section: 'Optional overview for this section…',
      procedure: 'When and why to run this procedure…'
    };
    const inputType = block.type === 'date' ? 'date'
      : block.type === 'link' ? 'url'
      : block.type === 'number' ? 'text'
      : 'textarea';
    const hints = {
      date: 'Shows in Upcoming dates and supports desktop reminders.',
      link: 'Enter a full URL starting with http:// or https://.',
      code: 'Monospace block for commands, scripts, or config snippets.',
      table: 'Separate columns with |, tab, or comma. First row is used as headers.',
      number: 'Store an ID, metric, quantity, or reference code.',
      contact: 'Save a name, email, phone number, or handle.',
      location: 'Generates a quick “Open in Maps” link automatically.',
      step: 'Instructions shown while executing this procedure run.'
    };
    const inputIcons = {
      date: 'calendar',
      link: 'link',
      number: 'hash',
      code: 'code',
      table: 'table',
      contact: 'user',
      location: 'pin_map',
      warning: 'warning',
      section: 'layers',
      procedure: 'play',
      step: 'list',
      text: 'file-text'
    };
    const contentField = field(block.type === 'text' || block.type === 'warning' ? '' : (labels[block.type] || 'Content'), block, 'body', {
      length: 12000,
      type: inputType,
      icon: inputIcons[block.type] || '',
      hint: hints[block.type] || '',
      className: block.type === 'code' ? 'remember-code-input' : block.type === 'text' || block.type === 'warning' ? 'remember-plain-textarea' : '',
      placeholder: placeholders[block.type] || 'Add details…'
    });
    if (markdownBlockTypes.has(block.type)) {
      contentField.querySelector('textarea').setAttribute('data-markdown-editor', '');
    }
    if (block.type === 'date') {
      const dateGrid = node('div', '', 'remember-date-grid');
      const label = node('label', '', 'd-block');
      label.append(node('span', 'Remind me at', 'remember-field-label'));
      const controlWrap = node('div', '', 'remember-input-wrap');
      const control = node('input', '', 'form-control');
      control.type = 'datetime-local';
      if (block.remindAt) {
        const date = new Date(block.remindAt);
        const local = new Date(date.getTime() - date.getTimezoneOffset() * 60000);
        control.value = local.toISOString().slice(0, 16);
      }
      control.addEventListener('change', () => {
        checkpoint();
        block.remindAt = control.value ? new Date(control.value).toISOString() : null;
        changed();
      });
      contentField.querySelector('input').addEventListener('input', event => {
        if (!event.target.value && block.remindAt) {
          checkpoint();
          block.remindAt = null;
          control.value = '';
        }
      });
      controlWrap.append(svg('clock', 'remember-input-icon'), control);
      label.append(controlWrap, node('small', 'Uses your local time; requires an open Focus tab.', 'remember-field-hint'));
      dateGrid.append(contentField, label);
      bodyWrap.append(dateGrid);
      if (window.Notification?.permission === 'default') {
        const enableBtn = button('Enable desktop reminders', async () => {
          const permission = await Notification.requestPermission();
          if (permission === 'granted') {
            enableBtn.remove();
            status('Desktop reminders enabled.', 'saved');
            toast('Desktop reminders enabled', 'success');
            window.dispatchEvent(new Event('focus:reminders-check'));
          } else {
            status('Desktop reminders are unavailable.', 'error');
          }
        });
        bodyWrap.append(enableBtn);
      }
    } else if (block.type !== 'checklist' && block.type !== 'file' && block.type !== 'code' && block.type !== 'contact' && block.type !== 'fields' && block.type !== 'password') {
      bodyWrap.append(contentField);
    }

    if (block.type === 'password') {
      const shell = node('div', '', 'remember-password-editor');
      const vaultHelpers = () => ({ request, svg, toast, confirmAction, iconButton, csrfToken, baseUrl: root.dataset.url, previewFile, closeFilePreview });
      const renderPasswordEditor = () => {
        shell.replaceChildren();
        const unlocked = Boolean(window.RememberVault?.isUnlocked?.());
        if (!unlocked) {
          const lockedRow = node('div', '', 'remember-password-locked');
          const info = node('div', '', 'remember-password-locked-info');
          const icon = node('span', '', 'remember-password-icon');
          icon.append(svg('lock'));
          const copy = node('div', '', 'remember-password-meta');
          copy.append(
            node('strong', block.body ? 'Protected password linked' : 'Secure vault is locked'),
            node('small', block.body
              ? 'Unlock Secure vault to preview, copy, or change the linked secret.'
              : 'Unlock Secure vault to choose a secret for this block.')
          );
          info.append(icon, copy);
          const unlockBtn = button('Unlock vault', async () => {
            if (window.RememberVault?.promptUnlock) {
              const ok = await window.RememberVault.promptUnlock(vaultHelpers());
              if (ok) renderPasswordEditor();
            }
          }, 'btn-primary btn-sm', 'lock');
          lockedRow.append(info, unlockBtn);
          shell.append(lockedRow);
          return;
        }
        const entries = window.RememberVault.listEntries();
        const pickerRow = node('div', '', 'remember-password-picker-row');
        const label = node('label', 'Secure vault secret', 'remember-field-label');
        const select = node('select', '', 'form-select form-select-sm');
        select.setAttribute('aria-label', 'Linked Secure vault secret');
        const emptyOpt = node('option', 'Select a secret from Secure vault…');
        emptyOpt.value = '';
        select.append(emptyOpt);
        for (const entry of entries) {
          const opt = node('option', entry.username ? `${entry.title} (${entry.username})` : entry.title);
          opt.value = entry.id;
          select.append(opt);
        }
        if (block.body && !entries.some(e => e.id === block.body)) {
          const missingOpt = node('option', 'Previously linked secret (not found)');
          missingOpt.value = block.body;
          select.append(missingOpt);
        }
        select.value = block.body || '';
        select.addEventListener('change', () => {
          checkpoint();
          block.body = select.value;
          const chosen = entries.find(e => e.id === block.body);
          if (chosen && !block.title.trim()) {
            block.title = chosen.title.slice(0, 160);
            headingInput.value = block.title;
            titleSpan.textContent = block.title;
            titleSpan.classList.remove('is-placeholder');
          }
          changed();
          renderPasswordEditor();
          for (const b of document.querySelectorAll(`[data-password-badge-id="${block.id}"]`)) {
            b._refreshPasswordBadge?.();
          }
        });
        const lockBtn = button('Lock', () => {
          window.RememberVault?.lock?.();
          toast('Secure vault locked', 'info');
        }, 'btn-outline-secondary btn-sm', 'lock');
        pickerRow.append(select, lockBtn);
        shell.append(label, pickerRow);

        const linked = block.body ? window.RememberVault.getEntry(block.body) : null;
        if (linked) {
          shell.append(buildPasswordSecretRow(linked, vaultHelpers));
        } else if (!entries.length) {
          shell.append(node('p', 'No secrets found in Secure vault yet. Add one in the Secure vault tab first.', 'form-text mt-1 mb-0'));
        }
      };
      shell.dataset.passwordBlockId = block.id;
      shell._refreshPasswordBlock = renderPasswordEditor;
      renderPasswordEditor();
      bodyWrap.append(shell);
    }

    if (block.type === 'fields') {
      let rows = parseFieldsBlock(block.body);
      if (!rows.length) rows = [{ name: '', value: '' }];
      const shell = node('div', '', 'remember-fields-editor');
      const headerRow = node('div', '', 'remember-fields-header');
      headerRow.append(
        node('span', 'Field name', 'remember-field-label'),
        node('span', 'Value (for input box)', 'remember-field-label'),
        node('span', '', 'remember-fields-spacer')
      );
      const list = node('div', '', 'remember-fields-list');

      let editingFields = false;
      const syncFields = () => {
        if (!editingFields) checkpoint();
        editingFields = true;
        block.body = serializeFieldsBlock(rows);
        changed();
      };

      const renderRows = focusLast => {
        list.replaceChildren();
        rows.forEach((row, idx) => {
          const rowEl = node('div', '', 'remember-fields-row');
          const nameInput = node('input', '', 'form-control form-control-sm');
          nameInput.type = 'text';
          nameInput.maxLength = 120;
          nameInput.placeholder = 'e.g. Username, API URL, Account ID';
          nameInput.setAttribute('aria-label', `Field name ${idx + 1}`);
          nameInput.value = row.name;

          const valInput = node('input', '', 'form-control form-control-sm remember-fields-val-input');
          valInput.type = 'text';
          valInput.maxLength = 1000;
          valInput.placeholder = 'Value to enter';
          valInput.setAttribute('aria-label', `Field value ${idx + 1}`);
          valInput.value = row.value;

          const removeBtn = iconButton('trash', 'Remove field', () => {
            checkpoint();
            rows.splice(idx, 1);
            if (!rows.length) rows.push({ name: '', value: '' });
            block.body = serializeFieldsBlock(rows);
            changed();
            renderRows(false);
          }, 'is-danger');

          for (const el of [nameInput, valInput]) {
            el.addEventListener('blur', () => { editingFields = false; });
          }
          nameInput.addEventListener('input', () => {
            row.name = nameInput.value;
            syncFields();
          });
          valInput.addEventListener('input', () => {
            row.value = valInput.value;
            syncFields();
          });

          rowEl.append(nameInput, valInput, removeBtn);
          list.append(rowEl);
          if (focusLast && idx === rows.length - 1) {
            requestAnimationFrame(() => nameInput.focus());
          }
        });
      };

      const addBtn = button('Add field', () => {
        rows.push({ name: '', value: '' });
        renderRows(true);
      }, 'btn-outline-primary btn-sm', 'plus');

      renderRows(false);
      shell.append(headerRow, list, addBtn);
      bodyWrap.append(shell);
    }

    if (block.type === 'contact') {
      const parsed = parseContactBlock(block.body);
      const grid = node('div', '', 'remember-contact-grid');

      const makeInputField = (labelText, iconName, type, value, placeholder) => {
        const label = node('label', '', 'd-block');
        label.append(node('span', labelText, 'remember-field-label'));
        const wrap = node('div', '', 'remember-input-wrap');
        wrap.append(svg(iconName, 'remember-input-icon'));
        const input = node('input', '', 'form-control');
        input.type = type;
        input.maxLength = 500;
        input.placeholder = placeholder;
        input.value = value;
        wrap.append(input);
        label.append(wrap);
        return { label, input };
      };

      const emailField = makeInputField('Email', 'mail', 'email', parsed.email, 'name@example.com');
      const phoneField = makeInputField('Phone', 'phone', 'tel', parsed.phone, '+1 (555) 123-4567');
      grid.append(emailField.label, phoneField.label);

      const otherLabel = node('label', '', 'd-block remember-contact-other');
      otherLabel.append(node('span', 'Other details', 'remember-field-label'));
      const otherWrap = node('div', '', 'remember-input-wrap');
      otherWrap.append(svg('file-text', 'remember-input-icon'));
      const otherInput = node('textarea', '', 'form-control');
      otherInput.rows = 2;
      otherInput.maxLength = 10000;
      otherInput.placeholder = 'Role, company, handle, address, or notes…';
      otherInput.value = parsed.other;
      otherWrap.append(otherInput);
      otherLabel.append(otherWrap);

      let editingContact = false;
      const syncContact = () => {
        if (!editingContact) checkpoint();
        editingContact = true;
        block.body = serializeContactBlock(emailField.input.value, phoneField.input.value, otherInput.value);
        changed();
      };
      for (const el of [emailField.input, phoneField.input, otherInput]) {
        el.addEventListener('blur', () => { editingContact = false; });
        el.addEventListener('input', syncContact);
      }

      bodyWrap.append(grid, otherLabel);
    }

    if (block.type === 'code') {
      const parsed = parseCodeBlock(block.body);
      const codeShell = node('div', '', 'remember-code-editor');
      const codeBar = node('div', '', 'remember-code-bar');
      const langSel = node('select', '', 'form-select form-select-sm remember-code-lang');
      langSel.setAttribute('aria-label', 'Code language');
      for (const [val, label] of CODE_LANGS) langSel.add(new Option(label, val));
      langSel.value = CODE_LANG_LABEL[parsed.lang] ? parsed.lang : '';

      const textarea = node('textarea', '', 'form-control remember-code-input remember-code-editor-ta');
      textarea.rows = 6;
      textarea.maxLength = 11900;
      textarea.spellcheck = false;
      textarea.placeholder = 'Paste a command, script, JSON, SQL, or code snippet…';
      textarea.value = parsed.code;

      const syncBody = () => {
        block.body = serializeCodeBlock(langSel.value, textarea.value);
        changed();
      };
      let editingCode = false;
      textarea.addEventListener('blur', () => { editingCode = false; });
      textarea.addEventListener('input', () => {
        if (!editingCode) checkpoint();
        editingCode = true;
        syncBody();
      });
      langSel.addEventListener('change', () => {
        checkpoint();
        syncBody();
      });

      const barActs = node('div', '', 'remember-actions');
      const fmtBtn = button('Format', () => {
        try {
          const next = formatCodeText(langSel.value, textarea.value);
          if (next !== textarea.value) {
            checkpoint();
            textarea.value = next;
            syncBody();
            toast('Code formatted', 'success');
          }
        } catch {
          toast('Could not format: check for syntax errors (e.g. invalid JSON).', 'error');
        }
      }, 'btn-outline-secondary remember-code-btn', 'code');
      const copyBtn = button('Copy', async () => {
        try { await navigator.clipboard.writeText(textarea.value); toast('Code copied', 'success'); }
        catch { toast('Clipboard unavailable', 'error'); }
      }, 'btn-outline-secondary remember-code-btn', 'copy');
      barActs.append(fmtBtn, copyBtn);

      codeBar.append(langSel, barActs);
      codeShell.append(codeBar, textarea);
      bodyWrap.append(codeShell, node('small', 'Choose a language for syntax highlighting in View mode. Click Format to clean indentation.', 'remember-field-hint'));
    }

    if (block.type === 'file') {
      const fileCard = node('div', '', 'remember-file-block');
      const hiddenInput = node('input', '', 'visually-hidden');
      hiddenInput.type = 'file';
      hiddenInput.id = `remember-file-block-input-${block.id}`;
      const uploadSingle = async file => {
        if (!file) return;
        if (file.size === 0) { toast(`"${file.name}" is empty.`, 'error'); return; }
        if (file.size > 10 * 1024 * 1024) { toast(`"${file.name}" exceeds the 10 MB limit.`, 'error'); return; }
        if (item.revision === -1 || dirty) {
          dirty = true;
          const saved = await save();
          if (!saved || item.revision === -1) {
            toast('Save this item with a valid title before attaching a file.', 'error');
            return;
          }
        }
        const fd = new FormData();
        fd.append('itemId', item.id);
        fd.append('file', file);
        try {
          const headers = { Accept: 'application/json' };
          const token = csrfToken();
          if (token) headers['X-CSRF-TOKEN'] = token;
          const response = await fetch(`${root.dataset.url}/attachments`, {
            method: 'POST', headers, body: fd, credentials: 'same-origin'
          });
          if (!response.ok) {
            const detail = await response.json().catch(() => ({}));
            throw new Error(detail.message || `Upload failed (${response.status}).`);
          }
          const uploadedMeta = await response.json();
          itemAttachments.unshift(uploadedMeta);
          checkpoint();
          block.body = uploadedMeta.id;
          if (!block.title) block.title = uploadedMeta.fileName.slice(0, 160);
          changed();
          await save();
          renderEditorPreserveScroll();
          toast('File attached', 'success');
        } catch (error) {
          toast(error.message || 'Could not upload file.', 'error');
        }
      };
      hiddenInput.addEventListener('change', () => {
        if (hiddenInput.files?.[0]) uploadSingle(hiddenInput.files[0]);
        hiddenInput.value = '';
      });
      const existingFile = block.body ? itemAttachments.find(a => a.id === block.body) : null;
      if (existingFile) {
        fileCard.append(hiddenInput, buildAttachmentRow(existingFile, {
          onReplace: () => hiddenInput.click(),
          deleteTitle: 'Remove file from block',
          onDelete: () => {
            checkpoint();
            block.body = '';
            changed();
            renderEditorPreserveScroll();
          }
        }));
      } else {
        const dz = node('label', '', 'file-dropzone remember-dropzone');
        dz.htmlFor = hiddenInput.id;
        dz.append(
          svg('upload', 'btn-icon'),
          node('span', 'Drop a file here or click to attach'),
          node('small', 'Up to 10 MB · Stored securely with this item')
        );
        dz.addEventListener('dragover', event => { event.preventDefault(); dz.classList.add('focus-drop-active'); });
        dz.addEventListener('dragleave', event => { if (!dz.contains(event.relatedTarget)) dz.classList.remove('focus-drop-active'); });
        dz.addEventListener('drop', event => {
          event.preventDefault();
          dz.classList.remove('focus-drop-active');
          if (event.dataTransfer?.files?.[0]) uploadSingle(event.dataTransfer.files[0]);
        });
        fileCard.append(hiddenInput, dz);
      }
      bodyWrap.append(fileCard);
    }

    if (block.type === 'checklist') {
      const textarea = contentField.querySelector('textarea');
      const progressWrap = node('div', '', 'remember-checklist-progress');
      const listWrap = node('div', '', 'remember-checklist-items');
      const addRow = node('div', '', 'remember-checklist-add');
      const addInput = node('input', '', 'form-control form-control-sm');
      addInput.placeholder = 'Add checklist item…';
      addInput.maxLength = 300;
      const addItem = () => {
        const val = addInput.value.trim();
        if (!val) return;
        const next = [block.body, `[ ] ${val}`].filter(Boolean).join('\n');
        if (next.length > 12000) { toast('Checklist limit reached', 'error'); return; }
        checkpoint();
        block.body = next;
        textarea.value = next;
        addInput.value = '';
        changed();
        renderChecklist();
        addInput.focus();
      };
      addInput.addEventListener('keydown', e => { if (e.key === 'Enter') { e.preventDefault(); addItem(); } });
      const addInputWrap = node('div', '', 'remember-input-wrap');
      addInputWrap.append(svg('check-square', 'remember-input-icon'), addInput);
      addRow.append(addInputWrap, button('Add', addItem, 'btn-outline-primary', 'plus'));

      const renderChecklist = (focusIndex = -1) => {
        const lines = block.body.split('\n');
        const items = lines.map((line, index) => ({
          index,
          done: /^\[x\]/i.test(line),
          caption: line.replace(/^\[(?:x| )\]\s*/i, '')
        })).filter(entry => entry.caption.trim());
        const doneCount = items.filter(e => e.done).length;
        const pct = items.length ? Math.round((doneCount / items.length) * 100) : 0;

        progressWrap.replaceChildren();
        progressWrap.hidden = !items.length;
        if (items.length) {
          const bar = node('div', '', 'remember-checklist-progress-bar');
          bar.setAttribute('role', 'progressbar');
          bar.setAttribute('aria-valuemin', '0');
          bar.setAttribute('aria-valuemax', '100');
          bar.setAttribute('aria-valuenow', String(pct));
          bar.setAttribute('aria-label', `Checklist progress: ${doneCount} of ${items.length} done`);
          const fill = node('div', '', 'remember-checklist-progress-fill');
          fill.style.width = `${pct}%`;
          bar.append(fill);
          progressWrap.append(bar, node('span', `${doneCount} / ${items.length} done`));
        }

        listWrap.replaceChildren();
        for (const entry of items) {
          const row = node('div', '', `remember-checklist-item ${entry.done ? 'is-done' : ''}`);
          const lbl = node('label', '', 'remember-checklist-label');
          const checkbox = node('input', '', 'form-check-input mt-0');
          checkbox.type = 'checkbox';
          checkbox.checked = entry.done;
          checkbox.addEventListener('change', () => {
            const updated = lines.map((v, i) => i === entry.index ? `[${checkbox.checked ? 'x' : ' '}] ${entry.caption}` : v).join('\n');
            if (updated.length > 12000) { checkbox.checked = !checkbox.checked; return; }
            checkpoint();
            block.body = updated;
            textarea.value = updated;
            changed();
            renderChecklist(entry.index);
          });
          lbl.append(checkbox, node('span', entry.caption));
          const removeBtn = iconButton('close', 'Remove checklist item', () => {
            checkpoint();
            const updated = lines.filter((_, i) => i !== entry.index).join('\n');
            block.body = updated;
            textarea.value = updated;
            changed();
            renderChecklist();
          }, 'remember-checklist-remove is-danger');
          row.append(lbl, removeBtn);
          listWrap.append(row);
          if (entry.index === focusIndex) checkbox.focus();
        }
      };
      textarea.addEventListener('input', () => renderChecklist());
      renderChecklist();
      const rawToggle = node('details', '', 'remember-raw-toggle');
      rawToggle.append(node('summary', 'Edit raw checklist text'), contentField);
      bodyWrap.append(progressWrap, listWrap, addRow, rawToggle);
    }

    if (block.type === 'link') {
      const preview = node('div', '', 'remember-link-preview-wrap');
      const hint = node('div', 'Enter a full URL starting with http:// or https://', 'invalid-feedback mt-1');
      hint.hidden = true;
      const input = contentField.querySelector('input');
      const updateLink = () => {
        preview.replaceChildren();
        const val = block.body.trim();
        if (!val) {
          input.classList.remove('is-invalid');
          hint.hidden = true;
          preview.hidden = true;
          return;
        }
        let parsed;
        try {
          parsed = new URL(val);
          if ((parsed.protocol !== 'http:' && parsed.protocol !== 'https:') || !parsed.hostname) {
            throw new Error('bad');
          }
        } catch {
          input.classList.add('is-invalid');
          hint.hidden = false;
          preview.hidden = true;
          return;
        }
        input.classList.remove('is-invalid');
        hint.hidden = true;
        preview.hidden = false;
        const row = node('div', '', 'attachment-row task-detail-reference');
        const iconSpan = node('span', '', 'task-editor-item-icon task-editor-link-icon remember-link-icon');
        iconSpan.setAttribute('aria-hidden', 'true');
        iconSpan.append(svg('link', 'btn-icon'));
        const info = node('div', '', 'attachment-name');
        info.append(
          node('strong', block.title || parsed.hostname, 'attachment-filename'),
          Object.assign(node('small', val, 'attachment-filesize'), { title: val })
        );
        const actions = node('div', '', 'inline-actions');
        const copyBtn = node('button', '', 'icon-button');
        copyBtn.type = 'button';
        copyBtn.title = 'Copy URL';
        copyBtn.setAttribute('aria-label', 'Copy URL');
        copyBtn.append(svg('copy'));
        copyBtn.addEventListener('click', async () => {
          try { await navigator.clipboard.writeText(val); toast('URL copied', 'success'); }
          catch { toast('Clipboard unavailable', 'error'); }
        });
        const openBtn = node('a', '', 'icon-button');
        openBtn.href = val;
        openBtn.target = '_blank';
        openBtn.rel = 'noopener noreferrer';
        openBtn.title = 'Open link in a new tab';
        openBtn.setAttribute('aria-label', `Open ${block.title || val} in a new tab`);
        openBtn.append(svg('external-link'));
        actions.append(copyBtn, openBtn);
        row.append(iconSpan, info, actions);
        preview.append(row);
      };
      input.addEventListener('input', updateLink);
      updateLink();
      bodyWrap.append(hint, preview);
    }

    if (block.type === 'location') {
      const mapRow = node('div', '', 'remember-actions');
      const mapInput = contentField.querySelector('textarea');
      const mapLink = node('a', '', 'btn btn-sm btn-outline-secondary');
      mapLink.target = '_blank';
      mapLink.rel = 'noopener noreferrer';
      mapLink.append(svg('pin_map'), node('span', 'Open in Maps'));
      const updateMap = () => {
        const val = block.body.trim();
        mapRow.hidden = !val;
        if (val) mapLink.href = `https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(val)}`;
      };
      mapInput.addEventListener('input', updateMap);
      updateMap();
      mapRow.append(mapLink);
      bodyWrap.append(mapRow);
    }

    if (block.type === 'table') {
      const preview = node('div', '', 'remember-table-preview');
      const textarea = contentField.querySelector('textarea');
      const update = () => {
        renderTablePreview(block.body, preview);
        preview.hidden = !preview.childElementCount;
      };
      textarea.addEventListener('input', update);
      update();
      bodyWrap.append(preview);
    }

    if (containers.has(block.type)) {
      const nested = node('div', '', 'remember-children');
      nested.append(...children(block.id).map(renderBlock));
      nested.append(button(block.type === 'procedure' ? 'Add step' : 'Add nested block',
        () => showPicker(block), 'remember-add-inline-btn', 'plus'));
      bodyWrap.append(nested);
    }

    details.append(bodyWrap);
    return details;
  }

  const taskNameCache = new Map();

  function parseTaskIdFromUrl(url) {
    const match = String(url || '').match(/\/tasks\/(\d+)(?:[/?#]|$)/);
    return match ? match[1] : null;
  }

  function getLinkedTaskIds(entry) {
    if (!entry) return [];
    if (Array.isArray(entry.linkedTaskIds)) {
      const seen = new Set();
      const out = [];
      for (const raw of entry.linkedTaskIds) {
        const id = raw === null || raw === undefined ? '' : String(raw).trim();
        if (id && !seen.has(id)) {
          seen.add(id);
          out.push(id);
        }
      }
      return out;
    }
    if (entry.sourceTaskId !== null && entry.sourceTaskId !== undefined && String(entry.sourceTaskId).trim()) {
      return [String(entry.sourceTaskId).trim()];
    }
    return [];
  }

  function setLinkedTaskIds(entry, ids) {
    const seen = new Set();
    const clean = [];
    for (const raw of ids || []) {
      const id = raw === null || raw === undefined ? '' : String(raw).trim();
      if (id && !seen.has(id)) {
        seen.add(id);
        clean.push(id);
      }
    }
    entry.linkedTaskIds = clean;
    entry.sourceTaskId = clean.length ? clean[0] : null;
  }

  function fetchTaskName(taskIdStr, onFound) {
    if (taskNameCache.has(taskIdStr)) {
      onFound(taskNameCache.get(taskIdStr));
      return;
    }
    fetch(`${root.dataset.tasks}/suggestions?query=${encodeURIComponent(taskIdStr)}`, {
      headers: { Accept: 'application/json' },
      cache: 'no-store',
      credentials: 'same-origin'
    }).then(r => r.ok ? r.json() : []).then(hits => {
      const matchHit = (Array.isArray(hits) ? hits : []).find(h => parseTaskIdFromUrl(h.url) === taskIdStr);
      if (matchHit?.name) {
        taskNameCache.set(taskIdStr, matchHit.name);
        onFound(matchHit.name);
      }
    }).catch(() => {});
  }

  function buildLinkedTaskPicker() {
    const wrapper = node('div', '', 'remember-task-picker d-block');
    const labelEl = node('span', 'Linked tasks', 'remember-field-label');
    const inputWrap = node('div', '', 'remember-input-wrap remember-task-input-wrap');
    inputWrap.append(svg('link', 'remember-input-icon'));

    const input = node('input', '', 'form-control remember-task-search');
    input.type = 'search';
    input.autocomplete = 'off';
    input.setAttribute('role', 'combobox');
    input.setAttribute('aria-autocomplete', 'list');
    input.setAttribute('aria-expanded', 'false');
    input.setAttribute('aria-label', 'Search tasks to link');
    input.placeholder = 'Search task by name or ID to add…';

    const clearBtn = node('button', '', 'remember-search-clear');
    clearBtn.type = 'button';
    clearBtn.setAttribute('aria-label', 'Clear search');
    clearBtn.title = 'Clear search';
    clearBtn.hidden = true;
    clearBtn.append(svg('close'));

    const menu = node('div', '', 'remember-task-dropdown dropdown-menu');
    menu.setAttribute('role', 'listbox');
    menu.hidden = true;

    const chips = node('div', '', 'remember-linked-tasks-chips');
    const hint = node('small', 'Search and select one or more tasks to link.', 'remember-field-hint');

    const renderChips = () => {
      const ids = getLinkedTaskIds(item);
      chips.replaceChildren();
      chips.hidden = !ids.length;
      for (const id of ids) {
        const chip = node('span', '', 'remember-linked-task-chip');
        const link = node('a', '', 'remember-linked-task-chip-link');
        link.href = `${root.dataset.tasks}/${id}`;
        const label = node('span', taskNameCache.get(id) ? `#${id} · ${taskNameCache.get(id)}` : `#${id}`);
        link.append(svg('link'), label);
        if (!taskNameCache.has(id) && /^[1-9]\d{0,18}$/.test(id)) {
          fetchTaskName(id, name => {
            if (label.isConnected) label.textContent = `#${id} · ${name}`;
          });
        }
        const remove = node('button', '', 'remember-linked-task-chip-remove');
        remove.type = 'button';
        remove.setAttribute('aria-label', `Unlink task #${id}`);
        remove.title = `Unlink task #${id}`;
        remove.append(svg('close'));
        remove.addEventListener('click', () => {
          checkpoint();
          setLinkedTaskIds(item, getLinkedTaskIds(item).filter(existing => existing !== id));
          changed();
          renderChips();
          renderEditorPreserveScroll();
        });
        chip.append(link, remove);
        chips.append(chip);
      }
    };
    renderChips();

    let searchTimerId;
    let activeIdx = -1;
    let abortCtrl;

    const closeMenu = () => {
      menu.hidden = true;
      input.setAttribute('aria-expanded', 'false');
      activeIdx = -1;
      document.removeEventListener('mousedown', onOutside);
    };
    const onOutside = event => {
      if (!wrapper.contains(event.target)) {
        closeMenu();
      }
    };
    const openMenu = () => {
      if (menu.hidden) {
        menu.hidden = false;
        input.setAttribute('aria-expanded', 'true');
        document.addEventListener('mousedown', onOutside);
      }
    };
    const toggleTask = (id, name) => {
      if (!id) return;
      const current = getLinkedTaskIds(item);
      const exists = current.includes(id);
      if (!exists && current.length >= 50) {
        toast('You can link up to 50 tasks.', 'error');
        return;
      }
      checkpoint();
      if (name) taskNameCache.set(String(id), name);
      setLinkedTaskIds(item, exists ? current.filter(existing => existing !== id) : [...current, id]);
      changed();
      input.value = '';
      clearBtn.hidden = true;
      closeMenu();
      renderChips();
      renderEditorPreserveScroll();
    };
    const highlightOption = nextIdx => {
      const opts = [...menu.querySelectorAll('.remember-task-option')];
      if (!opts.length) return;
      activeIdx = (nextIdx + opts.length) % opts.length;
      for (const [i, el] of opts.entries()) {
        el.classList.toggle('is-active', i === activeIdx);
        el.setAttribute('aria-selected', String(i === activeIdx));
      }
      opts[activeIdx].scrollIntoView({ block: 'nearest' });
    };

    const runQuery = async raw => {
      const q = raw.trim();
      if (abortCtrl) abortCtrl.abort();
      abortCtrl = new AbortController();
      openMenu();
      menu.replaceChildren(node('div', 'Searching tasks…', 'remember-task-empty'));
      try {
        const url = `${root.dataset.tasks}/suggestions?query=${encodeURIComponent(q)}`;
        const response = await fetch(url, {
          headers: { Accept: 'application/json' },
          cache: 'no-store',
          credentials: 'same-origin',
          signal: abortCtrl.signal
        });
        if (!response.ok) throw new Error('Could not search tasks.');
        const hits = await response.json();
        menu.replaceChildren();
        activeIdx = -1;
        const selectedSet = new Set(getLinkedTaskIds(item));
        const rows = (Array.isArray(hits) ? hits : [])
          .map(hit => ({ ...hit, id: parseTaskIdFromUrl(hit.url) }))
          .filter(hit => hit.id);

        if (/^[1-9]\d{0,18}$/.test(q) && !rows.some(r => r.id === q)) {
          const isLinked = selectedSet.has(q);
          const direct = node('button', '', 'remember-task-option dropdown-item');
          direct.type = 'button';
          direct.setAttribute('role', 'option');
          if (isLinked) direct.classList.add('is-selected');
          const top = node('div', '', 'remember-task-option-main');
          top.append(node('span', `#${q}`, 'remember-task-id'),
            node('strong', isLinked ? `Remove task ID ${q}` : `Link task ID ${q}`, 'remember-task-name'));
          direct.append(top);
          direct.addEventListener('mousedown', e => { e.preventDefault(); toggleTask(q, ''); });
          menu.append(direct);
        }

        if (!rows.length && !menu.childElementCount) {
          menu.append(node('div', q ? 'No matching tasks found.' : 'Type a task name or ID to search.', 'remember-task-empty'));
          return;
        }
        for (const hit of rows.slice(0, 12)) {
          taskNameCache.set(hit.id, hit.name);
          const isLinked = selectedSet.has(hit.id);
          const opt = node('button', '', 'remember-task-option dropdown-item');
          opt.type = 'button';
          opt.setAttribute('role', 'option');
          if (isLinked) opt.classList.add('is-selected');
          const main = node('div', '', 'remember-task-option-main');
          main.append(
            node('span', `#${hit.id}`, 'remember-task-id'),
            node('strong', hit.name, 'remember-task-name')
          );
          const meta = node('div', '', 'remember-task-option-meta');
          if (isLinked) meta.append(node('span', 'Linked', 'remember-badge remember-badge-state-active'));
          if (hit.category) meta.append(node('span', hit.category, 'remember-badge remember-badge-tag'));
          if (hit.statusLabel) meta.append(node('span', hit.statusLabel, 'remember-badge remember-badge-proc'));
          opt.append(main, meta);
          opt.addEventListener('mousedown', e => { e.preventDefault(); toggleTask(hit.id, hit.name); });
          menu.append(opt);
        }
      } catch (error) {
        if (error.name !== 'AbortError') {
          menu.replaceChildren(node('div', 'Task search unavailable.', 'remember-task-empty'));
        }
      }
    };

    input.addEventListener('focus', () => {
      runQuery(input.value);
    });
    input.addEventListener('input', () => {
      clearBtn.hidden = !input.value;
      clearTimeout(searchTimerId);
      searchTimerId = setTimeout(() => runQuery(input.value), 160);
    });
    input.addEventListener('keydown', event => {
      if (event.key === 'ArrowDown') {
        event.preventDefault();
        if (menu.hidden) runQuery('');
        else highlightOption(activeIdx + 1);
      } else if (event.key === 'ArrowUp') {
        event.preventDefault();
        if (!menu.hidden) highlightOption(activeIdx - 1);
      } else if (event.key === 'Enter' && !menu.hidden) {
        const opts = menu.querySelectorAll('.remember-task-option');
        if (opts.length) {
          event.preventDefault();
          const target = opts[activeIdx >= 0 ? activeIdx : 0];
          target.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true }));
        }
      } else if (event.key === 'Escape' && !menu.hidden) {
        event.preventDefault();
        event.stopPropagation();
        closeMenu();
      }
    });
    clearBtn.addEventListener('click', () => {
      input.value = '';
      clearBtn.hidden = true;
      input.focus();
      runQuery('');
    });

    inputWrap.append(input, clearBtn);
    wrapper.append(labelEl, inputWrap, menu, chips, hint);
    return wrapper;
  }

  function renderEditorPreserveScroll() {
    const scrollY = window.scrollY;
    const active = document.activeElement;
    const activeBlock = active?.closest?.('[id^="remember-block-"]');
    const blockId = activeBlock?.id || null;
    const focusTitle = active?.getAttribute?.('aria-label') || active?.title || '';
    const focusTag = active?.tagName || '';
    const isInput = focusTag === 'INPUT' || focusTag === 'TEXTAREA' || focusTag === 'SELECT';
    const selStart = isInput && typeof active.selectionStart === 'number' ? active.selectionStart : null;
    const selEnd = isInput && typeof active.selectionEnd === 'number' ? active.selectionEnd : null;
    const focusClass = active?.className && typeof active.className === 'string'
      ? active.className.split(/\s+/).filter(Boolean).slice(0, 2).join('.')
      : '';
    renderEditor();
    window.scrollTo({ top: scrollY, behavior: 'instant' });
    if (blockId) {
      const nextBlock = document.getElementById(blockId);
      if (nextBlock) {
        let nextTarget = null;
        if (focusTitle) {
          nextTarget = [...nextBlock.querySelectorAll('button, input, textarea, select')]
            .find(el => (el.getAttribute('aria-label') || el.title || '') === focusTitle);
        }
        if (!nextTarget && focusClass) {
          nextTarget = nextBlock.querySelector(`${focusTag.toLowerCase()}.${focusClass}`);
        }
        if (!nextTarget) {
          nextTarget = nextBlock.querySelector('summary, button, input, textarea');
        }
        if (nextTarget?.focus) {
          nextTarget.focus({ preventScroll: true });
          if (selStart !== null && typeof nextTarget.setSelectionRange === 'function') {
            try { nextTarget.setSelectionRange(selStart, selEnd ?? selStart); } catch { /* ignore non-selectable inputs */ }
          }
        }
      }
    }
  }

  const markdownBlockTypes = new Set(['text', 'step', 'warning', 'section', 'procedure']);

  function renderMarkdownInto(el, text) {
    const md = window.markdownit?.({ html: false, breaks: true });
    if (md) {
      const validateLink = md.validateLink;
      md.validateLink = url => !/^data:/i.test(url) && validateLink(url);
      md.renderer.rules.image = (tokens, index) => md.utils.escapeHtml(tokens[index].content);
      el.innerHTML = md.render(text);
      el.classList.add('notes-markdown-rendered');
    } else {
      el.textContent = text;
    }
  }

  function renderViewBlock(block) {
    const meta = BLOCK_META[block.type] || BLOCK_META.text;
    if (block.type === 'divider') {
      const hr = node('hr', '', 'remember-view-divider');
      hr.id = `remember-block-${block.id}`;
      return hr;
    }
    if (block.type === 'link') {
      const val = (block.body || '').trim();
      let parsed = null;
      try {
        const u = new URL(val);
        if (u.protocol === 'http:' || u.protocol === 'https:') parsed = u;
      } catch { /* ignore */ }
      const row = node('div', '', 'attachment-row task-detail-reference');
      row.id = `remember-block-${block.id}`;
      const iconSpan = node('span', '', 'task-editor-item-icon task-editor-link-icon remember-link-icon');
      iconSpan.setAttribute('aria-hidden', 'true');
      iconSpan.append(svg('link', 'btn-icon'));
      const info = node('div', '', 'attachment-name');
      info.append(
        node('strong', block.title || parsed?.hostname || 'Untitled link', 'attachment-filename'),
        Object.assign(node('small', val || 'No URL set', 'attachment-filesize'), { title: val })
      );
      const acts = node('div', '', 'inline-actions');
      if (parsed) {
        const copyBtn = node('button', '', 'icon-button');
        copyBtn.type = 'button';
        copyBtn.title = 'Copy URL';
        copyBtn.setAttribute('aria-label', 'Copy URL');
        copyBtn.append(svg('copy'));
        copyBtn.addEventListener('click', async () => {
          try { await navigator.clipboard.writeText(val); toast('URL copied', 'success'); }
          catch { toast('Clipboard unavailable', 'error'); }
        });
        const openBtn = node('a', '', 'icon-button');
        openBtn.href = val;
        openBtn.target = '_blank';
        openBtn.rel = 'noopener noreferrer';
        openBtn.title = 'Open link in a new tab';
        openBtn.setAttribute('aria-label', `Open ${block.title || val} in a new tab`);
        openBtn.append(svg('external-link'));
        acts.append(copyBtn, openBtn);
      }
      row.append(iconSpan, info, acts);
      return row;
    }
    if (block.type === 'file') {
      const fMeta = block.body ? itemAttachments.find(a => a.id === block.body) : null;
      if (fMeta) {
        const row = buildAttachmentRow(fMeta);
        row.id = `remember-block-${block.id}`;
        return row;
      }
      const emptyRow = node('div', '', 'attachment-row');
      emptyRow.id = `remember-block-${block.id}`;
      const badge = node('span', '', 'remember-file-type');
      badge.append(svg('file-text'));
      const info = node('div', '', 'attachment-name');
      info.append(
        node('strong', block.title || 'Empty file block', 'attachment-filename'),
        node('small', 'No file attached.', 'attachment-filesize')
      );
      emptyRow.append(badge, info);
      return emptyRow;
    }
    const card = node('article', '', 'remember-view-block');
    card.id = `remember-block-${block.id}`;
    card.dataset.blockType = block.type;

    const head = node('div', '', 'remember-view-block-head');
    const iconBadge = node('span', '', 'remember-block-icon');
    iconBadge.style.setProperty('--block-accent', meta.color);
    iconBadge.append(svg(meta.icon));
    let headingText = block.title || meta.label;
    if (block.type === 'step') {
      const stepSiblings = children(block.parentId).filter(s => s.type === 'step');
      const stepIdx = stepSiblings.indexOf(block);
      if (stepIdx >= 0) headingText = `${stepIdx + 1}. ${block.title || `Step ${stepIdx + 1}`}`;
    }
    head.append(iconBadge, node('h3', headingText, 'remember-view-block-title'));
    if (block.title && block.type !== 'step') {
      head.append(node('span', meta.label, 'remember-block-kind'));
    }
    if (block.type === 'step' && block.optionalStep) {
      head.append(node('span', 'Optional', 'remember-badge remember-badge-tag'));
    }
    if (block.type === 'step' && block.requiredStepId) {
      const stepSiblings = children(block.parentId).filter(s => s.type === 'step');
      const reqIdx = stepSiblings.findIndex(s => s.id === block.requiredStepId);
      const reqStep = reqIdx >= 0 ? stepSiblings[reqIdx] : null;
      const reqLabel = reqStep ? `Requires: ${reqStep.title || `Step ${reqIdx + 1}`}` : 'Has prerequisite';
      const reqBadge = node('span', '', 'remember-badge remember-badge-proc');
      reqBadge.append(svg('link'), node('span', reqLabel));
      head.append(reqBadge);
    }
    if (containers.has(block.type)) {
      const nestedCount = children(block.id).length;
      if (nestedCount > 0) {
        const unit = block.type === 'procedure' ? (nestedCount === 1 ? 'step' : 'steps') : (nestedCount === 1 ? 'block' : 'blocks');
        head.append(node('span', `${nestedCount} ${unit}`, 'remember-section-count'));
      }
    }
    card.append(head);

    if (block.type === 'date') {
      if (block.body) {
        const row = node('div', '', 'remember-view-inline');
        const badge = node('span', '', `remember-badge remember-badge-date ${block.body === today() ? 'is-today' : ''}`);
        badge.append(svg('calendar'), node('span', block.body === today() ? `Today (${formatDate(block.body)})` : formatDate(block.body)));
        row.append(badge);
        if (block.remindAt) {
          const rem = node('span', '', 'remember-badge remember-badge-proc');
          rem.append(svg('clock'), node('span', `Reminder: ${formatDateTime(block.remindAt)}`));
          row.append(rem);
        }
        card.append(row);
      } else {
        card.append(node('p', 'No date set.', 'small text-muted mb-0'));
      }
    } else if (block.type === 'link' && block.body) {
      try {
        const parsed = new URL(block.body.trim());
        if (parsed.protocol === 'http:' || parsed.protocol === 'https:') {
          const row = node('div', '', 'attachment-row task-detail-reference');
          const iconSpan = node('span', '', 'task-editor-item-icon task-editor-link-icon remember-link-icon');
          iconSpan.append(svg('link', 'btn-icon'));
          const info = node('div', '', 'attachment-name');
          info.append(
            node('strong', block.title || parsed.hostname, 'attachment-filename'),
            Object.assign(node('small', block.body.trim(), 'attachment-filesize'), { title: block.body.trim() })
          );
          const acts = node('div', '', 'inline-actions');
          const copyBtn = node('button', '', 'icon-button');
          copyBtn.type = 'button';
          copyBtn.title = 'Copy URL';
          copyBtn.setAttribute('aria-label', 'Copy URL');
          copyBtn.append(svg('copy'));
          copyBtn.addEventListener('click', async () => {
            try { await navigator.clipboard.writeText(block.body.trim()); toast('URL copied', 'success'); }
            catch { toast('Clipboard unavailable', 'error'); }
          });
          const openBtn = node('a', '', 'icon-button');
          openBtn.href = block.body.trim();
          openBtn.target = '_blank';
          openBtn.rel = 'noopener noreferrer';
          openBtn.title = 'Open link in a new tab';
          openBtn.setAttribute('aria-label', `Open ${block.title || block.body} in a new tab`);
          openBtn.append(svg('external-link'));
          acts.append(copyBtn, openBtn);
          row.append(iconSpan, info, acts);
          card.append(row);
        }
      } catch {
        card.append(node('p', block.body, 'remember-run-content mb-0'));
      }
    } else if (block.type === 'file') {
      const fMeta = block.body ? itemAttachments.find(a => a.id === block.body) : null;
      if (fMeta) card.append(buildAttachmentRow(fMeta));
      else card.append(node('p', 'No file attached.', 'small text-muted mb-0'));
    } else if (block.type === 'code' && block.body) {
      const parsed = parseCodeBlock(block.body);
      const wrap = node('div', '', 'remember-view-code-wrap');
      const headBar = node('div', '', 'remember-code-bar is-view');
      const langBadge = node('span', (CODE_LANG_LABEL[parsed.lang] || parsed.lang || 'Plain text').toUpperCase(), 'remember-code-badge');
      const copyBtn = button('Copy', async () => {
        try { await navigator.clipboard.writeText(parsed.code); toast('Code copied', 'success'); }
        catch { toast('Clipboard unavailable', 'error'); }
      }, 'btn-outline-secondary remember-code-btn', 'copy');
      headBar.append(langBadge, copyBtn);
      const pre = node('pre', '', 'remember-view-code');
      const codeEl = node('code');
      highlightCodeElement(codeEl, parsed.lang, parsed.code);
      pre.append(codeEl);
      wrap.append(headBar, pre);
      card.append(wrap);
    } else if (block.type === 'checklist' && block.body) {
      const items = block.body.split('\n')
        .map(line => ({ done: /^\[x\]/i.test(line), text: line.replace(/^\[(?:x| )\]\s*/i, '').trim() }))
        .filter(e => e.text);
      if (items.length) {
        const doneCount = items.filter(e => e.done).length;
        const pct = Math.round((doneCount / items.length) * 100);
        const prog = node('div', '', 'remember-checklist-progress');
        const bar = node('div', '', 'remember-checklist-progress-bar');
        const fill = node('div', '', 'remember-checklist-progress-fill');
        fill.style.width = `${pct}%`;
        bar.append(fill);
        prog.append(bar, node('span', `${doneCount} / ${items.length} done`));
        const ul = node('ul', '', 'remember-view-checklist');
        for (const entry of items) {
          const li = node('li', '', entry.done ? 'is-done' : '');
          li.append(svg(entry.done ? 'check-square' : 'minus'), node('span', entry.text));
          ul.append(li);
        }
        card.append(prog, ul);
      }
    } else if (block.type === 'table' && block.body) {
      const tbl = node('div', '', 'remember-table-preview');
      renderTablePreview(block.body, tbl);
      card.append(tbl);
    } else if (block.type === 'password') {
      const vaultHelpers = () => ({ request, svg, toast, confirmAction, iconButton, csrfToken, baseUrl: root.dataset.url, previewFile, closeFilePreview });
      const wrap = node('div', '', 'remember-password-block');
      wrap.dataset.passwordBlockId = block.id;
      const renderPasswordView = () => {
        wrap.replaceChildren();
        if (!block.body) {
          const empty = node('div', '', 'remember-password-locked');
          const icon = node('span', '', 'remember-password-icon');
          icon.append(svg('lock'));
          const meta = node('div', '', 'remember-password-meta');
          meta.append(node('strong', 'No password linked'), node('small', 'Edit this item to link a Secure vault secret.'));
          empty.append(icon, meta);
          wrap.append(empty);
          return;
        }
        const unlocked = Boolean(window.RememberVault?.isUnlocked?.());
        if (!unlocked) {
          const lockedRow = node('div', '', 'remember-password-locked');
          const info = node('div', '', 'remember-password-locked-info');
          const icon = node('span', '', 'remember-password-icon');
          icon.append(svg('lock'));
          const meta = node('div', '', 'remember-password-meta');
          meta.append(
            node('strong', block.title || 'Protected password'),
            node('small', '••••••••••••  ·  Unlock Secure vault to view or copy')
          );
          info.append(icon, meta);
          const unlockBtn = button('Unlock to view', async () => {
            if (window.RememberVault?.promptUnlock) {
              await window.RememberVault.promptUnlock(vaultHelpers());
            }
          }, 'btn-primary btn-sm', 'lock');
          lockedRow.append(info, unlockBtn);
          wrap.append(lockedRow);
          return;
        }
        const entry = window.RememberVault.getEntry(block.body);
        if (!entry) {
          const missing = node('div', '', 'remember-password-locked');
          const icon = node('span', '', 'remember-password-icon is-warning');
          icon.append(svg('warning'));
          const meta = node('div', '', 'remember-password-meta');
          meta.append(node('strong', 'Linked secret not found'), node('small', 'It may have been deleted from Secure vault.'));
          missing.append(icon, meta);
          wrap.append(missing);
          return;
        }
        wrap.append(buildPasswordSecretRow(entry, vaultHelpers, true));
      };
      wrap._refreshPasswordBlock = renderPasswordView;
      renderPasswordView();
      card.append(wrap);
    } else if (block.type === 'fields' && block.body) {
      const fields = parseFieldsBlock(block.body).filter(f => f.name.trim() || f.value.trim());
      if (fields.length > 0) {
        const wrap = node('div', '', 'remember-fields-view');
        const grid = node('div', '', 'remember-fields-view-grid');
        for (const f of fields) {
          const itemBox = node('div', '', 'remember-field-input-card');
          const label = node('span', f.name || 'Field', 'remember-field-label');
          const control = node('div', '', 'remember-field-input-box');
          const valueInput = node('input', '', 'form-control form-control-sm remember-field-readonly');
          valueInput.type = 'text';
          valueInput.readOnly = true;
          valueInput.value = f.value;
          valueInput.setAttribute('aria-label', f.name || 'Field value');
          valueInput.addEventListener('focus', () => valueInput.select());
          const copyBtn = iconButton('copy', `Copy ${f.name || 'value'}`, async () => {
            try {
              await navigator.clipboard.writeText(f.value);
              toast(`${f.name || 'Value'} copied`, 'success');
            } catch {
              toast('Clipboard unavailable', 'error');
            }
          });
          control.append(valueInput, copyBtn);
          itemBox.append(label, control);
          grid.append(itemBox);
        }
        wrap.append(grid);
        if (fields.length > 1) {
          const copyAllRow = node('div', '', 'remember-fields-view-actions');
          copyAllRow.append(button('Copy all', async () => {
            const text = fields.map(f => `${f.name || 'Field'}: ${f.value}`).join('\n');
            try {
              await navigator.clipboard.writeText(text);
              toast('All fields copied', 'success');
            } catch {
              toast('Clipboard unavailable', 'error');
            }
          }, 'btn-outline-secondary btn-sm', 'copy'));
          wrap.append(copyAllRow);
        }
        card.append(wrap);
      }
    } else if (block.type === 'contact' && block.body) {
      const parsed = parseContactBlock(block.body);
      const wrap = node('div', '', 'remember-contact-view');
      const makeRow = (iconName, labelText, value, href) => {
        const row = node('div', '', 'remember-contact-row');
        const main = node('div', '', 'remember-contact-row-main');
        main.append(svg(iconName));
        if (href) {
          const a = node('a', value, 'remember-contact-link');
          a.href = href;
          main.append(a);
        } else {
          main.append(node('span', value, 'remember-contact-text'));
        }
        const copyBtn = node('button', '', 'icon-button');
        copyBtn.type = 'button';
        copyBtn.title = `Copy ${labelText}`;
        copyBtn.setAttribute('aria-label', `Copy ${labelText}`);
        copyBtn.append(svg('copy'));
        copyBtn.addEventListener('click', async () => {
          try { await navigator.clipboard.writeText(value); toast(`${labelText} copied`, 'success'); }
          catch { toast('Clipboard unavailable', 'error'); }
        });
        row.append(main, copyBtn);
        return row;
      };
      if (parsed.email) wrap.append(makeRow('mail', 'Email', parsed.email, `mailto:${parsed.email}`));
      if (parsed.phone) wrap.append(makeRow('phone', 'Phone', parsed.phone, `tel:${parsed.phone.replace(/[^\d+]/g, '') || parsed.phone}`));
      if (parsed.other) {
        const other = node('div', '', 'remember-contact-row remember-contact-row-other');
        const main = node('div', '', 'remember-contact-row-main');
        main.append(svg('file-text'), node('div', parsed.other, 'remember-run-content mb-0'));
        other.append(main);
        wrap.append(other);
      }
      card.append(wrap);
    } else if (block.type === 'location' && block.body) {
      card.append(node('p', block.body, 'remember-run-content mb-2'));
      const mapLink = node('a', '', 'btn btn-sm btn-outline-secondary');
      mapLink.href = `https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(block.body.trim())}`;
      mapLink.target = '_blank';
      mapLink.rel = 'noopener noreferrer';
      mapLink.append(svg('pin_map'), node('span', 'Open in Maps'));
      card.append(mapLink);
    } else if (block.body) {
      const bodyEl = node('div', '', 'remember-view-text');
      if (markdownBlockTypes.has(block.type)) {
        renderMarkdownInto(bodyEl, block.body);
      } else {
        bodyEl.classList.add('is-pre');
        bodyEl.textContent = block.body;
      }
      card.append(bodyEl);
    }

    if (containers.has(block.type)) {
      const nestedBlocks = children(block.id);
      const nestedFiles = nestedBlocks.filter(b => b.type === 'file');
      const nestedLinks = nestedBlocks.filter(b => b.type === 'link');
      const nestedOthers = nestedBlocks.filter(b => b.type !== 'file' && b.type !== 'link');
      if (nestedBlocks.length) {
        const nested = node('div', '', 'remember-children');
        nested.append(...nestedOthers.map(renderViewBlock));
        if (nestedFiles.length) {
          const fg = node('section', '', 'remember-resource-group');
          const fh = node('div', '', 'remember-resource-heading');
          const fs = node('span', '', 'remember-resource-symbol');
          fs.append(svg('file-text'));
          const fc = node('div', '', 'remember-resource-heading-copy');
          const ft = node('h3');
          ft.append(document.createTextNode('Files '), node('span', String(nestedFiles.length), 'remember-resource-count'));
          fc.append(ft);
          fh.append(fs, fc);
          const fi = node('div', '', 'remember-resource-items');
          fi.append(...nestedFiles.map(renderViewBlock));
          fg.append(fh, fi);
          nested.append(fg);
        }
        if (nestedLinks.length) {
          const lg = node('section', '', 'remember-resource-group');
          const lh = node('div', '', 'remember-resource-heading');
          const ls = node('span', '', 'remember-resource-symbol');
          ls.append(svg('link'));
          const lc = node('div', '', 'remember-resource-heading-copy');
          const lt = node('h3');
          lt.append(document.createTextNode('Links '), node('span', String(nestedLinks.length), 'remember-resource-count'));
          lc.append(lt);
          lh.append(ls, lc);
          const li = node('div', '', 'remember-resource-items');
          li.append(...nestedLinks.map(renderViewBlock));
          lg.append(lh, li);
          nested.append(lg);
        }
        card.append(nested);
      }
    }
    return card;
  }

  function renderViewMode() {
    const bar = node('div', '', 'remember-editor-bar');
    const left = node('div', '', 'remember-actions');
    const right = node('div', '', 'remember-actions');

    left.append(
      button('Back', closeEditor, 'btn-outline-secondary', 'arrow-left')
    );

    right.append(button('Edit', () => {
      editorMode = 'edit';
      renderEditor();
      editor.querySelector('.remember-editor-title-input')?.focus();
    }, 'btn-outline-secondary', 'edit'));

    right.append(button('Export JSON', () => {
      const payload = JSON.stringify(item, null, 2);
      const blob = new Blob([payload], { type: 'application/json' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      const safeName = (item.title || 'remember-item').replace(/[^a-z0-9-_]+/gi, '-').toLowerCase();
      a.download = `${safeName}.json`;
      a.click();
      URL.revokeObjectURL(url);
      toast('Exported item JSON', 'success');
    }, 'btn-outline-secondary', 'file-text'));

    right.append(button(item.pinned ? 'Unpin' : 'Pin', async () => {
      checkpoint();
      item.pinned = !item.pinned;
      changed();
      await save();
      renderEditorPreserveScroll();
    }, item.pinned ? 'btn-warning' : 'btn-outline-secondary', 'pin'));

    const changeState = nextState => {
      checkpoint();
      item.state = nextState;
      changed();
      save().then(saved => {
        if (saved && !dirty) toast(nextState === 'archived' ? 'Archived' : nextState === 'trash' ? 'Moved to Trash' : 'Restored', 'success');
        renderEditorPreserveScroll();
      });
    };
    if (item.state === 'active') right.append(button('Archive', () => changeState('archived'), 'btn-outline-secondary', 'archive'));
    else right.append(button('Restore', () => changeState('active'), 'btn-outline-success', 'restore'));
    if (item.state !== 'trash') {
      right.append(button('Trash', async () => {
        const ok = await confirmAction({
          title: 'Move to Trash?',
          message: `"${item.title}" will be moved to Trash. You can restore it anytime.`,
          confirmLabel: 'Move to Trash',
          danger: true
        });
        if (ok) changeState('trash');
      }, 'btn-outline-danger', 'trash'));
    }
    bar.append(left, right);

    const header = node('header', '', 'remember-view-header');
    header.append(node('h1', item.title || 'Untitled item', 'remember-view-title'));

    const badges = node('div', '', 'remember-card-badges');
    if (item.pinned) {
      const p = node('span', '', 'remember-badge remember-badge-date is-today');
      p.append(svg('pin'), node('span', 'Pinned'));
      badges.append(p);
    }
    if (item.collection) {
      const c = node('span', '', 'remember-badge remember-badge-collection');
      c.append(svg('folder'), node('span', item.collection));
      badges.append(c);
    }
    if (item.state === 'archived') badges.append(node('span', 'Archived', 'remember-badge remember-badge-state-archived'));
    if (item.state === 'trash') badges.append(node('span', 'In Trash', 'remember-badge remember-badge-state-trash'));
    if (item.tags) {
      for (const tag of item.tags.split(',').map(t => t.trim()).filter(Boolean)) {
        const t = node('span', '', 'remember-badge remember-badge-tag');
        t.append(svg('tag'), node('span', tag));
        badges.append(t);
      }
    }
    if (item.createdAt) {
      badges.append(node('span', `Created ${formatDateTime(item.createdAt)}`, 'small text-muted ms-1'));
    }
    if (item.updatedAt) {
      const u = node('span', `Updated ${formatDateTime(item.updatedAt)}`, 'small text-muted ms-1');
      badges.append(u);
    }
    if (badges.childElementCount) header.append(badges);

    const parts = [bar, header];
    const viewLinkedIds = getLinkedTaskIds(item).filter(id => /^[1-9]\d{0,18}$/.test(id));
    if (viewLinkedIds.length) {
      const linksRow = node('div', '', 'remember-linked-tasks-list');
      for (const taskIdStr of viewLinkedIds) {
        const source = node('a', '', 'remember-source-link');
        source.href = `${root.dataset.tasks}/${taskIdStr}`;
        const labelSpan = node('span', taskNameCache.get(taskIdStr)
          ? `Open task #${taskIdStr}: ${taskNameCache.get(taskIdStr)}`
          : `Open task #${taskIdStr}`);
        source.append(svg('external-link'), labelSpan);
        if (!taskNameCache.has(taskIdStr)) {
          fetchTaskName(taskIdStr, name => {
            if (labelSpan.isConnected) labelSpan.textContent = `Open task #${taskIdStr}: ${name}`;
          });
        }
        linksRow.append(source);
      }
      parts.push(linksRow);
    }
    if (item.description && item.description.trim()) {
      const desc = node('div', '', 'remember-view-description');
      renderMarkdownInto(desc, item.description);
      parts.push(desc);
    }

    const roots = children(null);
    const rootLinks = roots.filter(b => b.type === 'link');
    const rootFiles = roots.filter(b => b.type === 'file');
    const otherRoots = roots.filter(b => b.type !== 'link' && b.type !== 'file');

    if (!roots.length) {
      parts.push(renderEmptyState('layers', 'is-slate', 'No blocks yet',
        'Click Edit to add notes, checklists, links, files, code snippets, or procedures.',
        button('Edit item', () => {
          editorMode = 'edit';
          renderEditor();
        }, 'btn-primary', 'edit')));
    } else if (otherRoots.length) {
      const blocksHeader = node('div', '', 'remember-section-header');
      const bhTitle = node('h2', '', 'remember-section-title');
      bhTitle.append(svg('layers'), node('span', 'Blocks'));
      blocksHeader.append(bhTitle, node('span', String(otherRoots.length), 'remember-section-count'));
      const stack = node('div', '', 'remember-view-stack');
      stack.append(...otherRoots.map(renderViewBlock));
      parts.push(blocksHeader, stack);
    }

    const addBlockFromView = blockType => {
      editorMode = 'edit';
      const newBlock = {
        id: crypto.randomUUID(),
        parentId: null,
        type: blockType,
        title: '',
        body: '',
        optionalStep: false,
        requiredStepId: null,
        remindAt: null
      };
      checkpoint();
      item.blocks.push(newBlock);
      changed();
      renderEditor();
      const el = document.getElementById(`remember-block-${newBlock.id}`);
      el?.scrollIntoView({ block: 'center', behavior: 'smooth' });
      el?.querySelector('input, textarea')?.focus();
    };

    const deleteBlockFromView = async (block, label) => {
      const ok = await confirmAction({
        title: `Delete ${label}?`,
        message: 'This will remove it from the item. You can still Undo in Edit mode.',
        confirmLabel: 'Delete',
        danger: true
      });
      if (!ok) return;
      checkpoint();
      item.blocks = item.blocks.filter(b => b.id !== block.id);
      changed();
      await save();
      renderEditorPreserveScroll();
      toast(`${label} removed`, 'success');
    };

    const resourcesWrap = node('div', '', 'remember-resources-body mt-3');

    if (rootFiles.length) {
      const filesGroup = node('section', '', 'remember-resource-group');
      const fHead = node('div', '', 'remember-resource-heading');
      const fSym = node('span', '', 'remember-resource-symbol');
      fSym.append(svg('file-text'));
      const fCopy = node('div', '', 'remember-resource-heading-copy');
      const fh = node('h3');
      fh.append(document.createTextNode('Files '), node('span', String(rootFiles.length), 'remember-resource-count'));
      fCopy.append(fh);
      const addFileBtn = button('Add file', () => addBlockFromView('file'), 'btn-outline-secondary', 'plus');
      fHead.append(fSym, fCopy, addFileBtn);

      const fItems = node('div', '', 'remember-resource-items');
      for (const block of rootFiles) {
        const fMeta = block.body ? itemAttachments.find(a => a.id === block.body) : null;
        if (fMeta) {
          fItems.append(buildAttachmentRow(fMeta, {
            deleteTitle: 'Remove file',
            onDelete: () => deleteBlockFromView(block, 'file')
          }));
        } else {
          const emptyRow = node('div', '', 'attachment-row');
          const typeBadge = node('span', '', 'remember-file-type');
          typeBadge.append(svg('file-text'));
          const info = node('div', '', 'attachment-name');
          info.append(
            node('strong', block.title || 'Empty file block', 'attachment-filename'),
            node('small', 'No file attached yet — click Edit to upload.', 'attachment-filesize')
          );
          const acts = node('div', '', 'inline-actions');
          acts.append(
            iconButton('edit', 'Edit file block', () => { editorMode = 'edit'; renderEditor(); }),
            iconButton('trash', 'Delete file block', () => deleteBlockFromView(block, 'file'), 'delete-action')
          );
          emptyRow.append(typeBadge, info, acts);
          fItems.append(emptyRow);
        }
      }
      filesGroup.append(fHead, fItems);
      resourcesWrap.append(filesGroup);
    }

    if (rootLinks.length) {
      const linksGroup = node('section', '', 'remember-resource-group');
      const lHead = node('div', '', 'remember-resource-heading');
      const lSym = node('span', '', 'remember-resource-symbol');
      lSym.append(svg('link'));
      const lCopy = node('div', '', 'remember-resource-heading-copy');
      const lh = node('h3');
      lh.append(document.createTextNode('Links '), node('span', String(rootLinks.length), 'remember-resource-count'));
      lCopy.append(lh);
      const addLinkBtn = button('Add link', () => addBlockFromView('link'), 'btn-outline-secondary', 'plus');
      lHead.append(lSym, lCopy, addLinkBtn);

      const lItems = node('div', '', 'remember-resource-items');
      for (const block of rootLinks) {
        const val = (block.body || '').trim();
        let parsed = null;
        try {
          const u = new URL(val);
          if (u.protocol === 'http:' || u.protocol === 'https:') parsed = u;
        } catch { /* ignore */ }
        const row = node('div', '', 'attachment-row task-detail-reference');
        const iconSpan = node('span', '', 'task-editor-item-icon task-editor-link-icon remember-link-icon');
        iconSpan.setAttribute('aria-hidden', 'true');
        iconSpan.append(svg('link', 'btn-icon'));
        const info = node('div', '', 'attachment-name');
        info.append(
          node('strong', block.title || parsed?.hostname || 'Untitled link', 'attachment-filename'),
          Object.assign(node('small', val || 'No URL set', 'attachment-filesize'), { title: val })
        );
        const acts = node('div', '', 'inline-actions');
        if (parsed) {
          const openBtn = node('a', '', 'icon-button');
          openBtn.href = val;
          openBtn.target = '_blank';
          openBtn.rel = 'noopener noreferrer';
          openBtn.title = 'Open link in a new tab';
          openBtn.setAttribute('aria-label', `Open ${block.title || val} in a new tab`);
          openBtn.append(svg('external-link'));
          acts.append(openBtn);
        }
        const editBtn = node('button', '', 'icon-button');
        editBtn.type = 'button';
        editBtn.title = 'Edit link';
        editBtn.setAttribute('aria-label', `Edit link ${block.title || val}`);
        editBtn.append(svg('edit'));
        editBtn.addEventListener('click', () => {
          editorMode = 'edit';
          renderEditor();
          const el = document.getElementById(`remember-block-${block.id}`);
          if (el) { el.open = true; el.scrollIntoView({ block: 'center', behavior: 'smooth' }); }
        });
        const delBtn = node('button', '', 'icon-button delete-action');
        delBtn.type = 'button';
        delBtn.title = 'Delete link';
        delBtn.setAttribute('aria-label', `Delete link ${block.title || val}`);
        delBtn.append(svg('trash'));
        delBtn.addEventListener('click', () => deleteBlockFromView(block, 'link'));
        acts.append(editBtn, delBtn);
        row.append(iconSpan, info, acts);
        lItems.append(row);
      }
      linksGroup.append(lHead, lItems);
      resourcesWrap.append(linksGroup);
    }

    if (resourcesWrap.childElementCount) parts.push(resourcesWrap);

    editor.replaceChildren(...parts);
  }

  function renderEditor() {
    if (editorMode === 'view') {
      renderViewMode();
      return;
    }
    const bar = node('div', '', 'remember-editor-bar');
    const left = node('div', '', 'remember-actions');
    const right = node('div', '', 'remember-actions');

    const undoButton = button('Undo', () => restore(undo, redo), 'btn-outline-secondary', 'undo');
    undoButton.id = 'remember-undo';
    const redoButton = button('Redo', () => restore(redo, undo), 'btn-outline-secondary', 'redo');
    redoButton.id = 'remember-redo';

    left.append(
      button('Done', async () => {
        if (!await save() || dirty) {
          toast('Fix highlighted fields before viewing.', 'error');
          return;
        }
        editorMode = 'view';
        status('');
        renderEditor();
      }, 'btn-primary', 'check'),
      button('Back', closeEditor, 'btn-outline-secondary', 'arrow-left'),
      undoButton, redoButton
    );
    if (item.blocks.length > 1) {
      left.append(button('Expand all', () => {
        collapsed.clear();
        renderEditorPreserveScroll();
      }, 'btn-outline-secondary'));
      left.append(button('Collapse all', () => {
        collapsed = new Set(item.blocks.map(b => b.id));
        renderEditorPreserveScroll();
      }, 'btn-outline-secondary'));
    }

    right.append(button('Export JSON', () => {
      const payload = JSON.stringify(item, null, 2);
      const blob = new Blob([payload], { type: 'application/json' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      const safeName = (item.title || 'remember-item').replace(/[^a-z0-9-_]+/gi, '-').toLowerCase();
      a.download = `${safeName}.json`;
      a.click();
      URL.revokeObjectURL(url);
      toast('Exported item JSON', 'success');
    }, 'btn-outline-secondary', 'file-text'));
    right.append(button(item.pinned ? 'Unpin' : 'Pin', () => {
      checkpoint();
      item.pinned = !item.pinned;
      changed();
      renderEditorPreserveScroll();
    }, item.pinned ? 'btn-warning' : 'btn-outline-secondary', 'pin'));

    const changeState = nextState => {
      checkpoint();
      item.state = nextState;
      changed();
      renderEditorPreserveScroll();
      save().then(saved => {
        if (saved && !dirty) toast(nextState === 'archived' ? 'Archived' : nextState === 'trash' ? 'Moved to Trash' : 'Restored', 'success');
      });
    };
    if (item.state === 'active') right.append(button('Archive', () => changeState('archived'), 'btn-outline-secondary', 'archive'));
    else right.append(button('Restore', () => changeState('active'), 'btn-outline-success', 'restore'));
    if (item.state !== 'trash') {
      right.append(button('Trash', async () => {
        const ok = await confirmAction({
          title: 'Move to Trash?',
          message: `"${item.title}" will be moved to Trash. You can restore it anytime.`,
          confirmLabel: 'Move to Trash',
          danger: true
        });
        if (ok) changeState('trash');
      }, 'btn-outline-danger', 'trash'));
    }
    bar.append(left, right);

    const titleField = field('Item title', item, 'title', {
      length: 160,
      icon: 'book',
      className: 'remember-editor-title-input',
      placeholder: 'e.g. Production deployment runbook, Renewal checklist…'
    });
    const titleInput = titleField.querySelector('input');
    const titleErr = node('div', 'Give this item a title to save it.', 'invalid-feedback mt-1');
    titleErr.hidden = Boolean(item.title.trim());
    const titleMeta = node('div', '', 'remember-field-meta');
    const titleHint = node('small', 'Required · Used as the card heading and in quick search.', 'remember-field-hint m-0');
    const titleCount = node('span', `${item.title.length} / 160`, 'remember-char-count m-0');
    titleMeta.append(titleHint, titleCount);
    titleInput.addEventListener('input', e => {
      const v = e.target.value;
      titleCount.textContent = `${v.length} / 160`;
      const empty = !v.trim();
      titleInput.classList.toggle('is-invalid', empty);
      titleErr.hidden = !empty;
    });
    titleInput.addEventListener('keydown', e => {
      if (e.key === 'Enter') {
        e.preventDefault();
        editor.querySelector('textarea')?.focus();
      }
    });
    titleField.append(titleErr, titleMeta);

    const descField = field('Description', item, 'description', { type: 'textarea', icon: 'file-text', length: 3000, placeholder: 'Optional summary or context (Markdown supported)…', hint: 'Supports Markdown · Shown as a preview on library cards.' });
    const descTextarea = descField.querySelector('textarea');
    descTextarea.setAttribute('data-markdown-editor', '');
    const descCount = node('div', `${item.description.length} / 3000`, 'remember-char-count');
    descTextarea.addEventListener('input', e => {
      descCount.textContent = `${e.target.value.length} / 3000`;
    });
    descField.append(descCount);
    const labels = node('div', '', 'remember-fields');
    labels.append(
      field('Collection', item, 'collection', {
        icon: 'folder',
        hint: 'Organize into a collection.',
        choices: [['', 'No collection'], ...library.collections.map(name => [name, name])]
      }),
      field('Tags (comma separated)', item, 'tags', { icon: 'tag', length: 500, placeholder: 'e.g. prod, deploy, runbook', hint: 'Separate multiple tags with commas.' }),
      buildLinkedTaskPicker()
    );

    const rootBlocks = children(null);
    const rootFiles = rootBlocks.filter(b => b.type === 'file');
    const rootLinks = rootBlocks.filter(b => b.type === 'link');
    const otherRoots = rootBlocks.filter(b => b.type !== 'file' && b.type !== 'link');

    const stack = node('div', '', 'remember-blocks-stack');
    stack.append(...otherRoots.map(renderBlock));

    const parts = [bar, titleField, descField, labels];
    if (saveConflict) {
      const recovery = node('div', '', 'remember-conflict-banner');
      recovery.setAttribute('role', 'alert');
      const copy = node('div', '', 'remember-conflict-copy');
      copy.append(svg('warning'), node('span', 'This item changed in another window. Save your draft as a copy or reload the latest version.'));
      const btns = node('div', '', 'remember-actions');
      btns.append(
        button('Save draft as a copy', async () => {
          try {
            await loadLibrary();
            if (!library.collections.includes(item.collection)) item.collection = null;
            item.id = crypto.randomUUID();
            item.revision = -1;
            saveConflict = false;
            if (await save()) renderEditorPreserveScroll();
          } catch (error) {
            status(error.message, 'error');
          }
        }, 'btn-primary'),
        button('Discard draft and reload', async () => {
          const ok = await confirmAction({
            title: 'Discard unsaved changes?',
            message: 'Your changes in this window will be lost.',
            confirmLabel: 'Discard draft'
          });
          if (!ok) return;
          try {
            await loadLibrary();
            const latest = library.items.find(entry => entry.id === item.id);
            dirty = false;
            saveConflict = false;
            await closeEditor();
            if (latest) await open(latest);
            else toast('This item was deleted in another window.', 'error');
          } catch (error) {
            toast(error.message, 'error');
            status(error.message, 'error');
          }
        })
      );
      recovery.append(copy, btns);
      parts.unshift(recovery);
    }
    // Linked tasks are rendered as interactive chips inside the Linked tasks picker.
    if (!item.blocks.length) {
      parts.push(renderEmptyState('layers', 'is-purple', 'No blocks yet',
        'Add notes, checklists, links, files, code snippets, or a runnable procedure.',
        button('Add first block', () => showPicker(null, null), 'btn-primary', 'plus')));
    } else if (otherRoots.length) {
      const blocksHeader = node('div', '', 'remember-section-header');
      const bhTitle = node('h2', '', 'remember-section-title');
      bhTitle.append(svg('layers'), node('span', 'Blocks'));
      blocksHeader.append(bhTitle, node('span', String(otherRoots.length), 'remember-section-count'));
      parts.push(blocksHeader, stack, button('Add block', () => showPicker(null), 'remember-add-inline-btn remember-add-root-btn', 'plus'));
    } else {
      parts.push(button('Add block', () => showPicker(null), 'remember-add-inline-btn remember-add-root-btn', 'plus'));
    }

    const addRootResource = type => {
      const newBlock = {
        id: crypto.randomUUID(),
        parentId: null,
        type,
        title: '',
        body: '',
        optionalStep: false,
        requiredStepId: null,
        remindAt: null
      };
      checkpoint();
      item.blocks.push(newBlock);
      changed();
      renderEditorPreserveScroll();
      const el = document.getElementById(`remember-block-${newBlock.id}`);
      if (el) {
        if ('open' in el) el.open = true;
        el.scrollIntoView({ block: 'center', behavior: 'smooth' });
        el.querySelector('input, textarea')?.focus();
      }
    };

    const deleteRootResource = async (block, label) => {
      const ok = await confirmAction({
        title: `Delete ${label}?`,
        message: 'This will remove it from the item. You can still Undo.',
        confirmLabel: 'Delete',
        danger: true
      });
      if (!ok) return;
      checkpoint();
      item.blocks = item.blocks.filter(b => b.id !== block.id);
      changed();
      renderEditorPreserveScroll();
    };

    const editResources = node('div', '', 'remember-resources-body mt-3');

    if (rootFiles.length) {
      const filesGroup = node('section', '', 'remember-resource-group');
      const fHead = node('div', '', 'remember-resource-heading');
      const fSym = node('span', '', 'remember-resource-symbol');
      fSym.append(svg('file-text'));
      const fCopy = node('div', '', 'remember-resource-heading-copy');
      const fh = node('h3');
      fh.append(document.createTextNode('Files '), node('span', String(rootFiles.length), 'remember-resource-count'));
      fCopy.append(fh);
      fHead.append(fSym, fCopy, button('Add file', () => addRootResource('file'), 'btn-outline-secondary', 'plus'));
      const fItems = node('div', '', 'remember-resource-items');
      fItems.append(...rootFiles.map(renderBlock));
      filesGroup.append(fHead, fItems);
      editResources.append(filesGroup);
    }

    if (rootLinks.length) {
      const linksGroup = node('section', '', 'remember-resource-group');
      const lHead = node('div', '', 'remember-resource-heading');
      const lSym = node('span', '', 'remember-resource-symbol');
      lSym.append(svg('link'));
      const lCopy = node('div', '', 'remember-resource-heading-copy');
      const lh = node('h3');
      lh.append(document.createTextNode('Links '), node('span', String(rootLinks.length), 'remember-resource-count'));
      lCopy.append(lh);
      lHead.append(lSym, lCopy, button('Add link', () => addRootResource('link'), 'btn-outline-secondary', 'plus'));
      const lItems = node('div', '', 'remember-resource-items');
      for (const block of rootLinks) {
        if (!collapsed.has(block.id) && !(block.body || '').trim()) {
          lItems.append(renderBlock(block));
        } else {
          const val = (block.body || '').trim();
          let parsed = null;
          try {
            const u = new URL(val);
            if (u.protocol === 'http:' || u.protocol === 'https:') parsed = u;
          } catch { /* ignore */ }
          const detailsWrap = node('div', '', 'remember-edit-link-item');
          const row = node('div', '', 'attachment-row task-detail-reference');
          const iconSpan = node('span', '', 'task-editor-item-icon task-editor-link-icon remember-link-icon');
          iconSpan.setAttribute('aria-hidden', 'true');
          iconSpan.append(svg('link', 'btn-icon'));
          const info = node('div', '', 'attachment-name');
          info.append(
            node('strong', block.title || parsed?.hostname || 'Untitled link', 'attachment-filename'),
            Object.assign(node('small', val || 'No URL set', 'attachment-filesize'), { title: val })
          );
          const acts = node('div', '', 'inline-actions');
          if (parsed) {
            const openBtn = node('a', '', 'icon-button');
            openBtn.href = val;
            openBtn.target = '_blank';
            openBtn.rel = 'noopener noreferrer';
            openBtn.title = 'Open link in a new tab';
            openBtn.setAttribute('aria-label', `Open ${block.title || val} in a new tab`);
            openBtn.append(svg('external-link'));
            acts.append(openBtn);
          }
          const editToggle = node('button', '', 'icon-button');
          editToggle.type = 'button';
          editToggle.title = 'Edit link';
          editToggle.setAttribute('aria-label', `Edit link ${block.title || val}`);
          editToggle.append(svg('edit'));
          const editorSlot = node('div', '', 'mt-2');
          editorSlot.hidden = true;
          editToggle.addEventListener('click', () => {
            if (editorSlot.hidden) {
              editorSlot.replaceChildren(renderBlock(block));
              editorSlot.hidden = false;
              editorSlot.querySelector('input')?.focus();
            } else {
              editorSlot.hidden = true;
              renderEditorPreserveScroll();
            }
          });
          const delBtn = node('button', '', 'icon-button delete-action');
          delBtn.type = 'button';
          delBtn.title = 'Delete link';
          delBtn.setAttribute('aria-label', `Delete link ${block.title || val}`);
          delBtn.append(svg('trash'));
          delBtn.addEventListener('click', () => deleteRootResource(block, 'link'));
          acts.append(editToggle, delBtn);
          row.append(iconSpan, info, acts);
          detailsWrap.append(row, editorSlot);
          lItems.append(detailsWrap);
        }
      }
      linksGroup.append(lHead, lItems);
      editResources.append(linksGroup);
    }

    if (editResources.childElementCount) parts.push(editResources);

    editor.replaceChildren(...parts);
    syncHistoryButtons();
  }

  // Event bindings
  byId('new').addEventListener('click', () => open(null));
  byId('picker-search').addEventListener('input', renderPicker);
  byId('picker-search').addEventListener('keydown', event => {
    if (event.key === 'Enter') {
      const buttons = byId('picker-options').querySelectorAll('button');
      if (buttons.length === 1) {
        event.preventDefault();
        buttons[0].click();
      }
    }
  });
  byId('picker-options').addEventListener('keydown', event => {
    const items = [...byId('picker-options').querySelectorAll('button')];
    const idx = items.indexOf(document.activeElement);
    if (idx < 0 || !items.length) return;
    if (event.key === 'ArrowRight' || event.key === 'ArrowDown') {
      event.preventDefault();
      items[(idx + 1) % items.length].focus();
    } else if (event.key === 'ArrowLeft' || event.key === 'ArrowUp') {
      event.preventDefault();
      items[(idx - 1 + items.length) % items.length].focus();
    }
  });
  byId('picker-close').addEventListener('click', () => picker.close());
  byId('shortcuts-btn').addEventListener('click', () => {
    const opener = document.activeElement;
    if (!shortcutsDialog.open) {
      shortcutsDialog.addEventListener('close', () => {
        if (opener?.isConnected && opener.focus) opener.focus();
      }, { once: true });
      shortcutsDialog.showModal();
    }
  });
  byId('shortcuts-close').addEventListener('click', () => shortcutsDialog.close());
  for (const dlg of [picker, shortcutsDialog, collectionDialog]) {
    dlg.addEventListener('click', event => {
      if (event.target === dlg) dlg.dispatchEvent(new Event('cancel', { cancelable: true })) && dlg.close();
    });
  }
  confirmDialog.addEventListener('click', event => {
    if (event.target === confirmDialog) byId('confirm-cancel')?.click();
  });
  runDialog.addEventListener('click', event => {
    if (event.target === runDialog) runDialog.dispatchEvent(new Event('cancel', { cancelable: true })) && runDialog.close();
  });

  function refreshSearch() {
    const query = search.value;
    clearTimeout(searchTimer);
    searchTimer = setTimeout(async () => {
      try {
        await loadLibrary();
        if (query === search.value && !item) renderLibrary();
      } catch (error) {
        if (query === search.value) status(error.message, 'error');
      }
    }, 180);
  }

  search.addEventListener('keydown', event => {
    if (event.key === 'Escape' && search.value) {
      event.preventDefault();
      search.value = '';
      resultLimit = 48;
      searchClear.hidden = true;
      renderLibrary();
      refreshSearch();
    }
  });
  search.addEventListener('input', () => {
    resultLimit = 48;
    refreshSearch();
    searchClear.hidden = !search.value;
    renderLibrary();
  });
  searchClear.addEventListener('click', () => {
    search.value = '';
    resultLimit = 48;
    refreshSearch();
    searchClear.hidden = true;
    renderLibrary();
    search.focus();
  });
  byId('filter').addEventListener('change', renderLibrary);
  byId('sort').addEventListener('change', renderLibrary);

  const setListMode = next => {
    listView = next;
    persistLayout();
    renderLibrary();
  };
  byId('layout-grid').addEventListener('click', () => setListMode(false));
  byId('layout-list').addEventListener('click', () => setListMode(true));

  document.addEventListener('keydown', event => {
    if (!library || picker.open || runDialog.open || confirmDialog.open || collectionDialog.open || shortcutsDialog.open || vaultDialog?.open || vaultRekeyDialog?.open || window.FocusFilePreview?.isOpen()) return;
    if (!event.defaultPrevented && !event.isComposing && !event.altKey && !event.shiftKey &&
        (event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
      event.preventDefault();
      if (!item && view !== 'Secure vault') {
        search.focus();
        search.select();
      } else {
        navigate('All items').then(() => { if (!item) { search.focus(); search.select(); } });
      }
      return;
    }
    if (item && (event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 's') {
      event.preventDefault();
      save().then(ok => { if (ok) toast('Saved', 'success'); });
      return;
    }
    if (item && editorMode === 'edit' && (event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'z' &&
        !event.target.matches('input, textarea, select')) {
      event.preventDefault();
      if (event.shiftKey) restore(redo, undo);
      else restore(undo, redo);
      return;
    }
    if (item && editorMode === 'view' && event.key.toLowerCase() === 'e' && !event.ctrlKey && !event.metaKey && !event.altKey &&
        !event.target.matches('input, textarea, select, [contenteditable]')) {
      event.preventDefault();
      editorMode = 'edit';
      renderEditor();
      editor.querySelector('.remember-editor-title-input')?.focus();
      return;
    }
    if (!item && view !== 'Secure vault' && event.key.toLowerCase() === 'n' && !event.ctrlKey && !event.metaKey && !event.altKey &&
        !event.target.matches('input, textarea, select, [contenteditable]')) {
      event.preventDefault();
      open(null);
      return;
    }
    if (item && editorMode === 'edit' && event.key === '/' && !event.ctrlKey && !event.metaKey &&
        !event.target.matches('input, textarea, select, [contenteditable]')) {
      event.preventDefault();
      showPicker(null);
    }
  }, true);

  window.addEventListener('beforeunload', event => {
    if (dirty || inFlight || runNotesDirty) {
      event.preventDefault();
      event.returnValue = true;
    }
  });

  function openFromHash() {
    if (!library) return;
    const target = new URLSearchParams(location.hash.slice(1));
    const itemId = target.get('item');
    if (!itemId) return;
    const linked = library.items.find(entry => entry.id === itemId);
    if (linked) {
      history.replaceState(null, '', location.pathname + location.search);
      open(linked, target.get('block'));
    }
  }

  function buildPasswordSecretRow(entry, _vaultHelpers, showLock = false) {
    const box = node('div', '', 'remember-password-unlocked');
    const head = node('div', '', 'remember-password-unlocked-head');
    const titleWrap = node('div', '', 'remember-password-unlocked-title');
    const iconBadge = node('span', '', 'remember-password-icon is-unlocked');
    iconBadge.append(svg('shield'));
    const meta = node('div', '', 'remember-password-meta');
    meta.append(node('strong', entry.title || 'Secret'));
    if (entry.username) {
      const userLine = node('small', '');
      userLine.append(svg('user'), node('span', entry.username));
      meta.append(userLine);
    }
    titleWrap.append(iconBadge, meta);
    const actions = node('div', '', 'remember-password-unlocked-actions');
    const statusPill = node('span', '', 'remember-password-status-pill');
    statusPill.append(svg('check'), node('span', 'Unlocked'));
    actions.append(statusPill);
    if (showLock) {
      actions.append(button('Lock', () => {
        window.RememberVault?.lock?.();
        toast('Secure vault locked', 'info');
      }, 'btn-outline-secondary btn-sm', 'lock'));
    }
    head.append(titleWrap, actions);
    const secretRow = node('div', '', 'remember-password-secret-row');
    secretRow.append(svg('key', 'remember-password-secret-icon'));
    const input = node('input', '', 'form-control form-control-sm remember-password-secret-input');
    input.type = 'password';
    input.readOnly = true;
    input.value = entry.secret || '';
    input.setAttribute('aria-label', `${entry.title || 'Password'} secret`);
    input.addEventListener('focus', () => {
      if (input.type === 'text') input.select();
    });
    const toggleBtn = iconButton('eye', 'Show password', () => {
      const showing = input.type === 'text';
      input.type = showing ? 'password' : 'text';
      toggleBtn.title = showing ? 'Show password' : 'Hide password';
      toggleBtn.setAttribute('aria-label', showing ? 'Show password' : 'Hide password');
      toggleBtn.setAttribute('aria-pressed', String(!showing));
      const oldIcon = toggleBtn.querySelector('svg');
      if (oldIcon) oldIcon.replaceWith(svg(showing ? 'eye' : 'eye-off'));
    });
    toggleBtn.setAttribute('aria-pressed', 'false');
    const copyBtn = iconButton('copy', 'Copy password', async () => {
      if (window.RememberVault?.copySecret) {
        await window.RememberVault.copySecret(entry.secret || '', 'Password', true);
      } else {
        try {
          await navigator.clipboard.writeText(entry.secret || '');
          toast('Password copied', 'success');
        } catch {
          toast('Clipboard unavailable', 'error');
        }
      }
    });
    secretRow.append(input, toggleBtn, copyBtn);
    box.append(head, secretRow);
    return box;
  }

  window.addEventListener('remember-vault-change', () => {
    for (const el of document.querySelectorAll('[data-password-block-id]')) {
      el._refreshPasswordBlock?.();
    }
    for (const b of document.querySelectorAll('[data-password-badge-id]')) {
      b._refreshPasswordBadge?.();
    }
    if (!item && library && view !== 'Secure vault') {
      renderLibrary();
    }
  });

  window.addEventListener('hashchange', openFromHash);

  function bootLibrary() {
    status('');
    loadLibrary().then(() => {
      const filterEl = byId('filter');
      if (filterEl.options.length <= 1) {
        for (const [type, label] of Object.entries(types)) filterEl.add(new Option(label, type));
      }
      byId('new').disabled = false;
      const importBtn = byId('import-btn');
      if (importBtn) importBtn.disabled = false;
      renderLibrary();
      openFromHash();
      window.RememberVault?.ensureState?.({
        request,
        svg,
        toast,
        confirmAction,
        iconButton,
        csrfToken,
        baseUrl: root.dataset.url,
        previewFile,
        closeFilePreview
      }).then(() => {
        if (!item && library && view !== 'Secure vault') renderLibrary();
      }).catch(() => {});
    }).catch(error => {
      byId('new').disabled = true;
      const importBtn = byId('import-btn');
      if (importBtn) importBtn.disabled = true;
      const results = byId('results');
      if (results) {
        results.replaceChildren(
          renderEmptyState(
            'alert',
            'is-amber',
            'Could not load Remember',
            error.message || 'Check your connection and try again.',
            button('Retry', bootLibrary, 'btn-primary')
          )
        );
      }
      status(`Could not load Remember. ${error.message}`, 'error');
      toast(`Could not load Remember: ${error.message}`, 'error', { announce: false });
    });
  }

  async function importJsonFiles(files) {
    const fileList = Array.from(files || []).filter(Boolean);
    if (!fileList.length) return;
    const importBtn = byId('import-btn');
    if (importBtn) importBtn.disabled = true;

    const validTypes = new Set(Object.keys(types));
    const knownCollections = new Set(library?.collections || []);
    let importedCount = 0;
    let lastImported = null;
    const errors = [];

    const normalizeItemPayload = (raw, fallbackTitle) => {
      if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
        throw new Error('JSON must be a Remember item object or array of items.');
      }
      const title = typeof raw.title === 'string' && raw.title.trim()
        ? raw.title.trim().slice(0, 140)
        : (fallbackTitle || 'Imported item').slice(0, 140);
      const description = typeof raw.description === 'string' ? raw.description : '';
      const collection = typeof raw.collection === 'string' && raw.collection.trim()
        ? raw.collection.trim().slice(0, 120)
        : null;
      const tags = typeof raw.tags === 'string' ? raw.tags : '';
      const state = raw.state === 'archived' || raw.state === 'trash' ? raw.state : 'active';
      const pinned = Boolean(raw.pinned);

      const rawBlocks = Array.isArray(raw.blocks) ? raw.blocks : [];
      const idMap = new Map();
      for (const b of rawBlocks) {
        if (b && typeof b === 'object' && typeof b.id === 'string' && b.id) {
          idMap.set(b.id, crypto.randomUUID());
        }
      }
      const blocks = rawBlocks
        .filter(b => b && typeof b === 'object')
        .map(b => {
          const type = typeof b.type === 'string' && validTypes.has(b.type) ? b.type : 'text';
          const newId = (typeof b.id === 'string' && idMap.get(b.id)) || crypto.randomUUID();
          const parentId = typeof b.parentId === 'string' && idMap.has(b.parentId) ? idMap.get(b.parentId) : null;
          const requiredStepId = typeof b.requiredStepId === 'string' && idMap.has(b.requiredStepId) ? idMap.get(b.requiredStepId) : null;
          return {
            id: newId,
            parentId,
            type,
            title: typeof b.title === 'string' ? b.title : '',
            body: typeof b.body === 'string' ? b.body : '',
            optionalStep: Boolean(b.optionalStep),
            requiredStepId,
            remindAt: typeof b.remindAt === 'string' && b.remindAt ? b.remindAt : null
          };
        });

      return {
        id: crypto.randomUUID(),
        title,
        description,
        collection,
        tags,
        state,
        pinned,
        sourceTaskId: null,
        linkedTaskIds: [],
        revision: -1,
        blocks
      };
    };

    try {
      for (const file of fileList) {
        const baseName = file.name.replace(/\.json$/i, '').replace(/[-_]+/g, ' ').trim() || 'Imported item';
        let parsed;
        try {
          parsed = JSON.parse(await file.text());
        } catch {
          errors.push(`${file.name}: Invalid JSON file.`);
          continue;
        }
        const entries = Array.isArray(parsed)
          ? parsed
          : (Array.isArray(parsed?.items) ? parsed.items : [parsed]);
        if (!entries.length) {
          errors.push(`${file.name}: No items found.`);
          continue;
        }
        for (const entry of entries) {
          try {
            const payload = normalizeItemPayload(entry, entries.length === 1 ? baseName : 'Imported item');
            if (payload.collection && !knownCollections.has(payload.collection)) {
              try {
                await request('collections', { name: payload.collection });
                knownCollections.add(payload.collection);
              } catch {
                // Collection may already exist or be invalid; proceed without blocking import.
                payload.collection = null;
              }
            }
            const saved = await request('items', payload);
            payload.revision = saved?.revision ?? 0;
            importedCount++;
            lastImported = payload;
          } catch (err) {
            errors.push(`${file.name}: ${err?.message || 'Could not import item.'}`);
          }
        }
      }

      if (importedCount > 0) {
        await loadLibrary();
        if (importedCount === 1 && lastImported && errors.length === 0) {
          const fresh = library?.items?.find(entry => entry.id === lastImported.id) || lastImported;
          toast(`Imported "${fresh.title}"`, 'success');
          view = 'All items';
          renderLibrary();
          await open(fresh);
        } else {
          renderLibrary();
          toast(
            errors.length
              ? `Imported ${importedCount} item(s), ${errors.length} failed.`
              : `Imported ${importedCount} item(s)`,
            errors.length ? 'warning' : 'success'
          );
        }
      } else if (errors.length) {
        toast(errors[0], 'error');
      }
    } finally {
      if (importBtn) importBtn.disabled = false;
    }
  }

  byId('import-btn')?.addEventListener('click', () => byId('import-input')?.click());
  byId('import-input')?.addEventListener('change', event => {
    const input = event.target;
    if (input.files?.length) {
      importJsonFiles(input.files).finally(() => {
        input.value = '';
      });
    }
  });

  bootLibrary();
})();
