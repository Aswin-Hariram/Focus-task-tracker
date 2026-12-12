(() => {
  const revisionMeta = document.querySelector('meta[name="task-revision"]');
  if (!revisionMeta?.content) return;

  const checkInterval = 2500;
  const editable = 'input:not([type="hidden"]), textarea, select, [contenteditable="true"]';
  let timerRevision = revisionMeta.content;
  let checking = false;
  let lastInteraction = 0;
  const editedFields = new Set();

  document.addEventListener('input', (event) => {
    if (event.target.matches(editable)) editedFields.add(event.target);
  });
  for (const event of ['pointerdown', 'pointerup', 'keydown', 'submit', 'dragend', 'focus:work-write']) {
    document.addEventListener(event, () => { lastInteraction = Date.now(); }, true);
  }

  function canRefresh() {
    if (document.hidden || Date.now() - lastInteraction < checkInterval
        || document.activeElement?.matches(editable)
        || document.querySelector('.modal.show, dialog[open], [aria-modal="true"], .dropdown-menu.show, .sortable-chosen, [aria-busy="true"]')) {
      return false;
    }

    for (const field of editedFields) {
      if (!field.isConnected) {
        editedFields.delete(field);
      } else if (field.matches('select')) {
        if (Array.from(field.options).some(option => option.defaultSelected !== option.selected)) return false;
      } else if (field.matches('input[type="checkbox"], input[type="radio"]')) {
        if (field.defaultChecked !== field.checked) return false;
      } else if (field.isContentEditable || field.value !== field.defaultValue) {
        return false;
      }
    }
    return true;
  }

  const refreshesTaskView = () => /^\/(?:dashboard|board|tasks(?:\/\d+)?|starred|overdue|history|analytics|trash)?\/?$/
    .test(window.location.pathname);

  async function checkForChanges() {
    if (document.hidden || checking) return;
    checking = true;
    try {
      const response = await fetch(revisionMeta.dataset.url, {
        cache: 'no-store',
        headers: { Accept: 'application/json' }
      });
      if (!response.ok || response.redirected) return;
      const { revision } = await response.json();
      if (!revision || document.hidden) return;

      // Keep the page's original revision until the view has consumed the change.
      if (revision !== revisionMeta.content && refreshesTaskView() && canRefresh()) {
        window.location.reload();
      } else if (revision !== timerRevision && await window.syncGlobalTimer?.()) {
        timerRevision = revision;
      }
    } catch {
      // Retry on the next check when the connection returns.
    } finally {
      checking = false;
    }
  }

  setInterval(checkForChanges, checkInterval);
  document.addEventListener('visibilitychange', checkForChanges);
  window.addEventListener('online', checkForChanges);
  window.addEventListener('pageshow', checkForChanges);
})();
