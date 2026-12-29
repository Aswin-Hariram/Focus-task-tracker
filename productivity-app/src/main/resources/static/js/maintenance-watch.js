(() => {
  const notice = new URL(document.currentScript.dataset.notice, location.href);
  let checking = false;
  async function check() {
    if (document.hidden || checking) return;
    checking = true;
    const request = new AbortController();
    const timeout = setTimeout(() => request.abort(), 2500);
    try {
      const response = await fetch(notice, { method: 'HEAD', cache: 'no-store', signal: request.signal });
      if (response.status === 503 && response.headers.get('X-Focus-Maintenance') === '1') {
        try {
          sessionStorage.setItem('focus.maintenance.returnPath', location.pathname + location.search + location.hash);
        } catch { /* The maintenance notice also works without browser storage. */ }
        const destination = new URL(notice);
        destination.searchParams.set('update', Date.now());
        location.replace(destination.href);
        return;
      }
    } catch { /* The next lifecycle event can retry after a listener handoff. */ }
    finally {
      clearTimeout(timeout);
      checking = false;
    }
  }
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden) check();
  });
  window.addEventListener('online', check);
  window.addEventListener('pageshow', (event) => {
    if (event.persisted) check();
  });
  check();
})();
