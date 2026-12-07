(() => {
  const notice = document.currentScript.dataset.notice;
  async function check() {
    try {
      const response = await fetch(notice, { method: 'HEAD', cache: 'no-store' });
      if (response.status === 503 && response.headers.get('X-Focus-Maintenance') === '1') {
        try {
          sessionStorage.setItem('focus.maintenance.returnPath', location.pathname + location.search + location.hash);
        } catch { /* The maintenance notice also works without browser storage. */ }
        location.replace(notice);
        return;
      }
    } catch { /* Retry after a listener handoff. */ }
    setTimeout(check, 5000);
  }
  setTimeout(check, 1000);
})();
