(() => {
  const dialog = document.getElementById('workLocationDialog');
  if (!dialog) return;
  const form = dialog.querySelector('form');
  const note = form.elements.note;
  const counter = dialog.querySelector('[data-location-counter]');
  const error = dialog.querySelector('[data-location-error]');
  const preview = dialog.dataset.preview === 'true';
  const previewResult = document.getElementById('locationPreviewResult');
  const dateLabel = dialog.querySelector('time');
  const save = form.querySelector('[type=submit]');
  const workOverride = form.elements.workOverride;
  const updateCounter = () => { counter.textContent = `${note.value.length} / 200`; };
  const updateSaveState = () => {
    save.disabled = !form.querySelector('[name=location]:checked') || (workOverride.required && !workOverride.checked);
  };
  let checking = false;
  let queued = false;
  let queuedFromUpdate = false;
  let deferring = false;
  let savingLocation = false;
  let pendingDay = null;
  let manualCheckIn = false;
  const modalOpen = () => Boolean(document.querySelector('dialog[open], .modal.show, .modal[aria-modal=true]'));

  function open(day, location = '', text = '', manual = false, workOverrideRequired = false) {
    if (dialog.open || modalOpen()) return false;
    manualCheckIn = manual;
    workOverride.closest('[data-work-override]').hidden = !workOverrideRequired;
    workOverride.disabled = !workOverrideRequired;
    workOverride.required = workOverrideRequired;
    workOverride.checked = false;
    dialog.querySelector('[data-location-disable]').hidden = manual;
    dialog.querySelector('[data-location-dismiss-label]').textContent = manual ? 'Cancel' : 'Remind me later';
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
    return true;
  }

  async function claim() {
    if (checking || document.hidden || dialog.open || modalOpen()) return;
    if (pendingDay) {
      if (open(pendingDay)) pendingDay = null;
      return;
    }
    if (!queued) return;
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
        if (document.hidden || !open(data.date)) pendingDay = data.date;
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
    if (url.origin !== window.location.origin || !url.pathname.startsWith(context)) return false;
    const path = url.pathname.slice(context.length);
    return /^\/(?:tasks(?:\/|$)|board\/tasks\/)/.test(path) &&
      !/^\/tasks\/[^/]+\/(?:star|archive|unarchive|delete|undo-delete)(?:\/|$)/.test(path) &&
      !/^\/tasks\/[^/]+\/timeline\/[^/]+\/delete(?:\/|$)/.test(path);
  };

  const localIsoToday = () => {
    const now = new Date();
    const y = now.getFullYear();
    const m = String(now.getMonth() + 1).padStart(2, '0');
    const d = String(now.getDate()).padStart(2, '0');
    return `${y}-${m}-${d}`;
  };

  function schedule(afterTaskUpdate = false) {
    queued = true;
    queuedFromUpdate ||= afterTaskUpdate;
    setTimeout(claim, 0);
  }

  async function dismiss(skipToday = false) {
    if (preview) {
      previewResult.textContent = skipToday
        ? 'Automatic prompts would be skipped for today.'
        : 'Check-in skipped in this preview.';
      dialog.close();
      return;
    }
    if (deferring || savingLocation) return;
    if (manualCheckIn) {
      dialog.close();
      setTimeout(claim, 0);
      return;
    }

    deferring = true;
    try {
      const response = await fetch(skipToday ? dialog.dataset.disable : dialog.dataset.defer, {
        method: 'POST',
        headers: { 'X-CSRF-TOKEN': form.elements._csrf.value },
        keepalive: true,
      });
      if (response.status !== 204) throw new Error('Could not set the work location reminder.');
      queued = false;
      queuedFromUpdate = false;
      pendingDay = null;
      clearNavigation();
      dialog.close();
    } catch {
      error.textContent = skipToday ? 'Could not skip automatic prompts for today. Try again.'
        : 'Could not save the reminder. Try again or choose a work location.';
      error.hidden = false;
    } finally {
      deferring = false;
    }
  }

  note.addEventListener('input', updateCounter);
  workOverride.addEventListener('change', updateSaveState);
  form.querySelector('.work-location-choices').addEventListener('change', updateSaveState);
  dialog.querySelectorAll('[data-location-close]').forEach(button => button.addEventListener('click', () => dismiss()));
  dialog.querySelector('[data-location-disable]').addEventListener('click', () => dismiss(true));
  dialog.addEventListener('cancel', event => {
    event.preventDefault();
    dismiss();
  });

  form.addEventListener('submit', async event => {
    event.preventDefault();
    const selected = form.querySelector('[name=location]:checked');
    if (!selected || deferring || savingLocation) return;
    const data = new FormData(form);
    const choice = selected.closest('label');
    const label = choice.querySelector('strong').textContent;
    if (preview) {
      previewResult.textContent = `${label} selected in this preview.`;
      dialog.close();
      return;
    }

    savingLocation = true;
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
      pendingDay = null;
      if (checkIn) {
        checkIn.dataset.day = data.get('day');
        checkIn.dataset.location = data.get('location');
        checkIn.dataset.note = note.value.trim();
        delete checkIn.dataset.reminderDue;
        delete checkIn.dataset.reminderEligible;
        checkIn.title = 'Edit work location';
        checkIn.setAttribute('aria-label', `Work location: ${label}`);
      }
      const checkInLabel = document.querySelector('[data-location-check-in] .topbar-checkin-label');
      if (checkInLabel) checkInLabel.textContent = label;
      const cell = document.querySelector(`.week-day-number[data-date="${data.get('day')}"]`);
      dialog.close();
      if (cell?.closest('.week-day-col') || document.querySelector('.lw-overview, .work-calendar-settings')) {
        window.location.reload();
      }
    } catch {
      error.textContent = 'Could not save your location. Try again or choose Remind me later.';
      error.hidden = false;
    } finally {
      savingLocation = false;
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
  const labelForLocation = value => {
    const radio = value ? form.querySelector(`[name=location][value="${CSS.escape(value)}"]`) : null;
    return radio?.closest('label')?.querySelector('strong')?.textContent || 'Check in';
  };

  function markReminderDue() {
    checkIn.dataset.reminderDue = 'true';
    checkIn.title = 'Work location check-in is due for today';
    checkIn.setAttribute('aria-label', 'Check in work location (due today)');
  }

  function syncReminderDue() {
    if (!checkIn || checkIn.dataset.location || checkIn.dataset.reminderEligible !== 'true') return;
    const reminderTime = checkIn.dataset.reminderTime;
    if (!reminderTime) return;
    const now = new Date();
    const currentHm = `${String(now.getHours()).padStart(2, '0')}:${String(now.getMinutes()).padStart(2, '0')}`;
    if (currentHm >= reminderTime) {
      markReminderDue();
    }
  }

  let reminderTimer;
  function scheduleReminderTimer() {
    clearTimeout(reminderTimer);
    if (!checkIn || checkIn.dataset.location || checkIn.dataset.reminderEligible !== 'true') return;
    const reminderTime = checkIn.dataset.reminderTime;
    if (!reminderTime || !/^\d{2}:\d{2}$/.test(reminderTime)) return;
    const [hours, minutes] = reminderTime.split(':').map(Number);
    const now = new Date();
    const target = new Date(now.getFullYear(), now.getMonth(), now.getDate(), hours, minutes, 0, 0);
    const delay = target.getTime() - now.getTime();
    if (delay <= 0) {
      syncReminderDue();
    } else if (delay <= 86400000) {
      reminderTimer = setTimeout(syncReminderDue, delay + 250);
    }
  }

  let syncingRollover = false;
  let rolloverTimer;

  function scheduleRollover() {
    clearTimeout(rolloverTimer);
    const nextDay = Number(checkIn?.dataset.nextDay);
    if (nextDay) rolloverTimer = setTimeout(syncRollover, Math.max(nextDay - Date.now(), 0) + 250);
  }

  function updateCurrentCheckIn(data) {
    checkIn.dataset.day = data.date;
    checkIn.dataset.nextDay = data.nextDay;
    checkIn.dataset.location = data.location || '';
    checkIn.dataset.note = data.note || '';
    checkIn.dataset.reminderTime = data.reminder.time || '';
    checkIn.dataset.reminderEligible = String(data.reminder.eligible);
    delete checkIn.dataset.reminderDue;
    if (data.location) checkIn.title = 'Edit work location';
    else checkIn.removeAttribute('title');
    const label = labelForLocation(data.location);
    checkIn.querySelector('.topbar-checkin-label').textContent = label;
    checkIn.setAttribute('aria-label', data.location ? `Work location: ${label}` : 'Check in work location');
    if (data.reminder.due) markReminderDue();
    scheduleReminderTimer();
    scheduleRollover();
  }

  async function fetchCurrentCheckIn() {
    const response = await fetch(form.action, { cache: 'no-store' });
    if (!response.ok) throw new Error('Could not load work location.');
    return response.json();
  }

  async function syncRollover() {
    if (!checkIn || syncingRollover || Date.now() < Number(checkIn.dataset.nextDay)) return;
    syncingRollover = true;
    try {
      const data = await fetchCurrentCheckIn();
      if (pendingDay && pendingDay !== data.date) pendingDay = null;
      updateCurrentCheckIn(data);
    } catch {
      rolloverTimer = setTimeout(syncRollover, 60000);
    } finally {
      syncingRollover = false;
    }
  }

  scheduleReminderTimer();
  scheduleRollover();

  async function openCurrentLocation() {
    if (dialog.open || modalOpen()) return;
    checkIn.disabled = true;
    try {
      const data = await fetchCurrentCheckIn();
      updateCurrentCheckIn(data);
      if (!document.hidden && open(data.date, data.location || '', data.note || '', true, data.workOverrideRequired)) {
        pendingDay = null;
      }
    } catch {
      const today = localIsoToday();
      const sameDay = checkIn.dataset.day === today;
      if (document.hidden || !open(today, sameDay ? checkIn.dataset.location || '' : '',
          sameDay ? checkIn.dataset.note || '' : '', true)) return;
      pendingDay = null;
      error.textContent = 'Could not load your saved location. You can still enter it below.';
      error.hidden = false;
    } finally {
      checkIn.disabled = false;
    }
  }
  checkIn?.addEventListener('click', openCurrentLocation);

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
  document.addEventListener('visibilitychange', () => {
    syncRollover();
    syncReminderDue();
    claim();
  });
  window.addEventListener('focus', () => {
    syncRollover();
    syncReminderDue();
  });
  document.addEventListener('hidden.bs.modal', claim);
  document.addEventListener('close', event => {
    if (event.target !== dialog) claim();
  }, true);
})();
