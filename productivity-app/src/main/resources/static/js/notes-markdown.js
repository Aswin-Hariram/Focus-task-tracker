(() => {
  document.addEventListener('click', event => {
    const button = event.target.closest('[data-note-fold]');
    if (!button) return;
    const note = document.getElementById(button.getAttribute('aria-controls'));
    if (!note) return;
    const expanded = button.getAttribute('aria-expanded') !== 'true';
    note.hidden = !expanded;
    button.setAttribute('aria-expanded', String(expanded));
    const label = `${expanded ? 'Hide' : 'Show'} ${button.dataset.noteFold}`;
    button.setAttribute('aria-label', label);
    button.title = label;
  });

  let noteId = 0;
  function addFoldButton(note) {
    if (!note.textContent.trim() || note.closest('#taskNotesBody, [id^="completionNoteBody-"]')) return;
    if (!note.id) {
      do {
        noteId += 1;
      } while (document.getElementById(`foldable-note-${noteId}`));
      note.id = `foldable-note-${noteId}`;
    }
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'note-disclosure btn btn-sm btn-outline-secondary';
    button.dataset.noteFold = note.classList.contains('timeline-work-note') ? 'session note' : 'note';
    button.setAttribute('aria-controls', note.id);
    button.setAttribute('aria-expanded', 'true');
    button.title = `Hide ${button.dataset.noteFold}`;
    button.setAttribute('aria-label', button.title);
    button.innerHTML = '<svg aria-hidden="true" viewBox="0 0 24 24"><path d="m6 15 6-6 6 6"/></svg>';

    const parent = note.parentElement;
    const cardActions = note.matches('.timeline-copy')
      ? parent.nextElementSibling
      : null;
    if (cardActions?.matches('.task-detail-entry-actions')) {
      button.className = 'note-disclosure timeline-more';
      cardActions.prepend(button);
      return;
    }

    const header = parent.querySelector(
      ':scope > [data-note-actions], :scope > .timeline-work-aside, :scope > .task-detail-entry-header, ' +
      ':scope > .history-timeline-card-header > .history-timeline-meta, ' +
      ':scope > .history-task-event-details'
    ) || parent.closest('.task-resource-group')?.querySelector(':scope > .task-resource-heading > .task-note-actions');
    if (header) {
      if (header.matches('.timeline-work-aside')) {
        button.className = 'note-disclosure icon-button timeline-work-edit';
      } else if (header.matches('.task-detail-entry-header')) {
        button.className = 'note-disclosure timeline-more';
      }
      const firstAction = header.querySelector(':scope > button:not(.timeline-card-title), :scope > form');
      header.insertBefore(button, firstAction);
      return;
    }

    const previous = note.previousElementSibling;
    if (previous?.matches('dt, [data-note-heading]')) {
      previous.classList.add('note-disclosure-heading');
      previous.append(button);
      return;
    }

    const heading = document.createElement('div');
    heading.className = 'note-disclosure-heading';
    const label = document.createElement('span');
    label.textContent = 'Note';
    heading.append(label, button);
    note.before(heading);
  }

  const markdown = window.markdownit?.({ html: false, breaks: true });
  if (markdown) {
    const validateLink = markdown.validateLink;
    markdown.validateLink = url => !/^data:/i.test(url) && validateLink(url);
    markdown.renderer.rules.image = (tokens, index) => markdown.utils.escapeHtml(tokens[index].content);
  }

  const selector = '[data-note-text], textarea[data-markdown-editor]';
  const initialized = new WeakSet();

  function initialize(element) {
    if (initialized.has(element)) return;
    initialized.add(element);

    if (element.hasAttribute('data-note-text')) {
      addFoldButton(element);
      if (!markdown) return;
      const render = () => {
        element.innerHTML = markdown.render(element.textContent);
        element.classList.add('notes-markdown-rendered');
      };
      element.addEventListener('notes:saved', render);
      render();
      return;
    }

    if (!markdown) return;
    const preview = document.createElement('details');
    preview.className = 'notes-markdown-preview form-text';
    const summary = document.createElement('summary');
    summary.textContent = 'Markdown preview';
    const content = document.createElement('div');
    content.className = 'notes-markdown-content';
    preview.append(summary, content);

    // Keep the textarea adjacent to any validation message or character counter.
    const refresh = () => {
      if (!preview.open) return;
      if (element.value.trim()) {
        content.innerHTML = markdown.render(element.value);
      } else {
        content.textContent = 'Enter text to preview it.';
      }
    };
    preview.addEventListener('toggle', refresh);
    element.addEventListener('input', refresh);
    element.closest('.modal')?.addEventListener('show.bs.modal', () => {
      preview.open = false;
    });
    element.before(preview);
  }

  document.querySelectorAll(selector).forEach(initialize);
  // Notes and editors can also appear in fragments loaded after the initial page.
  new MutationObserver(records => {
    for (const record of records) {
      for (const node of record.addedNodes) {
        if (node.nodeType !== Node.ELEMENT_NODE) continue;
        if (node.matches(selector)) initialize(node);
        node.querySelectorAll(selector).forEach(initialize);
      }
    }
  }).observe(document.body, { childList: true, subtree: true });
})();
