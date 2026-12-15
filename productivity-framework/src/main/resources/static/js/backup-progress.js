(() => {
  'use strict';

  const formatBytes = (bytes) => {
    if (!Number.isFinite(bytes) || bytes < 0) return '0 B';
    if (bytes < 1024) return `${Math.round(bytes)} B`;
    const units = ['KB', 'MB', 'GB', 'TB'];
    let value = bytes / 1024;
    let idx = 0;
    while (value >= 1024 && idx < units.length - 1) {
      value /= 1024;
      idx++;
    }
    return `${value >= 100 ? Math.round(value) : value.toFixed(value >= 10 ? 1 : 2)} ${units[idx]}`;
  };

  const formatEta = (seconds) => {
    if (!Number.isFinite(seconds) || seconds < 0) return 'Calculating…';
    const rounded = Math.max(1, Math.round(seconds));
    if (rounded < 60) return `~ ${rounded} second${rounded === 1 ? '' : 's'}`;
    const mins = Math.floor(rounded / 60);
    const secs = rounded % 60;
    return secs > 0 ? `~ ${mins}m ${secs}s` : `~ ${mins}m`;
  };

  const createController = (dialog) => {
    if (!dialog || typeof dialog.showModal !== 'function') return null;

    const titleEl = document.getElementById('backupProgressTitle');
    const subtitleEl = document.getElementById('backupProgressSubtitle');
    const fileNameEl = document.getElementById('backupProgressFileName');
    const fileMetaEl = document.getElementById('backupProgressFileMeta');
    const percentEl = document.getElementById('backupProgressPercent');
    const barEl = document.getElementById('backupProgressBar');
    const trackEl = barEl?.parentElement;
    const processedEl = document.getElementById('backupStatProcessed');
    const remainingEl = document.getElementById('backupStatRemaining');
    const etaEl = document.getElementById('backupStatEta');
    const speedEl = document.getElementById('backupStatSpeed');
    const errorEl = document.getElementById('backupProgressError');
    const cancelBtn = document.getElementById('cancelBackupProgress');
    const cancelLabelEl = document.getElementById('cancelBackupProgressLabel');
    const closeBtn = document.getElementById('closeBackupProgress');
    const ring = dialog.querySelector('.progress-ring');
    const circumference = 2 * Math.PI * 74;

    let activeXhr = null;
    let activeMode = null;
    let activeCancelHandler = null;

    const setIndeterminateRing = () => {
      if (!ring) return;
      ring.style.transition = '';
      ring.style.strokeDasharray = '298 465';
      ring.style.strokeDashoffset = '';
      ring.style.transform = '';
      ring.style.animation = '';
    };

    const updateProgress = (percent) => {
      if (!ring) return;
      const progress = Math.max(0, Math.min(100, percent));
      ring.style.animation = 'none';
      ring.style.transform = 'rotate(-90deg)';
      ring.style.strokeDasharray = `${circumference}`;
      ring.style.strokeDashoffset = circumference * (1 - progress / 100);
      ring.style.transition = 'stroke-dashoffset 300ms ease';
    };

    const setBar = (percent, indeterminate = false) => {
      if (!barEl || !trackEl) return;
      barEl.classList.toggle('is-indeterminate', indeterminate);
      if (indeterminate) {
        barEl.style.width = '38%';
        trackEl.removeAttribute('aria-valuenow');
      } else {
        const clamped = Math.max(0, Math.min(100, percent));
        barEl.style.width = `${clamped}%`;
        trackEl.setAttribute('aria-valuenow', String(Math.round(clamped)));
      }
    };

    const openModal = ({ mode, title, subtitle, fileName, meta, onCancel }) => {
      activeMode = mode;
      activeCancelHandler = onCancel || null;
      if (titleEl) titleEl.textContent = title;
      if (subtitleEl) subtitleEl.textContent = subtitle;
      if (fileNameEl) fileNameEl.textContent = fileName;
      if (fileMetaEl) fileMetaEl.textContent = meta;
      if (percentEl) percentEl.textContent = mode === 'export' ? 'Preparing…' : '0%';
      if (processedEl) processedEl.textContent = '0 B';
      if (remainingEl) remainingEl.textContent = '—';
      if (etaEl) etaEl.textContent = 'Calculating…';
      if (speedEl) speedEl.textContent = '—';
      if (errorEl) {
        errorEl.hidden = true;
        errorEl.textContent = '';
      }
      if (cancelBtn) {
        cancelBtn.disabled = false;
        if (cancelLabelEl) cancelLabelEl.textContent = 'Cancel';
      }
      if (closeBtn) closeBtn.disabled = false;
      setIndeterminateRing();
      setBar(0, true);
      if (!dialog.open) dialog.showModal();
    };

    const closeModal = () => {
      activeXhr = null;
      activeMode = null;
      activeCancelHandler = null;
      if (dialog.open) dialog.close();
    };

    const cancelTransfer = () => {
      const handler = activeCancelHandler;
      if (activeXhr) {
        const xhr = activeXhr;
        const mode = activeMode;
        activeXhr = null;
        try { xhr.abort(); } catch {}
        closeModal();
        window.showToast?.(mode === 'export' ? 'Backup export cancelled.' : 'Backup import cancelled.', 'info');
        handler?.(true);
      } else {
        closeModal();
        handler?.(false);
      }
    };

    cancelBtn?.addEventListener('click', cancelTransfer);
    closeBtn?.addEventListener('click', cancelTransfer);
    dialog.addEventListener('cancel', (event) => {
      event.preventDefault();
      if (closeBtn?.disabled) return;
      cancelTransfer();
    });

    const showFailure = (message) => {
      if (cancelBtn) {
        cancelBtn.disabled = false;
        if (cancelLabelEl) cancelLabelEl.textContent = 'Close';
      }
      if (closeBtn) closeBtn.disabled = false;
      if (errorEl) {
        errorEl.textContent = message;
        errorEl.hidden = false;
      }
      setBar(0, false);
      updateProgress(0);
      if (percentEl) percentEl.textContent = 'Failed';
      if (etaEl) etaEl.textContent = '—';
    };

    const parseFilename = (disposition, fallback) => {
      if (!disposition) return fallback;
      const utfMatch = disposition.match(/filename\*=UTF-8''([^;\n]+)/i);
      if (utfMatch?.[1]) {
        try { return decodeURIComponent(utfMatch[1]); } catch {}
      }
      const match = disposition.match(/filename="?([^";\n]+)"?/i);
      return match?.[1] || fallback;
    };

    const startExport = ({ url, fallbackName }) => {
      openModal({
        mode: 'export',
        title: 'Exporting Backup',
        subtitle: 'Please wait while we package and download your workspace backup.',
        fileName: fallbackName,
        meta: 'Building archive…'
      });

      const xhr = new XMLHttpRequest();
      activeXhr = xhr;
      xhr.open('GET', url);
      xhr.responseType = 'blob';
      const startedAt = performance.now();

      xhr.onreadystatechange = () => {
        if (xhr.readyState === XMLHttpRequest.HEADERS_RECEIVED) {
          const name = parseFilename(xhr.getResponseHeader('Content-Disposition'), fallbackName);
          if (fileNameEl) fileNameEl.textContent = name;
        }
      };

      xhr.onprogress = (e) => {
        const elapsedSec = Math.max(0.15, (performance.now() - startedAt) / 1000);
        const bps = e.loaded / elapsedSec;
        if (processedEl) processedEl.textContent = formatBytes(e.loaded);
        if (speedEl) speedEl.textContent = `${formatBytes(bps)}/s`;

        if (e.lengthComputable && e.total > 0) {
          const pct = Math.min(99, Math.round((e.loaded / e.total) * 100));
          updateProgress(pct);
          setBar(pct, false);
          if (percentEl) percentEl.textContent = `${pct}%`;
          if (fileMetaEl) fileMetaEl.textContent = `${formatBytes(e.total)} • Exporting…`;
          if (remainingEl) remainingEl.textContent = formatBytes(Math.max(0, e.total - e.loaded));
          if (etaEl) etaEl.textContent = bps > 0 ? formatEta((e.total - e.loaded) / bps) : 'Calculating…';
        } else {
          setIndeterminateRing();
          setBar(0, true);
          if (percentEl) percentEl.textContent = 'Exporting';
          if (fileMetaEl) fileMetaEl.textContent = `${formatBytes(e.loaded)} downloaded • Exporting…`;
          if (remainingEl) remainingEl.textContent = 'Streaming';
          if (etaEl) etaEl.textContent = 'Streaming…';
        }
      };

      xhr.onload = async () => {
        if (activeXhr !== xhr) return;
        activeXhr = null;
        if (xhr.status === 429) {
          closeModal();
          return;
        }
        if (xhr.status >= 200 && xhr.status < 300 && xhr.response) {
          const blob = xhr.response;
          const fileName = parseFilename(xhr.getResponseHeader('Content-Disposition'), fallbackName);
          updateProgress(100);
          setBar(100, false);
          if (percentEl) percentEl.textContent = '100%';
          if (processedEl) processedEl.textContent = formatBytes(blob.size);
          if (remainingEl) remainingEl.textContent = '0 B';
          if (etaEl) etaEl.textContent = 'Complete';
          if (fileMetaEl) fileMetaEl.textContent = `${formatBytes(blob.size)} • Ready`;

          const downloadUrl = URL.createObjectURL(blob);
          const link = document.createElement('a');
          link.href = downloadUrl;
          link.download = fileName;
          document.body.appendChild(link);
          link.click();
          link.remove();
          setTimeout(() => URL.revokeObjectURL(downloadUrl), 4000);
          setTimeout(() => {
            closeModal();
            window.showToast?.('Backup downloaded.', 'success');
          }, 400);
          return;
        }
        let message = 'Could not export backup.';
        try {
          if (xhr.response instanceof Blob) {
            const text = (await xhr.response.text()).trim();
            if (text && !text.startsWith('<')) message = text;
          }
        } catch {}
        showFailure(message);
      };

      xhr.onerror = () => {
        if (activeXhr !== xhr) return;
        activeXhr = null;
        showFailure('The backup download connection was interrupted.');
      };

      xhr.send();
    };

    const startImport = ({ form, file, csrfToken, subtitle, onResponse, onCancel, onError }) => {
      openModal({
        mode: 'import',
        title: 'Importing Backup',
        subtitle: subtitle || 'Please wait while we import your workspace data into Focus.',
        fileName: file.name,
        meta: `${formatBytes(file.size)} • Importing…`,
        onCancel
      });

      const formData = new FormData(form);
      const token = csrfToken
        || formData.get('_csrf')
        || document.querySelector('meta[name="_csrf"]')?.content
        || document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]*)/)?.[1] || '';

      const xhr = new XMLHttpRequest();
      activeXhr = xhr;
      xhr.open('POST', form.action);
      if (token) {
        xhr.setRequestHeader('X-CSRF-TOKEN', decodeURIComponent(String(token)));
      }
      const startedAt = performance.now();

      xhr.upload.onprogress = (e) => {
        if (!e.lengthComputable || e.total <= 0) return;
        const elapsedSec = Math.max(0.15, (performance.now() - startedAt) / 1000);
        const bps = e.loaded / elapsedSec;
        const pct = Math.min(95, Math.round((e.loaded / e.total) * 100));
        updateProgress(pct);
        setBar(pct, false);
        if (percentEl) percentEl.textContent = `${pct}%`;
        if (fileMetaEl) fileMetaEl.textContent = `${formatBytes(e.total)} • Uploading…`;
        if (processedEl) processedEl.textContent = formatBytes(e.loaded);
        if (remainingEl) remainingEl.textContent = formatBytes(Math.max(0, e.total - e.loaded));
        if (speedEl) speedEl.textContent = `${formatBytes(bps)}/s`;
        if (etaEl) etaEl.textContent = bps > 0 ? formatEta((e.total - e.loaded) / bps) : 'Calculating…';
      };

      xhr.upload.onload = () => {
        updateProgress(96);
        setBar(96, false);
        if (percentEl) percentEl.textContent = '96%';
        if (processedEl) processedEl.textContent = formatBytes(file.size);
        if (remainingEl) remainingEl.textContent = '0 B';
        if (etaEl) etaEl.textContent = 'Restoring…';
        if (fileMetaEl) fileMetaEl.textContent = `${formatBytes(file.size)} • Restoring workspace…`;
        if (cancelBtn) cancelBtn.disabled = true;
        if (closeBtn) closeBtn.disabled = true;
      };

      const markComplete = (onDone) => {
        updateProgress(100);
        setBar(100, false);
        if (percentEl) percentEl.textContent = '100%';
        if (etaEl) etaEl.textContent = 'Complete';
        if (fileMetaEl) fileMetaEl.textContent = `${formatBytes(file.size)} • Complete`;
        setTimeout(() => onDone?.(), 350);
      };

      const fail = (message) => {
        showFailure(message);
        onError?.(message);
      };

      xhr.onload = () => {
        if (activeXhr !== xhr) return;
        activeXhr = null;
        if (xhr.status === 429) {
          closeModal();
          onError?.('Too many restore attempts. Please wait a moment and try again.');
          return;
        }
        onResponse?.(xhr, {
          complete: markComplete,
          fail,
          close: closeModal
        });
      };

      xhr.onerror = () => {
        if (activeXhr !== xhr) return;
        activeXhr = null;
        fail('The backup upload connection was interrupted.');
      };

      xhr.send(formData);
    };

    return { startExport, startImport, formatBytes };
  };

  window.FocusBackupProgress = {
    init: () => createController(document.getElementById('backupProgressDialog'))
  };
})();
