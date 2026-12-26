(() => {
  'use strict';

  const PREVIEW_TEXT_EXTS = new Set([
    'txt', 'md', 'markdown', 'log', 'csv', 'tsv', 'json', 'xml', 'yaml', 'yml',
    'sql', 'java', 'js', 'mjs', 'cjs', 'ts', 'tsx', 'jsx', 'py', 'rb', 'go',
    'rs', 'c', 'h', 'cpp', 'hpp', 'cs', 'php', 'sh', 'bash', 'zsh', 'css',
    'scss', 'html', 'htm', 'properties', 'ini', 'conf', 'cfg', 'env', 'toml',
    'gradle', 'gitignore', 'dockerfile', 'makefile'
  ]);
  const PREVIEW_MAX_TEXT_BYTES = 512 * 1024;
  const SVG_NS = 'http://www.w3.org/2000/svg';

  let activePreviewUrl = null;
  let previewOpener = null;
  let activePreviewToken = 0;
  let boundDialog = null;

  function byId(id) {
    return document.getElementById(id);
  }

  function fileExt(name) {
    if (!name || !name.includes('.')) return '';
    return name.slice(name.lastIndexOf('.') + 1).toLowerCase();
  }

  function formatBytes(bytes) {
    const value = Number(bytes);
    if (!Number.isFinite(value) || value <= 0) return '0 B';
    if (value < 1024) return `${value} B`;
    if (value < 1024 * 1024) return `${(value / 1024).toFixed(1)} KB`;
    if (value < 1024 * 1024 * 1024) return `${(value / (1024 * 1024)).toFixed(2)} MB`;
    return `${(value / (1024 * 1024 * 1024)).toFixed(2)} GB`;
  }

  function detectKind(name, contentType) {
    const type = (contentType || '').split(';')[0].trim().toLowerCase();
    const ext = fileExt(name);
    if (type.startsWith('image/') || ['png', 'jpg', 'jpeg', 'gif', 'webp', 'bmp', 'avif', 'svg'].includes(ext)) {
      const mime = type.startsWith('image/') ? type : (ext === 'svg' ? 'image/svg+xml' : `image/${ext === 'jpg' ? 'jpeg' : ext}`);
      return { kind: 'image', mime };
    }
    if (type === 'application/pdf' || ext === 'pdf') {
      return { kind: 'pdf', mime: 'application/pdf' };
    }
    if (type.startsWith('video/') || ['mp4', 'webm', 'mov', 'ogv', 'm4v'].includes(ext)) {
      const mime = type.startsWith('video/') ? type : `video/${ext === 'ogv' ? 'ogg' : ext === 'mov' ? 'mp4' : ext}`;
      return { kind: 'video', mime };
    }
    if (type.startsWith('audio/') || ['mp3', 'wav', 'ogg', 'm4a', 'flac'].includes(ext)) {
      const mime = type.startsWith('audio/') ? type : `audio/${ext === 'mp3' ? 'mpeg' : ext}`;
      return { kind: 'audio', mime };
    }
    if (type.startsWith('text/') || ['application/json', 'application/xml', 'application/javascript', 'application/x-yaml'].includes(type) || PREVIEW_TEXT_EXTS.has(ext)) {
      return { kind: 'text', mime: type || 'text/plain' };
    }
    return { kind: 'unsupported', mime: type || 'application/octet-stream' };
  }

  function canPreview(name, contentType) {
    return detectKind(name, contentType).kind !== 'unsupported';
  }

  function iconsBaseUrl() {
    const useEl = byId('focusFilePreviewClose')?.querySelector('use');
    const href = useEl?.getAttribute('href') || useEl?.getAttribute('xlink:href') || '/images/icons.svg#close';
    return href.split('#')[0] || '/images/icons.svg';
  }

  function createIcon(name) {
    const svg = document.createElementNS(SVG_NS, 'svg');
    svg.setAttribute('aria-hidden', 'true');
    const use = document.createElementNS(SVG_NS, 'use');
    use.setAttribute('href', `${iconsBaseUrl()}#${name}`);
    svg.appendChild(use);
    return svg;
  }

  function makeEl(tag, text, className) {
    const el = document.createElement(tag);
    if (className) el.className = className;
    if (text) el.textContent = text;
    return el;
  }

  function triggerDownload(downloadUrl, fileName) {
    if (!downloadUrl) return;
    const anchor = document.createElement('a');
    anchor.href = downloadUrl;
    anchor.download = fileName || 'file';
    document.body.appendChild(anchor);
    anchor.click();
    anchor.remove();
  }

  function getDialog() {
    const dialog = byId('focusFilePreviewDialog');
    if (dialog && dialog !== boundDialog) {
      boundDialog = dialog;
      byId('focusFilePreviewClose')?.addEventListener('click', close);
      dialog.addEventListener('cancel', event => {
        event.preventDefault();
        close();
      });
      dialog.addEventListener('click', event => {
        if (event.target === dialog) close();
      });
    }
    return dialog;
  }

  function close() {
    activePreviewToken++;
    if (activePreviewUrl) {
      URL.revokeObjectURL(activePreviewUrl);
      activePreviewUrl = null;
    }
    const body = byId('focusFilePreviewBody');
    if (body) body.replaceChildren();
    const openTab = byId('focusFilePreviewOpenTab');
    if (openTab) {
      openTab.hidden = true;
      openTab.removeAttribute('href');
    }
    const dlBtn = byId('focusFilePreviewDownload');
    if (dlBtn) {
      dlBtn.hidden = true;
      dlBtn.onclick = null;
    }
    const dialog = byId('focusFilePreviewDialog');
    if (dialog?.open) dialog.close();
    if (previewOpener?.isConnected && typeof previewOpener.focus === 'function') {
      previewOpener.focus();
    }
    previewOpener = null;
  }

  function isOpen() {
    return Boolean(byId('focusFilePreviewDialog')?.open);
  }

  function buildDownloadButton(handler) {
    const btn = makeEl('button', '', 'btn btn-primary btn-sm');
    btn.type = 'button';
    btn.append(createIcon('download'), makeEl('span', 'Download file'));
    btn.addEventListener('click', () => handler());
    return btn;
  }

  async function open(options = {}) {
    const dialog = getDialog();
    const {
      name = 'file',
      contentType = '',
      sizeBytes = 0,
      sourceLabel = '',
      loadingText = '',
      loadBlob,
      url = '',
      downloadUrl = '',
      revealUrl = '',
      onDownload
    } = options;

    const blobLoader = typeof loadBlob === 'function'
      ? loadBlob
      : (url ? async () => {
          const response = await fetch(url, { credentials: 'same-origin', cache: 'no-store' });
          if (!response.ok) throw new Error(`Could not load file (${response.status}).`);
          return response.blob();
        } : null);

    if (!dialog || !blobLoader) return;

    const downloadHandler = typeof onDownload === 'function'
      ? onDownload
      : (downloadUrl ? () => triggerDownload(downloadUrl, name) : null);

    const token = ++activePreviewToken;
    if (activePreviewUrl) {
      URL.revokeObjectURL(activePreviewUrl);
      activePreviewUrl = null;
    }

    const titleEl = byId('focusFilePreviewTitle');
    const metaEl = byId('focusFilePreviewMeta');
    const body = byId('focusFilePreviewBody');
    const openTab = byId('focusFilePreviewOpenTab');
    const revealBtn = byId('focusFilePreviewReveal');
    const dlBtn = byId('focusFilePreviewDownload');
    const iconBox = byId('focusFilePreviewIcon');

    const { kind, mime } = detectKind(name, contentType);
    const metaParts = [];
    if (Number(sizeBytes) > 0) metaParts.push(formatBytes(sizeBytes));
    if (mime && mime !== 'application/octet-stream') metaParts.push(mime);
    if (sourceLabel) metaParts.push(sourceLabel);

    titleEl.textContent = name;
    titleEl.title = name;
    metaEl.textContent = metaParts.join(' · ') || 'Attachment';
    if (iconBox) {
      const iconName = kind === 'image' ? 'image' : (kind === 'pdf' || kind === 'text' ? 'file-text' : 'paperclip');
      iconBox.replaceChildren(createIcon(iconName));
    }

    openTab.hidden = true;
    openTab.removeAttribute('href');
    if (revealBtn) {
      if (revealUrl) {
        revealBtn.dataset.openExplorer = revealUrl;
        revealBtn.hidden = false;
      } else {
        delete revealBtn.dataset.openExplorer;
        revealBtn.hidden = true;
      }
    }
    if (downloadHandler) {
      dlBtn.hidden = false;
      dlBtn.onclick = () => downloadHandler();
    } else {
      dlBtn.hidden = true;
      dlBtn.onclick = null;
    }

    const loading = makeEl('div', '', 'focus-preview-loading');
    const label = loadingText || (sourceLabel === 'Decrypted locally' ? 'Decrypting preview…' : 'Loading preview…');
    loading.append(createIcon('clock'), makeEl('span', label));
    body.replaceChildren(loading);

    if (!dialog.open) {
      previewOpener = document.activeElement;
      dialog.showModal();
    }

    if (kind === 'unsupported') {
      const box = makeEl('div', '', 'focus-preview-fallback');
      const fIcon = makeEl('div', '', 'focus-preview-fallback-icon');
      fIcon.append(createIcon('paperclip'));
      box.append(
        fIcon,
        makeEl('h3', 'Preview not available'),
        makeEl('p', `This file type (${mime || 'binary'}) cannot be previewed inline. Download it to open on your device.`)
      );
      if (downloadHandler) box.append(buildDownloadButton(downloadHandler));
      body.replaceChildren(box);
      return;
    }

    try {
      const rawBlob = await blobLoader();
      if (token !== activePreviewToken) return;
      const effectiveMime = (rawBlob?.type && rawBlob.type !== 'application/octet-stream') ? rawBlob.type : mime;
      const typedBlob = rawBlob.type === effectiveMime ? rawBlob : new Blob([rawBlob], { type: effectiveMime });

      if (kind === 'text') {
        const sliced = typedBlob.size > PREVIEW_MAX_TEXT_BYTES ? typedBlob.slice(0, PREVIEW_MAX_TEXT_BYTES) : typedBlob;
        const text = await sliced.text();
        if (token !== activePreviewToken) return;
        const wrap = makeEl('div', '', 'focus-preview-text-wrap');
        if (typedBlob.size > PREVIEW_MAX_TEXT_BYTES) {
          wrap.append(makeEl('div', `Showing first ${formatBytes(PREVIEW_MAX_TEXT_BYTES)} of ${formatBytes(typedBlob.size)}. Download to view the full file.`, 'focus-preview-text-note'));
        }
        const pre = makeEl('pre', '', 'focus-preview-code');
        const code = document.createElement('code');
        code.textContent = text;
        pre.appendChild(code);
        wrap.appendChild(pre);
        body.replaceChildren(wrap);
        return;
      }

      const objectUrl = URL.createObjectURL(typedBlob);
      activePreviewUrl = objectUrl;
      if ((kind === 'image' || kind === 'pdf' || kind === 'audio' || kind === 'video') && effectiveMime !== 'image/svg+xml') {
        // Avoid opening SVG directly in a new browsing context for script safety.
        openTab.href = objectUrl;
        openTab.hidden = false;
      }

      if (kind === 'image') {
        const img = document.createElement('img');
        img.src = objectUrl;
        img.alt = name;
        img.className = 'focus-preview-image';
        body.replaceChildren(img);
      } else if (kind === 'pdf') {
        const frame = document.createElement('iframe');
        frame.src = objectUrl;
        frame.title = `Preview of ${name}`;
        frame.className = 'focus-preview-frame';
        body.replaceChildren(frame);
      } else if (kind === 'video') {
        const video = document.createElement('video');
        video.src = objectUrl;
        video.controls = true;
        video.playsInline = true;
        video.className = 'focus-preview-video';
        body.replaceChildren(video);
      } else if (kind === 'audio') {
        const wrap = makeEl('div', '', 'focus-preview-audio-wrap');
        wrap.append(makeEl('strong', name));
        const audio = document.createElement('audio');
        audio.src = objectUrl;
        audio.controls = true;
        wrap.append(audio);
        body.replaceChildren(wrap);
      }
    } catch (error) {
      if (token !== activePreviewToken) return;
      const box = makeEl('div', '', 'focus-preview-fallback');
      const eIcon = makeEl('div', '', 'focus-preview-fallback-icon is-warning');
      eIcon.append(createIcon('warning'));
      box.append(
        eIcon,
        makeEl('h3', 'Could not load preview'),
        makeEl('p', error?.message || 'Please try downloading the file instead.')
      );
      if (downloadHandler) box.append(buildDownloadButton(downloadHandler));
      body.replaceChildren(box);
    }
  }

  // Delegated click handler for any link/button opted in with [data-file-preview].
  document.addEventListener('click', event => {
    const trigger = event.target.closest?.('[data-file-preview]');
    if (!trigger) return;
    if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) {
      return;
    }
    const url = trigger.dataset.previewUrl || trigger.getAttribute('href') || '';
    if (!url || !byId('focusFilePreviewDialog')) return;
    event.preventDefault();
    const downloadUrl = trigger.dataset.downloadUrl || '';
    const revealUrl = trigger.dataset.revealUrl || '';
    open({
      name: trigger.dataset.previewName || trigger.getAttribute('title') || 'file',
      contentType: trigger.dataset.previewType || '',
      sizeBytes: Number(trigger.dataset.previewSize) || 0,
      sourceLabel: trigger.dataset.previewSource || '',
      url,
      downloadUrl,
      revealUrl
    });
  });

  window.FocusFilePreview = Object.freeze({
    open,
    close,
    isOpen,
    detectKind,
    canPreview,
    formatBytes
  });
})();
