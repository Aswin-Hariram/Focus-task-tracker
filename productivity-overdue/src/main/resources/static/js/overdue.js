/* Overdue Module Script - Focus Productivity */
(() => {
  const table = document.getElementById('overdueTasksTable');

  const tbody = document.getElementById('overdueTableBody');
  let allRows = Array.from(tbody?.querySelectorAll('.overdue-task-row') ?? []);
  const pillTabs = document.querySelectorAll('.overdue-pill-tab');
  const categorySelect = document.getElementById('filterCategory');
  const prioritySelect = document.getElementById('filterPrioritySelect');
  const delaySelect = document.getElementById('filterDelaySelect');
  const sortSelect = document.getElementById('sortSelect');
  const selectAllCheckbox = document.getElementById('selectAllCheckbox');
  const resetFiltersBtn = document.getElementById('resetFiltersBtn');
  const clearSearchFiltersBtn = document.getElementById('clearSearchFiltersBtn');
  const exportCsvBtn = document.getElementById('exportCsvBtn');
  const paginationInfo = document.getElementById('paginationInfo');
  const noFilterResultsNotice = document.getElementById('noFilterResultsNotice');

  const pageSizeSelect = document.getElementById('overduePageSize');
  const pageNumbers = document.getElementById('overduePageNumbers');
  const completeSelectedButton = document.getElementById('completeSelectedOverdue');
  const rowCheckboxes = Array.from(tbody?.querySelectorAll('.task-row-checkbox') ?? []);
  const previousPageButton = document.getElementById('prevPageBtn');
  const nextPageButton = document.getElementById('nextPageBtn');
  const pageSizeControl = document.getElementById('overduePageSizeControl');

  let activePriority = 'ALL';
  let filteredRows = [];
  let currentPage = 1;

  const priorityWeights = {
    HIGH: 3,
    MEDIUM: 2,
    LOW: 1
  };

  const visibleCheckboxes = () => rowCheckboxes.filter((checkbox) =>
    checkbox.isConnected && !checkbox.disabled && !checkbox.closest('tr').hidden && checkbox.closest('tr').style.display !== 'none');

  const updateSelection = () => {
    const checkboxes = visibleCheckboxes();
    const selectedCount = checkboxes.filter((checkbox) => checkbox.checked).length;
    selectAllCheckbox.checked = selectedCount > 0 && selectedCount === checkboxes.length;
    selectAllCheckbox.indeterminate = selectedCount > 0 && selectedCount < checkboxes.length;
    selectAllCheckbox.disabled = checkboxes.length === 0;
    completeSelectedButton.disabled = selectedCount === 0;
  };

  const renderPage = (focusPageNumber = false) => {
    const pageSize = Number(pageSizeSelect?.value || 25);
    const pageCount = Math.max(1, Math.ceil(filteredRows.length / pageSize));
    currentPage = Math.min(Math.max(1, currentPage), pageCount);
    const start = (currentPage - 1) * pageSize;
    const pageRows = filteredRows.slice(start, start + pageSize);
    allRows.forEach((row) => { row.style.display = 'none'; });
    pageRows.forEach((row) => {
      row.style.display = '';
      tbody.appendChild(row);
    });

    const hasResults = pageRows.length > 0;
    noFilterResultsNotice?.classList.toggle('d-none', hasResults || allRows.length === 0);
    document.getElementById('emptyOverdueNotice')?.classList.toggle('d-none', allRows.length > 0);
    table.style.display = hasResults ? '' : 'none';
    if (paginationInfo) {
      paginationInfo.textContent = hasResults
        ? `Showing ${start + 1} - ${start + pageRows.length} of ${filteredRows.length} overdue tasks`
        : 'Showing 0 overdue tasks';
    }
    const firstPage = Math.max(1, Math.min(currentPage - 2, pageCount - 4));
    const lastPage = Math.min(firstPage + 4, pageCount);
    pageNumbers.replaceChildren();
    for (let page = firstPage; page <= lastPage; page += 1) {
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'btn-pagination-page';
      button.textContent = String(page);
      button.setAttribute('aria-label', `Page ${page}`);
      if (page === currentPage) {
        button.classList.add('active');
        button.setAttribute('aria-current', 'page');
      }
      button.addEventListener('click', () => {
        currentPage = page;
        renderPage(true);
      });
      pageNumbers.appendChild(button);
      if (focusPageNumber && page === currentPage) button.focus();
    }
    if (previousPageButton) previousPageButton.disabled = currentPage === 1;
    if (nextPageButton) nextPageButton.disabled = currentPage === pageCount;
    rowCheckboxes.forEach((checkbox) => { checkbox.checked = false; });
    updateSelection();
  };

  pageSizeControl?.classList.replace('d-none', 'd-flex');
  pageSizeSelect?.addEventListener('change', () => {
    currentPage = 1;
    renderPage();
  });
  previousPageButton?.addEventListener('click', () => {
    currentPage -= 1;
    renderPage();
  });
  nextPageButton?.addEventListener('click', () => {
    currentPage += 1;
    renderPage();
  });

  const applyFiltersAndSort = () => {
    if (!table) return;
    const selectedCat = categorySelect ? categorySelect.value.trim().toLowerCase() : '';
    const selectedDelay = delaySelect ? parseInt(delaySelect.value, 10) : NaN;
    const selectedSort = sortSelect ? sortSelect.value : 'delay-desc';
    const hasFilters = activePriority !== 'ALL' || Boolean(selectedCat) || !isNaN(selectedDelay);
    resetFiltersBtn?.classList.toggle('d-none', !hasFilters);

    // 1. Filter rows
    filteredRows = allRows.filter((row) => {
      const rowPriority = (row.dataset.priority || '').toUpperCase();
      const rowCat = (row.dataset.category || '').toLowerCase();
      const rowDays = parseInt(row.dataset.daysOverdue || '0', 10);

      // Priority filter (from pill tab or dropdown)
      if (activePriority !== 'ALL' && rowPriority !== activePriority) {
        return false;
      }

      // Category filter
      if (selectedCat && rowCat !== selectedCat) {
        return false;
      }

      // Delay filter
      if (!isNaN(selectedDelay) && rowDays <= selectedDelay) {
        return false;
      }

      return true;
    });

    // 2. Sort visible rows
    filteredRows.sort((a, b) => {
      const aDays = parseInt(a.dataset.daysOverdue || '0', 10);
      const bDays = parseInt(b.dataset.daysOverdue || '0', 10);
      const aDate = new Date(a.dataset.deadline || 0).getTime();
      const bDate = new Date(b.dataset.deadline || 0).getTime();
      const aPri = priorityWeights[(a.dataset.priority || '').toUpperCase()] || 0;
      const bPri = priorityWeights[(b.dataset.priority || '').toUpperCase()] || 0;

      if (selectedSort === 'delay-asc') {
        return aDays - bDays;
      } else if (selectedSort === 'date-asc') {
        return aDate - bDate;
      } else if (selectedSort === 'priority-desc') {
        return bPri - aPri || bDays - aDays;
      } else {
        // delay-desc (default)
        return bDays - aDays;
      }
    });

    currentPage = 1;
    renderPage();
  };

  // Pill tab click handler
  pillTabs.forEach((tab) => {
    tab.addEventListener('click', () => {
      pillTabs.forEach((t) => {
        t.classList.remove('active');
        t.setAttribute('aria-pressed', 'false');
      });
      tab.classList.add('active');
      tab.setAttribute('aria-pressed', 'true');

      activePriority = tab.dataset.priorityFilter || 'ALL';
      if (prioritySelect) {
        prioritySelect.value = activePriority === 'ALL' ? '' : activePriority;
      }

      applyFiltersAndSort();
    });
  });

  // Priority select dropdown change handler
  if (prioritySelect) {
    prioritySelect.addEventListener('change', () => {
      const val = prioritySelect.value;
      activePriority = val ? val.toUpperCase() : 'ALL';

      pillTabs.forEach((tab) => {
        const matches = (tab.dataset.priorityFilter || 'ALL') === activePriority;
        tab.classList.toggle('active', matches);
        tab.setAttribute('aria-pressed', String(matches));
      });

      applyFiltersAndSort();
    });
  }

  // Category select change handler
  if (categorySelect) {
    categorySelect.addEventListener('change', applyFiltersAndSort);
  }

  // Delay select change handler
  if (delaySelect) {
    delaySelect.addEventListener('change', applyFiltersAndSort);
  }

  // Sort select change handler
  if (sortSelect) {
    sortSelect.addEventListener('change', applyFiltersAndSort);
  }

  // Reset filters handler
  const resetFilters = () => {
    activePriority = 'ALL';
    pillTabs.forEach((tab) => {
      const isAll = (tab.dataset.priorityFilter || 'ALL') === 'ALL';
      tab.classList.toggle('active', isAll);
      tab.setAttribute('aria-pressed', String(isAll));
    });

    if (categorySelect) categorySelect.value = '';
    if (prioritySelect) prioritySelect.value = '';
    if (delaySelect) delaySelect.value = '';
    if (sortSelect) sortSelect.value = 'delay-desc';

    applyFiltersAndSort();
  };

  if (resetFiltersBtn) {
    resetFiltersBtn.addEventListener('click', resetFilters);
  }
  if (clearSearchFiltersBtn) {
    clearSearchFiltersBtn.addEventListener('click', resetFilters);
  }

  // Apply initial overdue filters and sort
  applyFiltersAndSort();

  const completeTasks = async (forms) => {
    const rows = forms.map((form) => form.closest('tr'));
    const body = new URLSearchParams();
    const csrf = new FormData(forms[0]).get('_csrf');
    if (csrf) body.set('_csrf', csrf);
    rows.forEach((row) => body.append('ids', row.dataset.taskId));

    const response = await fetch(completeSelectedButton.dataset.url, {
      method: 'POST',
      headers: { Accept: 'application/json' },
      body
    });
    if (!response.ok || !(await response.json()).success) {
      throw new Error('Status update failed');
    }

    const completed = new Set(rows);
    rows.forEach((row) => row.remove());
    allRows = allRows.filter((row) => !completed.has(row));
    filteredRows = filteredRows.filter((row) => !completed.has(row));

    const counts = { ALL: allRows.length, HIGH: 0, MEDIUM: 0, LOW: 0 };
    let totalDelay = 0;
    let oldestDelay = 0;
    let oldestDate = '';
    allRows.forEach((row) => {
      counts[row.dataset.priority]++;
      const days = Number(row.dataset.daysOverdue);
      totalDelay += days;
      if (days > oldestDelay) {
        oldestDelay = days;
        oldestDate = row.querySelector('.date-cell-inline span').textContent.trim();
      }
    });
    pillTabs.forEach((tab) => {
      tab.querySelector('.pill-badge').textContent = `(${counts[tab.dataset.priorityFilter]})`;
    });
    document.getElementById('overdueTotal').textContent = counts.ALL;
    document.getElementById('overdueHigh').textContent = counts.HIGH;
    document.getElementById('overdueOldest').textContent = `${oldestDelay} ${oldestDelay === 1 ? 'day' : 'days'}`;
    document.getElementById('overdueOldestSince').textContent = oldestDate ? `Since ${oldestDate}` : 'No overdue tasks';
    document.getElementById('overdueAverage').textContent = `${(counts.ALL ? totalDelay / counts.ALL : 0).toFixed(1)} days`;
    window.syncGlobalTimer?.();
    renderPage();
  };

  let confirmationOpen = false;

  const confirmCompletion = async (forms) => {
    if (confirmationOpen || forms.length === 0) return;
    confirmationOpen = true;
    try {
      const message = forms.length === 1
        ? 'Mark this task as completed? Any active timer will be stopped.'
        : `Mark ${forms.length} tasks as completed? Any active timers will be stopped.`;
      const confirmed = window.focusConfirm
        ? await window.focusConfirm({
            title: 'Complete tasks',
            message,
            proceedLabel: 'Mark complete',
            isDestructive: false
          })
        : window.confirm(message);
      if (!confirmed) return;

      await completeTasks(forms);
      window.showToast?.(forms.length === 1 ? 'Task marked as completed.' : `${forms.length} tasks marked as completed.`, 'success');
    } catch (error) {
      console.error('Overdue status update error:', error);
      window.showToast?.('Could not complete the selected tasks. Refresh the list and try again.', 'error');
    } finally {
      confirmationOpen = false;
    }
  };

  rowCheckboxes.forEach((checkbox) => checkbox.addEventListener('change', updateSelection));

  selectAllCheckbox?.addEventListener('change', () => {
    visibleCheckboxes().forEach((checkbox) => {
      checkbox.checked = selectAllCheckbox.checked;
    });
    updateSelection();
  });

  completeSelectedButton?.addEventListener('click', () => {
    const forms = visibleCheckboxes().filter((checkbox) => checkbox.checked)
      .map((checkbox) => checkbox.closest('tr').querySelector('[data-overdue-completion]'));
    confirmCompletion(forms);
  });

  // Export CSV handler
  if (exportCsvBtn) {
    exportCsvBtn.addEventListener('click', () => {
      if (filteredRows.length === 0) {
        if (window.showToast) {
          window.showToast('No overdue tasks to export.', 'error');
        } else {
          alert('No overdue tasks to export.');
        }
        return;
      }

      let csv = 'Task,Category,Priority,Due Date,Days Overdue\n';
      filteredRows.forEach((row) => {
        const title = (row.querySelector('.task-title-link')?.textContent || '').replace(/"/g, '""');
        const cat = (row.querySelector('.category-name-text')?.textContent || '').replace(/"/g, '""');
        const pri = (row.querySelector('.priority-pill')?.textContent || '').trim();
        const date = (row.querySelector('.date-cell-inline span')?.textContent || '').trim();
        const days = (row.querySelector('.overdue-delay-badge')?.textContent || '').trim();

        csv += `"${title}","${cat}","${pri}","${date}","${days}"\n`;
      });

      const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' });
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.setAttribute('href', url);
      link.setAttribute('download', `overdue-tasks-${new Date(Date.now() - new Date().getTimezoneOffset() * 60000).toISOString().slice(0, 10)}.csv`);
      document.body.appendChild(link);
      link.click();
      document.body.removeChild(link);
      URL.revokeObjectURL(url);
    });
  }

  tbody?.querySelectorAll('[data-overdue-completion]').forEach((form) => {
    form.addEventListener('submit', (event) => {
      event.preventDefault();
      confirmCompletion([form]);
    });
  });
})();
