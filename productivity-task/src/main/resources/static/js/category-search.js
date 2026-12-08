// Keep the native select as the source of truth for validation, filters, and form submission.
(() => {
  const selector = 'select[data-category-search]:enabled';
  const panel = document.createElement('div');
  if (!panel.showPopover) return;
  panel.popover = 'auto';
  panel.className = 'category-search-panel';
  panel.innerHTML = '<input type="search" class="form-control form-control-sm" placeholder="Search categories" aria-label="Search categories" role="combobox" aria-expanded="true" aria-autocomplete="list" aria-controls="category-search-results">' +
    '<div id="category-search-results" role="listbox" aria-label="Categories"></div>' +
    '<small role="status" hidden>No matching categories</small>';
  const input = panel.querySelector('input');
  const results = panel.querySelector('[role=listbox]');
  const empty = panel.querySelector('small');
  let select;
  let active;

  function highlight(item) {
    active?.classList.remove('active');
    active = item;
    if (item) {
      item.classList.add('active');
      input.setAttribute('aria-activedescendant', item.id);
      item.scrollIntoView({ block: 'nearest' });
    } else {
      input.removeAttribute('aria-activedescendant');
    }
  }

  function filter() {
    const query = input.value.trim().toLowerCase();
    results.replaceChildren();
    for (const option of select.options) {
      if (option.disabled || option.hidden || !option.label.toLowerCase().includes(query)) continue;
      const item = document.createElement('div');
      item.id = 'category-search-option-' + option.index;
      item.dataset.index = option.index;
      item.setAttribute('role', 'option');
      item.setAttribute('aria-selected', option.selected);
      item.textContent = option.label;
      results.append(item);
    }
    empty.hidden = results.childElementCount > 0;
    highlight(results.querySelector('[aria-selected=true]') || results.firstElementChild);
  }

  function position() {
    const rect = select.getBoundingClientRect();
    const width = Math.min(Math.max(rect.width, 230), window.innerWidth - 16);
    panel.style.width = width + 'px';
    panel.style.left = Math.max(8, Math.min(rect.left, window.innerWidth - width - 8)) + 'px';
    const below = window.innerHeight - rect.bottom;
    const above = below < 220 && rect.top > below;
    panel.style.maxHeight = Math.max(64, (above ? rect.top : below) - 12) + 'px';
    panel.style.top = (above ? Math.max(4, rect.top - panel.offsetHeight - 4) : rect.bottom + 4) + 'px';
  }

  function open(target, query = '') {
    select = target;
    (target.closest('dialog, .modal') || document.body).append(panel);
    input.value = query;
    panel.showPopover();
    filter();
    position();
    input.focus();
  }

  function choose(item) {
    if (!item) return;
    const index = Number(item.dataset.index);
    panel.hidePopover();
    select.focus();
    if (select.selectedIndex === index) return;
    select.selectedIndex = index;
    select.dispatchEvent(new Event('input', { bubbles: true }));
    select.dispatchEvent(new Event('change', { bubbles: true }));
  }

  document.addEventListener('pointerdown', event => {
    if (event.button !== 0 || !event.target.matches(selector)) return;
    event.preventDefault();
  });
  // Open after pointer release so the same gesture cannot light-dismiss the popover.
  document.addEventListener('click', event => {
    if (event.button !== 0 || !event.target.matches(selector)) return;
    event.preventDefault();
    open(event.target);
  });
  document.addEventListener('keydown', event => {
    if (!event.target.matches(selector) || event.ctrlKey || event.metaKey) return;
    if (!['ArrowDown', 'ArrowUp', 'Enter', ' '].includes(event.key) && event.key.length !== 1) return;
    event.preventDefault();
    open(event.target, event.key.length === 1 ? event.key.trim() : '');
  });
  input.addEventListener('input', () => { filter(); position(); });
  results.addEventListener('click', event => choose(event.target.closest('[role=option]')));
  input.addEventListener('keydown', event => {
    if (event.key === 'Tab' || event.key === 'Escape') {
      if (event.key === 'Escape') event.preventDefault();
      panel.hidePopover();
      select.focus();
    } else if (event.key === 'Enter') {
      event.preventDefault();
      choose(active);
    } else if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      highlight((event.key === 'ArrowDown' ? active?.nextElementSibling : active?.previousElementSibling) || active);
    }
  });
  window.addEventListener('resize', () => { if (panel.matches(':popover-open')) position(); });
  document.addEventListener('scroll', event => {
    if (panel.matches(':popover-open') && !panel.contains(event.target)) position();
  }, true);
})();
