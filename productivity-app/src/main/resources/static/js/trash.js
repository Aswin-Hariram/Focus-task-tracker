(() => {
  const workspace = document.querySelector('[data-trash-workspace]');
  const initPreview = (preview) => {
    if (!preview) return;
    const tabs = [...preview.querySelectorAll('[data-trash-tab]')];
    const sections = tabs.map(tab => preview.querySelector(tab.hash));
    const showSection = (selected) => {
      tabs.forEach((tab, index) => {
        if (tab === selected) tab.setAttribute('aria-current', 'true');
        else tab.removeAttribute('aria-current');
        sections[index].hidden = tab !== selected;
      });
      preview.querySelector('.trash-detail-scroll').scrollTop = 0;
    };
    tabs.forEach((tab) => tab.addEventListener('click', event => {
      event.preventDefault();
      showSection(tab);
    }));
    showSection(tabs[0]);
  };

  const isReviewAction = (action) => {
    if (!action) return false;
    try {
      return new URL(action, location.href).pathname.endsWith('/trash/review');
    } catch {
      return false;
    }
  };

  const replaceFlash = (doc) => {
    const flash = doc?.querySelector('.flash-stack');
    const target = document.querySelector('.flash-stack');
    if (flash?.childElementCount && target) {
      target.replaceChildren(...flash.children);
      return flash;
    }
    return null;
  };

  const showErrorFlash = (message) => {
    const target = document.querySelector('.flash-stack');
    if (!target) return;
    const alert = document.createElement('div');
    alert.className = 'alert alert-danger alert-dismissible fade show';
    alert.setAttribute('role', 'alert');
    const text = document.createElement('span');
    text.textContent = message;
    const close = document.createElement('button');
    close.type = 'button';
    close.className = 'btn-close';
    close.setAttribute('data-bs-dismiss', 'alert');
    close.setAttribute('aria-label', 'Dismiss');
    alert.append(text, close);
    target.replaceChildren(alert);
  };

  const initPermanentDeleteModal = (hooks = {}) => {
    const modalEl = document.getElementById('trashDeleteModal');
    const deleteForm = document.getElementById('trashDeleteForm');
    const listEl = modalEl?.querySelector('[data-trash-delete-list]');
    const itemTemplate = document.getElementById('trashDeleteItemTemplate');
    const messageEl = document.getElementById('trashDeleteModalMessage');
    const cancelBtn = document.getElementById('trashDeleteCancelBtn');
    const confirmBtn = document.getElementById('trashDeleteConfirmBtn');
    const confirmLabel = confirmBtn?.querySelector('span');
    if (!modalEl || !deleteForm || !listEl || !itemTemplate || !window.bootstrap?.Modal) return null;

    const modal = bootstrap.Modal.getOrCreateInstance(modalEl);
    let reviewing = false;
    let purging = false;
    let pendingIds = [];
    let opener = null;

    const resetConfirmState = () => {
      purging = false;
      if (confirmBtn) confirmBtn.disabled = false;
      if (cancelBtn) cancelBtn.disabled = false;
      if (confirmLabel) confirmLabel.textContent = 'Delete permanently';
    };

    modalEl.addEventListener('shown.bs.modal', () => {
      cancelBtn?.focus();
    });

    modalEl.addEventListener('hidden.bs.modal', () => {
      resetConfirmState();
      if (opener && opener.isConnected && opener.getClientRects().length) {
        opener.focus();
      }
      opener = null;
    });

    deleteForm.addEventListener('submit', async (event) => {
      if (!hooks.onPurged) {
        if (purging) {
          event.preventDefault();
          return;
        }
        purging = true;
        if (confirmBtn) confirmBtn.disabled = true;
        if (cancelBtn) cancelBtn.disabled = true;
        if (confirmLabel) confirmLabel.textContent = 'Deleting…';
        return;
      }

      event.preventDefault();
      if (purging) return;
      purging = true;
      if (confirmBtn) confirmBtn.disabled = true;
      if (cancelBtn) cancelBtn.disabled = true;
      if (confirmLabel) confirmLabel.textContent = 'Deleting…';

      const idsToPurge = [...pendingIds];
      try {
        const response = await fetch(deleteForm.action, {
          method: 'POST',
          body: new URLSearchParams(new FormData(deleteForm)),
          cache: 'no-store'
        });
        if (!response.ok) throw new Error('Delete unavailable');
        const doc = new DOMParser().parseFromString(await response.text(), 'text/html');
        const flash = replaceFlash(doc);
        if (!flash) throw new Error('Delete result unavailable');
        const succeeded = Boolean(flash.querySelector('.alert-success'));
        opener = null;
        modal.hide();
        if (succeeded) {
          await hooks.onPurged(idsToPurge);
        } else {
          await hooks.onRefreshNeeded?.();
        }
      } catch (error) {
        modal.hide();
        showErrorFlash('Could not confirm permanent deletion. Refresh Trash before retrying.');
      } finally {
        resetConfirmState();
      }
    });

    const renderEntries = (entries, all) => {
      listEl.replaceChildren();
      if (messageEl) {
        if (entries.length === 1) {
          messageEl.textContent = 'The selected task will be permanently removed from your account. This action cannot be undone.';
        } else if (all) {
          messageEl.textContent = `All ${entries.length} deleted tasks will be permanently removed from your account. This action cannot be undone.`;
        } else {
          messageEl.textContent = `The ${entries.length} selected tasks will be permanently removed from your account. This action cannot be undone.`;
        }
      }

      entries.forEach((entry) => {
        const fragment = itemTemplate.content.cloneNode(true);
        const nameEl = fragment.querySelector('[data-item-name]');
        if (nameEl) nameEl.textContent = entry.name;

        const categoryWrap = fragment.querySelector('[data-item-category-wrap]');
        const categoryEl = fragment.querySelector('[data-item-category]');
        if (entry.category && categoryWrap && categoryEl) {
          categoryWrap.hidden = false;
          categoryEl.textContent = entry.category;
        }

        const statusWrap = fragment.querySelector('[data-item-status-wrap]');
        const statusLabel = fragment.querySelector('[data-item-status-label]');
        if (entry.status && entry.statusLabel && statusWrap && statusLabel) {
          statusWrap.hidden = false;
          statusWrap.className = `status-pill trash-status-pill status-${entry.status}`;
          statusLabel.textContent = entry.statusLabel;
        }

        const deletedWrap = fragment.querySelector('[data-item-deleted-wrap]');
        const deletedEl = fragment.querySelector('[data-item-deleted-at]');
        if (entry.deletedAt && deletedWrap && deletedEl) {
          deletedWrap.hidden = false;
          deletedEl.textContent = `Deleted on ${entry.deletedAt}`;
        }

        listEl.append(fragment);
      });
    };

    return async (form, submitter, action) => {
      if (reviewing || purging) return;
      reviewing = true;
      form.dataset.pending = 'true';
      form.setAttribute('aria-busy', 'true');
      if (submitter) submitter.disabled = true;

      const dropdownTrigger = submitter?.closest('.dropdown')?.querySelector('[data-bs-toggle="dropdown"]');
      opener = dropdownTrigger || submitter || document.activeElement;

      try {
        const response = await fetch(action, {
          method: 'POST',
          body: new URLSearchParams(new FormData(form)),
          cache: 'no-store'
        });
        if (!response.ok) throw new Error('Review unavailable');
        const doc = new DOMParser().parseFromString(await response.text(), 'text/html');
        const reviewRoot = doc.querySelector('[data-trash-review-entries]');
        const token = doc.querySelector('input[name="token"]')?.value || '';
        if (!reviewRoot || !token) {
          replaceFlash(doc);
          await hooks.onRefreshNeeded?.();
          return;
        }

        const entries = [...reviewRoot.querySelectorAll('[data-trash-review-entry]')].map(el => ({
          id: el.dataset.id || '',
          name: el.dataset.name || el.textContent.trim(),
          category: el.dataset.category || '',
          status: el.dataset.status || '',
          statusLabel: el.dataset.statusLabel || '',
          deletedAt: el.dataset.deletedAt || ''
        }));
        if (!entries.length) {
          replaceFlash(doc);
          await hooks.onRefreshNeeded?.();
          return;
        }

        pendingIds = entries.map(entry => entry.id).filter(Boolean);
        deleteForm.elements.token.value = token;
        deleteForm.elements.query.value = doc.querySelector('input[name="query"]')?.value
          ?? (form.elements.query?.value || '');
        renderEntries(entries, reviewRoot.dataset.all === 'true');
        resetConfirmState();
        modal.show();
      } catch (error) {
        showErrorFlash('Could not load confirmation details. Refresh Trash and try again.');
      } finally {
        reviewing = false;
        delete form.dataset.pending;
        form.removeAttribute('aria-busy');
        if (submitter) submitter.disabled = false;
      }
    };
  };

  if (!workspace) {
    initPreview(document.querySelector('.trash-standalone .trash-detail'));
    const openDeleteModal = initPermanentDeleteModal();
    if (openDeleteModal) {
      document.addEventListener('submit', async event => {
        const form = event.target;
        if (!form || form.method?.toLowerCase() !== 'post' || event.defaultPrevented) return;
        const submitter = event.submitter;
        const action = submitter?.hasAttribute('formaction') ? submitter.formAction : form.action;
        if (isReviewAction(action)) {
          event.preventDefault();
          await openDeleteModal(form, submitter, action);
        }
      });
    }
    return;
  }

  const split = workspace.querySelector('.trash-split');
  const panel = workspace.querySelector('.trash-panel');
  const divider = workspace.querySelector('.trash-divider');
  const listFeedback = workspace.querySelector('[data-trash-list-feedback]');
  const search = workspace.querySelector('[data-trash-search]');
  const filterButton = search.querySelector('[data-trash-filters]');
  const filters = search.querySelector('.trash-filters');
  const reset = search.querySelector('[data-trash-reset]');
  const announcement = workspace.querySelector('[data-trash-announcement]');
  let activeLink;
  let detailRequest;
  let listRequest;
  let searchTimer;
  let splitPercent = 40;

  const updatePreviewLayout = () => {
    const modal = !panel.hidden && split.clientWidth < 812;
    const background = [
      document.querySelector('.app-sidebar'),
      document.querySelector('.app-topbar'),
      workspace.querySelector('.trash-banner')
    ];
    background.forEach(node => { if (node) node.inert = modal; });
    panel.setAttribute('role', modal ? 'dialog' : 'region');
    if (modal) panel.setAttribute('aria-modal', 'true');
    else panel.removeAttribute('aria-modal');
    workspace.classList.toggle('trash-mobile-preview', modal);
  };

  const refreshActiveRow = () => {
    workspace.querySelectorAll('.trash-task-link').forEach(link => {
      const active = activeLink && link.dataset.taskId === activeLink.dataset.taskId;
      link.closest('.trash-task').classList.toggle('trash-task-active', Boolean(active));
      if (active) link.setAttribute('aria-current', 'true');
      else link.removeAttribute('aria-current');
    });
  };

  const closePreview = () => {
    detailRequest?.abort();
    panel.hidden = true;
    panel.removeAttribute('aria-busy');
    updatePreviewLayout();
    panel.replaceChildren();
    split.classList.remove('trash-split-open', 'trash-expanded');
    divider.hidden = true;
    const id = activeLink?.dataset.taskId;
    activeLink = null;
    refreshActiveRow();
    const previous = [...workspace.querySelectorAll('.trash-task-link')].find(link => link.dataset.taskId === id);
    (previous || search.elements.query).focus();
  };

  const panelMessage = (message, retry) => {
    const wrapper = document.createElement('div');
    wrapper.className = 'trash-panel-message';
    const close = document.createElement('button');
    close.className = 'btn btn-outline-secondary btn-sm';
    close.type = 'button';
    close.textContent = 'Close preview';
    close.dataset.trashClose = '';
    const status = document.createElement('p');
    status.setAttribute('role', 'status');
    status.textContent = message;
    wrapper.append(status, close);
    if (retry) {
      const button = document.createElement('button');
      button.className = 'btn btn-link btn-sm';
      button.type = 'button';
      button.textContent = 'Retry';
      button.addEventListener('click', retry);
      wrapper.append(button);
    }
    panel.replaceChildren(wrapper);
    return close;
  };

  const toggleExpand = () => {
    const expanded = split.classList.toggle('trash-expanded');
    const button = panel.querySelector('[data-trash-expand]');
    button.setAttribute('aria-pressed', String(expanded));
    button.setAttribute('aria-label', expanded ? 'Return to split view' : 'Expand preview');
    button.title = button.getAttribute('aria-label');
    divider.hidden = expanded;
  };

  const openPreview = async (link) => {
    detailRequest?.abort();
    const request = new AbortController();
    detailRequest = request;
    activeLink = link;
    const url = new URL(link.href);
    url.searchParams.set('panel', 'true');
    panel.hidden = false;
    panel.setAttribute('aria-busy', 'true');
    split.classList.add('trash-split-open');
    divider.hidden = split.classList.contains('trash-expanded');
    refreshActiveRow();
    resize(splitPercent);
    updatePreviewLayout();
    panelMessage('Loading timeline…').focus();
    try {
      const response = await fetch(url, { signal: request.signal, cache: 'no-store' });
      if (request.signal.aborted) return;
      if (response.status === 404) {
        panelMessage('This task is no longer in Trash.').focus();
        refreshList(location.href);
        return;
      }
      if (!response.ok) throw new Error('Preview unavailable');
      const page = new DOMParser().parseFromString(await response.text(), 'text/html');
      if (request.signal.aborted) return;
      const content = page.querySelector('.trash-detail');
      if (!content) throw new Error('Preview unavailable');
      panel.replaceChildren(content);
      initPreview(content);
      content.querySelectorAll('[data-trash-expand], [data-trash-close]').forEach(button => { button.hidden = false; });
      const expand = content.querySelector('[data-trash-expand]');
      const expanded = split.classList.contains('trash-expanded');
      expand.setAttribute('aria-pressed', String(expanded));
      expand.setAttribute('aria-label', expanded ? 'Return to split view' : 'Expand preview');
      expand.title = expand.getAttribute('aria-label');
      content.querySelector('[data-trash-title]').focus({ preventScroll: true });
    } catch (error) {
      if (!request.signal.aborted) panelMessage('Could not load the timeline.', () => openPreview(link)).focus();
    } finally {
      if (!request.signal.aborted) panel.removeAttribute('aria-busy');
    }
  };

  const syncSelection = () => {
    const bulk = workspace.querySelector('[data-trash-bulk]');
    if (!bulk) return;
    const entries = [...workspace.querySelectorAll('input[name="ids"][form="trash-selection"]')];
    const selected = entries.filter(entry => entry.checked).length;
    const allSelected = entries.length > 0 && selected === entries.length;
    const partial = selected > 0 && selected < entries.length;
    [workspace.querySelector('[data-trash-select-page]'), workspace.querySelector('[data-trash-select-bulk]')].forEach(box => {
      if (!box) return;
      box.hidden = false;
      box.checked = allSelected;
      box.indeterminate = partial;
    });
    bulk.hidden = false;
    bulk.querySelector('[data-trash-selected]').textContent = selected + ' selected';
    const restoreBtn = bulk.querySelector('[data-trash-bulk-restore]');
    const deleteBtn = bulk.querySelector('[data-trash-bulk-delete]');
    if (restoreBtn) restoreBtn.disabled = selected === 0;
    if (deleteBtn) deleteBtn.disabled = selected === 0;
    bulk.querySelector('[data-trash-clear]').hidden = selected === 0;
  };

  const updateFilters = () => {
    const active = [...filters.querySelectorAll('input, select')].some(field => field.value);
    search.querySelector('[data-filter-indicator]').hidden = !active;
    reset.hidden = !active && !search.elements.query.value.trim();
    const url = new URL(search.action);
    url.searchParams.set('sort', search.elements.sort.value);
    reset.href = url.href;
  };

  const reducedMotion = () => window.matchMedia('(prefers-reduced-motion: reduce)').matches;

  const readMetrics = (root) => {
    const map = new Map();
    root?.querySelectorAll('[data-trash-metric]').forEach(card => {
      const value = Number.parseInt(card.querySelector('.trash-metric-body strong')?.textContent || '', 10);
      if (!Number.isNaN(value)) map.set(card.dataset.trashMetric, value);
    });
    return map;
  };

  const animateMetricCount = (el, from, to, duration = 260) => {
    if (!el || reducedMotion() || from === to) return;
    const start = performance.now();
    const step = (now) => {
      const progress = Math.min(1, (now - start) / duration);
      const eased = 1 - Math.pow(1 - progress, 3);
      el.textContent = String(Math.round(from + (to - from) * eased));
      if (progress < 1) requestAnimationFrame(step);
      else el.textContent = String(to);
    };
    requestAnimationFrame(step);
  };

  const refreshList = async (href, focusPage = false, syncFields = false, updateHistory = true) => {
    listRequest?.abort();
    const request = new AbortController();
    listRequest = request;
    const results = workspace.querySelector('[data-trash-results]');
    results.setAttribute('aria-busy', 'true');
    listFeedback.textContent = 'Loading deleted tasks…';
    listFeedback.hidden = false;
    try {
      const response = await fetch(href, { signal: request.signal, cache: 'no-store' });
      if (!response.ok) throw new Error('List unavailable');
      const doc = new DOMParser().parseFromString(await response.text(), 'text/html');
      if (request.signal.aborted) return;
      const next = doc.querySelector('[data-trash-results]');
      if (!next) throw new Error('List unavailable');
      if (syncFields) {
        const nextSearch = doc.querySelector('[data-trash-search]');
        [...search.elements].forEach(field => {
          if (field.name) field.value = nextSearch.elements[field.name].value;
        });
      }
      results.replaceWith(next);
      const metrics = workspace.querySelector('[data-trash-metrics]');
      const nextMetrics = doc.querySelector('[data-trash-metrics]');
      if (metrics && nextMetrics) {
        const prevMetrics = readMetrics(metrics);
        nextMetrics.dataset.metricsUpdated = 'true';
        metrics.replaceWith(nextMetrics);
        if (!reducedMotion()) {
          nextMetrics.querySelectorAll('[data-trash-metric]').forEach(card => {
            const key = card.dataset.trashMetric;
            const strong = card.querySelector('.trash-metric-body strong');
            const nextValue = Number.parseInt(strong?.textContent || '', 10);
            const prevValue = prevMetrics.get(key);
            if (prevValue === undefined || Number.isNaN(nextValue) || prevValue === nextValue) return;
            if (key === 'purged' && nextValue === 0 && prevValue > 0) {
              card.classList.add('is-reset-settled');
              animateMetricCount(strong, prevValue, 0);
            } else {
              card.classList.add('is-metric-updated');
              animateMetricCount(strong, prevValue, nextValue, 220);
            }
          });
        }
      }
      workspace.querySelector('.trash-count').textContent = doc.querySelector('.trash-count').textContent;
      workspace.querySelector('.trash-heading-actions input[name="query"]').value = search.elements.query.value;
      workspace.querySelector('.trash-heading-actions button').disabled = next.dataset.total === '0';
      if (updateHistory && href !== location.href) history.replaceState(null, '', href);
      updateFilters();
      syncSelection();
      refreshActiveRow();
      if (focusPage) (next.querySelector('[data-trash-page]') || search.elements.query).focus();
      announcement.textContent = next.dataset.matches + ' matching deleted tasks.';
      listFeedback.hidden = true;
    } catch (error) {
      if (!request.signal.aborted) listFeedback.textContent = 'Could not refresh deleted tasks. Use Apply to retry.';
    } finally {
      if (listRequest === request) results.removeAttribute('aria-busy');
    }
  };

  const applySearch = () => {
    clearTimeout(searchTimer);
    const url = new URL(search.action);
    new FormData(search).forEach((value, key) => { if (value) url.searchParams.set(key, value); });
    refreshList(url.href);
  };

  filterButton.hidden = false;
  filters.hidden = true;
  const applyButton = search.querySelector('[data-trash-apply]');
  if (applyButton) applyButton.hidden = true;
  search.addEventListener('submit', event => {
    event.preventDefault();
    applySearch();
  });
  search.elements.query.addEventListener('input', () => {
    clearTimeout(searchTimer);
    listRequest?.abort();
    searchTimer = setTimeout(applySearch, 300);
  });
  search.addEventListener('change', event => {
    if (event.target.matches('select, input[type="date"]')) applySearch();
  });

  workspace.addEventListener('click', event => {
    const target = event.target;
    const row = target.closest('.trash-task');
    const link = target.closest('[data-trash-open]')
      || (row && !target.closest('input, button, form, .dropdown') && row.querySelector('.trash-task-link'));
    const page = target.closest('[data-trash-page], [data-trash-reset]');
    const plainClick = event.button === 0 && !event.metaKey && !event.ctrlKey && !event.shiftKey && !event.altKey;
    if (link && plainClick) {
      event.preventDefault();
      openPreview(row.querySelector('.trash-task-link'));
    } else if (page && plainClick) {
      event.preventDefault();
      clearTimeout(searchTimer);
      const isReset = page.hasAttribute('data-trash-reset');
      refreshList(page.href, !isReset, isReset);
    } else if (target.closest('[data-trash-filters]')) {
      filters.hidden = !filters.hidden;
      filterButton.setAttribute('aria-expanded', String(!filters.hidden));
    } else if (target.closest('[data-trash-close]')) {
      closePreview();
    } else if (target.closest('[data-trash-expand]')) {
      toggleExpand();
    } else if (target.closest('[data-trash-clear]')) {
      workspace.querySelectorAll('input[name="ids"][form="trash-selection"]').forEach(entry => { entry.checked = false; });
      syncSelection();
      workspace.querySelector('[data-trash-select-page]').focus();
    }
  });

  workspace.addEventListener('change', event => {
    if (event.target.matches('[data-trash-select-page], [data-trash-select-bulk]')) {
      workspace.querySelectorAll('input[name="ids"][form="trash-selection"]').forEach(entry => {
        entry.checked = event.target.checked;
      });
      syncSelection();
    } else if (event.target.matches('input[name="ids"][form="trash-selection"]')) {
      syncSelection();
    }
  });

  workspace.addEventListener('keydown', event => {
    if (panel.hidden) return;
    if (event.key === 'Escape' && !event.target.closest('.dropdown-menu.show')) closePreview();
    if (event.key !== 'Tab' || panel.getAttribute('aria-modal') !== 'true') return;
    const controls = [...panel.querySelectorAll('a[href], button, select')]
      .filter(control => !control.disabled && control.getClientRects().length);
    const first = controls[0];
    const last = controls.at(-1);
    if (event.shiftKey && (document.activeElement === first || !controls.includes(document.activeElement))) {
      event.preventDefault();
      last?.focus();
    } else if (!event.shiftKey && document.activeElement === last) {
      event.preventDefault();
      first?.focus();
    }
  });

  const openDeleteModal = initPermanentDeleteModal({
    onPurged: async (purgedIds) => {
      const activeId = activeLink?.dataset.taskId;
      const close = activeId && purgedIds.includes(activeId);
      if (close) closePreview();
      await refreshList(location.href, false, false, false);
      if (close && document.activeElement === document.body) search.elements.query.focus();
    },
    onRefreshNeeded: async () => {
      await refreshList(location.href, false, false, false);
    }
  });

  let busyAction = false;
  const submitAction = async event => {
    const form = event.target;
    if (form.method !== 'post' || event.defaultPrevented) return;
    if (form.dataset.pending || busyAction) {
      event.preventDefault();
      return;
    }
    const submitter = event.submitter;
    const action = submitter?.hasAttribute('formaction') ? submitter.formAction : form.action;
    if (isReviewAction(action) && openDeleteModal) {
      event.preventDefault();
      await openDeleteModal(form, submitter, action);
      return;
    }
    const isRestore = form.matches('[data-trash-restore]') && action === form.action;
    const isUndoRestore = form.matches('[data-trash-undo-restore]') && action === form.action;
    const isResetPurged = form.matches('[data-trash-reset-purged]') && action === form.action;
    form.dataset.pending = 'true';
    form.setAttribute('aria-busy', 'true');
    if (!isRestore && !isUndoRestore && !isResetPurged) return;

    event.preventDefault();
    busyAction = true;
    const data = new URLSearchParams(new FormData(form));
    if (submitter) submitter.disabled = true;
    try {
      const response = await fetch(action, { method: 'POST', body: data, cache: 'no-store' });
      if (!response.ok) throw new Error('Action unavailable');
      const doc = new DOMParser().parseFromString(await response.text(), 'text/html');
      const flash = doc.querySelector('.flash-stack');
      if (!flash?.childElementCount) throw new Error('Action result unavailable');
      const succeeded = Boolean(flash.querySelector('.alert-success'));
      document.querySelector('.flash-stack').replaceChildren(...flash.children);
      if (succeeded) {
        if (isRestore) {
          const ids = data.getAll('ids');
          const restoredId = new URL(action).pathname.match(/\/(\d+)\/restore$/)?.[1];
          const activeId = activeLink?.dataset.taskId;
          const close = activeId && (activeId === restoredId || ids.includes(activeId));
          if (close) closePreview();
          await refreshList(location.href, false, false, false);
          if (close && document.activeElement === document.body) search.elements.query.focus();
        } else if (isUndoRestore) {
          await refreshList(location.href, false, false, false);
          if (document.activeElement === document.body) search.elements.query.focus();
        } else {
          await refreshList(location.href, false, false, false);
          announcement.textContent = 'Permanently deleted count reset to 0.';
        }
      }
    } catch (error) {
      const message = isResetPurged
        ? 'Could not reset the permanently deleted count.'
        : isUndoRestore ? 'Could not confirm that the tasks returned to Trash.' : 'Could not confirm the restore.';
      showErrorFlash(message + ' Refresh Trash before retrying.');
    } finally {
      busyAction = false;
      delete form.dataset.pending;
      form.removeAttribute('aria-busy');
      if (submitter && submitter.isConnected) submitter.disabled = false;
    }
  };
  workspace.addEventListener('submit', submitAction);
  document.querySelector('.flash-stack')?.addEventListener('submit', submitAction);
  window.addEventListener('pageshow', () => {
    workspace.querySelectorAll('form[data-pending]').forEach(form => {
      delete form.dataset.pending;
      form.removeAttribute('aria-busy');
    });
    syncSelection();
  });

  const resize = (percent) => {
    const width = split.clientWidth - divider.offsetWidth;
    if (width <= 0) return;
    const min = Math.max(25, Math.ceil(320 / width * 100));
    const max = Math.min(65, Math.floor((width - 480) / width * 100));
    if (max < min) return;
    splitPercent = Math.max(min, Math.min(max, percent));
    split.style.setProperty('--trash-list-width', splitPercent + '%');
    divider.setAttribute('aria-valuemin', min);
    divider.setAttribute('aria-valuemax', max);
    divider.setAttribute('aria-valuenow', Math.round(splitPercent));
  };
  let dragOrigin;
  const stopTrashResize = () => {
    if (dragOrigin === undefined) return;
    dragOrigin = undefined;
    document.documentElement.classList.remove('is-resizing-panels');
  };
  divider.addEventListener('pointerdown', event => {
    if (!event.isPrimary || event.button !== 0) return;
    event.preventDefault();
    const listWidth = split.querySelector('.trash-list')?.getBoundingClientRect().width ?? 0;
    dragOrigin = listWidth - event.clientX;
    document.documentElement.classList.add('is-resizing-panels');
    divider.setPointerCapture(event.pointerId);
  });
  divider.addEventListener('pointermove', event => {
    if (dragOrigin === undefined || !divider.hasPointerCapture(event.pointerId)) return;
    if (split.clientWidth <= 0) return;
    resize((dragOrigin + event.clientX) / split.clientWidth * 100);
  });
  divider.addEventListener('lostpointercapture', stopTrashResize);
  divider.addEventListener('pointercancel', stopTrashResize);
  divider.addEventListener('keydown', event => {
    const next = { ArrowLeft: splitPercent - 2, ArrowRight: splitPercent + 2, Home: 0, End: 100 }[event.key];
    if (next === undefined) return;
    event.preventDefault();
    resize(next);
  });

  new ResizeObserver(updatePreviewLayout).observe(split);
  syncSelection();
  const initial = new URL(location.href).searchParams.get('view');
  if (initial) {
    const link = [...workspace.querySelectorAll('.trash-task-link')].find(row => row.dataset.taskId === initial);
    if (link) openPreview(link);
  }
})();
