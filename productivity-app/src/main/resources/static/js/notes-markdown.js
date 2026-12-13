(() => {
  if (typeof window.markdownit !== 'function') return;

  const markdown = window.markdownit({ html: false, breaks: true });
  const validateLink = markdown.validateLink;
  markdown.validateLink = url => !/^data:/i.test(url) && validateLink(url);
  markdown.renderer.rules.image = (tokens, index) => markdown.utils.escapeHtml(tokens[index].content);

  const selector = '[data-note-text], textarea[data-markdown-editor]';
  const initialized = new WeakSet();

  function initialize(element) {
    if (initialized.has(element)) return;
    initialized.add(element);

    if (element.hasAttribute('data-note-text')) {
      const render = () => {
        element.innerHTML = markdown.render(element.textContent);
        element.classList.add('notes-markdown-rendered');
      };
      element.addEventListener('notes:saved', render);
      render();
      return;
    }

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
