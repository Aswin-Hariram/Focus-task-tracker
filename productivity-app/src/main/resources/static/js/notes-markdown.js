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

  const editorSelector = 'textarea[data-markdown-editor]';
  const selector = `[data-note-text], ${editorSelector}`;
  const formattingMarkers = new Map([
    ['b', '**'],
    ['i', '_'],
    ['x', '~~']
  ]);

  document.addEventListener('keydown', event => {
    if (event.defaultPrevented || event.isComposing || event.altKey ||
        event.metaKey === event.ctrlKey) return;

    const editor = event.target;
    if (!editor.matches?.(editorSelector) || editor.readOnly || editor.disabled) return;

    const key = event.key.toLowerCase();
    if (event.shiftKey !== (key === 'x' || key === 'k')) return;
    const marker = formattingMarkers.get(key);
    if (!marker && key !== 'k') return;

    event.preventDefault();
    if (event.repeat) return;

    const { value, selectionDirection } = editor;
    let { selectionStart: start, selectionEnd: end } = editor;
    let selected = value.slice(start, end);
    let replacement;
    let selectionOffset = 0;

    if (key === 'k') {
      const url = window.prompt('Enter a link URL')?.trim();
      if (!url) return;

      // Match the protocols accepted by the note renderer and exclude data URLs.
      if (!markdown || !markdown.validateLink(url)) {
        window.alert('This link URL is not supported.');
        return;
      }

      const destination = url.replace(/[\s<>\\]/g, character => encodeURIComponent(character));
      selected = (selected.trim() || url).replace(/[\\\[\]]/g, '\\$&');
      replacement = `[${selected}](<${destination}>)`;
      selectionOffset = 1;
    } else {
      const markerLength = marker.length;
      const surrounded = start >= markerLength &&
        value.slice(start - markerLength, start) === marker &&
        value.slice(end, end + markerLength) === marker;
      const includesMarkers = selected.length >= 2 * markerLength &&
        selected.startsWith(marker) && selected.endsWith(marker);

      if (surrounded) {
        start -= markerLength;
        end += markerLength;
        replacement = selected;
      } else if (includesMarkers) {
        selected = selected.slice(markerLength, -markerLength);
        replacement = selected;
      } else {
        const leadingSpace = selected.match(/^\s*/)[0];
        selected = selected.slice(leadingSpace.length);
        const trailingSpace = selected.match(/\s*$/)[0];
        selected = selected.slice(0, selected.length - trailingSpace.length);
        replacement = `${leadingSpace}${marker}${selected}${marker}${trailingSpace}`;
        selectionOffset = leadingSpace.length + markerLength;
      }
    }

    if (editor.maxLength >= 0 && value.length - (end - start) + replacement.length > editor.maxLength) return;

    // Use the browser's editing command when available to preserve native undo.
    editor.setSelectionRange(start, end);
    const applied = document.execCommand?.(replacement ? 'insertText' : 'delete', false, replacement);
    if (!applied) {
      editor.setRangeText(replacement, start, end);
    }
    const selectionStart = start + selectionOffset;
    editor.setSelectionRange(selectionStart, selectionStart + selected.length, selectionDirection);
    if (!applied) {
      editor.dispatchEvent(new Event('input', { bubbles: true }));
    }
  });
  const initialized = new WeakSet();

  function initialize(element) {
    if (initialized.has(element)) return;
    initialized.add(element);

    if (element.hasAttribute('data-note-text')) {
      if (!element.hasAttribute('data-note-preview')) addFoldButton(element);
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
    const shortcuts = document.createElement('div');
    shortcuts.textContent = 'Use Cmd or Ctrl with B for bold, I for italic, Shift+X for strikethrough, or Shift+K for links.';
    const content = document.createElement('div');
    content.className = 'notes-markdown-content';
    preview.append(summary, shortcuts, content);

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
