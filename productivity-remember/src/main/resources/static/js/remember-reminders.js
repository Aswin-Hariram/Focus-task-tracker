(() => {
  const script = document.currentScript;
  const endpoint = script.dataset.due;
  const page = script.dataset.page;
  const workspace = document.querySelector('meta[name="workspace"]')?.content;
  if (!workspace || !window.Notification) return;
  const key = `focus-remember-notified-${workspace}`;
  const seen = new Set();
  let polling = false;

  async function notifyDue() {
    if (polling || Notification.permission !== 'granted') return;
    polling = true;
    try {
      const response = await fetch(endpoint, { cache: 'no-store', headers: { Accept: 'application/json' } });
      if (!response.ok || !response.headers.get('content-type')?.includes('application/json')) return;
      const reminders = await response.json();
      const deliver = () => {
        try {
          for (const id of JSON.parse(localStorage.getItem(key) || '[]')) seen.add(id);
        } catch {
          // In-memory tracking still prevents repeated notices while this tab stays open.
        }
        for (const reminder of reminders) {
          const id = `${reminder.blockId}:${reminder.remindAt}`;
          if (seen.has(id)) continue;
          const notification = new Notification('Focus reminder', {
            body: 'A saved date reminder is due.',
            tag: id
          });
          const target = new URLSearchParams({ item: reminder.itemId, block: reminder.blockId });
          notification.onclick = () => {
            window.focus();
            if (window.location.pathname === new URL(page, location.href).pathname) {
              window.open(`${page}#${target}`, '_blank', 'noopener');
            } else {
              window.location.assign(`${page}#${target}`);
            }
            notification.close();
          };
          seen.add(id);
        }
        try {
          localStorage.setItem(key, JSON.stringify([...seen].slice(-1000)));
        } catch {
          // Desktop notices remain available when local storage is disabled.
        }
      };
      if (navigator.locks) await navigator.locks.request(key, deliver);
      else deliver();
    } catch {
      // A later poll retries if the workspace or notification service is unavailable.
    } finally {
      polling = false;
    }
  }

  notifyDue();
  setInterval(notifyDue, 60000);
  window.addEventListener('focus', notifyDue);
  window.addEventListener('focus:reminders-check', notifyDue);
})();
