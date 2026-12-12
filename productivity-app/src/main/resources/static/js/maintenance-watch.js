(() => {
  const notice = document.currentScript.dataset.notice;
  let timer;
  let checking = false;
  async function check() {
    if (checking) return;
    clearTimeout(timer);
    checking = true;
    try {
      const response = await fetch(notice, { method: 'HEAD', cache: 'no-store' });
      if (response.status === 503 && response.headers.get('X-Focus-Maintenance') === '1') {
        try {
          sessionStorage.setItem('focus.maintenance.returnPath', location.pathname + location.search + location.hash);
        } catch { /* The maintenance notice also works without browser storage. */ }
        const destination = new URL(notice, location.href);
        destination.searchParams.set('update', Date.now());
        location.replace(destination.href);
        return;
      }
    } catch { /* Retry after a listener handoff. */ }
    checking = false;
    timer = setTimeout(check, 2000);
  }
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden) check();
  });
  check();
})();
