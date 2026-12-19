(() => {
  const nextDay = Number(document.body.dataset.dashboardNextDay);
  if (nextDay) {
    window.addEventListener('pageshow', event => {
      if (event.persisted) window.location.reload();
    });
    document.addEventListener('visibilitychange', () => {
      if (!document.hidden && Date.now() >= nextDay) window.location.reload();
    });
  }

  const dialog = document.getElementById('workReminder');
  if (!dialog) return;

  const save = document.getElementById('workReminderSave');
  const snooze = document.getElementById('workReminderSnooze');
  const applyFirst = document.getElementById('workApplyFirst');
  const reasons = [...save.querySelectorAll('select[name="reason"]')];
  const preview = dialog.dataset.preview === 'true';

  if (applyFirst) {
    const updateApply = () => { applyFirst.disabled = !reasons[0].value; };
    reasons[0].addEventListener('change', updateApply);
    applyFirst.addEventListener('click', () => {
      reasons.slice(1).forEach(reason => { reason.value = reasons[0].value; });
    });
    updateApply();
  }

  dialog.addEventListener('cancel', event => {
    event.preventDefault();
    snooze.requestSubmit();
  });

  if (preview) {
    const status = document.getElementById('workPreviewResult');
    save.addEventListener('submit', event => {
      event.preventDefault();
      status.textContent = reasons.map(reason =>
        reason.closest('.work-reminder-day').querySelector('strong').textContent
        + ' · ' + reason.selectedOptions[0].textContent
      ).join('  |  ');
      dialog.close();
    });
    snooze.addEventListener('submit', event => {
      event.preventDefault();
      status.textContent = 'Reminder postponed in this preview.';
      dialog.close();
    });
    document.getElementById('workPreviewOpen').addEventListener('click', () => dialog.showModal());
  }

  let waitingToOpen = true;
  function showReminder() {
    if (!waitingToOpen || document.hidden ||
        document.querySelector('dialog[open], .modal.show, .modal[aria-modal=true]')) return;
    waitingToOpen = false;
    dialog.showModal();
  }

  document.addEventListener('close', showReminder, true);
  document.addEventListener('hidden.bs.modal', showReminder);
  document.addEventListener('visibilitychange', showReminder);
  showReminder();
})();
