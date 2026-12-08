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

  window.FocusFramework = Object.freeze({
    csrfToken,
    csrfHeader,
    fetchWithCsrf,
    formatBytes
  });
})();
