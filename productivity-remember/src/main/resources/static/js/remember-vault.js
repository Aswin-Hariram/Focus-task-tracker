(() => {
  const DEFAULT_ITERATIONS = 310000;
  const VERIFIER_TEXT = JSON.stringify({ check: 'focus-vault-v1' });
  const AUTO_LOCK_MS = 10 * 60 * 1000;
  const MAX_FILE_BYTES = 10 * 1024 * 1024;
  const MAX_FILES_PER_ENTRY = 25;
  const VAULT_LAYOUT_KEY = 'focus-remember-vault-layout';
  const TYPE_META = {
    password: { label: 'Password', icon: 'lock', color: '#2563eb' },
    note: { label: 'Secure note', icon: 'file-text', color: '#7c3aed' },
    api: { label: 'API key', icon: 'code', color: '#0891b2' },
    card: { label: 'Card', icon: 'shield', color: '#16a34a' },
    file: { label: 'Encrypted file', icon: 'paperclip', color: '#d97706' }
  };

  function loadVaultLayout() {
    try {
      const saved = localStorage.getItem(VAULT_LAYOUT_KEY);
      return saved ? saved === 'list' : true;
    } catch { return true; }
  }
  function persistVaultLayout(isList) {
    try { localStorage.setItem(VAULT_LAYOUT_KEY, isList ? 'list' : 'grid'); } catch { /* ignore */ }
  }

  let state = null;
  let cryptoKey = null;
  let decrypted = [];
  let decryptedFiles = [];
  let filterType = 'all';
  let filterCollection = 'all';
  let searchQuery = '';
  let vaultSort = 'updatedAt';
  let vaultListView = loadVaultLayout();
  let lockTimer = null;
  let lockDeadline = 0;
  let countdownInterval = null;
  let clipboardTimer = null;
  let containerRef = null;
  let helpersRef = null;
  let activityBound = false;

  function toBase64(bytes) {
    let bin = '';
    const arr = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
    for (let i = 0; i < arr.length; i++) bin += String.fromCharCode(arr[i]);
    return btoa(bin);
  }

  function fromBase64(b64) {
    const bin = atob(b64);
    const arr = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
    return arr;
  }

  function getVaultFileBadgeMeta(fileName = '', contentType = '') {
    const ext = (fileName.includes('.') ? fileName.split('.').pop() : '').toLowerCase().slice(0, 5);
    const mime = (contentType || '').toLowerCase();
    if (ext === 'pdf' || mime.includes('pdf')) return { kind: 'pdf', label: 'PDF' };
    if (['png', 'jpg', 'jpeg', 'gif', 'webp', 'svg', 'bmp', 'ico'].includes(ext) || mime.startsWith('image/')) {
      return { kind: 'image', label: ext ? ext.toUpperCase() : 'IMG' };
    }
    if (['xls', 'xlsx', 'csv', 'ods'].includes(ext) || mime.includes('spreadsheet') || mime.includes('excel') || mime.includes('csv')) {
      return { kind: 'sheet', label: ext ? ext.toUpperCase() : 'XLS' };
    }
    if (['doc', 'docx', 'odt', 'rtf', 'txt', 'md'].includes(ext) || mime.includes('word') || mime.startsWith('text/plain')) {
      return { kind: 'doc', label: ext ? ext.toUpperCase() : 'DOC' };
    }
    if (['zip', 'tar', 'gz', 'rar', '7z'].includes(ext) || mime.includes('zip') || mime.includes('compressed')) {
      return { kind: 'archive', label: ext ? ext.toUpperCase() : 'ZIP' };
    }
    if (['json', 'xml', 'yaml', 'yml', 'js', 'ts', 'sql', 'sh', 'py', 'java', 'html', 'css', 'pem', 'key', 'crt'].includes(ext)) {
      return { kind: 'code', label: ext.toUpperCase() };
    }
    return { kind: 'other', label: ext ? ext.toUpperCase() : 'FILE' };
  }

  function buildVaultFileRow(f, { pending = false, onDelete } = {}) {
    const badgeMeta = getVaultFileBadgeMeta(f.name, f.type);
    const row = makeEl('div', '', `attachment-row remember-file-row remember-vault-file-item${pending ? ' is-pending' : ''}`);
    const typeBadge = makeEl('span', '', `remember-file-type is-${badgeMeta.kind}`);
    typeBadge.setAttribute('aria-hidden', 'true');
    typeBadge.append(makeEl('span', badgeMeta.label, 'remember-file-ext'));

    const info = makeEl('div', '', 'attachment-name');
    if (pending) {
      const nameEl = makeEl('strong', f.name, 'attachment-filename');
      nameEl.title = f.name;
      info.append(nameEl);
    } else {
      const nameEl = makeEl('button', f.name, 'attachment-filename attachment-filename-btn');
      nameEl.type = 'button';
      nameEl.title = `Preview ${f.name}`;
      nameEl.addEventListener('click', () => previewVaultFile(f));
      info.append(nameEl);
    }

    const metaEl = makeEl('div', '', 'remember-file-meta');
    metaEl.append(makeEl('span', badgeMeta.label, `remember-file-kind-pill is-${badgeMeta.kind}`));
    metaEl.append(makeEl('span', formatBytes(f.size ?? f.sizeBytes ?? 0), 'remember-file-size'));
    if (pending) {
      metaEl.append(makeEl('span', 'Pending upload', 'remember-vault-file-status is-pending'));
    } else {
      const encPill = makeEl('span', '', 'remember-vault-file-status');
      encPill.append(helpersRef.svg('lock'), makeEl('span', 'Encrypted'));
      metaEl.append(encPill);
    }
    info.append(metaEl);

    const actions = makeEl('div', '', 'inline-actions remember-file-actions');
    if (!pending) {
      const previewBtn = helpersRef.iconButton('eye', `Preview ${f.name}`, () => previewVaultFile(f));
      previewBtn.classList.add('preview-action');
      const dlBtn = helpersRef.iconButton('download', `Download ${f.name}`, () => downloadAndDecryptFile(f));
      dlBtn.classList.add('download-action');
      actions.append(previewBtn, dlBtn);
    }
    if (onDelete) {
      const delBtn = helpersRef.iconButton('trash', pending ? `Remove ${f.name}` : `Delete ${f.name}`, onDelete, 'is-danger');
      delBtn.classList.add('delete-action');
      actions.append(delBtn);
    }

    row.append(typeBadge, info, actions);
    return row;
  }

  function formatBytes(bytes) {
    if (!Number.isFinite(bytes) || bytes < 1024) return `${Math.max(0, bytes || 0)} B`;
    if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
    return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
  }

  function formatRelativeTime(iso) {
    if (!iso) return '';
    const date = new Date(iso);
    if (Number.isNaN(date.getTime())) return '';
    const diffSec = Math.floor((Date.now() - date.getTime()) / 1000);
    if (diffSec < 60) return 'Updated just now';
    if (diffSec < 3600) return `Updated ${Math.floor(diffSec / 60)}m ago`;
    if (diffSec < 86400) return `Updated ${Math.floor(diffSec / 3600)}h ago`;
    return `Updated ${date.toLocaleDateString()}`;
  }

  function formatRemaining(ms) {
    const total = Math.max(0, Math.ceil(ms / 1000));
    const min = Math.floor(total / 60);
    const sec = total % 60;
    return min > 0 ? `${min}m ${String(sec).padStart(2, '0')}s` : `${sec}s`;
  }

  async function deriveKey(passphrase, saltBytes, iterations) {
    const enc = new TextEncoder();
    const baseKey = await crypto.subtle.importKey('raw', enc.encode(passphrase), 'PBKDF2', false, ['deriveKey']);
    return crypto.subtle.deriveKey(
      { name: 'PBKDF2', salt: saltBytes, iterations, hash: 'SHA-256' },
      baseKey,
      { name: 'AES-GCM', length: 256 },
      false,
      ['encrypt', 'decrypt']
    );
  }

  async function encryptJson(key, obj) {
    const iv = crypto.getRandomValues(new Uint8Array(12));
    const enc = new TextEncoder();
    const ct = await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, key, enc.encode(JSON.stringify(obj)));
    return { iv: toBase64(iv), ciphertext: toBase64(ct) };
  }

  async function decryptJson(key, ivB64, ctB64) {
    const pt = await crypto.subtle.decrypt(
      { name: 'AES-GCM', iv: fromBase64(ivB64) },
      key,
      fromBase64(ctB64)
    );
    return JSON.parse(new TextDecoder().decode(pt));
  }

  async function encryptBytes(key, buffer) {
    const iv = crypto.getRandomValues(new Uint8Array(12));
    const ct = await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, key, buffer);
    return { iv: toBase64(iv), ciphertext: new Uint8Array(ct) };
  }

  async function decryptBytes(key, ivB64, ctBuffer) {
    const pt = await crypto.subtle.decrypt(
      { name: 'AES-GCM', iv: fromBase64(ivB64) },
      key,
      ctBuffer
    );
    return new Uint8Array(pt);
  }

  function generatePassword(length = 20) {
    const alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789!@#$%^&*-_=+';
    const bytes = crypto.getRandomValues(new Uint8Array(length));
    return Array.from(bytes, b => alphabet[b % alphabet.length]).join('');
  }

  function strengthScore(pw) {
    let score = 0;
    if (pw.length >= 8) score++;
    if (pw.length >= 12) score++;
    if (/[A-Z]/.test(pw) && /[a-z]/.test(pw)) score++;
    if (/\d/.test(pw) && /[^A-Za-z0-9]/.test(pw)) score++;
    return score;
  }

  function updateCountdownLabel() {
    const el = document.getElementById('remember-vault-countdown');
    if (!el || !cryptoKey) return;
    el.textContent = `Auto-locks in ${formatRemaining(lockDeadline - Date.now())}`;
  }

  function onUserActivity() {
    if (cryptoKey) resetAutoLock();
  }

  function bindActivityListeners() {
    if (activityBound) return;
    activityBound = true;
    document.addEventListener('pointerdown', onUserActivity, { passive: true });
    document.addEventListener('keydown', onUserActivity, { passive: true });
  }

  function resetAutoLock() {
    clearTimeout(lockTimer);
    if (cryptoKey) {
      lockDeadline = Date.now() + AUTO_LOCK_MS;
      lockTimer = setTimeout(() => {
        lock();
        if (containerRef && helpersRef) {
          helpersRef.toast('Vault locked due to inactivity', 'info');
          renderView();
        }
      }, AUTO_LOCK_MS);
      if (!countdownInterval) {
        countdownInterval = setInterval(updateCountdownLabel, 1000);
      }
      updateCountdownLabel();
    }
  }

  function emitVaultChange(detail) {
    try {
      window.dispatchEvent(new CustomEvent('remember-vault-change', { detail: { unlocked: Boolean(cryptoKey), ...detail } }));
    } catch { /* ignore */ }
  }

  function lock() {
    clearTimeout(lockTimer);
    clearInterval(countdownInterval);
    clearTimeout(clipboardTimer);
    countdownInterval = null;
    lockDeadline = 0;
    cryptoKey = null;
    decrypted = [];
    decryptedFiles = [];
    searchQuery = '';
    filterType = 'all';
    filterCollection = 'all';
    for (const dlgId of ['remember-vault-dialog', 'remember-vault-rekey-dialog', 'remember-vault-unlock-dialog']) {
      const dialog = document.getElementById(dlgId);
      if (dialog?.open) dialog.close();
    }
    helpersRef?.closeFilePreview?.();
    const form = document.getElementById('remember-vault-form');
    if (form) form.onsubmit = null;
    for (const id of [
      'remember-vault-name', 'remember-vault-username', 'remember-vault-secret',
      'remember-vault-secret-multi', 'remember-vault-url', 'remember-vault-notes',
      'remember-vault-rekey-current', 'remember-vault-rekey-new', 'remember-vault-rekey-confirm'
    ]) {
      const el = document.getElementById(id);
      if (el) el.value = '';
    }
    emitVaultChange({ unlocked: false });
  }

  function vaultBaseUrl() {
    return helpersRef?.baseUrl || document.getElementById('remember')?.dataset?.url || '/remember';
  }

  async function multipartRequest(path, formData) {
    const headers = { Accept: 'application/json' };
    const token = helpersRef?.csrfToken?.();
    if (token) headers['X-CSRF-TOKEN'] = token;
    const response = await fetch(`${vaultBaseUrl()}/${path}`, {
      method: 'POST',
      headers,
      body: formData,
      cache: 'no-store',
      credentials: 'same-origin'
    });
    if (!response.ok) {
      const detail = await response.json().catch(() => ({}));
      const error = new Error(detail.detail || detail.message || `Request failed (${response.status}).`);
      error.status = response.status;
      throw error;
    }
    return response.json();
  }

  async function fetchEncryptedFileBytes(fileId) {
    const response = await fetch(`${vaultBaseUrl()}/vault/files/download?id=${encodeURIComponent(fileId)}`, {
      cache: 'no-store',
      credentials: 'same-origin'
    });
    if (!response.ok) {
      const detail = await response.json().catch(() => ({}));
      throw new Error(detail.detail || detail.message || `Could not download file (${response.status}).`);
    }
    return response.arrayBuffer();
  }

  async function loadState() {
    state = await helpersRef.request('vault');
    if (state && !Array.isArray(state.files)) state.files = [];
  }

  async function uploadEncryptedFile(entryId, file) {
    if (!file) throw new Error('Choose a file to encrypt.');
    if (file.size <= 0) throw new Error(`"${file.name}" is empty.`);
    if (file.size > MAX_FILE_BYTES) throw new Error(`"${file.name}" exceeds the 10 MB limit.`);
    const existingCount = decryptedFiles.filter(f => f.entryId === entryId).length;
    if (existingCount >= MAX_FILES_PER_ENTRY) {
      throw new Error(`File limit reached (${MAX_FILES_PER_ENTRY} files per entry).`);
    }
    const rawBytes = await file.arrayBuffer();
    const encFile = await encryptBytes(cryptoKey, rawBytes);
    const metaObj = {
      name: file.name || 'file',
      type: file.type || 'application/octet-stream',
      size: file.size
    };
    const encMeta = await encryptJson(cryptoKey, metaObj);
    const formData = new FormData();
    formData.append('entryId', entryId);
    formData.append('metaIv', encMeta.iv);
    formData.append('metaCt', encMeta.ciphertext);
    formData.append('fileIv', encFile.iv);
    formData.append('file', new Blob([encFile.ciphertext], { type: 'application/octet-stream' }), 'vault-file.enc');
    const saved = await multipartRequest('vault/files', formData);
    state.files.unshift(saved);
    const decoded = {
      id: saved.id,
      entryId: saved.entryId,
      metaIv: saved.metaIv,
      metaCt: saved.metaCt,
      fileIv: saved.fileIv,
      sizeBytes: saved.sizeBytes,
      createdAt: saved.createdAt,
      ...metaObj
    };
    decryptedFiles.unshift(decoded);
    resetAutoLock();
    return decoded;
  }

  function previewVaultFile(fileMeta) {
    if (!helpersRef?.previewFile) {
      downloadAndDecryptFile(fileMeta);
      return;
    }
    resetAutoLock();
    helpersRef.previewFile({
      name: fileMeta.name || 'encrypted-file',
      contentType: fileMeta.type || '',
      sizeBytes: fileMeta.size ?? fileMeta.sizeBytes ?? 0,
      sourceLabel: 'Decrypted locally',
      loadBlob: async () => {
        const encBuf = await fetchEncryptedFileBytes(fileMeta.id);
        const plainBytes = await decryptBytes(cryptoKey, fileMeta.fileIv, encBuf);
        resetAutoLock();
        return new Blob([plainBytes], { type: fileMeta.type || 'application/octet-stream' });
      },
      onDownload: () => downloadAndDecryptFile(fileMeta)
    });
  }

  async function downloadAndDecryptFile(fileMeta) {
    try {
      const encBuf = await fetchEncryptedFileBytes(fileMeta.id);
      const plainBytes = await decryptBytes(cryptoKey, fileMeta.fileIv, encBuf);
      const blob = new Blob([plainBytes], { type: fileMeta.type || 'application/octet-stream' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = fileMeta.name || 'vault-file';
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 5000);
      resetAutoLock();
      helpersRef.toast(`Decrypted "${fileMeta.name}"`, 'success');
    } catch (error) {
      helpersRef.toast(error.message || 'Could not decrypt file.', 'error');
    }
  }

  async function deleteVaultFile(fileMeta) {
    const ok = await helpersRef.confirmAction({
      title: `Delete "${fileMeta.name}"?`,
      message: 'This encrypted file will be permanently deleted from your vault.',
      confirmLabel: 'Delete file',
      danger: true
    });
    if (!ok) return false;
    await helpersRef.request('vault/files/delete', { id: fileMeta.id });
    decryptedFiles = decryptedFiles.filter(f => f.id !== fileMeta.id);
    state.files = state.files.filter(f => f.id !== fileMeta.id);
    resetAutoLock();
    helpersRef.toast('Encrypted file deleted', 'success');
    return true;
  }

  function makeEl(tag, text, className) {
    const el = document.createElement(tag);
    if (text) el.textContent = text;
    if (className) el.className = className;
    return el;
  }

  function makeBtn(label, onClick, cls = 'btn-outline-secondary', iconName) {
    const btn = makeEl('button', '', `btn btn-sm ${cls}`);
    btn.type = 'button';
    if (iconName) btn.append(helpersRef.svg(iconName));
    if (label) btn.append(makeEl('span', label));
    btn.addEventListener('click', onClick);
    return btn;
  }

  async function copySecret(text, label, autoClear = false) {
    try {
      await navigator.clipboard.writeText(text);
      helpersRef.toast(autoClear ? `${label} copied (attempts to clear in 30s)` : `${label} copied`, 'success');
      resetAutoLock();
      if (autoClear) {
        clearTimeout(clipboardTimer);
        clipboardTimer = setTimeout(async () => {
          try {
            const current = await navigator.clipboard.readText();
            if (current === text) await navigator.clipboard.writeText('');
          } catch {
            // Clipboard read permission may be unavailable; ignore silently.
          }
        }, 30000);
      }
    } catch {
      helpersRef.toast('Clipboard unavailable', 'error');
    }
  }

  function makePassphraseInput(placeholder) {
    const input = makeEl('input', '', 'form-control');
    const supportsTextMask = CSS.supports('-webkit-text-security', 'disc');
    input.autocomplete = 'off';
    input.spellcheck = false;
    input.setAttribute('autocapitalize', 'off');
    input.placeholder = placeholder;

    function setMasked(masked) {
      input.type = masked && !supportsTextMask ? 'password' : 'text';
      if (supportsTextMask) {
        input.style.setProperty('-webkit-text-security', masked ? 'disc' : 'none');
      }
    }

    let masked = true;
    setMasked(masked);
    const makeEyeSvg = isMasked => {
      const iconFn = helpersRef?.svg;
      if (iconFn) return iconFn(isMasked ? 'eye' : 'eye-off');
      const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
      s.setAttribute('viewBox', '0 0 24 24');
      s.setAttribute('fill', 'none');
      s.setAttribute('stroke', 'currentColor');
      s.setAttribute('stroke-width', '2');
      s.setAttribute('stroke-linecap', 'round');
      s.setAttribute('stroke-linejoin', 'round');
      s.innerHTML = isMasked
        ? '<path d="M2 12s3-7 10-7 10 7 10 7-3 7-10 7-10-7-10-7Z"/><circle cx="12" cy="12" r="3"/>'
        : '<path d="M9.88 9.88a3 3 0 1 0 4.24 4.24"/><path d="M10.73 5.08A10.43 10.43 0 0 1 12 5c7 0 10 7 10 7a13.16 13.16 0 0 1-1.67 2.68"/><path d="M6.61 6.61A13.526 13.526 0 0 0 2 12s3 7 10 7a9.74 9.74 0 0 0 5.39-1.61"/><line x1="2" y1="2" x2="22" y2="22"/>';
      return s;
    };
    const toggle = makeEl('button', '', 'icon-button');
    toggle.type = 'button';
    toggle.title = 'Show passphrase';
    toggle.setAttribute('aria-label', 'Show passphrase');
    toggle.setAttribute('aria-pressed', 'false');
    toggle.append(makeEyeSvg(true));
    toggle.addEventListener('click', () => {
      masked = !masked;
      setMasked(masked);
      toggle.title = masked ? 'Show passphrase' : 'Hide passphrase';
      toggle.setAttribute('aria-label', masked ? 'Show passphrase' : 'Hide passphrase');
      toggle.setAttribute('aria-pressed', String(!masked));
      toggle.replaceChildren(makeEyeSvg(masked));
    });
    return { input, toggle };
  }

  function exportEncryptedBackup() {
    const payload = {
      format: 'focus-vault-encrypted-backup-v1',
      exportedAt: new Date().toISOString(),
      config: state.config,
      entries: state.entries,
      filesMeta: state.files
    };
    const blob = new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `focus-vault-backup-${new Date().toISOString().slice(0, 10)}.json`;
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 5000);
    resetAutoLock();
    helpersRef.toast('Encrypted vault backup downloaded', 'success');
  }

  function openRekeyModal() {
    const dialog = document.getElementById('remember-vault-rekey-dialog');
    const form = document.getElementById('remember-vault-rekey-form');
    const curEl = document.getElementById('remember-vault-rekey-current');
    const newEl = document.getElementById('remember-vault-rekey-new');
    const confirmEl = document.getElementById('remember-vault-rekey-confirm');
    const meterEl = document.getElementById('remember-vault-rekey-meter');
    const strengthEl = document.getElementById('remember-vault-rekey-strength');
    const progressEl = document.getElementById('remember-vault-rekey-progress');
    const errEl = document.getElementById('remember-vault-rekey-error');
    const saveBtn = document.getElementById('remember-vault-rekey-save');
    const closeBtn = document.getElementById('remember-vault-rekey-close');
    const cancelBtn = document.getElementById('remember-vault-rekey-cancel');
    if (!dialog || !form) return;

    const opener = document.activeElement;
    let isRekeying = false;
    const togglePairs = [
      [curEl, document.getElementById('remember-vault-rekey-current-toggle'), 'current passphrase'],
      [newEl, document.getElementById('remember-vault-rekey-new-toggle'), 'new passphrase'],
      [confirmEl, document.getElementById('remember-vault-rekey-confirm-toggle'), 'confirm passphrase']
    ];
    for (const [input, btn, label] of togglePairs) {
      input.type = 'password';
      if (btn) {
        btn.textContent = 'Show';
        btn.setAttribute('aria-pressed', 'false');
        btn.setAttribute('aria-label', `Show ${label}`);
        btn.onclick = () => {
          const showing = input.type === 'text';
          input.type = showing ? 'password' : 'text';
          btn.textContent = showing ? 'Show' : 'Hide';
          btn.setAttribute('aria-pressed', String(!showing));
          btn.setAttribute('aria-label', `${showing ? 'Show' : 'Hide'} ${label}`);
        };
      }
    }

    curEl.value = '';
    newEl.value = '';
    confirmEl.value = '';
    meterEl.style.width = '0%';
    meterEl.dataset.strength = '0';
    strengthEl.textContent = 'Enter a new passphrase to check strength';
    progressEl.hidden = true;
    progressEl.textContent = '';
    errEl.hidden = true;
    errEl.textContent = '';
    saveBtn.disabled = false;
    saveBtn.removeAttribute('aria-busy');
    saveBtn.textContent = 'Update passphrase';
    if (closeBtn) closeBtn.disabled = false;
    if (cancelBtn) cancelBtn.disabled = false;

    const strengthLabels = ['Too short', 'Weak', 'Fair', 'Good', 'Strong'];
    const onNewInput = () => {
      const score = strengthScore(newEl.value);
      meterEl.style.width = `${score * 25}%`;
      meterEl.dataset.strength = String(score);
      strengthEl.textContent = newEl.value ? `Strength: ${strengthLabels[score]}` : 'Enter a new passphrase to check strength';
    };
    const setBusy = busy => {
      isRekeying = busy;
      saveBtn.disabled = busy;
      if (closeBtn) closeBtn.disabled = busy;
      if (cancelBtn) cancelBtn.disabled = busy;
      if (busy) {
        saveBtn.setAttribute('aria-busy', 'true');
        saveBtn.textContent = 'Updating…';
      } else {
        saveBtn.removeAttribute('aria-busy');
        saveBtn.textContent = 'Update passphrase';
      }
    };
    const close = () => {
      if (isRekeying) return;
      newEl.removeEventListener('input', onNewInput);
      dialog.removeEventListener('cancel', onCancel);
      dialog.removeEventListener('click', onBackdrop);
      form.onsubmit = null;
      curEl.value = '';
      newEl.value = '';
      confirmEl.value = '';
      for (const [, btn] of togglePairs) {
        if (btn) btn.onclick = null;
      }
      if (dialog.open) dialog.close();
      if (opener?.isConnected && opener.focus) opener.focus();
    };
    const onCancel = e => {
      e.preventDefault();
      if (!isRekeying) close();
    };
    const onBackdrop = e => {
      if (e.target === dialog && !isRekeying) close();
    };

    newEl.addEventListener('input', onNewInput);
    dialog.addEventListener('cancel', onCancel);
    dialog.addEventListener('click', onBackdrop);
    if (closeBtn) closeBtn.onclick = close;
    if (cancelBtn) cancelBtn.onclick = close;

    form.onsubmit = async event => {
      event.preventDefault();
      if (isRekeying) return;
      errEl.hidden = true;
      progressEl.hidden = true;
      const curPw = curEl.value;
      const newPw = newEl.value;
      if (!curPw) {
        errEl.textContent = 'Enter your current master passphrase.';
        errEl.hidden = false;
        curEl.focus();
        return;
      }
      if (newPw.length < 8) {
        errEl.textContent = 'New passphrase must be at least 8 characters.';
        errEl.hidden = false;
        newEl.focus();
        return;
      }
      if (newPw !== confirmEl.value) {
        errEl.textContent = 'New passphrases do not match.';
        errEl.hidden = false;
        confirmEl.focus();
        return;
      }
      setBusy(true);
      try {
        progressEl.hidden = false;
        progressEl.textContent = 'Verifying current passphrase…';
        const cfg = state.config;
        const oldKey = await deriveKey(curPw, fromBase64(cfg.salt), cfg.iterations);
        const check = await decryptJson(oldKey, cfg.verifierIv, cfg.verifierCt);
        if (check?.check !== 'focus-vault-v1') throw new Error('Current passphrase is incorrect.');

        progressEl.textContent = 'Deriving new encryption key…';
        const newSalt = crypto.getRandomValues(new Uint8Array(16));
        const newKey = await deriveKey(newPw, newSalt, DEFAULT_ITERATIONS);
        const newVerifier = await encryptJson(newKey, JSON.parse(VERIFIER_TEXT));

        progressEl.textContent = `Re-encrypting ${decrypted.length} secret${decrypted.length === 1 ? '' : 's'}…`;
        const reencryptedEntries = [];
        for (const entry of decrypted) {
          if (entry.corrupted) {
            throw new Error('Cannot change passphrase while unreadable entries exist. Delete or repair them first.');
          }
          const payload = {
            type: entry.type,
            title: entry.title,
            username: entry.username || '',
            secret: entry.secret || '',
            url: entry.url || '',
            notes: entry.notes || '',
            collection: entry.collection || '',
            linkedItemId: entry.linkedItemId || ''
          };
          const enc = await encryptJson(newKey, payload);
          reencryptedEntries.push({
            id: entry.id,
            iv: enc.iv,
            ciphertext: enc.ciphertext,
            revision: entry.revision
          });
        }

        // Re-encrypt vault files before finalizing so we abort cleanly if any download/decrypt fails.
        const preparedFiles = [];
        for (let i = 0; i < decryptedFiles.length; i++) {
          const f = decryptedFiles[i];
          progressEl.textContent = `Re-encrypting file ${i + 1} of ${decryptedFiles.length} (${f.name})…`;
          const encBuf = await fetchEncryptedFileBytes(f.id);
          const plainBytes = await decryptBytes(oldKey, f.fileIv, encBuf);
          const newEncFile = await encryptBytes(newKey, plainBytes);
          const newEncMeta = await encryptJson(newKey, { name: f.name, type: f.type, size: f.size });
          preparedFiles.push({ id: f.id, newEncFile, newEncMeta, original: f });
        }

        progressEl.textContent = 'Saving updated vault configuration…';
        const newConfig = {
          salt: toBase64(newSalt),
          iterations: DEFAULT_ITERATIONS,
          verifierIv: newVerifier.iv,
          verifierCt: newVerifier.ciphertext
        };
        await helpersRef.request('vault/rekey', { config: newConfig, entries: reencryptedEntries });

        for (let i = 0; i < preparedFiles.length; i++) {
          const pf = preparedFiles[i];
          progressEl.textContent = `Uploading re-encrypted file ${i + 1} of ${preparedFiles.length}…`;
          const fd = new FormData();
          fd.append('id', pf.id);
          fd.append('metaIv', pf.newEncMeta.iv);
          fd.append('metaCt', pf.newEncMeta.ciphertext);
          fd.append('fileIv', pf.newEncFile.iv);
          fd.append('file', new Blob([pf.newEncFile.ciphertext], { type: 'application/octet-stream' }), 'vault-file.enc');
          await multipartRequest('vault/files/replace', fd);
        }

        cryptoKey = newKey;
        await loadState();
        // Refresh decrypted revision numbers and file metadata references.
        decrypted = decrypted.map(e => {
          const raw = state.entries.find(r => r.id === e.id);
          return raw ? { ...e, revision: raw.revision, updatedAt: raw.updatedAt } : e;
        });
        decryptedFiles = decryptedFiles.map(f => {
          const raw = state.files.find(r => r.id === f.id);
          return raw ? { ...f, metaIv: raw.metaIv, metaCt: raw.metaCt, fileIv: raw.fileIv, sizeBytes: raw.sizeBytes } : f;
        });
        resetAutoLock();
        setBusy(false);
        close();
        helpersRef.toast('Master passphrase updated', 'success');
        renderView();
      } catch (error) {
        errEl.textContent = error.message || 'Could not update passphrase.';
        errEl.hidden = false;
        progressEl.hidden = true;
        setBusy(false);
      }
    };

    if (!dialog.open) dialog.showModal();
    curEl.focus();
  }

  function renderSetup(container) {
    const card = makeEl('div', '', 'remember-vault-gate surface');
    const iconBox = makeEl('div', '', 'remember-empty-icon is-purple');
    iconBox.append(helpersRef.svg('shield'));
    const title = makeEl('h2', 'Set up Secure vault', 'remember-vault-gate-title');
    const desc = makeEl('p', 'Secrets and files are encrypted in your browser using AES-256-GCM before being saved. Focus never stores or sees your passphrase.', 'remember-vault-gate-desc');

    const form = makeEl('form', '', 'remember-vault-gate-form');
    form.noValidate = true;
    form.autocomplete = 'off';

    const pwLabel = makeEl('label', '', 'd-block text-start');
    pwLabel.append(makeEl('span', 'Master passphrase', 'remember-field-label'));
    const pwGroup = makeEl('div', '', 'remember-vault-pw-group');
    const { input: pwInput, toggle: pwToggle } = makePassphraseInput('At least 8 characters…');
    const pwWrap = makeEl('div', '', 'remember-input-wrap');
    pwWrap.append(helpersRef.svg('lock', 'remember-input-icon'), pwInput);
    pwGroup.append(pwWrap, pwToggle);
    pwLabel.append(pwGroup);

    const meterWrap = makeEl('div', '', 'remember-vault-meter');
    const meterFill = makeEl('div', '', 'remember-vault-meter-fill');
    const meterLabel = makeEl('small', 'Enter a passphrase to check strength', 'text-muted d-block text-start mt-1');
    meterWrap.append(meterFill);
    const strengthLabels = ['Too short', 'Weak', 'Fair', 'Good', 'Strong'];
    pwInput.addEventListener('input', () => {
      const score = strengthScore(pwInput.value);
      meterFill.style.width = `${score * 25}%`;
      meterFill.dataset.strength = String(score);
      meterLabel.textContent = pwInput.value ? `Strength: ${strengthLabels[score]}` : 'Enter a passphrase to check strength';
    });

    const confirmLabel = makeEl('label', '', 'd-block text-start mt-2');
    confirmLabel.append(makeEl('span', 'Confirm passphrase', 'remember-field-label'));
    const confirmGroup = makeEl('div', '', 'remember-vault-pw-group');
    const { input: confirmInput, toggle: confirmToggle } = makePassphraseInput('Re-enter passphrase…');
    const confirmWrap = makeEl('div', '', 'remember-input-wrap');
    confirmWrap.append(helpersRef.svg('shield', 'remember-input-icon'), confirmInput);
    confirmGroup.append(confirmWrap, confirmToggle);
    confirmLabel.append(confirmGroup);

    const err = makeEl('p', '', 'small text-danger mt-2 mb-0 text-start');
    err.setAttribute('role', 'alert');
    err.hidden = true;

    const note = makeEl('div', 'Important: Focus cannot recover a forgotten passphrase. Keep a safe backup copy.', 'remember-vault-note mt-3');
    const submit = makeEl('button', '', 'btn btn-primary w-100 mt-3');
    submit.type = 'submit';
    submit.append(helpersRef.svg('lock'), makeEl('span', 'Create encrypted vault'));

    form.addEventListener('submit', async event => {
      event.preventDefault();
      err.hidden = true;
      const pw = pwInput.value;
      if (pw.length < 8) {
        err.textContent = 'Passphrase must be at least 8 characters.';
        err.hidden = false;
        pwInput.focus();
        return;
      }
      if (pw !== confirmInput.value) {
        err.textContent = 'Passphrases do not match.';
        err.hidden = false;
        confirmInput.focus();
        return;
      }
      submit.disabled = true;
      submit.setAttribute('aria-busy', 'true');
      const prevSubmitText = submit.textContent;
      submit.textContent = 'Creating vault…';
      try {
        const salt = crypto.getRandomValues(new Uint8Array(16));
        const key = await deriveKey(pw, salt, DEFAULT_ITERATIONS);
        const verifier = await encryptJson(key, JSON.parse(VERIFIER_TEXT));
        await helpersRef.request('vault/setup', {
          salt: toBase64(salt),
          iterations: DEFAULT_ITERATIONS,
          verifierIv: verifier.iv,
          verifierCt: verifier.ciphertext
        });
        cryptoKey = key;
        decrypted = [];
        decryptedFiles = [];
        await loadState();
        bindActivityListeners();
        resetAutoLock();
        helpersRef.toast('Secure vault created and unlocked', 'success');
        renderView();
      } catch (error) {
        err.textContent = error.message || 'Could not set up vault.';
        err.hidden = false;
        submit.disabled = false;
        submit.removeAttribute('aria-busy');
        submit.textContent = prevSubmitText;
      }
    });

    form.append(pwLabel, meterWrap, meterLabel, confirmLabel, err, note, submit);
    const trustStrip = makeEl('div', '', 'remember-vault-trust-strip');
    for (const [icon, label] of [['shield', 'AES-256-GCM'], ['lock', 'Zero-knowledge'], ['clock', '10m auto-lock']]) {
      const pill = makeEl('span', '', 'remember-vault-trust-pill');
      pill.append(helpersRef.svg(icon), makeEl('span', label));
      trustStrip.append(pill);
    }
    card.append(iconBox, title, desc, trustStrip, form);
    container.replaceChildren(card);
    pwInput.focus();
  }

  function renderLocked(container) {
    const card = makeEl('div', '', 'remember-vault-gate surface');
    const iconBox = makeEl('div', '', 'remember-empty-icon is-blue');
    iconBox.append(helpersRef.svg('lock'));
    const title = makeEl('h2', 'Vault is locked', 'remember-vault-gate-title');
    const count = state.entries.length;
    const fileCount = state.files.length;
    const summaryParts = [`${count} encrypted secret${count === 1 ? '' : 's'}`];
    if (fileCount > 0) summaryParts.push(`${fileCount} encrypted file${fileCount === 1 ? '' : 's'}`);
    const desc = makeEl('p', `${summaryParts.join(' and ')} stored safely. Enter your master passphrase to unlock.`, 'remember-vault-gate-desc');

    const form = makeEl('form', '', 'remember-vault-gate-form');
    form.noValidate = true;
    form.autocomplete = 'off';

    const pwLabel = makeEl('label', '', 'd-block text-start');
    pwLabel.append(makeEl('span', 'Master passphrase', 'remember-field-label'));
    const pwGroup = makeEl('div', '', 'remember-vault-pw-group');
    const { input: pwInput, toggle: pwToggle } = makePassphraseInput('Enter your vault passphrase…');
    const pwWrap = makeEl('div', '', 'remember-input-wrap');
    pwWrap.append(helpersRef.svg('lock', 'remember-input-icon'), pwInput);
    pwGroup.append(pwWrap, pwToggle);
    pwLabel.append(pwGroup);

    const err = makeEl('p', '', 'small text-danger mt-2 mb-0 text-start');
    err.setAttribute('role', 'alert');
    err.hidden = true;

    const submit = makeEl('button', '', 'btn btn-primary w-100 mt-3');
    submit.type = 'submit';
    submit.append(helpersRef.svg('lock'), makeEl('span', 'Unlock vault'));

    const resetBtn = makeEl('button', 'Forgot passphrase? Reset vault', 'btn btn-link btn-sm text-danger mt-3 p-0');
    resetBtn.type = 'button';
    resetBtn.addEventListener('click', async () => {
      const confirmed = await new Promise(resolve => {
        const opener = document.activeElement;
        const dlg = makeEl('dialog', '', 'remember-dialog remember-confirm-dialog');
        dlg.setAttribute('aria-labelledby', 'remember-vault-reset-title');
        const body = makeEl('div', '', 'remember-dialog-body');
        const heading = makeEl('h2', 'Reset Secure vault?', 'remember-dialog-title mb-2');
        heading.id = 'remember-vault-reset-title';
        const desc = makeEl(
          'p',
          `This permanently deletes your master passphrase, ${count} encrypted secret${count === 1 ? '' : 's'}, and ${fileCount} encrypted file${fileCount === 1 ? '' : 's'}. This cannot be undone.`,
          'remember-dialog-subtitle mb-3'
        );
        const label = makeEl('label', 'Type RESET to confirm', 'remember-field-label');
        const confirmInput = makeEl('input', '', 'form-control form-control-sm mt-1');
        confirmInput.type = 'text';
        confirmInput.autocomplete = 'off';
        confirmInput.placeholder = 'RESET';
        label.append(confirmInput);
        const actions = makeEl('div', '', 'd-flex gap-2 justify-content-end mt-3');
        const cancelB = makeEl('button', 'Cancel', 'btn btn-outline-secondary btn-sm');
        cancelB.type = 'button';
        const deleteB = makeEl('button', 'Delete vault', 'btn btn-danger btn-sm');
        deleteB.type = 'button';
        deleteB.disabled = true;
        const finish = value => {
          if (dlg.open) dlg.close();
          dlg.remove();
          if (opener?.isConnected && opener.focus) opener.focus();
          resolve(value);
        };
        confirmInput.addEventListener('input', () => {
          deleteB.disabled = confirmInput.value.trim() !== 'RESET';
        });
        confirmInput.addEventListener('keydown', e => {
          if (e.key === 'Enter' && !deleteB.disabled) {
            e.preventDefault();
            finish(true);
          }
        });
        cancelB.addEventListener('click', () => finish(false));
        deleteB.addEventListener('click', () => finish(true));
        dlg.addEventListener('cancel', e => { e.preventDefault(); finish(false); });
        dlg.addEventListener('click', e => { if (e.target === dlg) finish(false); });
        actions.append(cancelB, deleteB);
        body.append(heading, desc, label, actions);
        dlg.append(body);
        document.body.append(dlg);
        dlg.showModal();
        confirmInput.focus();
      });
      if (!confirmed) return;
      try {
        await helpersRef.request('vault/reset', {});
        lock();
        await loadState();
        helpersRef.toast('Vault reset', 'success');
        renderView();
      } catch (error) {
        helpersRef.toast(error.message, 'error');
      }
    });

    form.addEventListener('submit', async event => {
      event.preventDefault();
      err.hidden = true;
      const pw = pwInput.value;
      if (!pw) {
        err.textContent = 'Enter your passphrase.';
        err.hidden = false;
        pwInput.focus();
        return;
      }
      submit.disabled = true;
      submit.setAttribute('aria-busy', 'true');
      const prevSubmitText = submit.textContent;
      submit.textContent = 'Unlocking…';
      try {
        const cfg = state.config;
        const key = await deriveKey(pw, fromBase64(cfg.salt), cfg.iterations);
        const check = await decryptJson(key, cfg.verifierIv, cfg.verifierCt);
        if (check?.check !== 'focus-vault-v1') throw new Error('Invalid passphrase.');
        const list = [];
        for (const row of state.entries) {
          try {
            const payload = await decryptJson(key, row.iv, row.ciphertext);
            list.push({ id: row.id, revision: row.revision, updatedAt: row.updatedAt, ...payload, pinned: Boolean(row.pinned) });
          } catch {
            list.push({ id: row.id, revision: row.revision, updatedAt: row.updatedAt, pinned: Boolean(row.pinned), type: 'note', title: 'Unreadable entry', username: '', secret: '', url: '', notes: '', corrupted: true });
          }
        }
        const filesList = [];
        for (const f of state.files) {
          try {
            const meta = await decryptJson(key, f.metaIv, f.metaCt);
            filesList.push({
              id: f.id,
              entryId: f.entryId,
              metaIv: f.metaIv,
              metaCt: f.metaCt,
              fileIv: f.fileIv,
              sizeBytes: f.sizeBytes,
              createdAt: f.createdAt,
              name: meta.name || 'encrypted-file',
              type: meta.type || 'application/octet-stream',
              size: meta.size ?? f.sizeBytes
            });
          } catch {
            filesList.push({
              id: f.id,
              entryId: f.entryId,
              metaIv: f.metaIv,
              metaCt: f.metaCt,
              fileIv: f.fileIv,
              sizeBytes: f.sizeBytes,
              createdAt: f.createdAt,
              name: 'Unreadable file',
              type: 'application/octet-stream',
              size: f.sizeBytes,
              corrupted: true
            });
          }
        }
        cryptoKey = key;
        decrypted = list;
        decryptedFiles = filesList;
        bindActivityListeners();
        resetAutoLock();
        emitVaultChange({ unlocked: true });
        helpersRef.toast('Vault unlocked', 'success');
        renderView();
      } catch {
        err.textContent = 'Incorrect passphrase. Please try again.';
        err.hidden = false;
        submit.disabled = false;
        submit.removeAttribute('aria-busy');
        submit.textContent = prevSubmitText;
        pwInput.select();
      }
    });

    form.append(pwLabel, err, submit);
    const trustStrip = makeEl('div', '', 'remember-vault-trust-strip');
    for (const [icon, label] of [['shield', 'AES-256-GCM'], ['lock', 'Local decrypt'], ['clock', '10m auto-lock']]) {
      const pill = makeEl('span', '', 'remember-vault-trust-pill');
      pill.append(helpersRef.svg(icon), makeEl('span', label));
      trustStrip.append(pill);
    }
    card.append(iconBox, title, desc, trustStrip, form, resetBtn);
    container.replaceChildren(card);
    pwInput.focus();
  }

  async function handleQuickFileUpload(files) {
    if (!files || !files.length) return;
    let uploaded = 0;
    for (const file of files) {
      if (file.size <= 0) {
        helpersRef.toast(`"${file.name}" is empty and was skipped.`, 'error');
        continue;
      }
      if (file.size > MAX_FILE_BYTES) {
        helpersRef.toast(`"${file.name}" exceeds the 10 MB limit.`, 'error');
        continue;
      }
      try {
        const title = file.name.slice(0, 120) || 'Encrypted file';
        const payload = { type: 'file', title, username: '', secret: '', url: '', notes: '' };
        const enc = await encryptJson(cryptoKey, payload);
        const id = crypto.randomUUID();
        const saved = await helpersRef.request('vault/entries', {
          id, iv: enc.iv, ciphertext: enc.ciphertext, revision: -1
        });
        const record = { id, revision: saved.revision, updatedAt: saved.updatedAt, ...payload };
        decrypted.unshift(record);
        state.entries.unshift({ id, iv: enc.iv, ciphertext: enc.ciphertext, revision: saved.revision, updatedAt: saved.updatedAt });
        try {
          await uploadEncryptedFile(id, file);
        } catch (uploadError) {
          // Roll back the empty entry so failed quick uploads don't leave orphans.
          decrypted = decrypted.filter(e => e.id !== id);
          state.entries = state.entries.filter(e => e.id !== id);
          try { await helpersRef.request('vault/entries/delete', { id }); } catch { /* best-effort rollback */ }
          throw uploadError;
        }
        uploaded++;
      } catch (error) {
        helpersRef.toast(error.message || `Could not encrypt "${file.name}".`, 'error');
      }
    }
    if (uploaded > 0) {
      helpersRef.toast(`${uploaded} file${uploaded === 1 ? '' : 's'} encrypted & stored in vault`, 'success');
      renderView();
    }
  }

  function openEntryModal(entry) {
    const dialog = document.getElementById('remember-vault-dialog');
    const form = document.getElementById('remember-vault-form');
    const err = document.getElementById('remember-vault-error');
    const titleEl = document.getElementById('remember-vault-dialog-title');
    const typeSel = document.getElementById('remember-vault-type');
    const nameEl = document.getElementById('remember-vault-name');
    const userEl = document.getElementById('remember-vault-username');
    const secretEl = document.getElementById('remember-vault-secret');
    const secretMultiEl = document.getElementById('remember-vault-secret-multi');
    const secretSingleWrap = document.getElementById('remember-vault-secret-single-wrap');
    const multilineToggle = document.getElementById('remember-vault-multiline-toggle');
    const genLengthSel = document.getElementById('remember-vault-gen-length');
    const urlEl = document.getElementById('remember-vault-url');
    const notesEl = document.getElementById('remember-vault-notes');
    const toggleBtn = document.getElementById('remember-vault-secret-toggle');
    const genBtn = document.getElementById('remember-vault-generate');
    const secretMeterEl = document.getElementById('remember-vault-secret-meter');
    const secretStrengthEl = document.getElementById('remember-vault-secret-strength');
    const collectionSel = document.getElementById('remember-vault-collection');
    const itemSel = document.getElementById('remember-vault-item');
    const saveBtn = document.getElementById('remember-vault-save');

    if (collectionSel) {
      collectionSel.replaceChildren(new Option('No collection', ''));
      const collections = helpersRef?.getCollections?.() || [];
      for (const name of collections) {
        collectionSel.add(new Option(name, name));
      }
      if (entry?.collection && !collections.includes(entry.collection)) {
        collectionSel.add(new Option(entry.collection, entry.collection));
      }
      collectionSel.value = entry?.collection || '';
    }
    if (itemSel) {
      itemSel.replaceChildren(new Option('No linked item', ''));
      const items = helpersRef?.getItems?.() || [];
      for (const it of items) {
        const label = it.collection ? `${it.title} (${it.collection})` : it.title;
        itemSel.add(new Option(label, it.id));
      }
      if (entry?.linkedItemId && !items.some(it => it.id === entry.linkedItemId)) {
        itemSel.add(new Option('Linked item (unavailable)', entry.linkedItemId));
      }
      itemSel.value = entry?.linkedItemId || '';
      itemSel.onchange = () => {
        if (!collectionSel || collectionSel.value) return;
        const chosen = items.find(it => it.id === itemSel.value);
        if (chosen?.collection) collectionSel.value = chosen.collection;
      };
    }
    const dropzone = document.getElementById('remember-vault-dropzone');
    const fileInput = document.getElementById('remember-vault-file-input');
    const filePickBtn = document.getElementById('remember-vault-file-pick');
    const filesList = document.getElementById('remember-vault-files-list');
    const filesCount = document.getElementById('remember-vault-files-count');

    const strengthLabels = ['Too short', 'Weak', 'Fair', 'Good', 'Strong'];
    function syncSecretStrength() {
      if (!secretMeterEl || !secretStrengthEl) return;
      const val = isMultiline ? secretMultiEl.value : secretEl.value;
      if (!val) {
        secretMeterEl.style.width = '0%';
        secretMeterEl.dataset.strength = '0';
        secretStrengthEl.textContent = 'Encrypted in your browser before leaving this device.';
        return;
      }
      const score = strengthScore(val);
      secretMeterEl.style.width = `${score * 25}%`;
      secretMeterEl.dataset.strength = String(score);
      secretStrengthEl.textContent = `Strength: ${strengthLabels[score]} · Encrypted locally before saving.`;
    }

    let isMultiline = Boolean(entry?.secret && entry.secret.includes('\n'));
    let pendingFiles = [];

    function syncMultilineUI() {
      secretSingleWrap.hidden = isMultiline;
      toggleBtn.hidden = isMultiline;
      secretMultiEl.hidden = !isMultiline;
      multilineToggle.textContent = isMultiline ? 'Single line' : 'Multiline';
    }

    function currentSecretValue() {
      return isMultiline ? secretMultiEl.value : secretEl.value;
    }

    function renderModalFiles() {
      filesList.replaceChildren();
      const existing = entry ? decryptedFiles.filter(f => f.entryId === entry.id) : [];
      const totalCount = existing.length + pendingFiles.length;
      filesCount.textContent = `${totalCount} file${totalCount === 1 ? '' : 's'}`;

      for (const f of existing) {
        filesList.append(buildVaultFileRow(f, {
          onDelete: async () => {
            try {
              const removed = await deleteVaultFile(f);
              if (removed) {
                renderModalFiles();
                renderView();
              }
            } catch (error) {
              helpersRef.toast(error.message || 'Could not delete file.', 'error');
            }
          }
        }));
      }

      for (let i = 0; i < pendingFiles.length; i++) {
        const f = pendingFiles[i];
        filesList.append(buildVaultFileRow(f, {
          pending: true,
          onDelete: () => {
            pendingFiles.splice(i, 1);
            renderModalFiles();
          }
        }));
      }
    }

    function queueFiles(fileList) {
      if (!fileList?.length) return;
      for (const file of fileList) {
        if (file.size <= 0) {
          helpersRef.toast(`"${file.name}" is empty.`, 'error');
          continue;
        }
        if (file.size > MAX_FILE_BYTES) {
          helpersRef.toast(`"${file.name}" exceeds the 10 MB limit.`, 'error');
          continue;
        }
        pendingFiles.push(file);
        if (!nameEl.value.trim()) {
          nameEl.value = file.name.slice(0, 120);
        }
      }
      renderModalFiles();
      resetAutoLock();
    }

    titleEl.textContent = entry ? 'Edit secret' : 'New secret';
    typeSel.value = entry?.type || 'password';
    nameEl.value = entry?.title || '';
    userEl.value = entry?.username || '';
    secretEl.value = isMultiline ? '' : (entry?.secret || '');
    secretMultiEl.value = isMultiline ? (entry?.secret || '') : '';
    secretEl.type = 'password';
    toggleBtn.classList.add('icon-button');
    toggleBtn.classList.remove('btn', 'btn-outline-secondary');
    toggleBtn.title = 'Show secret';
    toggleBtn.setAttribute('aria-label', 'Show secret');
    toggleBtn.setAttribute('aria-pressed', 'false');
    toggleBtn.replaceChildren(helpersRef.svg('eye'));
    syncMultilineUI();
    syncSecretStrength();
    urlEl.value = entry?.url || '';
    notesEl.value = entry?.notes || '';
    fileInput.value = '';
    err.hidden = true;
    err.textContent = '';
    saveBtn.disabled = false;
    renderModalFiles();

    const close = () => {
      dialog.removeEventListener('cancel', onCancel);
      dialog.removeEventListener('click', onBackdrop);
      form.removeEventListener('input', onActivity);
      form.removeEventListener('change', onActivity);
      dropzone.removeEventListener('dragover', onDragOver);
      dropzone.removeEventListener('dragleave', onDragLeave);
      dropzone.removeEventListener('drop', onDrop);
      dropzone.classList.remove('is-dragover');
      form.onsubmit = null;
      nameEl.value = '';
      userEl.value = '';
      secretEl.value = '';
      secretMultiEl.value = '';
      secretEl.type = 'password';
      urlEl.value = '';
      notesEl.value = '';
      fileInput.value = '';
      pendingFiles = [];
      err.hidden = true;
      err.textContent = '';
      nameEl.classList.remove('is-invalid');
      urlEl.classList.remove('is-invalid');
      if (dialog.open) dialog.close();
    };
    const onCancel = event => { event.preventDefault(); close(); };
    const onBackdrop = event => { if (event.target === dialog) close(); };
    const onActivity = () => { resetAutoLock(); syncSecretStrength(); };
    const onDragOver = e => { e.preventDefault(); dropzone.classList.add('is-dragover'); };
    const onDragLeave = () => dropzone.classList.remove('is-dragover');
    const onDrop = e => {
      e.preventDefault();
      dropzone.classList.remove('is-dragover');
      queueFiles(e.dataTransfer?.files);
    };

    dialog.addEventListener('cancel', onCancel);
    dialog.addEventListener('click', onBackdrop);
    form.addEventListener('input', onActivity);
    form.addEventListener('change', onActivity);
    dropzone.addEventListener('dragover', onDragOver);
    dropzone.addEventListener('dragleave', onDragLeave);
    dropzone.addEventListener('drop', onDrop);
    filePickBtn.onclick = () => fileInput.click();
    fileInput.onchange = () => {
      queueFiles(fileInput.files);
      fileInput.value = '';
    };
    document.getElementById('remember-vault-close').onclick = close;
    document.getElementById('remember-vault-cancel').onclick = close;
    multilineToggle.onclick = () => {
      if (isMultiline) {
        secretEl.value = secretMultiEl.value;
        isMultiline = false;
      } else {
        secretMultiEl.value = secretEl.value;
        isMultiline = true;
      }
      syncMultilineUI();
      resetAutoLock();
    };
    toggleBtn.onclick = () => {
      const hidden = secretEl.type === 'password';
      secretEl.type = hidden ? 'text' : 'password';
      toggleBtn.title = hidden ? 'Hide secret' : 'Show secret';
      toggleBtn.setAttribute('aria-label', hidden ? 'Hide secret' : 'Show secret');
      toggleBtn.setAttribute('aria-pressed', String(hidden));
      toggleBtn.replaceChildren(helpersRef.svg(hidden ? 'eye-off' : 'eye'));
    };
    genBtn.onclick = () => {
      const len = Number.parseInt(genLengthSel?.value || '20', 10) || 20;
      const pw = generatePassword(len);
      if (isMultiline) {
        isMultiline = false;
        syncMultilineUI();
      }
      secretEl.value = pw;
      secretEl.type = 'text';
      toggleBtn.title = 'Hide secret';
      toggleBtn.setAttribute('aria-label', 'Hide secret');
      toggleBtn.setAttribute('aria-pressed', 'true');
      toggleBtn.replaceChildren(helpersRef.svg('eye-off'));
      syncSecretStrength();
      resetAutoLock();
    };

    form.onsubmit = async event => {
      event.preventDefault();
      err.hidden = true;
      nameEl.classList.remove('is-invalid');
      urlEl.classList.remove('is-invalid');
      const title = nameEl.value.trim();
      if (!title) {
        nameEl.classList.add('is-invalid');
        err.textContent = 'Enter a title for this secret.';
        err.hidden = false;
        nameEl.focus();
        return;
      }
      const rawUrl = urlEl.value.trim();
      if (rawUrl) {
        try {
          const parsed = new URL(rawUrl);
          if ((parsed.protocol !== 'http:' && parsed.protocol !== 'https:') || !parsed.hostname) throw new Error('bad');
        } catch {
          urlEl.classList.add('is-invalid');
          err.textContent = 'Enter a valid HTTP or HTTPS URL (or leave it empty).';
          err.hidden = false;
          urlEl.focus();
          return;
        }
      }
      saveBtn.disabled = true;
      try {
        const payload = {
          type: typeSel.value,
          title,
          username: userEl.value.trim(),
          secret: currentSecretValue(),
          url: rawUrl,
          notes: notesEl.value,
          collection: collectionSel ? collectionSel.value : (entry?.collection || ''),
          linkedItemId: itemSel ? itemSel.value : (entry?.linkedItemId || '')
        };
        const enc = await encryptJson(cryptoKey, payload);
        if (enc.ciphertext.length > 131072) {
          err.textContent = 'This secret is too large to encrypt. Shorten the notes or secret text.';
          err.hidden = false;
          saveBtn.disabled = false;
          return;
        }
        const id = entry?.id || crypto.randomUUID();
        const revision = entry ? entry.revision : -1;
        const saved = await helpersRef.request('vault/entries', {
          id, iv: enc.iv, ciphertext: enc.ciphertext, revision
        });
        const record = { id, revision: saved.revision, updatedAt: saved.updatedAt, ...payload };
        const idx = decrypted.findIndex(e => e.id === id);
        if (idx >= 0) decrypted[idx] = record;
        else decrypted.unshift(record);
        const rawIdx = state.entries.findIndex(e => e.id === id);
        const raw = { id, iv: enc.iv, ciphertext: enc.ciphertext, revision: saved.revision, updatedAt: saved.updatedAt };
        if (rawIdx >= 0) state.entries[rawIdx] = raw;
        else state.entries.unshift(raw);

        const filesToUpload = [...pendingFiles];
        let uploadFailed = 0;
        for (const f of filesToUpload) {
          try {
            await uploadEncryptedFile(id, f);
          } catch (uploadErr) {
            uploadFailed++;
            helpersRef.toast(uploadErr.message || `Could not encrypt "${f.name}".`, 'error');
          }
        }

        resetAutoLock();
        close();
        if (uploadFailed > 0) {
          helpersRef.toast(`Saved, but ${uploadFailed} file${uploadFailed === 1 ? '' : 's'} failed to upload.`, 'error');
        } else {
          helpersRef.toast(entry ? 'Secret updated' : 'Secret saved securely', 'success');
        }
        renderView();
      } catch (error) {
        err.textContent = error.message || 'Could not save secret.';
        err.hidden = false;
        saveBtn.disabled = false;
      }
    };

    if (!dialog.open) dialog.showModal();
    nameEl.focus();
  }

  function renderUnlocked(container) {
    const wrap = makeEl('div', '', 'remember-vault-unlocked');

    // Hidden quick file uploader for header "Upload file" button
    const quickFileInput = makeEl('input');
    quickFileInput.type = 'file';
    quickFileInput.multiple = true;
    quickFileInput.className = 'visually-hidden';
    quickFileInput.addEventListener('change', () => {
      const files = Array.from(quickFileInput.files || []);
      quickFileInput.value = '';
      handleQuickFileUpload(files);
    });

    // Header bar
    const header = makeEl('div', '', 'remember-view-banner remember-vault-header');
    const info = makeEl('div', '', 'remember-view-banner-info');
    const iconBox = makeEl('span', '', 'remember-stat-icon remember-vault-unlocked-icon');
    iconBox.append(helpersRef.svg('shield'));
    const text = makeEl('div');
    const titleRow = makeEl('div', '', 'remember-vault-title-row');
    titleRow.append(makeEl('h2', 'Secure vault'));
    const liveBadge = makeEl('span', '', 'remember-vault-status-pill');
    liveBadge.append(makeEl('span', '', 'remember-vault-dot'), makeEl('span', 'AES-256-GCM'));
    titleRow.append(liveBadge);
    const subtitle = makeEl('p', '');
    subtitle.append(
      document.createTextNode(`${decrypted.length} secret${decrypted.length === 1 ? '' : 's'} · ${decryptedFiles.length} file${decryptedFiles.length === 1 ? '' : 's'} · `)
    );
    const countdown = makeEl('span', `Auto-locks in ${formatRemaining(lockDeadline - Date.now())}`, 'remember-vault-countdown');
    countdown.id = 'remember-vault-countdown';
    subtitle.append(countdown);
    text.append(titleRow, subtitle);
    info.append(iconBox, text);

    const acts = makeEl('div', '', 'remember-actions');
    acts.append(
      quickFileInput,
      makeBtn('New secret', () => openEntryModal(null), 'btn-primary', 'plus'),
      makeBtn('Upload file', () => quickFileInput.click(), 'btn-outline-primary', 'upload'),
      makeBtn('Passphrase', openRekeyModal, 'btn-outline-secondary', 'key'),
      makeBtn('Backup', exportEncryptedBackup, 'btn-outline-secondary', 'download'),
      makeBtn('Lock', () => {
        lock();
        helpersRef.toast('Vault locked', 'info');
        renderView();
      }, 'btn-outline-secondary', 'lock')
    );
    header.append(info, acts);

    // Filter toolbar (matches Remember .surface toolbar)
    const bar = makeEl('div', '', 'surface remember-vault-toolbar');
    const barTop = makeEl('div', '', 'remember-vault-toolbar-top');
    const searchWrap = makeEl('div', '', 'remember-search-wrap');
    searchWrap.append(helpersRef.svg('search', 'remember-search-icon'));
    const searchInput = makeEl('input', '', 'form-control form-control-sm remember-search-input');
    searchInput.type = 'search';
    searchInput.setAttribute('aria-label', 'Search vault');
    searchInput.placeholder = 'Search titles, usernames, URLs, notes, or files…';
    searchInput.value = searchQuery;
    const clearBtn = makeEl('button', '', 'remember-search-clear');
    clearBtn.type = 'button';
    clearBtn.setAttribute('aria-label', 'Clear vault search');
    clearBtn.hidden = !searchQuery;
    clearBtn.append(helpersRef.svg('close'));
    clearBtn.addEventListener('click', () => {
      searchQuery = '';
      searchInput.value = '';
      clearBtn.hidden = true;
      resetAutoLock();
      renderCards();
      searchInput.focus();
    });
    searchInput.addEventListener('input', () => {
      searchQuery = searchInput.value;
      clearBtn.hidden = !searchQuery;
      resetAutoLock();
      renderCards();
    });
    searchInput.addEventListener('keydown', e => {
      if (e.key === 'Escape' && searchInput.value) {
        e.preventDefault();
        searchQuery = '';
        searchInput.value = '';
        clearBtn.hidden = true;
        renderCards();
      }
    });
    searchWrap.append(searchInput, clearBtn);

    const toolbarControls = makeEl('div', '', 'remember-toolbar-controls');
    const allCollections = new Set(helpersRef?.getCollections?.() || []);
    for (const e of decrypted) {
      if (e.collection) allCollections.add(e.collection);
    }
    const collectionFilterSel = makeEl('select', '', 'form-select form-select-sm remember-select remember-vault-collection-select');
    collectionFilterSel.setAttribute('aria-label', 'Filter vault by collection');
    collectionFilterSel.add(new Option('All collections', 'all', false, filterCollection === 'all'));
    collectionFilterSel.add(new Option('Unassigned', '__none__', false, filterCollection === '__none__'));
    for (const colName of [...allCollections].sort((a, b) => a.localeCompare(b))) {
      collectionFilterSel.add(new Option(colName, colName, false, filterCollection === colName));
    }
    collectionFilterSel.addEventListener('change', () => {
      filterCollection = collectionFilterSel.value;
      resetAutoLock();
      renderCards();
    });
    const sortPill = makeEl('div', '', 'remember-sort-pill');
    sortPill.append(makeEl('span', 'Sort by:', 'remember-sort-prefix'));
    const sortSelect = makeEl('select', '', 'form-select form-select-sm remember-sort-select');
    sortSelect.setAttribute('aria-label', 'Sort vault entries');
    for (const [val, label] of [
      ['updatedAt', 'Recently updated'],
      ['title', 'Title (A–Z)'],
      ['titleDesc', 'Title (Z–A)'],
      ['type', 'Type']
    ]) {
      const opt = new Option(label, val, false, vaultSort === val);
      sortSelect.add(opt);
    }
    sortSelect.addEventListener('change', () => {
      vaultSort = sortSelect.value;
      resetAutoLock();
      renderCards();
    });
    sortPill.append(sortSelect);

    const layoutToggle = makeEl('div', '', 'remember-view-toggle');
    layoutToggle.setAttribute('role', 'group');
    layoutToggle.setAttribute('aria-label', 'Vault layout mode');
    const listBtn = makeEl('button', '', `remember-view-btn ${vaultListView ? 'active' : ''}`);
    listBtn.type = 'button';
    listBtn.title = 'List view';
    listBtn.setAttribute('aria-label', 'List view');
    listBtn.setAttribute('aria-pressed', String(vaultListView));
    listBtn.append(helpersRef.svg('list'));
    const gridBtn = makeEl('button', '', `remember-view-btn ${!vaultListView ? 'active' : ''}`);
    gridBtn.type = 'button';
    gridBtn.title = 'Grid view';
    gridBtn.setAttribute('aria-label', 'Grid view');
    gridBtn.setAttribute('aria-pressed', String(!vaultListView));
    gridBtn.append(helpersRef.svg('grid'));

    function syncVaultLayoutButtons() {
      listBtn.classList.toggle('active', vaultListView);
      listBtn.setAttribute('aria-pressed', String(vaultListView));
      gridBtn.classList.toggle('active', !vaultListView);
      gridBtn.setAttribute('aria-pressed', String(!vaultListView));
      grid.classList.toggle('is-list', vaultListView);
    }
    listBtn.addEventListener('click', () => {
      vaultListView = true;
      persistVaultLayout(true);
      syncVaultLayoutButtons();
      resetAutoLock();
    });
    gridBtn.addEventListener('click', () => {
      vaultListView = false;
      persistVaultLayout(false);
      syncVaultLayoutButtons();
      resetAutoLock();
    });
    layoutToggle.append(listBtn, gridBtn);
    toolbarControls.append(collectionFilterSel, sortPill, layoutToggle);
    barTop.append(searchWrap, toolbarControls);

    const pills = makeEl('div', '', 'remember-vault-pills');
    const typeCounts = {
      all: decrypted.length,
      password: decrypted.filter(e => e.type === 'password').length,
      note: decrypted.filter(e => e.type === 'note').length,
      api: decrypted.filter(e => e.type === 'api').length,
      card: decrypted.filter(e => e.type === 'card').length,
      file: decrypted.filter(e => e.type === 'file' || decryptedFiles.some(f => f.entryId === e.id)).length
    };
    const pillDefs = [
      ['all', 'All'],
      ['password', 'Passwords'],
      ['note', 'Notes'],
      ['api', 'API keys'],
      ['card', 'Cards'],
      ['file', 'Files']
    ];
    const pillButtons = [];
    for (const [key, label] of pillDefs) {
      const p = makeEl('button', '', `remember-vault-pill ${filterType === key ? 'is-active' : ''}`);
      p.type = 'button';
      p.setAttribute('aria-pressed', String(filterType === key));
      const c = typeCounts[key] || 0;
      p.append(
        makeEl('span', label),
        makeEl('span', String(c), `remember-vault-pill-count ${c === 0 ? 'is-zero' : ''}`)
      );
      p.addEventListener('click', () => {
        filterType = key;
        for (const [btnKey, btnEl] of pillButtons) {
          btnEl.classList.toggle('is-active', btnKey === key);
          btnEl.setAttribute('aria-pressed', String(btnKey === key));
        }
        resetAutoLock();
        renderCards();
      });
      pillButtons.push([key, p]);
      pills.append(p);
    }
    bar.append(barTop, pills);

    const grid = makeEl('div', '', `remember-grid remember-vault-grid ${vaultListView ? 'is-list' : ''}`);

    function renderCards() {
      grid.replaceChildren();
      const q = searchQuery.trim().toLowerCase();
      const filtered = decrypted.filter(entry => {
        const entryFiles = decryptedFiles.filter(f => f.entryId === entry.id);
        if (filterType === 'file') {
          if (entry.type !== 'file' && entryFiles.length === 0) return false;
        } else if (filterType !== 'all' && entry.type !== filterType) {
          return false;
        }
        if (filterCollection === '__none__') {
          if (entry.collection) return false;
        } else if (filterCollection !== 'all' && entry.collection !== filterCollection) {
          return false;
        }
        if (!q) return true;
        const linkedItem = entry.linkedItemId ? (helpersRef?.getItems?.() || []).find(it => it.id === entry.linkedItemId) : null;
        const textMatch = [entry.title, entry.username, entry.url, entry.notes, entry.collection, linkedItem?.title].some(v => v?.toLowerCase().includes(q));
        const fileMatch = entryFiles.some(f => f.name?.toLowerCase().includes(q));
        return textMatch || fileMatch;
      }).sort((a, b) => {
        if (vaultSort === 'title') return (a.title || '').localeCompare(b.title || '');
        if (vaultSort === 'titleDesc') return (b.title || '').localeCompare(a.title || '');
        if (vaultSort === 'type') return (a.type || '').localeCompare(b.type || '') || (a.title || '').localeCompare(b.title || '');
        return String(b.updatedAt || '').localeCompare(String(a.updatedAt || ''));
      });
      if (!filtered.length) {
        const empty = makeEl('div', '', 'remember-empty');
        const eIcon = makeEl('div', '', 'remember-empty-icon is-purple');
        eIcon.append(helpersRef.svg(decrypted.length ? 'search' : 'shield'));
        empty.append(
          eIcon,
          makeEl('h3', decrypted.length ? 'No matching secrets' : 'Your vault is empty'),
          makeEl('p', decrypted.length ? 'Try a different search term or type filter.' : 'Store passwords, API keys, secure notes, cards, and encrypted files with end-to-end encryption.')
        );
        if (!decrypted.length) {
          const emptyActs = makeEl('div', '', 'd-flex gap-2 justify-content-center flex-wrap');
          emptyActs.append(
            makeBtn('Add first secret', () => openEntryModal(null), 'btn-primary', 'plus'),
            makeBtn('Upload encrypted file', () => quickFileInput.click(), 'btn-outline-primary', 'upload')
          );
          empty.append(emptyActs);
        } else {
          empty.append(makeBtn('Clear filters', () => {
            searchQuery = '';
            searchInput.value = '';
            clearBtn.hidden = true;
            filterType = 'all';
            filterCollection = 'all';
            collectionFilterSel.value = 'all';
            for (const [btnKey, btnEl] of pillButtons) {
              btnEl.classList.toggle('is-active', btnKey === 'all');
              btnEl.setAttribute('aria-pressed', String(btnKey === 'all'));
            }
            renderCards();
          }, 'btn-primary'));
        }
        grid.append(empty);
        return;
      }

      for (const entry of filtered) {
        const meta = TYPE_META[entry.type] || TYPE_META.password;
        const entryFiles = decryptedFiles.filter(f => f.entryId === entry.id);
        const card = makeEl('article', '', 'remember-card remember-vault-card');
        const top = makeEl('div', '', 'remember-vault-card-top');
        const badgeIcon = makeEl('span', '', 'remember-vault-entry-icon');
        badgeIcon.style.setProperty('--vault-accent', meta.color);
        badgeIcon.append(helpersRef.svg(meta.icon));
        const copy = makeEl('div', '', 'remember-card-main');
        const titleEl = entry.corrupted
          ? makeEl('h3', entry.title, 'remember-card-title')
          : makeEl('button', entry.title, 'remember-card-title remember-card-title-btn');
        if (!entry.corrupted) {
          titleEl.type = 'button';
          titleEl.title = 'Edit secret';
          titleEl.addEventListener('click', () => openEntryModal(entry));
        }
        const subText = entry.username || entry.url || (entryFiles.length ? `${entryFiles.length} encrypted file${entryFiles.length === 1 ? '' : 's'}` : meta.label);
        const titleLine = makeEl('div', '', 'remember-vault-entry-heading');
        titleLine.append(titleEl, makeEl('span', meta.label, 'remember-badge remember-badge-tag remember-vault-type-badge'));
        if (entryFiles.length > 0) {
          const totalBytes = entryFiles.reduce((sum, f) => sum + (f.size || 0), 0);
          titleLine.append(makeEl('span', `${entryFiles.length} file${entryFiles.length === 1 ? '' : 's'} · ${formatBytes(totalBytes)}`, 'remember-badge remember-badge-tag'));
        }
        copy.append(titleLine, makeEl('p', subText, 'remember-card-desc'));
        if (entry.collection || entry.linkedItemId) {
          const mapRow = makeEl('div', '', 'remember-vault-mapping-row');
          if (entry.collection) {
            const colPill = makeEl('button', '', 'remember-vault-map-pill is-collection');
            colPill.type = 'button';
            colPill.title = `Filter by collection: ${entry.collection}`;
            colPill.append(helpersRef.svg('folder'), makeEl('span', entry.collection));
            colPill.addEventListener('click', () => {
              filterCollection = entry.collection;
              collectionFilterSel.value = entry.collection;
              renderCards();
            });
            mapRow.append(colPill);
          }
          if (entry.linkedItemId) {
            const linked = (helpersRef?.getItems?.() || []).find(it => it.id === entry.linkedItemId);
            const itemPill = makeEl('button', '', 'remember-vault-map-pill is-item');
            itemPill.type = 'button';
            itemPill.title = linked ? `Open Remember item: ${linked.title}` : 'Linked Remember item unavailable';
            itemPill.append(helpersRef.svg('link'), makeEl('span', linked ? linked.title : 'Linked item'));
            if (linked && helpersRef?.openItem) {
              itemPill.addEventListener('click', () => helpersRef.openItem(linked.id));
            } else {
              itemPill.disabled = true;
            }
            mapRow.append(itemPill);
          }
          copy.append(mapRow);
        }
        if (entry.secret) {
          const maskedRow = makeEl('div', '', 'remember-vault-secret-row');
          const maskedVal = makeEl('code', '••••••••••••', 'remember-vault-secret-val');
          let shown = false;
          const revealBtn = helpersRef.iconButton('eye', 'Reveal secret', () => {
            shown = !shown;
            maskedVal.textContent = shown ? entry.secret : '••••••••••••';
            revealBtn.title = shown ? 'Hide secret' : 'Reveal secret';
            revealBtn.setAttribute('aria-label', shown ? 'Hide secret' : 'Reveal secret');
            revealBtn.setAttribute('aria-pressed', String(shown));
            const oldIcon = revealBtn.querySelector('svg');
            if (oldIcon) oldIcon.replaceWith(helpersRef.svg(shown ? 'eye-off' : 'eye'));
            resetAutoLock();
          });
          const inlineCopyBtn = helpersRef.iconButton('copy', 'Copy secret', () => copySecret(entry.secret, 'Secret', true));
          maskedRow.append(maskedVal, revealBtn, inlineCopyBtn);
          copy.append(maskedRow);
        }
        if (entry.notes) {
          const noteWrap = makeEl('div');
          const noteBox = makeEl('div', entry.notes, 'remember-vault-notes-preview');
          noteBox.hidden = entry.type !== 'note';
          const noteToggle = makeEl('button', noteBox.hidden ? 'Show notes' : 'Hide notes', 'btn btn-link btn-sm p-0 text-decoration-none remember-vault-inline-link mt-1');
          noteToggle.type = 'button';
          noteToggle.addEventListener('click', () => {
            noteBox.hidden = !noteBox.hidden;
            noteToggle.textContent = noteBox.hidden ? 'Show notes' : 'Hide notes';
            resetAutoLock();
          });
          noteWrap.append(noteToggle, noteBox);
          copy.append(noteWrap);
        }
        if (entryFiles.length > 0) {
          const filesWrap = makeEl('div', '', 'remember-vault-card-files');
          const filesHead = makeEl('div', '', 'remember-vault-card-files-head');
          filesHead.append(
            helpersRef.svg('paperclip'),
            makeEl('span', `${entryFiles.length} encrypted file${entryFiles.length === 1 ? '' : 's'}`)
          );
          filesWrap.append(filesHead);
          for (const f of entryFiles) {
            filesWrap.append(buildVaultFileRow(f, {
              onDelete: async () => {
                try {
                  const removed = await deleteVaultFile(f);
                  if (removed) renderView();
                } catch (error) {
                  helpersRef.toast(error.message || 'Could not delete file.', 'error');
                }
              }
            }));
          }
          copy.append(filesWrap);
        }
        top.append(badgeIcon, copy);

        const footer = makeEl('div', '', 'remember-card-footer');
        const metaEl = makeEl('span', entry.updatedAt ? formatRelativeTime(entry.updatedAt) : meta.label, 'remember-card-meta');
        footer.append(metaEl);

        const btns = makeEl('div', '', 'remember-card-actions');
        btns.append(helpersRef.iconButton('pin', entry.pinned ? 'Unpin' : 'Pin', async () => {
          try {
            await togglePin(entry.id, !entry.pinned);
            renderView();
          } catch (error) {
            helpersRef.toast(error.message || 'Could not update pin state.', 'error');
          }
        }, entry.pinned ? 'is-active' : ''));
        if (entry.url && /^https?:\/\//i.test(entry.url)) {
          const openSite = makeEl('a', '', 'remember-card-action-btn');
          openSite.href = entry.url;
          openSite.target = '_blank';
          openSite.rel = 'noopener noreferrer';
          openSite.title = 'Open website';
          openSite.setAttribute('aria-label', 'Open website');
          openSite.append(helpersRef.svg('external-link'));
          btns.append(openSite);
        }
        if (entry.username) {
          btns.append(helpersRef.iconButton('user', 'Copy username', () => copySecret(entry.username, 'Username')));
        }
        if (entry.secret) {
          btns.append(helpersRef.iconButton('copy', 'Copy secret', () => copySecret(entry.secret, 'Secret', true)));
        }
        if (!entry.corrupted) {
          btns.append(helpersRef.iconButton('edit', 'Edit secret / manage files', () => openEntryModal(entry)));
        }
        btns.append(helpersRef.iconButton('trash', 'Delete secret', async () => {
          const fileWarning = entryFiles.length > 0
            ? ` and its ${entryFiles.length} attached encrypted file${entryFiles.length === 1 ? '' : 's'}`
            : '';
          const ok = await helpersRef.confirmAction({
            title: `Delete "${entry.title}"?`,
            message: `This encrypted entry${fileWarning} will be permanently deleted.`,
            confirmLabel: 'Delete',
            danger: true
          });
          if (!ok) return;
          try {
            await helpersRef.request('vault/entries/delete', { id: entry.id, revision: entry.revision });
            decrypted = decrypted.filter(e => e.id !== entry.id);
            decryptedFiles = decryptedFiles.filter(f => f.entryId !== entry.id);
            state.entries = state.entries.filter(e => e.id !== entry.id);
            state.files = state.files.filter(f => f.entryId !== entry.id);
            helpersRef.toast('Secret deleted', 'success');
            renderView();
          } catch (error) {
            helpersRef.toast(error.message, 'error');
          }
        }, 'is-danger'));
        footer.append(btns);
        card.append(top, footer);
        grid.append(card);
      }
    }

    renderCards();
    wrap.append(header, bar, grid);
    container.replaceChildren(wrap);
  }

  async function renderView() {
    if (!containerRef || !helpersRef) return;
    if (!window.crypto?.subtle) {
      const card = makeEl('div', '', 'remember-vault-gate surface');
      card.append(makeEl('h2', 'Browser encryption unavailable', 'remember-vault-gate-title'),
        makeEl('p', 'Web Crypto API requires HTTPS or localhost.', 'remember-vault-gate-desc'));
      containerRef.replaceChildren(card);
      return;
    }
    if (!state) {
      containerRef.replaceChildren(makeEl('p', 'Loading Secure vault…', 'text-muted small p-3'));
      try {
        await loadState();
      } catch (error) {
        const errWrap = makeEl('div', '', 'p-3 d-flex flex-column align-items-start gap-2');
        errWrap.append(
          makeEl('p', `Could not load Secure vault: ${error.message}`, 'text-danger small m-0'),
          makeBtn('Retry', () => renderView(), 'btn-outline-secondary')
        );
        containerRef.replaceChildren(errWrap);
        return;
      }
    }
    if (!state.initialized) renderSetup(containerRef);
    else if (!cryptoKey) renderLocked(containerRef);
    else renderUnlocked(containerRef);
  }

  async function unlockWithPassphrase(pw) {
    if (!state) await loadState();
    if (!state?.initialized) throw new Error('Secure vault is not set up yet. Open Secure vault to create a master passphrase.');
    const cfg = state.config;
    const key = await deriveKey(pw, fromBase64(cfg.salt), cfg.iterations);
    const check = await decryptJson(key, cfg.verifierIv, cfg.verifierCt);
    if (check?.check !== 'focus-vault-v1') throw new Error('Invalid passphrase.');
    const list = [];
    for (const row of state.entries) {
      try {
        const payload = await decryptJson(key, row.iv, row.ciphertext);
        list.push({ id: row.id, revision: row.revision, updatedAt: row.updatedAt, ...payload, pinned: Boolean(row.pinned) });
      } catch {
        list.push({ id: row.id, revision: row.revision, updatedAt: row.updatedAt, pinned: Boolean(row.pinned), type: 'note', title: 'Unreadable entry', username: '', secret: '', url: '', notes: '', corrupted: true });
      }
    }
    const filesList = [];
    for (const f of state.files) {
      try {
        const meta = await decryptJson(key, f.metaIv, f.metaCt);
        filesList.push({
          id: f.id,
          entryId: f.entryId,
          metaIv: f.metaIv,
          metaCt: f.metaCt,
          fileIv: f.fileIv,
          sizeBytes: f.sizeBytes,
          createdAt: f.createdAt,
          name: meta.name || 'encrypted-file',
          type: meta.type || 'application/octet-stream',
          size: meta.size ?? f.sizeBytes
        });
      } catch {
        filesList.push({
          id: f.id,
          entryId: f.entryId,
          metaIv: f.metaIv,
          metaCt: f.metaCt,
          fileIv: f.fileIv,
          sizeBytes: f.sizeBytes,
          createdAt: f.createdAt,
          name: 'Unreadable file',
          type: 'application/octet-stream',
          size: f.sizeBytes,
          corrupted: true
        });
      }
    }
    cryptoKey = key;
    decrypted = list;
    decryptedFiles = filesList;
    bindActivityListeners();
    resetAutoLock();
    emitVaultChange({ unlocked: true });
  }

  function promptUnlock(helpers) {
    if (helpers) helpersRef = helpers;
    return new Promise(async resolve => {
      try {
        if (!state) await loadState();
      } catch (error) {
        helpersRef?.toast?.(`Could not load Secure vault: ${error.message}`, 'error');
        resolve(false);
        return;
      }
      if (cryptoKey) {
        resolve(true);
        return;
      }
      if (!state?.initialized) {
        helpersRef?.toast?.('Set up your Secure vault first from the Secure vault tab.', 'info');
        resolve(false);
        return;
      }
      let dialog = document.getElementById('remember-vault-unlock-dialog');
      if (dialog) dialog.remove();
      dialog = document.createElement('dialog');
      dialog.id = 'remember-vault-unlock-dialog';
      dialog.className = 'remember-dialog remember-vault-unlock-dialog';
      dialog.setAttribute('aria-labelledby', 'remember-vault-unlock-title');

      const header = makeEl('div', '', 'remember-dialog-header');
      const heading = makeEl('div', '', 'focus-dialog-heading');
      const iconWrap = makeEl('span', '', 'focus-dialog-icon remember-icon-blue');
      iconWrap.append(helpersRef?.svg?.('lock') || makeEl('span', '🔒'));
      const titleBox = makeEl('div');
      const h2 = makeEl('h2', 'Unlock Secure vault', 'remember-dialog-title');
      h2.id = 'remember-vault-unlock-title';
      titleBox.append(h2, makeEl('p', 'Enter your master passphrase to reveal or link protected passwords.', 'remember-dialog-subtitle'));
      heading.append(iconWrap, titleBox);
      const closeBtn = makeEl('button', '', 'icon-button remember-dialog-close');
      closeBtn.type = 'button';
      closeBtn.setAttribute('aria-label', 'Close unlock dialog');
      closeBtn.append(helpersRef?.svg?.('close') || makeEl('span', '×'));
      header.append(heading, closeBtn);

      const form = makeEl('form', '', 'remember-dialog-body');
      form.noValidate = true;
      form.autocomplete = 'off';
      const label = makeEl('label', '', 'd-block');
      label.append(makeEl('span', 'Master passphrase', 'remember-field-label'));
      const pwGroup = makeEl('div', '', 'remember-vault-pw-group mt-1');
      const { input: pwInput, toggle: pwToggle } = makePassphraseInput('Enter your vault passphrase…');
      const pwWrap = makeEl('div', '', 'remember-input-wrap');
      pwWrap.append(helpersRef?.svg?.('lock', 'remember-input-icon') || makeEl('span'), pwInput);
      pwGroup.append(pwWrap, pwToggle);
      label.append(pwGroup);

      const err = makeEl('p', '', 'small text-danger mt-2 mb-0');
      err.setAttribute('role', 'alert');
      err.hidden = true;

      const trustStrip = makeEl('div', '', 'remember-vault-trust-strip');
      for (const [icon, text] of [['shield', 'AES-256-GCM'], ['lock', 'Local decrypt'], ['clock', '10m auto-lock']]) {
        const pill = makeEl('span', '', 'remember-vault-trust-pill');
        pill.append(helpersRef?.svg?.(icon) || makeEl('span'), makeEl('span', text));
        trustStrip.append(pill);
      }

      const footer = makeEl('div', '', 'remember-dialog-footer');
      const cancelBtn = makeEl('button', 'Cancel', 'btn btn-outline-secondary btn-sm');
      cancelBtn.type = 'button';
      const submitBtn = makeEl('button', '', 'btn btn-primary btn-sm');
      submitBtn.type = 'submit';
      submitBtn.append(helpersRef?.svg?.('lock') || makeEl('span'), makeEl('span', 'Unlock vault'));
      footer.append(cancelBtn, submitBtn);

      form.append(label, err, trustStrip, footer);
      dialog.append(header, form);
      document.body.append(dialog);

      let settled = false;
      const finish = ok => {
        if (settled) return;
        settled = true;
        pwInput.value = '';
        if (dialog.open) dialog.close();
        dialog.remove();
        resolve(ok);
      };
      closeBtn.addEventListener('click', () => finish(false));
      cancelBtn.addEventListener('click', () => finish(false));
      dialog.addEventListener('cancel', event => {
        event.preventDefault();
        finish(false);
      });
      form.addEventListener('submit', async event => {
        event.preventDefault();
        err.hidden = true;
        const pw = pwInput.value;
        if (!pw) {
          err.textContent = 'Enter your passphrase.';
          err.hidden = false;
          pwInput.focus();
          return;
        }
        submitBtn.disabled = true;
        try {
          await unlockWithPassphrase(pw);
          helpersRef?.toast?.('Secure vault unlocked', 'success');
          finish(true);
        } catch (error) {
          err.textContent = error.message?.includes('decrypt') || error.name === 'OperationError'
            ? 'Incorrect master passphrase. Try again.'
            : (error.message || 'Could not unlock vault.');
          err.hidden = false;
          submitBtn.disabled = false;
          pwInput.select();
        }
      });

      dialog.showModal();
      requestAnimationFrame(() => pwInput.focus());
    });
  }

  async function togglePin(id, nextPinned) {
    if (!helpersRef) throw new Error('Vault is not ready.');
    await helpersRef.request('vault/entries/pin', { id, pinned: Boolean(nextPinned) });
    if (state?.entries) {
      const raw = state.entries.find(e => e.id === id);
      if (raw) raw.pinned = Boolean(nextPinned);
    }
    const dec = decrypted.find(e => e.id === id);
    if (dec) dec.pinned = Boolean(nextPinned);
    if (cryptoKey) resetAutoLock();
    emitVaultChange({ unlocked: Boolean(cryptoKey) });
    helpersRef.toast(nextPinned ? 'Secret pinned' : 'Secret unpinned', 'success');
  }

  function getPinnedSummaries() {
    if (!state?.initialized || !Array.isArray(state.entries)) return [];
    const pinnedRows = state.entries.filter(row => Boolean(row.pinned));
    if (!cryptoKey) {
      return pinnedRows.map(row => ({
        id: row.id,
        pinned: true,
        locked: true,
        updatedAt: row.updatedAt
      }));
    }
    return pinnedRows.map(row => {
      const found = decrypted.find(e => e.id === row.id);
      if (!found || found.corrupted) {
        return { id: row.id, pinned: true, locked: false, type: 'note', title: 'Unreadable secret', username: '', updatedAt: row.updatedAt };
      }
      return {
        id: row.id,
        pinned: true,
        locked: false,
        type: found.type || 'password',
        title: found.title || 'Untitled secret',
        username: found.username || '',
        url: found.url || '',
        updatedAt: row.updatedAt
      };
    });
  }

  window.addEventListener('beforeunload', lock);
  window.RememberVault = {
    async render(container, helpers) {
      containerRef = container;
      helpersRef = helpers;
      await renderView();
    },
    isUnlocked: () => Boolean(cryptoKey),
    isInitialized: () => (state ? Boolean(state.initialized) : null),
    async ensureState(helpers) {
      if (helpers) helpersRef = helpers;
      if (!state && helpersRef) {
        try { await loadState(); } catch { return { initialized: false, entryCount: 0, unlocked: Boolean(cryptoKey) }; }
      }
      return {
        initialized: Boolean(state?.initialized),
        entryCount: state?.entries?.length || 0,
        unlocked: Boolean(cryptoKey)
      };
    },
    listEntries() {
      if (!cryptoKey) return [];
      return decrypted
        .filter(e => !e.corrupted)
        .map(e => ({ id: e.id, title: e.title || 'Untitled secret', username: e.username || '', url: e.url || '', type: e.type || 'password', pinned: Boolean(e.pinned) }));
    },
    getEntry(id) {
      if (!cryptoKey || !id) return null;
      const found = decrypted.find(e => e.id === id && !e.corrupted);
      return found ? { id: found.id, title: found.title || 'Untitled secret', username: found.username || '', secret: found.secret || '', url: found.url || '', notes: found.notes || '', type: found.type || 'password', pinned: Boolean(found.pinned) } : null;
    },
    togglePin,
    getPinnedSummaries,
    promptUnlock,
    copySecret(text, label, autoClear = true) {
      return copySecret(text, label, autoClear);
    },
    lock
  };
})();
