(() => {
  'use strict';

  function csrfToken() {
    const meta = document.querySelector('meta[name="_csrf"]')?.content;
    if (meta) return meta;
    const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]*)/);
    return match ? decodeURIComponent(match[1]) : '';
  }

  function csrfHeader() {
    return document.querySelector('meta[name="_csrf_header"]')?.content || 'X-CSRF-TOKEN';
  }

  function fetchWithCsrf(url, options = {}) {
    const headers = new Headers(options.headers || {});
    const token = csrfToken();
    if (token && !headers.has(csrfHeader())) {
      headers.set(csrfHeader(), token);
    }
    return fetch(url, { ...options, headers });
  }

  function formatBytes(bytes) {
    if (!Number.isFinite(bytes) || bytes <= 0) return 'Unlimited';
    if (bytes >= 1024 * 1024 * 1024) return `${(bytes / (1024 * 1024 * 1024)).toFixed(1)} GB`;
    if (bytes >= 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
    if (bytes >= 1024) return `${(bytes / 1024).toFixed(1)} KB`;
    return `${bytes} B`;
  }

  function bindDropTarget(target, { accepts, effect, highlight = target, over, drop }) {
    target.addEventListener('dragover', event => {
      if (!accepts(event)) return;
      event.preventDefault();
      event.dataTransfer.dropEffect = effect;
      highlight.classList.add('focus-drop-active');
      over?.(event);
    });
    target.addEventListener('dragleave', event => {
      if (!target.contains(event.relatedTarget)) highlight.classList.remove('focus-drop-active');
    });
    target.addEventListener('drop', event => {
      highlight.classList.remove('focus-drop-active');
      if (!accepts(event)) return;
      event.preventDefault();
      drop(event);
    });
  }

  function bindFileDrop(target, onFiles, highlight = target) {
    bindDropTarget(target, {
      highlight,
      effect: 'copy',
      accepts: event => Array.from(event.dataTransfer.types).includes('Files'),
      drop: event => {
        if (event.dataTransfer.files.length) onFiles(event.dataTransfer.files);
      }
    });
  }

  function bindSortable(root, { itemSelector, zoneSelector, listSelector, canStart, itemKey, onMove, onEnd }) {
    let source = null;
    let placeholder = null;
    const zones = root.querySelectorAll(zoneSelector);
    function cancel() {
      if (!source) return;
      source.classList.remove('focus-dragging');
      source.setAttribute('aria-grabbed', 'false');
      source = null;
      placeholder.remove();
      placeholder = null;
      zones.forEach(zone => zone.classList.remove('focus-drop-active'));
      onEnd?.();
    }
    root.addEventListener('dragstart', event => {
      const item = event.target.closest(itemSelector);
      if (!item || event.target.closest('a, button, input, select, textarea, form')) return;
      if (!canStart()) {
        event.preventDefault();
        return;
      }
      source = item;
      event.dataTransfer.effectAllowed = 'move';
      event.dataTransfer.setData('text/plain', itemKey(item));
      placeholder = document.createElement('div');
      placeholder.className = 'focus-drop-placeholder';
      placeholder.setAttribute('aria-hidden', 'true');
      placeholder.textContent = 'Drop here';
      placeholder.style.height = item.getBoundingClientRect().height + 'px';
      requestAnimationFrame(() => {
        if (source !== item) return;
        item.classList.add('focus-dragging');
        item.setAttribute('aria-grabbed', 'true');
      });
    });
    root.addEventListener('dragend', cancel);
    zones.forEach(zone => {
      const list = zone.querySelector(listSelector);
      if (!list) return;
      const items = () => Array.from(list.querySelectorAll(itemSelector));
      bindDropTarget(zone, {
        effect: 'move',
        accepts: () => source !== null,
        over: event => {
          zones.forEach(other => { if (other !== zone) other.classList.remove('focus-drop-active'); });
          const next = items().find(item => {
            if (item === source) return false;
            const box = item.getBoundingClientRect();
            return event.clientY < box.top + box.height / 2;
          });
          if (placeholder.parentNode !== list || placeholder.nextSibling !== (next || null)) {
            list.insertBefore(placeholder, next || null);
          }
        },
        drop: () => {
          const item = source;
          const siblings = items();
          const originalIndex = siblings.indexOf(item);
          const before = placeholder.parentNode === list
            ? siblings.find(other => other !== item && (placeholder.compareDocumentPosition(other) & Node.DOCUMENT_POSITION_FOLLOWING))
            : null;
          const others = siblings.filter(other => other !== item);
          const index = before ? others.indexOf(before) : others.length;
          const after = before ? null : others.at(-1);
          cancel();
          if (index !== originalIndex) onMove(item, zone, before, after);
        }
      });
    });
    return cancel;
  }

  window.FocusFramework = Object.freeze({
    csrfToken,
    csrfHeader,
    fetchWithCsrf,
    formatBytes,
    bindFileDrop,
    bindSortable
  });
})();
