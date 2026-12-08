/* Starred Module Script - Focus Productivity */
(function () {
  const page = document.querySelector('.starred-page');
  if (!page) return;

  const pillTabs = Array.from(document.querySelectorAll('.starred-pill-tab'));
  const categorySelect = document.getElementById('starredCategoryFilter');
  const prioritySelect = document.getElementById('starredPriorityFilter');
  const statusSelect = document.getElementById('starredStatusFilter');
  const sortSelect = document.getElementById('starredSortSelect');

  const listView = document.getElementById('starredListView');
  const boardView = document.getElementById('starredBoardView');
  const emptyState = document.getElementById('starredEmptyState');
  const emptyTitle = document.getElementById('starredEmptyTitle');
  const emptyBody = document.getElementById('starredEmptyBody');
  const clearFiltersLink = document.getElementById('starredClearFilters');
  const browseTasksLink = document.getElementById('starredBrowseTasks');
  const filteredOutCount = Number(page.dataset.filteredOutCount || 0);
  const tableBody = document.getElementById('starredTableBody');
  const countText = document.getElementById('starredCountText');

  const viewListBtn = document.getElementById('viewListBtn');
  const viewBoardBtn = document.getElementById('viewBoardBtn');

  let activePillStatus = 'ALL';
  let activeView = page.dataset.defaultView || 'list';
  if (!new URLSearchParams(location.search).has('view')) {
    try { activeView = localStorage.getItem('focus-starred-view') || activeView; } catch {}
  }

  const getCsrf = () => {
    const tokenMeta = document.querySelector('meta[name="_csrf"]');
    const headerMeta = document.querySelector('meta[name="_csrf_header"]');
    return {
      token: tokenMeta ? tokenMeta.getAttribute('content') : '',
      header: headerMeta ? headerMeta.getAttribute('content') : 'X-CSRF-TOKEN'
    };
  };

  const getRows = () => tableBody ? Array.from(tableBody.querySelectorAll('tr[data-task-id]')) : [];
  const getCards = () => boardView ? Array.from(boardView.querySelectorAll('.starred-card[data-task-id]')) : [];

  const setView = (view) => {
    activeView = view === 'board' ? 'board' : 'list';
    try { localStorage.setItem('focus-starred-view', activeView); } catch {}
    if (viewListBtn) {
      viewListBtn.classList.toggle('active', activeView === 'list');
      viewListBtn.setAttribute('aria-pressed', activeView === 'list' ? 'true' : 'false');
    }
    if (viewBoardBtn) {
      viewBoardBtn.classList.toggle('active', activeView === 'board');
      viewBoardBtn.setAttribute('aria-pressed', activeView === 'board' ? 'true' : 'false');
    }
    applyFiltersAndSort();
  };

  const decrementPillCount = (id) => {
      const el = document.getElementById(id);
      if (!el) return;
      const count = Number(el.textContent.replace(/[^\d]/g, ''));
      el.textContent = `(${Math.max(0, count - 1)})`;
  };
  const pendingUnstars = new Set();

  const compareItems = (a, b, mode) => {
    switch (mode) {
      case 'priority': {
        const diff = parseInt(b.dataset.priorityRank || '0', 10) - parseInt(a.dataset.priorityRank || '0', 10);
        if (diff !== 0) return diff;
        break;
      }
      case 'due': {
        const da = a.dataset.due || '9999-12-31';
        const db = b.dataset.due || '9999-12-31';
        if (da !== db) return da.localeCompare(db);
        break;
      }
      case 'progress': {
        const diff = parseInt(b.dataset.progress || '0', 10) - parseInt(a.dataset.progress || '0', 10);
        if (diff !== 0) return diff;
        break;
      }
      case 'name': {
        const na = (a.dataset.name || '').toLowerCase();
        const nb = (b.dataset.name || '').toLowerCase();
        return na.localeCompare(nb);
      }
      default:
        break;
    }
    return parseInt(a.dataset.starredOrder || '0', 10) - parseInt(b.dataset.starredOrder || '0', 10);
  };

  const matchesFilters = (el) => {
    const statusFilter = statusSelect && statusSelect.value ? statusSelect.value : activePillStatus;
    const categoryFilter = categorySelect ? categorySelect.value : '';
    const priorityFilter = prioritySelect ? prioritySelect.value : '';

    if (statusFilter && statusFilter !== 'ALL' && el.dataset.status !== statusFilter) {
      return false;
    }
    if (categoryFilter && el.dataset.categoryId !== categoryFilter) {
      return false;
    }
    if (priorityFilter && el.dataset.priority !== priorityFilter) {
      return false;
    }
    return true;
  };

  const applyFiltersAndSort = () => {
    const sortMode = sortSelect ? sortSelect.value : 'recent';
    const rows = getRows().sort((a, b) => compareItems(a, b, sortMode));
    const cards = getCards().sort((a, b) => compareItems(a, b, sortMode));

    let visibleCount = 0;
    rows.forEach((row) => {
      if (tableBody) tableBody.appendChild(row);
      const visible = matchesFilters(row);
      row.classList.toggle('d-none', !visible);
      if (visible) visibleCount++;
    });

    cards.forEach((card) => {
      if (boardView) boardView.appendChild(card);
      card.classList.toggle('d-none', !matchesFilters(card));
    });

    if (countText) {
      countText.textContent = `${visibleCount} ${visibleCount === 1 ? 'starred task' : 'starred tasks'}`;
    }

    const hasStarredTasks = rows.length + filteredOutCount > 0;
    if (visibleCount === 0) {
      if (listView) listView.classList.add('d-none');
      if (boardView) boardView.classList.add('d-none');
      if (emptyState) {
        emptyState.classList.remove('d-none');
        if (emptyTitle && emptyBody) {
          if (hasStarredTasks) {
            emptyTitle.textContent = 'No matching starred tasks';
            emptyBody.textContent = 'Clear your filters to see all starred tasks.';
          } else {
            emptyTitle.textContent = 'No starred tasks yet';
            emptyBody.textContent = 'Star a task to find it here.';
          }
        }
      }
      clearFiltersLink?.classList.toggle('d-none', !hasStarredTasks);
      browseTasksLink?.classList.toggle('d-none', hasStarredTasks);
    } else {
      if (emptyState) emptyState.classList.add('d-none');
      if (listView) listView.classList.toggle('d-none', activeView !== 'list');
      if (boardView) boardView.classList.toggle('d-none', activeView !== 'board');
    }
  };

  const handleUnstar = async (taskId) => {
    if (pendingUnstars.has(taskId)) return;
    pendingUnstars.add(taskId);
    try {
      if (!(await window.focusConfirmUnstar())) return;

      const csrf = getCsrf();
      const response = await fetch(`/starred/${taskId}/unstar`, {
        method: 'POST',
        headers: {
          'X-Requested-With': 'XMLHttpRequest',
          'Accept': 'application/json',
          [csrf.header]: csrf.token
        }
      });
      if (!response.ok) {
        const error = new Error(`Unstar request failed (${response.status})`);
        error.status = response.status;
        throw error;
      }
      const result = await response.json();
      if (result.starred !== false) throw new Error('Unstar request did not update the task');

      const taskRow = getRows().find((row) => row.dataset.taskId === String(taskId));
      const removedStatus = taskRow?.dataset.status
        || getCards().find((card) => card.dataset.taskId === String(taskId))?.dataset.status;
      document.querySelectorAll(`[data-task-id="${taskId}"]`).forEach((el) => {
        if (el.tagName === 'TR' || el.classList.contains('starred-card')) {
          el.remove();
        }
      });
      decrementPillCount('pillCountAll');
      if (removedStatus) {
        const statusCountId = {
          IN_PROGRESS: 'pillCountInProgress',
          COMPLETED: 'pillCountCompleted',
          YET_TO_START: 'pillCountYetToStart',
          BLOCKED: 'pillCountBlocked'
        }[removedStatus];
        if (statusCountId) decrementPillCount(statusCountId);
      }
      applyFiltersAndSort();
    } catch (err) {
      console.error('Failed to unstar task:', err);
      if (err?.status !== 429) {
        window.showToast?.('Could not remove this task from Starred. Please try again.', 'error');
      }
    } finally {
      pendingUnstars.delete(taskId);
    }
  };

  pillTabs.forEach((tab) => {
    tab.addEventListener('click', () => {
      const nextStatus = tab.dataset.statusFilter || 'ALL';
      const params = new URLSearchParams(location.search);
      const serverStatus = params.get('status');
      if (serverStatus && filteredOutCount > 0 && serverStatus !== nextStatus) {
        if (nextStatus === 'ALL') params.delete('status');
        else params.set('status', nextStatus);
        params.set('view', activeView);
        if (categorySelect?.value) params.set('category', categorySelect.value);
        else params.delete('category');
        if (prioritySelect?.value) params.set('priority', prioritySelect.value);
        else params.delete('priority');
        if (sortSelect?.value) params.set('sort', sortSelect.value);
        const query = params.toString();
        window.location.assign(query ? `${location.pathname}?${query}` : location.pathname);
        return;
      }
      activePillStatus = nextStatus;
      pillTabs.forEach((t) => {
        const active = t === tab;
        t.classList.toggle('active', active);
        t.setAttribute('aria-pressed', active ? 'true' : 'false');
      });
      if (statusSelect && activePillStatus !== 'ALL') {
        statusSelect.value = '';
      }
      applyFiltersAndSort();
    });
  });

  if (categorySelect) categorySelect.addEventListener('change', applyFiltersAndSort);
  if (prioritySelect) prioritySelect.addEventListener('change', applyFiltersAndSort);
  if (statusSelect) {
    statusSelect.addEventListener('change', () => {
      if (statusSelect.value) {
        activePillStatus = 'ALL';
        pillTabs.forEach((t) => {
          const active = t.dataset.statusFilter === 'ALL';
          t.classList.toggle('active', active);
          t.setAttribute('aria-pressed', active ? 'true' : 'false');
        });
      }
      applyFiltersAndSort();
    });
  }
  if (sortSelect) sortSelect.addEventListener('change', applyFiltersAndSort);
  clearFiltersLink?.addEventListener('click', (event) => {
    if (filteredOutCount > 0) return;
    event.preventDefault();
    [categorySelect, prioritySelect, statusSelect].forEach((select) => { select.value = ''; });
    const allStarredTab = pillTabs.find((tab) => tab.dataset.statusFilter === 'ALL');
    allStarredTab.click();
    allStarredTab.focus();
  });
  if (viewListBtn) viewListBtn.addEventListener('click', () => setView('list'));
  if (viewBoardBtn) viewBoardBtn.addEventListener('click', () => setView('board'));

  page.addEventListener('click', (e) => {
    const btn = e.target.closest('.star-toggle-btn, .js-unstar-action');
    if (!btn) return;
    const taskId = btn.dataset.taskId;
    if (taskId) {
      handleUnstar(taskId);
    }
  });

  setView(activeView);
})();
