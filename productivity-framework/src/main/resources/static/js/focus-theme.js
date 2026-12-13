(() => {
  'use strict';
  const key = 'focus-theme';
  const system = window.matchMedia('(prefers-color-scheme: dark)');
  const normalize = value => ['light', 'dark'].includes(value) ? value : 'auto';
  let preference = 'auto';
  let transitionTimer;

  function csrfToken() {
    const meta = document.querySelector('meta[name="_csrf"]')?.content;
    if (meta) return meta;
    const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]*)/);
    return match ? decodeURIComponent(match[1]) : '';
  }

  function syncWorkspaceTheme(value) {
    const meta = document.querySelector('meta[name="workspace-theme"]');
    if (!meta) return;
    meta.content = value;
    const token = csrfToken();
    if (!token || typeof fetch !== 'function') return;
    fetch('/settings/preferences', {
      method: 'POST',
      keepalive: true,
      headers: {
        'Content-Type': 'application/json',
        'X-CSRF-TOKEN': token
      },
      body: JSON.stringify({ themePreference: value })
    }).catch(() => {});
  }

  function read() {
    const workspaceMeta = document.querySelector('meta[name="workspace-theme"]');
    if (workspaceMeta) {
      preference = normalize(workspaceMeta.content);
      try {
        if (preference === 'auto') localStorage.removeItem(key);
        else localStorage.setItem(key, preference);
      } catch { /* Storage is optional. */ }
      return;
    }
    try { preference = normalize(localStorage.getItem(key)); } catch { /* Storage is optional. */ }
  }

  function apply(animate = false) {
    const root = document.documentElement;
    const theme = preference === 'auto' ? (system.matches ? 'dark' : 'light') : preference;
    if (animate && root.dataset.theme !== theme && !window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
      root.classList.add('theme-transition');
      clearTimeout(transitionTimer);
      transitionTimer = setTimeout(() => root.classList.remove('theme-transition'), 250);
    }
    root.dataset.theme = theme;
    root.dataset.bsTheme = theme;
    root.style.colorScheme = theme;
    const themeColorMeta = document.querySelector('meta[name="theme-color"]');
    if (themeColorMeta) {
      themeColorMeta.content = theme === 'dark' ? '#09090b' : '#f8fafc';
    }
    document.querySelectorAll('[data-theme-set]').forEach(button => {
      const selected = button.dataset.themeSet === preference;
      button.classList.toggle('active', selected);
      button.setAttribute('aria-pressed', String(selected));
    });
    document.querySelectorAll('[data-theme-toggle]').forEach(button => {
      const label = theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme';
      button.setAttribute('aria-label', label);
      button.title = label;
    });
  }

  function set(value, animate = true) {
    preference = normalize(value);
    try {
      if (preference === 'auto') localStorage.removeItem(key);
      else localStorage.setItem(key, preference);
    } catch { /* Keep the selection for this page. */ }
    syncWorkspaceTheme(preference);
    apply(animate);
  }

  read();
  apply();
  window.FocusTheme = { set };
  system.addEventListener('change', () => { if (preference === 'auto') apply(true); });
  window.addEventListener('storage', event => {
    if (event.key === key || event.key === null) { read(); apply(); }
  });
  window.addEventListener('pageshow', () => { read(); apply(); });
  document.addEventListener('DOMContentLoaded', () => {
    apply();
    document.querySelectorAll('[data-theme-toggle]').forEach(button => {
      button.addEventListener('click', () => set(document.documentElement.dataset.theme === 'dark' ? 'light' : 'dark'));
    });
  });
})();
