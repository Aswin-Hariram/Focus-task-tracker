(() => {
  document.querySelector('.category-filters select')?.addEventListener('change', (event) => {
    event.target.form.requestSubmit();
  });

  const dialog = document.querySelector('.category-dialog');
  if (dialog?.showModal) {
    dialog.removeAttribute('open');
    dialog.showModal();
    dialog.addEventListener('cancel', (event) => {
      event.preventDefault();
      window.location.assign(dialog.dataset.closeUrl);
    });
  }

  for (const picker of document.querySelectorAll('.category-icon-picker')) {
    const form = picker.closest('form');
    const controls = picker.querySelector('.category-icon-controls');
    const search = picker.querySelector('.category-icon-search');
    const empty = picker.querySelector('.category-icon-empty');
    const groups = Array.from(picker.querySelectorAll('[data-icon-group]'));
    const options = Array.from(picker.querySelectorAll('.category-icon-option'));
    let group = 'All';
    controls.hidden = false;

    const filterIcons = () => {
      const query = search.value.trim().toLowerCase();
      for (const option of options) {
        const matchesGroup = group === 'All' || group === option.dataset.optionGroup;
        const matchesQuery = option.title.toLowerCase().includes(query) || option.querySelector('input').value.includes(query);
        option.hidden = !matchesGroup || !matchesQuery;
      }
      empty.hidden = options.some((option) => !option.hidden);
    };
    for (const button of groups) {
      button.addEventListener('click', () => {
        group = button.dataset.iconGroup;
        groups.forEach((item) => item.setAttribute('aria-pressed', item === button));
        filterIcons();
      });
    }
    search.addEventListener('input', filterIcons);
    search.addEventListener('keydown', (event) => {
      if (event.key === 'Enter') event.preventDefault();
    });

    const colorInput = form?.querySelector('.category-color-field input[type="color"]');
    const swatches = form?.querySelector('.category-swatches');
    const colors = swatches ? Array.from(swatches.querySelectorAll('[data-color]')) : [];
    if (swatches) {
      swatches.hidden = false;
    }
    const updateColor = () => {
      if (!colorInput) return;
      const color = colorInput.value.toLowerCase();
      picker.style.setProperty('--category-glyph-color', color);
      colors.forEach((button) => button.setAttribute('aria-pressed', String(button.dataset.color.toLowerCase() === color)));
    };
    for (const button of colors) {
      button.addEventListener('click', () => {
        if (!colorInput) return;
        colorInput.value = button.dataset.color;
        updateColor();
      });
    }
    colorInput?.addEventListener('input', updateColor);
    form?.addEventListener('reset', () => {
      queueMicrotask(() => {
        group = 'All';
        if (search) search.value = '';
        groups.forEach((item) => item.setAttribute('aria-pressed', String(item.dataset.iconGroup === 'All')));
        filterIcons();
        updateColor();
      });
    });
    updateColor();
  }

  const selectAll = document.getElementById('categorySelectAll');
  if (selectAll) {
    const checkboxes = [...document.querySelectorAll('[data-category-select]')];
    const summary = document.querySelector('.category-selection-summary');
    const countLabel = document.getElementById('categorySelectedCount');
    const updateSelection = () => {
      const count = checkboxes.filter((checkbox) => checkbox.checked).length;
      selectAll.checked = count === checkboxes.length;
      selectAll.indeterminate = count > 0 && !selectAll.checked;
      summary.hidden = count === 0;
      countLabel.textContent = `${count} selected`;
    };
    const selectRows = (checked) => {
      checkboxes.forEach((checkbox) => { checkbox.checked = checked; });
      updateSelection();
    };
    selectAll.hidden = false;
    selectAll.addEventListener('change', () => selectRows(selectAll.checked));
    checkboxes.forEach((checkbox) => {
      checkbox.hidden = false;
      checkbox.addEventListener('change', updateSelection);
    });
    document.getElementById('clearCategorySelection').addEventListener('click', () => {
      selectRows(false);
      selectAll.focus();
    });
    updateSelection();
  }

  document.querySelectorAll('.category-list .category-actions [data-bs-toggle="dropdown"]').forEach((button) => {
    window.bootstrap.Dropdown.getOrCreateInstance(button, {
      popperConfig: (config) => ({ ...config, strategy: 'fixed' })
    });
  });

  const statusCounts = document.querySelectorAll('[data-category-status-count]:not([data-category-status-count="all"])');
  const setArchiveState = (form, archived) => {
    const item = form.closest('tr, .category-card');
    const status = item.querySelector('.status-pill');
    const button = form.querySelector('button');
    const name = item.querySelector('th strong, h3').textContent.trim();
    const action = archived ? 'Restore' : 'Archive';
    status.classList.toggle('status-YET_TO_START', archived);
    status.classList.toggle('status-COMPLETED', !archived);
    status.textContent = archived ? 'Archived' : 'Active';
    button.textContent = action;
    button.title = action;
    button.setAttribute('aria-label', `${action} ${name}`);
    statusCounts.forEach((count) => {
      const increment = (count.dataset.categoryStatusCount === 'archived') === archived;
      count.textContent = Number(count.textContent) + (increment ? 1 : -1);
    });
    return name;
  };

  for (const form of document.querySelectorAll('.category-actions form[action$="/toggle"]')) {
    if (form.elements.filter.value !== 'all' || !window.showToast) continue;
    const button = form.querySelector('button');
    const toggle = async () => {
      const response = await fetch(form.action, { method: 'POST', body: new URLSearchParams(new FormData(form)) });
      if (response.redirected && new URL(response.url, window.location.origin).pathname === '/login') {
        throw new Error('Session expired. Please sign in again.');
      }
      if (!response.ok) {
        const error = new Error('Category toggle failed');
        error.status = response.status;
        throw error;
      }
    };

    form.addEventListener('submit', async (event) => {
      event.preventDefault();
      button.disabled = true;
      const archived = button.title === 'Archive';
      try {
        await toggle();
        const name = setArchiveState(form, archived);
        window.showToast(`Category "${name}" ${archived ? 'archived' : 'restored'}`, 'success', {
          actionText: 'Undo',
          onAction: async () => {
            if (button.disabled || (button.title === 'Restore') !== archived) return;
            button.disabled = true;
            try {
              await toggle();
              setArchiveState(form, !archived);
            } catch (err) {
              if (err?.status !== 429) window.showToast('Could not undo the category change', 'error');
            } finally {
              button.disabled = false;
            }
          }
        });
      } catch (err) {
        if (err?.status !== 429) window.showToast(err?.message || 'Could not update category status', 'error');
      } finally {
        button.disabled = false;
      }
    });
  }
})();
