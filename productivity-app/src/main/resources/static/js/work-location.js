(() => {
  const dialog = document.getElementById('workLocationDialog');
  if (!dialog) return;
  const form = dialog.querySelector('form');
  const note = form.elements.note;
  const counter = dialog.querySelector('[data-location-counter]');
  const error = dialog.querySelector('[data-location-error]');
  const preview = dialog.dataset.preview === 'true';
  const header = document.querySelector('[data-location-edit]');
  const previewResult = document.getElementById('locationPreviewResult');
  const dateLabel = dialog.querySelector('time');
  const save = form.querySelector('[type=submit]');
  const updateCounter = () => { counter.textContent = `${note.value.length} / 200`; };
  const updateSaveState = () => { save.disabled = !form.querySelector('[name=location]:checked'); };
  let checking = false;
  let queued = false;
  let queuedFromUpdate = false;
  let deferring = false;

  function open(day, location = '', text = '') {
    if (dialog.open) return;
    form.elements.day.value = day;
    dateLabel.dateTime = day;
    dateLabel.textContent = new Intl.DateTimeFormat('en-GB', {
      weekday: 'long', day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC',
    }).format(new Date(`${day}T00:00:00Z`));
    [...form.querySelectorAll('[name=location]')].forEach(radio => {
      radio.checked = radio.value === location;
    });
    note.value = text;
    error.hidden = true;
    updateCounter();
    updateSaveState();
    dialog.showModal();
  }

  async function claim() {
    if (!queued || checking || document.hidden || dialog.open ||
        document.querySelector('dialog[open], .modal.show, .modal[aria-modal=true]')) return;
    queued = false;
    const afterTaskUpdate = queuedFromUpdate;
    queuedFromUpdate = false;
    checking = true;
    try {
      const url = new URL(dialog.dataset.claim, window.location.href);
      if (afterTaskUpdate) url.searchParams.set('afterTaskUpdate', 'true');
      const response = await fetch(url, {
        method: 'POST',
        headers: { 'X-CSRF-TOKEN': form.elements._csrf.value },
      });
      if (response.ok && response.status !== 204) {
        const data = await response.json();
        open(data.date);
      }
      if (response.ok && !queued) clearNavigation();
    } catch {
      // Check-in is independent of the saved work action.
    } finally {
      checking = false;
      if (queued && !dialog.open) setTimeout(claim, 0);
    }
  }

  const workPath = value => {
    const url = new URL(value, window.location.href);
    const context = new URL(dialog.dataset.claim, window.location.href).pathname.replace(/\/work-log\/check-in\/claim$/, '');
    return url.origin === window.location.origin && url.pathname.startsWith(context) &&
      /^\/(?:tasks(?:\/|$)|board\/tasks\/)/.test(url.pathname.slice(context.length));
  };

  function schedule(afterTaskUpdate = false) {
    queued = true;
    queuedFromUpdate ||= afterTaskUpdate;
    setTimeout(claim, 0);
  }

  async function close() {
    if (preview) {
      previewResult.textContent = 'Check-in skipped in this preview.';
      dialog.close();
      return;
    }
    if (deferring) return;

    deferring = true;
    try {
      const response = await fetch(dialog.dataset.defer, {
        method: 'POST',
        headers: { 'X-CSRF-TOKEN': form.elements._csrf.value },
        keepalive: true,
      });
      if (response.status !== 204) throw new Error('Could not set the work location reminder.');
      queued = false;
      queuedFromUpdate = false;
      clearNavigation();
      dialog.close();
    } catch {
      error.textContent = 'Could not save the reminder. Try again or choose a work location.';
      error.hidden = false;
    } finally {
      deferring = false;
    }
  }

  note.addEventListener('input', updateCounter);
  form.querySelector('.work-location-choices').addEventListener('change', updateSaveState);
  dialog.querySelectorAll('[data-location-close]').forEach(button => button.addEventListener('click', close));
  dialog.addEventListener('cancel', event => {
    event.preventDefault();
    close();
  });

  form.addEventListener('submit', async event => {
    event.preventDefault();
    const selected = form.querySelector('[name=location]:checked');
    if (!selected || deferring) return;
    const data = new FormData(form);
    const choice = selected.closest('label');
    const label = choice.querySelector('strong').textContent;
    if (preview) {
      previewResult.textContent = `${label} selected in this preview.`;
      dialog.close();
      return;
    }

    save.disabled = true;
    error.hidden = true;
    try {
      const response = await fetch(form.action, { method: 'POST', body: new URLSearchParams(data) });
      if (response.status === 400 && response.headers.get('content-type')?.includes('application/json')) {
        const problem = await response.json();
        if (problem.message) {
          error.textContent = problem.message;
          error.hidden = false;
          return;
        }
      }
      if (response.status !== 204) throw new Error('Could not save work location.');
      const checkInLabel = document.querySelector('[data-location-check-in] span');
      if (checkInLabel) checkInLabel.textContent = label;
      if (header) {
        header.textContent = label;
        header.dataset.day = data.get('day');
        header.dataset.location = data.get('location');
        header.dataset.note = note.value.trim();
        header.hidden = false;
        const cell = document.querySelector(`.week-day-number[data-date="${data.get('day')}"]`);
        if (cell?.closest('.week-day-col')) window.location.reload();
      }
      dialog.close();
      if (document.querySelector('.lw-overview')) window.location.reload();
    } catch {
      error.textContent = 'Could not save your location. Try again or choose Remind me later.';
      error.hidden = false;
    } finally {
      updateSaveState();
    }
  });

  if (preview) {
    const showPreview = () => open('2026-12-12');
    document.querySelector('[data-location-preview-open]').addEventListener('click', showPreview);
    showPreview();
    return;
  }

  const checkIn = document.querySelector('[data-location-check-in]');
  async function openCurrentLocation() {
    if (dialog.open || document.querySelector('dialog[open], .modal.show')) return;
    checkIn.disabled = true;
    try {
      const response = await fetch(form.action, { cache: 'no-store' });
      if (!response.ok) throw new Error('Could not load work location.');
      const data = await response.json();
      open(data.date, data.location || '', data.note || '');
    } catch {
      open(dateLabel.dateTime, header?.dataset.location || '', header?.dataset.note || '');
      error.textContent = 'Could not load your saved location. You can still enter it below.';
      error.hidden = false;
    } finally {
      checkIn.disabled = false;
    }
  }
  checkIn?.addEventListener('click', openCurrentLocation);
  header?.addEventListener('click', openCurrentLocation);

  const navigationKey = `focus-work-write:${document.querySelector('meta[name=workspace]').content}`;
  function markNavigation(afterTaskUpdate = false) {
    try { sessionStorage.setItem(navigationKey, afterTaskUpdate ? 'saved' : 'submitted'); }
    catch { /* Storage may be disabled. */ }
  }

  function clearNavigation() {
    try { sessionStorage.removeItem(navigationKey); } catch { /* Storage may be disabled. */ }
  }

  document.addEventListener('focus:work-write', event => {
    if (workPath(event.detail)) {
      markNavigation(true);
      schedule(true);
    }
  });
  document.addEventListener('focus:work-submit', event => {
    if (workPath(event.detail)) markNavigation();
  });
  document.addEventListener('submit', event => {
    const action = event.submitter?.getAttribute('formaction') || event.target.action;
    const method = event.submitter?.getAttribute('formmethod') || event.target.method;
    if (method?.toLowerCase() !== 'post' || !action || !workPath(action)) return;
    queueMicrotask(() => {
      if (!event.defaultPrevented) {
        markNavigation();
      }
    });
  });
  function checkAfterNavigation() {
    try {
      const navigation = sessionStorage.getItem(navigationKey);
      if (navigation) schedule(navigation === 'saved' || Boolean(document.querySelector('.flash-stack .alert-success')));
    } catch { /* Storage may be disabled. */ }
  }
  checkAfterNavigation();
  window.addEventListener('pageshow', checkAfterNavigation);
  document.addEventListener('visibilitychange', claim);
  document.addEventListener('hidden.bs.modal', claim);
  document.addEventListener('close', event => {
    if (event.target !== dialog) claim();
  }, true);
})();
