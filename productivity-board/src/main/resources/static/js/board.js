(() => {
  const board = document.querySelector('.kanban');
  if (!board) return;

  const formatTimerDigits = (secs) => {
    const s = Math.max(0, Math.floor(secs));
    const hours = Math.floor(s / 3600);
    const minutes = Math.floor((s % 3600) / 60);
    const seconds = s % 60;
    const pad = (n) => String(n).padStart(2, '0');
    return `${pad(hours)}:${pad(minutes)}:${pad(seconds)}`;
  };

  const formatCompactTimer = (secs) => {
    const s = Math.max(0, Math.floor(secs));
    if (s <= 0) return '0m';
    const hours = Math.floor(s / 3600);
    const minutes = Math.floor((s % 3600) / 60);
    if (hours > 0) return `${hours}h ${minutes}m`;
    if (minutes > 0) return `${minutes}m`;
    return `${s}s`;
  };

  let nextDayRefresh = 0;

  async function refreshTimerDay(now) {
    if (now < nextDayRefresh) return;
    nextDayRefresh = now + 10000;
    try {
      const response = await fetch('/tasks/timer/active?includeDayTotals=true&includePaused=true', { cache: 'no-store' });
      if (!response.ok) return;
      const data = await response.json();
      if (!data.hasActive) return;
      const active = new Map(data.activeTasks.map(task => [String(task.taskId), task]));
      document.querySelectorAll('.board-active-timer-body').forEach(item => {
        const task = active.get(item.dataset.activeTaskId);
        item.dataset.timerDayStart = data.timerDayStart;
        item.dataset.timerNextDayStart = data.timerNextDayStart;
        item.dataset.todayBaseSeconds = task?.todayBaseSeconds ?? 0;
      });
    } catch {
      // Continue counting from midnight while waiting for the server.
    }
  }

  // Live ticking for all active running timers on the board (cards + active timer header section)
  const updateBoardTimers = () => {
    const now = Date.now();

    // 1. Update all task cards that have a running timer
    document.querySelectorAll('.task-card[data-timer-status="RUNNING"]').forEach((card) => {
      const startedStr = card.dataset.timerStarted;
      if (!startedStr) return;
      const startedTime = Number(startedStr);
      const accumulated = parseInt(card.dataset.timerAccumulated || '0', 10);
      const elapsed = accumulated + Math.max(0, Math.floor((now - startedTime) / 1000));

      const digitsEl = card.querySelector('.board-card-timer-digits');
      if (digitsEl) digitsEl.textContent = formatTimerDigits(elapsed);

      const clockText = card.querySelector('.task-meta-time span');
      if (clockText) clockText.textContent = formatCompactTimer(parseInt(card.dataset.totalSeconds || '0', 10) + elapsed);
    });

    let combinedSeconds = 0;
    document.querySelectorAll('.board-active-timer-body').forEach((item) => {
      const startedStr = item.dataset.timerStarted;
      if (!startedStr) {
        combinedSeconds += Number(item.dataset.sessionSeconds || 0);
        return;
      }
      const startedTime = Number(startedStr);
      const accumulated = parseInt(item.dataset.timerAccumulated || '0', 10);
      const nextDay = Number(item.dataset.timerNextDayStart);
      const crossedMidnight = nextDay > 0 && now >= nextDay;
      const dayStart = crossedMidnight ? nextDay : Number(item.dataset.timerDayStart);
      const baseToday = crossedMidnight ? 0 : Number(item.dataset.todayBaseSeconds);
      if (crossedMidnight) refreshTimerDay(now);
      const diff = Math.max(0, Math.floor((now - startedTime) / 1000));

      const sessionSeconds = accumulated + diff;
      combinedSeconds += sessionSeconds;
      const sessionEl = item.querySelector('[data-board-session]');
      if (sessionEl) sessionEl.textContent = formatTimerDigits(sessionSeconds);
      const todayEl = item.querySelector('[data-board-today]');
      const beforeToday = Math.max(0, Math.floor((dayStart - startedTime) / 1000));
      if (todayEl) todayEl.textContent = formatTimerDigits(baseToday + Math.max(0, diff - beforeToday));
    });
    const combined = document.querySelector('[data-board-combined]');
    if (combined) combined.textContent = formatTimerDigits(combinedSeconds);
  };

  setInterval(updateBoardTimers, 1000);
  updateBoardTimers();

  const dateNav = document.querySelector('.date-strip-nav');
  const dateForm = document.querySelector('.date-strip-picker');
  const categoryForm = document.querySelector('.category-filter-form');
  const jumpCounts = new Map([...document.querySelectorAll('[data-board-jump-count]')]
    .map(count => [count.dataset.boardJumpCount, count]));
  let boardNavController = null;

  const navigateBoard = async (targetUrl, push = true) => {
    if (!targetUrl) return;
    boardNavController?.abort();
    const controller = new AbortController();
    boardNavController = controller;
    board.setAttribute('aria-busy', 'true');
    try {
      const response = await fetch(targetUrl, {
        signal: controller.signal,
        headers: { 'Accept': 'text/html', 'X-Requested-With': 'XMLHttpRequest' },
        cache: 'no-store'
      });
      const resolvedUrl = response.url || targetUrl;
      if (!response.ok || new URL(resolvedUrl, window.location.origin).pathname !== '/board') {
        window.location.assign(targetUrl);
        return;
      }
      const html = await response.text();
      if (controller.signal.aborted) return;

      const page = new DOMParser().parseFromString(html, 'text/html');
      const nextKanban = page.querySelector('.kanban');
      const nextDateNav = page.querySelector('.date-strip-nav');
      if (!nextKanban || !nextDateNav) {
        window.location.assign(resolvedUrl);
        return;
      }

      if (push && resolvedUrl !== window.location.href) {
        window.history.pushState(null, '', resolvedUrl);
      }

      cleanupDrag();
      board.querySelectorAll('.dropdown [data-bs-toggle="dropdown"][aria-expanded="true"]').forEach((toggle) => {
        bootstrap.Dropdown.getInstance(toggle)?.hide();
      });
      boardUpdatePending = false;

      if (page.title) document.title = page.title;
      board.dataset.date = nextKanban.dataset.date || '';
      board.dataset.pastBoard = nextKanban.dataset.pastBoard || 'false';

      columns.forEach((col) => {
        const status = col.dataset.status;
        const nextCol = nextKanban.querySelector(`.kanban-column[data-status="${status}"]`);
        if (!nextCol) return;
        const badge = col.querySelector('.col-count-badge, .count-badge');
        const nextBadge = nextCol.querySelector('.col-count-badge, .count-badge');
        if (badge && nextBadge) {
          badge.textContent = nextBadge.textContent;
          const jumpCount = jumpCounts.get(status);
          if (jumpCount) jumpCount.textContent = nextBadge.textContent;
        }

        const list = col.querySelector('.kanban-list');
        const nextList = nextCol.querySelector('.kanban-list');
        if (list && nextList) {
          list.replaceChildren(...Array.from(nextList.childNodes, (node) => document.importNode(node, true)));
        }

        const addLink = col.querySelector('.board-add-task');
        const nextAddLink = nextCol.querySelector('.board-add-task');
        if (addLink && nextAddLink) {
          addLink.setAttribute('href', nextAddLink.getAttribute('href') || '#');
        }
      });

      if (dateNav) {
        for (const label of ['Previous day', 'Next day']) {
          const currentLink = dateNav.querySelector(`.date-strip-btn[aria-label="${label}"]`);
          const nextLink = nextDateNav.querySelector(`.date-strip-btn[aria-label="${label}"]`);
          if (currentLink && nextLink) {
            currentLink.setAttribute('href', nextLink.getAttribute('href') || '#');
          }
        }

        const nextDateForm = nextDateNav.querySelector('.date-strip-picker');
        if (dateForm && nextDateForm) {
          const currentBtnText = dateForm.querySelector('.date-strip-current span');
          const nextBtnText = nextDateForm.querySelector('.date-strip-current span');
          if (currentBtnText && nextBtnText) currentBtnText.textContent = nextBtnText.textContent;

          const currentInput = dateForm.querySelector('.date-strip-input');
          const nextInput = nextDateForm.querySelector('.date-strip-input');
          if (currentInput && nextInput) {
            currentInput.value = nextInput.value;
            currentInput.defaultValue = nextInput.value;
          }

          const currentCat = dateForm.querySelector('input[name="category"]');
          const nextCat = nextDateForm.querySelector('input[name="category"]');
          if (nextCat) {
            if (currentCat) {
              currentCat.value = nextCat.value;
            } else {
              dateForm.prepend(document.importNode(nextCat, true));
            }
          } else {
            currentCat?.remove();
          }
        }

        const currentToday = dateNav.querySelector('.date-strip-today');
        const nextToday = nextDateNav.querySelector('.date-strip-today');
        if (nextToday) {
          if (currentToday) {
            currentToday.setAttribute('href', nextToday.getAttribute('href') || '/board');
          } else {
            dateNav.appendChild(document.importNode(nextToday, true));
          }
        } else if (currentToday) {
          const hadFocus = currentToday === document.activeElement;
          currentToday.remove();
          if (hadFocus) dateForm?.querySelector('.date-strip-current')?.focus();
        }
      }

      const nextCatForm = page.querySelector('.category-filter-form');
      if (categoryForm && nextCatForm) {
        const catDate = categoryForm.querySelector('input[name="date"]');
        const nextCatDate = nextCatForm.querySelector('input[name="date"]');
        if (catDate && nextCatDate) catDate.value = nextCatDate.value;

        const catSelect = categoryForm.querySelector('select[name="category"]');
        const nextCatSelect = nextCatForm.querySelector('select[name="category"]');
        if (catSelect && nextCatSelect) catSelect.value = nextCatSelect.value;
      }

      const candidateDropdown = document.getElementById('boardTimerCandidateDropdown');
      const nextCandidateDropdown = page.getElementById('boardTimerCandidateDropdown');
      const candidateMenu = document.getElementById('boardTimerCandidateMenu');
      const nextCandidateMenu = page.getElementById('boardTimerCandidateMenu');
      if (candidateDropdown && nextCandidateDropdown) {
        candidateDropdown.querySelector('button').disabled = nextCandidateDropdown.querySelector('button').disabled;
      }
      if (candidateMenu && nextCandidateMenu) {
        candidateMenu.replaceChildren(...Array.from(nextCandidateMenu.childNodes, (node) => document.importNode(node, true)));
        filterTimerOptions();
      }

      updateBoardTimers();
    } catch (err) {
      if (err?.name === 'AbortError') return;
      window.location.assign(targetUrl);
    } finally {
      if (boardNavController === controller) {
        board.removeAttribute('aria-busy');
      }
    }
  };

  document.querySelector('.board-status-jumps')?.addEventListener('click', (event) => {
    const link = event.target.closest('a');
    if (!link || event.defaultPrevented || event.button !== 0
        || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
    const heading = document.getElementById(link.hash.slice(1));
    if (!heading) return;
    event.preventDefault();
    heading.focus({ preventScroll: true });
    heading.scrollIntoView({ block: 'start' });
  });

  dateNav?.addEventListener('click', (event) => {
    const link = event.target.closest('a.date-strip-btn, a.date-strip-today');
    if (!link || event.defaultPrevented || event.button !== 0
        || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    navigateBoard(link.href, true);
  });

  if (dateForm) {
    const dateInput = dateForm.querySelector('.date-strip-input');
    dateInput?.addEventListener('change', () => {
      if (dateInput.value && dateInput.value !== dateInput.defaultValue) {
        dateForm.requestSubmit ? dateForm.requestSubmit() : navigateBoard(`${dateForm.action}?date=${encodeURIComponent(dateInput.value)}`, true);
      }
    });
    dateForm.addEventListener('submit', (event) => {
      event.preventDefault();
      const url = new URL(dateForm.action, window.location.origin);
      url.search = new URLSearchParams(new FormData(dateForm)).toString();
      navigateBoard(url.toString(), true);
    });
  }

  categoryForm?.addEventListener('submit', (event) => {
    event.preventDefault();
    const url = new URL(categoryForm.action, window.location.origin);
    const params = new URLSearchParams(new FormData(categoryForm));
    if (!params.get('category')) params.delete('category');
    url.search = params.toString();
    navigateBoard(url.toString(), true);
  });

  window.addEventListener('popstate', () => {
    if (window.location.pathname === '/board') {
      navigateBoard(window.location.href, false);
    }
  });

  const clearActiveTimer = (card, status, serverData = null) => {
    if (!card) return;
    if (serverData && serverData.timerStatus) {
      syncCardTimerState(card, serverData);
      syncBoardActiveTimers();
      return;
    }
    if (status === 'IN_PROGRESS') {
      syncBoardCandidates();
      return;
    }
    const previousTimerStatus = card.dataset.timerStatus;
    if (status === 'YET_TO_START') {
      if (previousTimerStatus === 'RUNNING') {
        const startedTime = Number(card.dataset.timerStarted || '0');
        const accumulated = parseInt(card.dataset.timerAccumulated || '0', 10);
        const diff = startedTime ? Math.max(0, Math.floor((Date.now() - startedTime) / 1000)) : 0;
        syncCardTimerState(card, {
          timerStatus: 'PAUSED',
          timerStartedAtMillis: null,
          timerAccumulatedSeconds: accumulated + diff,
          totalTimeSpentSeconds: parseInt(card.dataset.totalSeconds || '0', 10)
        });
      }
      syncBoardActiveTimers();
      return;
    }
    syncCardTimerState(card, {
      timerStatus: 'STOPPED',
      timerStartedAtMillis: null,
      timerAccumulatedSeconds: 0,
      totalTimeSpentSeconds: parseInt(card.dataset.totalSeconds || '0', 10)
    });
    syncBoardActiveTimers();
  };

  const syncCardTimerState = (card, data) => {
    if (!card || !data || board.dataset.pastBoard === 'true') return;
    const timerStatus = data.timerStatus || 'STOPPED';
    const accumulated = Number(data.timerAccumulatedSeconds || 0);
    const totalSeconds = Number(data.totalTimeSpentSeconds ?? card.dataset.totalSeconds ?? 0);

    card.dataset.timerStatus = timerStatus;
    card.dataset.timerStarted = data.timerStartedAtMillis ?? '';
    card.dataset.timerAccumulated = String(accumulated);
    card.dataset.totalSeconds = String(totalSeconds);
    card.dataset.timerRunning = timerStatus === 'RUNNING' ? 'true' : 'false';

    card.classList.toggle('task-card-timer-active', timerStatus === 'RUNNING');
    const badgeRunning = card.querySelector('.board-timer-badge-running');
    const badgePaused = card.querySelector('.board-timer-badge-paused');
    if (badgeRunning) badgeRunning.style.display = timerStatus === 'RUNNING' ? '' : 'none';
    if (badgePaused) badgePaused.style.display = timerStatus === 'PAUSED' ? '' : 'none';

    const metaTime = card.querySelector('.task-meta-time');
    if (metaTime) {
      const timeSpent = timerStatus === 'PAUSED' ? totalSeconds + accumulated : totalSeconds;
      metaTime.title = `Time spent: ${formatTimerDigits(timeSpent)}`;
      metaTime.setAttribute('aria-label', metaTime.title);
      metaTime.classList.toggle('timer-active-badge', timerStatus === 'RUNNING');
      const metaSpan = metaTime.querySelector('span');
      if (metaSpan) {
        if (timerStatus === 'PAUSED') {
          metaSpan.textContent = formatCompactTimer(totalSeconds + accumulated);
        } else if (timerStatus === 'STOPPED') {
          metaSpan.textContent = data.formattedCompactTime || formatCompactTimer(totalSeconds);
        }
      }
    }

    const startForm = card.querySelector('.card-timer-start-form');
    if (startForm) {
      const timerButton = startForm.querySelector('button');
      startForm.hidden = timerStatus === 'RUNNING';
      timerButton.disabled = startForm.hidden;
      timerButton.title = timerButton.disabled ? 'Timer is running'
        : timerStatus === 'PAUSED' ? 'Resume timer' : 'Start timer';
      const label = timerButton.querySelector('.card-timer-label');
      if (label) label.textContent = timerStatus === 'PAUSED' ? 'Resume' : 'Timer';
    }

    const pauseForm = card.querySelector('.card-timer-pause-form');
    if (pauseForm) {
      const pauseButton = pauseForm.querySelector('button');
      pauseForm.hidden = timerStatus !== 'RUNNING';
      pauseButton.disabled = pauseForm.hidden;
    }
  };

  const timerSearch = document.getElementById('boardTimerSearch');
  const timerOptions = document.getElementById('boardTimerCandidateMenu');
  const filterTimerOptions = () => {
    const query = timerSearch.value.trim().toLocaleLowerCase();
    let matches = 0;
    for (const option of timerOptions.children) {
      option.hidden = !option.textContent.toLocaleLowerCase().includes(query);
      if (!option.hidden) matches++;
    }
    document.getElementById('boardTimerNoMatches').hidden = matches > 0;
  };
  timerSearch.addEventListener('input', filterTimerOptions);
  document.getElementById('boardTimerCandidateDropdown').addEventListener('shown.bs.dropdown', () => {
    timerSearch.value = '';
    filterTimerOptions();
    timerSearch.focus();
  });
  timerSearch.addEventListener('keydown', event => {
    if (event.key !== 'ArrowDown' && event.key !== 'Enter') return;
    event.preventDefault();
    const first = timerOptions.querySelector('li:not([hidden]) button');
    if (event.key === 'Enter') first?.click();
    else first?.focus();
  });

  const syncBoardCandidates = () => {
    const dropdown = document.getElementById('boardTimerCandidateDropdown');
    const menu = document.getElementById('boardTimerCandidateMenu');
    if (!dropdown || !menu) return;

    const csrf = document.querySelector('meta[name="_csrf"]')?.content || '';
    const candidates = board.dataset.pastBoard === 'true' ? [] : Array.from(board.querySelectorAll('.task-card[data-task-status="IN_PROGRESS"]'))
      .filter(card => card.dataset.timerStatus !== 'RUNNING' && card.dataset.timerStatus !== 'PAUSED');

    menu.replaceChildren();
    candidates.forEach((card) => {
      const taskId = card.dataset.taskId;
      const taskName = card.querySelector('.task-card-title a')?.textContent.trim() || `Task #${taskId}`;
      const li = document.createElement('li');
      li.dataset.candidateTaskId = taskId;

      const form = document.createElement('form');
      form.method = 'post';
      form.action = `/tasks/${taskId}/timer/start`;
      form.className = 'board-timer-quick-start-form';
      form.dataset.timerStatus = card.dataset.timerStatus || 'STOPPED';

      const csrfInput = document.createElement('input');
      csrfInput.type = 'hidden';
      csrfInput.name = '_csrf';
      csrfInput.value = csrf;

      const btn = document.createElement('button');
      btn.type = 'submit';
      btn.className = 'dropdown-item text-wrap';
      btn.textContent = taskName;

      form.append(csrfInput, btn);
      li.append(form);
      menu.append(li);
    });

    filterTimerOptions();
    dropdown.querySelector('button').disabled = candidates.length === 0;
  };

  const syncBoardActiveTimers = async () => {
    syncBoardCandidates();
    const section = document.getElementById('boardActiveTimerSection');
    const container = document.getElementById('boardActiveTimersContainer');
    const emptyMsg = document.getElementById('boardTimerEmptyMsg');
    const template = document.getElementById('boardActiveTimerTemplate');
    if (!section || !container || !emptyMsg || !template) {
      window.syncGlobalTimer?.();
      return;
    }

    try {
      const response = await fetch('/tasks/timer/active?includeDayTotals=true&includePaused=true', { cache: 'no-store' });
      if (!response.ok) return;
      const data = await response.json();
      const activeTasks = data.hasActive && Array.isArray(data.activeTasks) ? data.activeTasks : [];

      section.dataset.activeCount = String(activeTasks.length);
      section.querySelector('.board-timer-total').hidden = activeTasks.length === 0;
      const titleEl = document.getElementById('boardTimerTitle');
      if (titleEl) titleEl.textContent = `Active timers (${activeTasks.length})`;

      container.replaceChildren();
      activeTasks.forEach((task) => {
        const node = template.content.firstElementChild.cloneNode(true);
        const isPaused = task.timerStatus === 'PAUSED';
        node.dataset.activeTaskId = String(task.taskId);
        node.dataset.timerStatus = task.timerStatus || 'RUNNING';
        node.classList.toggle('is-paused', isPaused);
        node.dataset.sessionSeconds = String(task.activeSessionSeconds || 0);
        node.dataset.todayBaseSeconds = String(task.todayBaseSeconds || 0);
        node.dataset.timerDayStart = String(data.timerDayStart || '');
        node.dataset.timerNextDayStart = String(data.timerNextDayStart || '');
        node.dataset.timerStarted = task.timerStartedAtMillis ?? '';
        node.dataset.timerAccumulated = String(task.timerAccumulatedSeconds || 0);

        const taskLink = node.querySelector('.board-timer-task-name');
        if (taskLink) {
          taskLink.href = `/tasks/${task.taskId}`;
          taskLink.textContent = task.taskName || `Task #${task.taskId}`;
        }
        const catPill = node.querySelector('[data-board-timer-category]');
        if (catPill) catPill.textContent = task.categoryName || '';
        const prioPill = node.querySelector('[data-board-timer-priority]');
        if (prioPill) {
          prioPill.className = `priority-pill priority-${task.priority || 'MEDIUM'}`;
          prioPill.textContent = task.priorityLabel || 'Medium';
        }
        const statusBadge = node.querySelector('[data-board-timer-status-badge]');
        if (statusBadge) {
          statusBadge.classList.toggle('is-paused', isPaused);
          statusBadge.textContent = isPaused ? 'Paused' : 'Working on';
        }
        const sessionEl = node.querySelector('[data-board-session]');
        if (sessionEl) sessionEl.textContent = formatTimerDigits(task.activeSessionSeconds || 0);
        const startedRow = node.querySelector('[data-board-timer-started-row]');
        const startedLabel = node.querySelector('[data-board-timer-started-label]');
        if (startedRow && startedLabel) {
          startedRow.hidden = !task.startedTimeLabel;
          startedLabel.textContent = task.startedTimeLabel || '';
        }
        const todayEl = node.querySelector('[data-board-today]');
        if (todayEl) todayEl.textContent = formatTimerDigits(task.todayBaseSeconds || 0);
        const resumeForm = node.querySelector('[data-board-timer-resume-form]');
        if (resumeForm) {
          resumeForm.action = `/tasks/${task.taskId}/timer/start`;
          resumeForm.dataset.timerStatus = task.timerStatus || 'PAUSED';
          resumeForm.hidden = !isPaused;
          const resumeBtn = resumeForm.querySelector('button');
          if (resumeBtn) resumeBtn.disabled = !isPaused;
        }
        const pauseForm = node.querySelector('[data-board-timer-pause-form]');
        if (pauseForm) {
          pauseForm.action = `/tasks/${task.taskId}/timer/pause`;
          pauseForm.hidden = isPaused;
          const pauseBtn = pauseForm.querySelector('button');
          if (pauseBtn) pauseBtn.disabled = isPaused;
        }
        const stopForm = node.querySelector('[data-board-timer-stop-form]');
        if (stopForm) {
          stopForm.action = `/tasks/${task.taskId}/timer/stop`;
          stopForm.dataset.sessionNote = task.timerSessionNote || '';
        }

        container.appendChild(node);
      });

      container.hidden = activeTasks.length === 0;
      emptyMsg.hidden = activeTasks.length > 0;
      updateBoardTimers();
    } finally {
      window.syncGlobalTimer?.();
    }
  };
  window.syncBoardActiveTimers = syncBoardActiveTimers;
  document.addEventListener('focus:timer-updated', (event) => {
    const data = event.detail;
    if (!data?.taskId) return;
    const card = board.querySelector(`.task-card[data-task-id="${data.taskId}"]`);
    if (card) syncCardTimerState(card, data);
    syncBoardActiveTimers();
  });

  const columns = board.querySelectorAll('.kanban-column');
  const boardColumnOrder = ['YET_TO_START', 'IN_PROGRESS', 'COMPLETED'];
  const boardColumn = (status) => status === 'BLOCKED' ? 'COMPLETED' : status;
  const csrfToken = document.querySelector('meta[name="_csrf"]')?.content;

  const cardMovements = new WeakMap();
  const reducedBoardMotion = window.matchMedia('(prefers-reduced-motion: reduce)');

  const captureCardPositions = (...lists) => {
    const positions = new Map();
    if (reducedBoardMotion.matches || !Element.prototype.animate) return positions;
    new Set(lists).forEach((list) => {
      list?.querySelectorAll('.task-card').forEach((card) => {
        positions.set(card, card.getBoundingClientRect());
      });
    });
    return positions;
  };

  const animateCardPositions = (positions) => {
    if (!positions.size) return;
    const motion = getComputedStyle(board);
    const duration = Number.parseFloat(motion.getPropertyValue('--motion-normal')) || 200;
    const easing = motion.getPropertyValue('--ease-layout').trim() || 'ease';
    positions.forEach((_, card) => cardMovements.get(card)?.cancel());
    const movements = Array.from(positions, ([card, first]) => {
      const last = card.getBoundingClientRect();
      return { card, x: first.left - last.left, y: first.top - last.top };
    });
    movements.forEach(({ card, x, y }) => {
      if (Math.abs(x) < 1 && Math.abs(y) < 1) return;
      const animation = card.animate(
        [{ translate: `${x}px ${y}px` }, { translate: 'none' }],
        { duration, easing }
      );
      cardMovements.set(card, animation);
    });
  };

  const showToast = (message, type = 'success', options = {}) => {
    if (typeof window.showToast === 'function') {
      return window.showToast(message, type, options);
    }
    let stack = document.querySelector('.flash-stack');
    if (!stack) {
      stack = document.createElement('div');
      stack.className = 'flash-stack';
      stack.setAttribute('aria-live', 'polite');
      document.body.appendChild(stack);
    }
    const alert = document.createElement('div');
    alert.className = `alert alert-${type === 'error' ? 'danger' : 'success'} alert-dismissible fade show`;
    alert.setAttribute('role', type === 'error' ? 'alert' : 'status');
    const textSpan = document.createElement('span');
    textSpan.textContent = message;
    const closeButton = document.createElement('button');
    closeButton.type = 'button';
    closeButton.className = 'btn-close';
    closeButton.setAttribute('data-bs-dismiss', 'alert');
    closeButton.setAttribute('aria-label', 'Dismiss');
    alert.append(textSpan, closeButton);
    stack.appendChild(alert);
    setTimeout(() => {
      alert.classList.remove('show');
      setTimeout(() => alert.remove(), 250);
    }, 3500);
  };

  const updateBoardCounts = () => {
    columns.forEach((col) => {
      const list = col.querySelector('.kanban-list');
      const badge = col.querySelector('.col-count-badge, .count-badge');
      const cards = list ? list.querySelectorAll('.task-card') : [];
      if (badge) badge.textContent = String(cards.length);
      const jumpCount = jumpCounts.get(col.dataset.status);
      if (jumpCount) jumpCount.textContent = String(cards.length);

      let emptyEl = list ? list.querySelector('.empty-column') : null;
      if (cards.length === 0) {
        if (!emptyEl && list) {
          emptyEl = document.createElement('div');
          emptyEl.className = 'empty-column';
          emptyEl.textContent = 'No tasks in this status.';
          list.appendChild(emptyEl);
        } else if (emptyEl) {
          emptyEl.style.display = '';
        }
      } else if (emptyEl) {
        emptyEl.style.display = 'none';
      }
    });

    updateBoardHeaderStats();
  };

  const updateBoardHeaderStats = () => {
    if (!document.querySelector('.board-stats-card')) return;
    let total = 0;
    let completed = 0;
    columns.forEach((col) => {
      const status = col.dataset.status;
      const count = col.querySelectorAll('.task-card').length;
      total += count;
      if (status === 'COMPLETED') {
        completed += col.querySelectorAll('.task-card[data-task-status="COMPLETED"]').length;
      }
    });

    const totalValEl = document.querySelector('.board-stat-item:nth-child(1) .board-stat-value');
    if (totalValEl) totalValEl.textContent = String(total);

    const compValEl = document.querySelector('.board-stat-item:nth-child(2) .board-stat-value');
    if (compValEl) compValEl.textContent = String(completed);

    const pct = total === 0 ? 0 : Math.round((completed * 100) / total);
    const donutValEl = document.querySelector('.donut-center-value');
    if (donutValEl) donutValEl.textContent = `${pct}%`;

    const donutSegment = document.querySelector('.donut-segment');
    if (donutSegment) {
      const circum = 138.23;
      donutSegment.style.strokeDashoffset = `${circum - (circum * pct) / 100}`;
    }
  };

  const updateCardStatusDisplay = (card, newStatus) => {
    const canLogProgress = newStatus === 'IN_PROGRESS';
    const actionToggle = card.querySelector('[data-board-action-toggle]');
    if (actionToggle) {
      actionToggle.classList.toggle('btn-action-progress', canLogProgress);
    }
    card.querySelectorAll('[data-board-progress-trigger]').forEach((trigger) => {
      trigger.classList.toggle('open-progress-modal-btn', canLogProgress);
      if (canLogProgress) {
        trigger.setAttribute('role', 'button');
        trigger.tabIndex = 0;
      } else {
        trigger.removeAttribute('role');
        trigger.removeAttribute('tabindex');
      }
    });
    const timerGroup = card.querySelector('.card-timer-btn-group');
    if (timerGroup) timerGroup.hidden = newStatus !== 'IN_PROGRESS';
    const statusTextEl = card.querySelector('.task-card-status-text');
    const progressPctEl = card.querySelector('.task-card-progress-pct');
    const progressBarEl = card.querySelector('.task-progress-bar');

    progressBarEl?.classList.remove('bg-danger');

    if (newStatus === 'COMPLETED') {
      if (statusTextEl) statusTextEl.textContent = 'Completed';
      if (progressPctEl) progressPctEl.textContent = '100% completed';
      if (progressBarEl) {
        progressBarEl.style.width = '100%';
        progressBarEl.classList.remove('bg-progress-blue', 'bg-primary');
        progressBarEl.classList.add('bg-progress-green');
      }
    } else if (newStatus === 'IN_PROGRESS') {
      if (statusTextEl) statusTextEl.textContent = 'In progress';
      if (progressPctEl) progressPctEl.textContent = '50% completed';
      if (progressBarEl) {
        progressBarEl.style.width = '50%';
        progressBarEl.classList.remove('bg-progress-green', 'bg-success');
        progressBarEl.classList.add('bg-progress-blue');
      }
    } else if (newStatus === 'BLOCKED') {
      if (statusTextEl) statusTextEl.textContent = 'Blocked/Closed';
      if (progressPctEl) progressPctEl.textContent = '0% completed';
      if (progressBarEl) {
        progressBarEl.style.width = '0%';
        progressBarEl.classList.remove('bg-progress-green', 'bg-progress-blue', 'bg-success', 'bg-primary');
        progressBarEl.classList.add('bg-danger');
      }
    } else {
      if (statusTextEl) statusTextEl.textContent = 'Yet to start';
      if (progressPctEl) progressPctEl.textContent = '0% completed';
      if (progressBarEl) {
        progressBarEl.style.width = '0%';
        progressBarEl.classList.remove('bg-progress-green', 'bg-progress-blue', 'bg-success', 'bg-primary');
      }
    }
  };

  let dragEndTime = 0;

  let boardUpdatePending = false;

  const placeCard = (card, status, before, after, serverData = null) => {
    const list = board.querySelector(`.kanban-column[data-status="${boardColumn(status)}"] .kanban-list`);
    const anchor = Array.from(list.querySelectorAll('.task-card'))
      .find(sibling => sibling.dataset.taskId === (before || after));
    const positions = captureCardPositions(card.parentElement, list);
    list.insertBefore(card, before ? anchor || null : anchor?.nextElementSibling || null);
    card.dataset.taskStatus = status;
    if (serverData && typeof serverData.rollbackStatuses === 'string') {
      card.dataset.rollbackStatuses = serverData.rollbackStatuses;
    }
    const iteration = card.querySelector('[data-board-iteration]');
    if (iteration && Number.isInteger(serverData?.iteration)) {
      iteration.textContent = `Iteration ${serverData.iteration}`;
    }
    if (serverData && Object.prototype.hasOwnProperty.call(serverData, 'taskDescription')) {
      const nextDesc = (serverData.taskDescription || '').trim();
      let descEl = card.querySelector('.task-card-desc');
      if (nextDesc) {
        if (!descEl) {
          descEl = document.createElement('p');
          descEl.className = 'task-card-desc';
          card.querySelector('.task-card-title')?.after(descEl);
        }
        descEl.textContent = nextDesc;
      } else {
        descEl?.remove();
      }
    }
    updateCardStatusDisplay(card, status);
    clearActiveTimer(card, status, serverData);
    updateBoardCounts();
    animateCardPositions(positions);
  };

  const addBoardPosition = (body, before, after) => {
    body.set('date', board.dataset.date);
    if (before) body.set('before', before);
    else if (after) body.set('after', after);
  };

  const reorderCard = async (card, beforeId, afterId) => {
    if (boardUpdatePending || board.dataset.pastBoard === 'true') return;
    const status = card.dataset.taskStatus;
    const body = new URLSearchParams({ status, expectedStatus: status });
    addBoardPosition(body, beforeId, afterId);
    if (csrfToken) body.set('_csrf', csrfToken);
    boardUpdatePending = true;
    try {
      const response = await fetch(`/tasks/${card.dataset.taskId}/progress`, {
        method: 'POST', headers: { Accept: 'application/json' }, body
      });
      const data = await response.json().catch(() => null);
      if (!response.ok || (data && data.success === false)) {
        showToast(data?.error || 'Could not reorder the task. Please try again.', 'error');
        return;
      }
      placeCard(card, status, beforeId, afterId, data);
    } catch (error) {
      console.error(error);
      showToast('Could not reorder the task. Please try again.', 'error');
    } finally {
      boardUpdatePending = false;
    }
  };

  const promptBoardUpdate = (card, targetStatus, opener, before, after) => {
    if (boardUpdatePending) return;
    const previousStatus = card.dataset.taskStatus;
    boardUpdatePending = true;
    const originalNext = card.nextElementSibling?.classList.contains('task-card') ? card.nextElementSibling.dataset.taskId : undefined;
    const originalPrevious = card.previousElementSibling?.classList.contains('task-card') ? card.previousElementSibling.dataset.taskId : undefined;
    window.promptProgressUpdate({
      taskId: card.dataset.taskId,
      taskName: card.querySelector('.task-card-title a')?.textContent.trim(),
      boardDate: board.dataset.date,
      boardStatus: previousStatus,
      backwardBoardMove: Boolean(targetStatus) && boardColumnOrder.indexOf(boardColumn(previousStatus))
        > boardColumnOrder.indexOf(boardColumn(targetStatus)),
      rollbackStatuses: card.dataset.rollbackStatuses || '',
      moveStatus: targetStatus,
      opener,
      onCancel: () => { boardUpdatePending = false; },
      onComplete: async (body) => {
        if (targetStatus) {
          body.set('expectedStatus', previousStatus);
          addBoardPosition(body, before, after);
        }
        const transition = body.get('completionTransition');
        if (transition === 'REOPEN' && previousStatus !== 'COMPLETED') {
          body.delete('completionTransition');
        }
        if (csrfToken && !body.get('_csrf')) body.set('_csrf', csrfToken);
        try {
          const response = await window.sendFocusUpload(`/tasks/${card.dataset.taskId}/progress`, body);
          const data = await response.json().catch(() => null);
          if (!response.ok || !data?.success) {
            showToast(data?.error || 'Could not save the task update. Please try again.', 'error');
            return;
          }
          const pastBoard = board.dataset.pastBoard === 'true';
          if (targetStatus && !pastBoard) {
            const sameColumn = boardColumn(targetStatus) === boardColumn(data.status);
            placeCard(card, data.status, sameColumn ? before : null, sameColumn ? after : null, data);
          }
          const message = transition === 'REOPEN' ? 'Task reopened'
            : transition === 'REMOVE_COMPLETION' ? 'Task state restored'
            : targetStatus ? `Task moved to ${data.statusLabel}` : 'Progress update saved';
          if (pastBoard) {
            await navigateBoard(window.location.href, false);
            showToast(message);
          } else if (targetStatus && !body.has('completionTransition')) {
            showToast(message, 'success', {
              actionText: 'Move back',
              onAction: () => {
                if (card.dataset.taskStatus === data.status) {
                  const sourceList = board.querySelector(`.kanban-column[data-status="${boardColumn(previousStatus)}"] .kanban-list`);
                  const nextStillPresent = originalNext && sourceList?.querySelector(`.task-card[data-task-id="${originalNext}"]`) ? originalNext : undefined;
                  const prevStillPresent = !nextStillPresent && originalPrevious && sourceList?.querySelector(`.task-card[data-task-id="${originalPrevious}"]`) ? originalPrevious : undefined;
                  promptBoardUpdate(card, previousStatus, opener, nextStillPresent, prevStillPresent);
                }
              }
            });
          } else {
            showToast(message);
          }
        } catch (error) {
          console.error(error);
          showToast('Could not save the task update. Please try again.', 'error');
        } finally {
          boardUpdatePending = false;
        }
      }
    });
  };

  board.addEventListener('submit', (event) => {
    const form = event.target.closest('.board-status-action');
    if (!form) return;
    event.preventDefault();
    const menuToggle = form.closest('.dropdown').querySelector('[data-bs-toggle="dropdown"]');
    bootstrap.Dropdown.getInstance(menuToggle)?.hide();
    promptBoardUpdate(form.closest('.task-card'), form.elements.namedItem('status').value, menuToggle);
  });

  const cleanupDrag = window.FocusFramework.bindSortable(board, {
    itemSelector: '.task-card',
    zoneSelector: '.kanban-column',
    listSelector: '.kanban-list',
    canStart: () => !boardUpdatePending && board.dataset.pastBoard !== 'true',
    itemKey: card => card.dataset.taskId,
    onEnd: () => { dragEndTime = Date.now(); },
    onMove: (card, column, before, after) => {
      if (card.closest('.kanban-column') === column) {
        reorderCard(card, before?.dataset.taskId, after?.dataset.taskId);
      } else {
        promptBoardUpdate(card, column.dataset.status, card.querySelector('[data-board-action-toggle]'),
          before?.dataset.taskId, after?.dataset.taskId);
      }
    }
  });

  board.addEventListener('click', (event) => {
    const reorderBtn = event.target.closest('[data-board-reorder]');
    if (reorderBtn) {
      event.preventDefault();
      const card = reorderBtn.closest('.task-card');
      const dropdownToggle = reorderBtn.closest('.dropdown')?.querySelector('[data-bs-toggle="dropdown"]');
      if (dropdownToggle) bootstrap.Dropdown.getInstance(dropdownToggle)?.hide();
      if (!card) return;
      const cards = Array.from(card.parentElement.querySelectorAll('.task-card'));
      const index = cards.indexOf(card);
      if (reorderBtn.dataset.boardReorder === 'up' && index > 0) {
        reorderCard(card, cards[index - 1].dataset.taskId);
      } else if (reorderBtn.dataset.boardReorder === 'down' && index >= 0 && index < cards.length - 1) {
        reorderCard(card, undefined, cards[index + 1].dataset.taskId);
      }
      return;
    }

    const trigger = event.target.closest('.open-progress-modal-btn');
    const card = trigger?.closest('.task-card');
    if (!card) return;
    event.preventDefault();
    const menuToggle = trigger.closest('.dropdown')?.querySelector('[data-bs-toggle="dropdown"]');
    if (menuToggle) bootstrap.Dropdown.getInstance(menuToggle)?.hide();
    promptBoardUpdate(card, trigger.dataset.progressStatus, menuToggle || trigger);
  });

  board.addEventListener('keydown', (event) => {
    if (event.target.matches('.drag-handle') && (event.key === 'ArrowUp' || event.key === 'ArrowDown')) {
      event.preventDefault();
      const card = event.target.closest('.task-card');
      if (!card) return;
      const cards = Array.from(card.parentElement.querySelectorAll('.task-card'));
      const index = cards.indexOf(card);
      if (event.key === 'ArrowUp' && index > 0) {
        reorderCard(card, cards[index - 1].dataset.taskId).then(() => event.target.focus());
      } else if (event.key === 'ArrowDown' && index >= 0 && index < cards.length - 1) {
        reorderCard(card, undefined, cards[index + 1].dataset.taskId).then(() => event.target.focus());
      }
      return;
    }
    if (!event.target.matches('[data-board-progress-trigger][role="button"]')
        || (event.key !== 'Enter' && event.key !== ' ')) return;
    event.preventDefault();
    event.target.click();
  });

  // Handle click on card to navigate to task details page
  board.addEventListener('click', (event) => {
    // Ignore click if a drag action recently finished
    if (Date.now() - dragEndTime < 250) {
      return;
    }

    // Ignore clicks on buttons, forms, dropdowns, drag handles, or progress modal triggers
    if (event.target.closest('button, input, select, textarea, form, .open-progress-modal-btn, .dropdown, .dropdown-menu, .drag-handle')) {
      return;
    }

    const card = event.target.closest('.task-card');
    if (!card) return;

    // If click was on an anchor tag (e.g. title link or dots button), let default link navigation handle it
    const link = event.target.closest('a');
    if (link && link.href) {
      return;
    }

    const taskUrl = card.dataset.taskUrl || (card.dataset.taskId ? `/tasks/${card.dataset.taskId}` : null);
    if (taskUrl) {
      window.location.href = taskUrl;
    }
  });

  // Card & Board Active Timer AJAX Form Handler
  const postBoardTimerAction = async (form) => {
    const formData = new FormData(form);
    const csrf = form.querySelector('input[name="_csrf"]')?.value;
    const res = await fetch(form.action, {
      method: 'POST',
      headers: {
        'X-Requested-With': 'XMLHttpRequest',
        'Accept': 'application/json',
        'X-CSRF-TOKEN': csrf || ''
      },
      body: formData
    });
    if (res.status === 404) throw new Error('This task no longer exists.');
    if (!res.ok) {
      const data = await res.json().catch(() => null);
      const error = new Error(data?.error || 'Could not update the timer. Please try again.');
      error.status = res.status;
      throw error;
    }
    return await res.json();
  };

  // Capture phase ensures AJAX timer handling runs before app.js's global document submit guard.
  document.addEventListener('submit', async (e) => {
    const form = e.target?.closest?.('.card-timer-ajax-form, .board-timer-action-form, .board-timer-quick-start-form');
    if (!form) return;
    e.preventDefault();
    const submitBtn = form.querySelector('button[type="submit"]');
    if (submitBtn?.disabled) return;
    if (submitBtn) submitBtn.disabled = true;
    try {
      const timerStatus = form.closest('.task-card')?.dataset.timerStatus || form.dataset.timerStatus;
      const stopping = form.action.endsWith('/timer/stop');
      const starting = form.action.endsWith('/timer/start') && timerStatus !== 'PAUSED';
      if ((starting || stopping) && !(await window.captureTimerNote(form, starting))) return;
      const data = await postBoardTimerAction(form);
      if (starting || stopping) void window.notifyWorkSession?.(starting, data);
      document.querySelectorAll('.board-timer-quick-start-form').forEach((candidate) => {
        if (candidate.action.endsWith(`/tasks/${data.taskId}/timer/start`)) {
          candidate.dataset.timerStatus = data.timerStatus;
        }
      });
      const card = form.closest('.task-card') || document.querySelector(`.task-card[data-task-id="${data.taskId}"]`);
      if (card) {
        syncCardTimerState(card, data);
      }

      showToast(`Timer ${data.timerStatus.toLowerCase()} for "${data.taskName}"`, 'success');
      await syncBoardActiveTimers();
    } catch (err) {
      console.error('Board timer error:', err);
      if (err?.status !== 429) {
        showToast(err.message || 'Could not update the timer. Please try again.', 'error');
      }
      await syncBoardActiveTimers();
    } finally {
      if (submitBtn) submitBtn.disabled = form.hidden;
    }
  }, true);
})();
