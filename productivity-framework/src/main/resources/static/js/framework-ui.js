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

  function bindFileIntake(target, onFiles, { pasteTarget = target, enabled = () => true } = {}) {
    bindDropTarget(target, {
      effect: 'copy',
      accepts: event => enabled() && !event.defaultPrevented && event.dataTransfer?.types.includes('Files'),
      drop: event => {
        if (event.dataTransfer.files.length) onFiles(event.dataTransfer.files);
      }
    });
    pasteTarget.addEventListener('paste', event => {
      if (event.defaultPrevented || !enabled() || !event.clipboardData) return;
      const { files, items } = event.clipboardData;
      const pasted = files.length ? files : Array.from(items || [])
        .filter(item => item.kind === 'file')
        .map(item => item.getAsFile())
        .filter(Boolean);
      if (!pasted.length) return;
      event.preventDefault();
      onFiles(pasted);
    });
  }

  function bindFileInput(target, input, pasteTarget = target) {
    bindFileIntake(target, files => {
      const transfer = new DataTransfer();
      Array.from(files).slice(0, input.multiple ? files.length : 1).forEach(file => transfer.items.add(file));
      input.files = transfer.files;
      input.dispatchEvent(new Event('change', { bubbles: true }));
    }, { pasteTarget, enabled: () => typeof DataTransfer === 'function' && !input.matches(':disabled') });
  }

  function bindSortable(root, { itemSelector, zoneSelector, listSelector, canStart, canDrop, itemKey, onMove, onEnd }) {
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
        accepts: () => source !== null && (!canDrop || canDrop(source, zone)),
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

  const SPRITE_VERSIONS = Object.freeze({
    'icons.svg': '9',
    'category-icons.svg': '2'
  });
  const spritePromises = new Map();
  const spriteSymbols = new Map();

  function parseSpriteMatch(href) {
    if (!href || typeof href !== 'string') return null;
    const hashIdx = href.indexOf('#');
    if (hashIdx === -1) return null;
    const symbolId = href.slice(hashIdx + 1).trim();
    if (!symbolId) return null;
    const rawBase = href.slice(0, hashIdx);
    for (const fileName of Object.keys(SPRITE_VERSIONS)) {
      if (rawBase.endsWith('/' + fileName) || rawBase.includes('/' + fileName + '?') || rawBase === fileName) {
        return { kind: fileName, basePath: rawBase.split('?')[0], symbolId };
      }
    }
    return null;
  }

  function ensureInlineSpriteMount(kind) {
    const mountId = `focus-inline-sprite-${kind.replace(/[^a-z0-9]/gi, '-')}`;
    let mount = document.getElementById(mountId);
    if (!mount && document.body) {
      mount = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
      mount.id = mountId;
      mount.setAttribute('aria-hidden', 'true');
      mount.setAttribute('style', 'position:absolute;width:0;height:0;overflow:hidden;pointer-events:none;');
      document.body.prepend(mount);
    }
    return mount;
  }

  function loadSpriteSymbols(kind, basePath, forceReload = false) {
    const key = forceReload ? `${kind}:reload` : kind;
    if (spritePromises.has(key)) return spritePromises.get(key);

    const version = SPRITE_VERSIONS[kind] || '1';
    const resolvedBase = basePath || `/images/${kind}`;
    const fetchUrl = `${resolvedBase}?v=${encodeURIComponent(version)}`;
    const promise = fetch(fetchUrl, {
      cache: forceReload ? 'reload' : 'force-cache',
      credentials: 'same-origin'
    })
      .then(res => (res.ok ? res.text() : ''))
      .then(svgText => {
        if (!svgText) return new Map();
        const doc = new DOMParser().parseFromString(svgText, 'image/svg+xml');
        const mount = ensureInlineSpriteMount(kind);
        let map = spriteSymbols.get(kind);
        if (!map) {
          map = new Map();
          spriteSymbols.set(kind, map);
        }
        const safePrefix = `focus-sym-${kind.replace(/[^a-z0-9]/gi, '-')}-`;
        doc.querySelectorAll('symbol[id]').forEach(sym => {
          const origId = sym.getAttribute('id');
          if (!origId) return;
          const localId = `${safePrefix}${origId}`;
          if (!map.has(origId)) {
            const imported = document.importNode(sym, true);
            imported.setAttribute('id', localId);
            mount?.appendChild(imported);
            map.set(origId, {
              localId,
              viewBox: sym.getAttribute('viewBox') || '0 0 24 24'
            });
          }
        });
        return map;
      })
      .catch(() => spriteSymbols.get(kind) || new Map());

    spritePromises.set(key, promise);
    return promise;
  }

  function applyLocalSymbol(useEl, entry, originalHref) {
    const parentSvg = useEl.closest('svg');
    if (parentSvg && entry.viewBox && !parentSvg.hasAttribute('viewBox')) {
      parentSvg.setAttribute('viewBox', entry.viewBox);
    }
    if (originalHref) {
      useEl.dataset.focusSpriteHref = originalHref;
    }
    if (useEl.getAttribute('href') !== `#${entry.localId}`) {
      useEl.setAttribute('href', `#${entry.localId}`);
    }
    if (useEl.hasAttribute('xlink:href')) {
      useEl.removeAttribute('xlink:href');
    }
  }

  function hydrateSvgSprites(root = document) {
    if (!root || !document.body) return;
    const uses = root instanceof Element && root.tagName.toLowerCase() === 'use'
      ? [root]
      : Array.from((root.querySelectorAll ? root : document).querySelectorAll('use'));
    const pendingReloads = new Set();

    uses.forEach(useEl => {
      const href = useEl.getAttribute('href') || useEl.getAttribute('xlink:href') || '';
      if (!href) return;

      // Normalize local short hash updates (e.g. from scripts rewriting "#icon-name")
      if (href.startsWith('#') && !href.startsWith('#focus-sym-')) {
        const iconName = href.slice(1);
        const iconsMap = spriteSymbols.get('icons.svg');
        const entry = iconsMap?.get(iconName);
        if (entry) applyLocalSymbol(useEl, entry, `/images/icons.svg#${iconName}`);
        return;
      }

      const match = parseSpriteMatch(href);
      if (!match) return;
      const map = spriteSymbols.get(match.kind);
      const entry = map?.get(match.symbolId);
      if (entry) {
        applyLocalSymbol(useEl, entry, href);
        return;
      }
      loadSpriteSymbols(match.kind, match.basePath, false).then(loaded => {
        const resolved = loaded.get(match.symbolId);
        if (resolved) {
          applyLocalSymbol(useEl, resolved, href);
        } else if (!pendingReloads.has(match.kind)) {
          pendingReloads.add(match.kind);
          loadSpriteSymbols(match.kind, match.basePath, true).then(reloaded => {
            const retried = reloaded.get(match.symbolId);
            if (retried) applyLocalSymbol(useEl, retried, href);
          });
        }
      });
    });

    const scope = root.querySelectorAll ? root : document;
    scope.querySelectorAll('dialog img[src$=".svg"], .modal img[src$=".svg"]').forEach(img => {
      if (typeof img.decode === 'function') {
        img.decode().catch(() => {});
      }
    });
  }

  let hydrateObserverStarted = false;
  function initSvgSpriteHydration() {
    if (hydrateObserverStarted || typeof MutationObserver !== 'function') return;
    hydrateObserverStarted = true;

    const runInitial = () => {
      hydrateSvgSprites(document);
    };
    if (document.readyState === 'loading') {
      document.addEventListener('DOMContentLoaded', runInitial, { once: true });
    } else {
      runInitial();
    }

    document.addEventListener('show.bs.modal', event => hydrateSvgSprites(event.target));
    document.addEventListener('shown.bs.modal', event => hydrateSvgSprites(event.target));

    let scheduled = false;
    const queue = new Set();
    const flush = () => {
      scheduled = false;
      queue.forEach(node => hydrateSvgSprites(node));
      queue.clear();
    };
    const observer = new MutationObserver(mutations => {
      for (const m of mutations) {
        if (m.type === 'attributes') {
          if (m.target instanceof Element) queue.add(m.target);
        } else if (m.type === 'childList') {
          m.addedNodes.forEach(node => {
            if (node instanceof Element) queue.add(node);
          });
        }
      }
      if (queue.size && !scheduled) {
        scheduled = true;
        queueMicrotask(flush);
      }
    });
    observer.observe(document.documentElement, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ['open', 'href', 'xlink:href']
    });
  }

  initSvgSpriteHydration();

  document.addEventListener('click', async event => {
    const button = event.target?.closest?.('[data-open-explorer]');
    if (!button || button.disabled) return;
    const url = button.dataset.openExplorer;
    if (!url) return;
    event.preventDefault();
    event.stopPropagation();
    button.disabled = true;
    button.classList.add('is-loading');
    try {
      const response = await fetchWithCsrf(url, { method: 'POST' });
      if (!response.ok) {
        let message = 'Could not open this file in your file manager.';
        if (response.status === 404) message = 'File was not found in your local workspace folder yet.';
        else if (response.status === 403) message = 'Opening files in Finder/Explorer is only available on this device.';
        window.showToast?.(message, 'error');
      }
    } catch {
      window.showToast?.('Could not open this file in your file manager.', 'error');
    } finally {
      button.disabled = false;
      button.classList.remove('is-loading');
    }
  });

  window.FocusFramework = Object.freeze({
    csrfToken,
    csrfHeader,
    fetchWithCsrf,
    formatBytes,
    bindFileIntake,
    bindFileInput,
    bindSortable,
    hydrateSvgSprites
  });
})();
