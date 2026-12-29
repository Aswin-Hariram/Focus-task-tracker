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
  const greetingKey = 'focus.checkInGreeting';

  if (!preview) {
    try {
      const greeting = sessionStorage.getItem(greetingKey);
      if (greeting) {
        sessionStorage.removeItem(greetingKey);
        window.showToast?.(greeting, 'success');
      }
    } catch {
      // Check-in works without browser storage.
    }
  }

  function greetAfterCheckIn(reloadPage) {
    const hour = new Date().getHours();
    const title = hour < 12 ? 'Good morning!' : hour < 18 ? 'Good afternoon!' : 'Good evening!';
    const body = 'You’re checked in. Have a great workday!';
    if (window.Notification?.permission === 'granted') {
      try {
        new Notification(title, { body });
      } catch {
        // Keep the in-app greeting available.
      }
    }
    const greeting = `${title} ${body}`;
    if (reloadPage) {
      try {
        sessionStorage.setItem(greetingKey, greeting);
        return;
      } catch {
        // Show the greeting before reloading if storage is unavailable.
      }
    }
    window.showToast?.(greeting, 'success');
  }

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
      if (skipToday && checkIn) {
        delete checkIn.dataset.reminderEligible;
        clearCheckInReminder();
        scheduleReminderTimer();
      }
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
    if (event.submitter?.hasAttribute('data-location-check-out') || event.submitter?.hasAttribute('data-location-recheck-in')) {
      return;
    }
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
      const firstCheckIn = checkIn && !checkIn.dataset.location;
      pendingDay = null;
      if (checkIn) {
        checkIn.dataset.day = data.get('day');
        checkIn.dataset.location = data.get('location');
        checkIn.dataset.note = note.value.trim();
        delete checkIn.dataset.reminderEligible;
        clearCheckInReminder();
        checkIn.title = 'Edit work location';
        checkIn.setAttribute('aria-label', `Work location: ${label}`);
      }
      const checkInLabel = document.querySelector('[data-location-check-in] .topbar-checkin-label');
      if (checkInLabel) checkInLabel.textContent = label;
      dialog.close();
      if (firstCheckIn) greetAfterCheckIn(true);
      window.location.reload();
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
  const reminderTemplate = document.getElementById('checkInReminderTemplate');
  const hiddenReminderKey = `focus-checkin-banner:${document.querySelector('meta[name=workspace]')?.content}`;
  let hiddenReminderDay;
  try {
    hiddenReminderDay = localStorage.getItem(hiddenReminderKey);
  } catch {
    // Hiding still works on this page when storage is unavailable.
  }
  const labelForLocation = value => {
    const radio = value ? form.querySelector(`[name=location][value="${CSS.escape(value)}"]`) : null;
    return radio?.closest('label')?.querySelector('strong')?.textContent || 'Check in';
  };

  function markReminderDue() {
    checkIn.dataset.reminderDue = 'true';
    checkIn.title = 'Work location check-in is due for today';
    checkIn.setAttribute('aria-label', 'Check in work location (due today)');
    if (!reminderTemplate || hiddenReminderDay === checkIn.dataset.day ||
        document.querySelector('[data-checkin-reminder-banner]')) return;

    const banner = reminderTemplate.content.firstElementChild.cloneNode(true);
    banner.querySelector('[data-checkin-reminder-open]').addEventListener('click', openCurrentLocation);
    banner.querySelector('[data-checkin-reminder-hide]').addEventListener('click', () => {
      hiddenReminderDay = checkIn.dataset.day;
      try {
        localStorage.setItem(hiddenReminderKey, hiddenReminderDay);
      } catch {
        // Keep the dismissal in memory.
      }
      banner.remove();
      checkIn.focus();
    });
    (document.querySelector('.flash-stack') || document.body).prepend(banner);
  }

  function clearCheckInReminder() {
    delete checkIn.dataset.reminderDue;
    if (!checkIn.dataset.location) {
      checkIn.removeAttribute('title');
      checkIn.setAttribute('aria-label', 'Check in work location');
    }
    document.querySelector('[data-checkin-reminder-banner]')?.remove();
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

  function buildTopbarActionForm(attrName, action, btnClass, title, text) {
    const csrf = form?.elements?._csrf?.value || document.querySelector('meta[name="_csrf"]')?.content || '';
    const actionForm = document.createElement('form');
    actionForm.method = 'post';
    actionForm.action = action;
    actionForm.setAttribute(attrName, '');
    const csrfInput = document.createElement('input');
    csrfInput.type = 'hidden';
    csrfInput.name = '_csrf';
    csrfInput.value = csrf;
    const returnInput = document.createElement('input');
    returnInput.type = 'hidden';
    returnInput.name = 'returnTo';
    returnInput.value = `${window.location.pathname}${window.location.search}`;
    const btn = document.createElement('button');
    btn.type = 'submit';
    btn.className = `btn ${btnClass} btn-sm text-nowrap`;
    btn.title = title;
    btn.textContent = text;
    actionForm.append(csrfInput, returnInput, btn);
    return actionForm;
  }

  function syncTopbarAction(selector, attrName, show, action, btnClass, title, text) {
    const existing = document.querySelector(selector);
    if (!show) {
      existing?.remove();
      return;
    }
    const returnPath = `${window.location.pathname}${window.location.search}`;
    if (existing) {
      const returnInput = existing.querySelector('input[name="returnTo"]');
      if (returnInput) returnInput.value = returnPath;
      return;
    }
    if (!checkIn) return;
    checkIn.after(buildTopbarActionForm(attrName, action, btnClass, title, text));
  }

  let checkOutReminderTimer;
  let autoCheckOutTimer;

  function showCheckOutReminderBanner() {
    if (document.querySelector('[data-checkout-reminder-banner]')) return;
    const stack = document.querySelector('.flash-stack') || document.body;
    const banner = document.createElement('div');
    banner.className = 'alert alert-warning alert-dismissible fade show d-flex flex-wrap align-items-center justify-content-between gap-2';
    banner.setAttribute('role', 'alert');
    banner.dataset.checkoutReminderBanner = '';
    const msg = document.createElement('span');
    msg.textContent = 'Forgot to check out? You’ll be automatically checked out at 9:05 PM if there is no response.';
    const actions = document.createElement('span');
    actions.className = 'd-inline-flex gap-2';
    const snoozeBtn = document.createElement('button');
    snoozeBtn.type = 'button';
    snoozeBtn.className = 'btn btn-outline-secondary btn-sm';
    snoozeBtn.textContent = 'Still working';
    snoozeBtn.addEventListener('click', async () => {
      const csrf = form?.elements?._csrf?.value || document.querySelector('meta[name="_csrf"]')?.content || '';
      try {
        await fetch('/work-log/check-out/snooze', { method: 'POST', headers: { 'X-CSRF-TOKEN': csrf } });
        banner.remove();
        clearTimeout(autoCheckOutTimer);
      } catch { /* retry on next poll */ }
    });
    const outForm = buildTopbarActionForm('data-banner-check-out', '/work-log/check-out', 'btn-primary', 'Check out now', 'Check out now');
    actions.append(snoozeBtn, outForm);
    banner.append(msg, actions);
    stack.prepend(banner);
    if (window.Notification?.permission === 'granted') {
      try {
        new Notification('Focus check-out reminder', {
          body: 'Still working? Respond before 9:05 PM to avoid automatic check-out.',
          tag: 'focus-checkout-9pm'
        });
      } catch { /* ignore notification restrictions */ }
    }
  }

  function scheduleCheckOutTimers(canCheckOut, reminderDue) {
    clearTimeout(checkOutReminderTimer);
    clearTimeout(autoCheckOutTimer);
    if (!canCheckOut) {
      document.querySelector('[data-checkout-reminder-banner]')?.remove();
      return;
    }
    if (reminderDue) showCheckOutReminderBanner();
    const now = new Date();
    const at9pm = new Date(now.getFullYear(), now.getMonth(), now.getDate(), 21, 0, 0, 0);
    const at905pm = new Date(now.getFullYear(), now.getMonth(), now.getDate(), 21, 5, 0, 0);
    const to9pm = at9pm.getTime() - now.getTime();
    const to905pm = at905pm.getTime() - now.getTime();
    if (to9pm > 0 && to9pm <= 86400000) {
      checkOutReminderTimer = setTimeout(async () => {
        try { updateCurrentCheckIn(await fetchCurrentCheckIn()); } catch { /* retry later */ }
      }, to9pm + 300);
    }
    if (to905pm > 0 && to905pm <= 86400000) {
      autoCheckOutTimer = setTimeout(async () => {
        try { updateCurrentCheckIn(await fetchCurrentCheckIn()); } catch { /* retry later */ }
      }, to905pm + 500);
    }
  }

  function syncCheckOutControl(canCheckOut, canReCheckIn = false, reminderDue = false) {
    const dialogCheckOut = dialog?.querySelector('[data-location-check-out]');
    if (dialogCheckOut) dialogCheckOut.hidden = !canCheckOut;
    const dialogReCheckIn = dialog?.querySelector('[data-location-recheck-in]');
    if (dialogReCheckIn) dialogReCheckIn.hidden = !canReCheckIn;
    syncTopbarAction('[data-work-check-out]', 'data-work-check-out', canCheckOut,
      '/work-log/check-out', 'btn-outline-primary', 'Record today’s check-out time', 'Check out');
    syncTopbarAction('[data-work-recheck-in]', 'data-work-recheck-in', !canCheckOut && canReCheckIn,
      '/work-log/check-in/resume', 'btn-outline-success', 'Resume today’s work check-in', 'Re-check in');
    scheduleCheckOutTimers(canCheckOut, reminderDue);
  }

  function updateCurrentCheckIn(data) {
    syncCheckOutControl(Boolean(data.canCheckOut), Boolean(data.canReCheckIn), Boolean(data.checkOutReminderDue));
    checkIn.dataset.day = data.date;
    checkIn.dataset.nextDay = data.nextDay;
    checkIn.dataset.location = data.location || '';
    checkIn.dataset.note = data.note || '';
    checkIn.dataset.reminderTime = data.reminder.time || '';
    checkIn.dataset.reminderEligible = String(data.reminder.eligible);
    if (!data.reminder.due) clearCheckInReminder();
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

  if (checkIn?.dataset.reminderDue === 'true') markReminderDue();
  scheduleReminderTimer();
  scheduleRollover();
  if (document.querySelector('[data-work-check-out]')) {
    const now = new Date();
    const hm = now.getHours() * 60 + now.getMinutes();
    scheduleCheckOutTimers(true, hm >= 21 * 60 && hm < 21 * 60 + 5);
  }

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
