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
      const response = await fetch('/tasks/timer/active?includeDayTotals=true', { cache: 'no-store' });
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

    // 2. Update all active timer bodies in the Active Timers section
    document.querySelectorAll('.board-active-timer-body').forEach((item) => {
      const startedStr = item.dataset.timerStarted;
      if (!startedStr) return;
      const startedTime = Number(startedStr);
      const accumulated = parseInt(item.dataset.timerAccumulated || '0', 10);
      const nextDay = Number(item.dataset.timerNextDayStart);
      const crossedMidnight = now >= nextDay;
      const dayStart = crossedMidnight ? nextDay : Number(item.dataset.timerDayStart);
      const baseToday = crossedMidnight ? 0 : Number(item.dataset.todayBaseSeconds);
      if (crossedMidnight) refreshTimerDay(now);
      const diff = Math.max(0, Math.floor((now - startedTime) / 1000));

      const sessionSeconds = accumulated + diff;
      const sessionEl = item.querySelector('[data-board-session]');
      if (sessionEl) sessionEl.textContent = formatTimerDigits(sessionSeconds);
      const clock = item.querySelector('.board-timer-clock');
      if (clock) {
        clock.style.setProperty('--timer-lap-progress', `${(sessionSeconds % 60) / 60 * 100}%`);
        clock.dataset.timerLap = String(Math.floor(sessionSeconds / 60) % 4);
      }

      const todayEl = item.querySelector('[data-board-today]');
      const beforeToday = Math.max(0, Math.floor((dayStart - startedTime) / 1000));
      if (todayEl) todayEl.textContent = formatTimerDigits(baseToday + diff - beforeToday);
    });
  };

  setInterval(updateBoardTimers, 1000);
  updateBoardTimers();

  const dateForm = document.querySelector('.date-strip-picker');
  if (dateForm) {
    const dateInput = dateForm.querySelector('input[type="date"]');
    const dateButton = dateForm.querySelector('button[type="button"]');

    dateInput.addEventListener('change', () => {
      if (dateInput.value && dateInput.value !== dateInput.defaultValue) dateForm.requestSubmit();
    });

    if (typeof dateInput.showPicker === 'function') {
      dateInput.tabIndex = -1;
      dateForm.classList.add('date-strip-picker-enhanced');
      dateButton.hidden = false;
      dateButton.addEventListener('click', () => {
        try {
          dateInput.showPicker();
        } catch {
          // Use the native input directly if opening from a button is blocked.
          dateForm.classList.remove('date-strip-picker-enhanced');
          dateButton.hidden = true;
          dateInput.removeAttribute('tabindex');
          dateInput.focus();
        }
      });
    }
  }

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
    if (!card || !data) return;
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
  };

  const syncBoardCandidates = () => {
    const dropdown = document.getElementById('boardTimerCandidateDropdown');
    const menu = document.getElementById('boardTimerCandidateMenu');
    if (!dropdown || !menu) return;

    const csrf = document.querySelector('meta[name="_csrf"]')?.content || '';
    const candidates = Array.from(board.querySelectorAll('.task-card[data-task-status="IN_PROGRESS"]'))
      .filter(card => card.dataset.timerStatus !== 'RUNNING');

    menu.replaceChildren();
    candidates.forEach((card) => {
      const taskId = card.dataset.taskId;
      const taskName = card.querySelector('.task-card-title')?.textContent.trim() || `Task #${taskId}`;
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

    dropdown.hidden = candidates.length === 0;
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
      const response = await fetch('/tasks/timer/active?includeDayTotals=true', { cache: 'no-store' });
      if (!response.ok) return;
      const data = await response.json();
      const activeTasks = data.hasActive && Array.isArray(data.activeTasks) ? data.activeTasks : [];

      section.dataset.activeCount = String(activeTasks.length);
      const titleEl = document.getElementById('boardTimerTitle');
      if (titleEl) titleEl.textContent = `Active timers (${activeTasks.length})`;
      const startLabel = section.querySelector('[data-board-timer-start-label]');
      if (startLabel) startLabel.textContent = activeTasks.length === 0 ? 'Start a task' : 'Start another task';

      container.replaceChildren();
      activeTasks.forEach((task) => {
        const node = template.content.firstElementChild.cloneNode(true);
        node.dataset.activeTaskId = String(task.taskId);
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
          prioPill.textContent = `${task.priorityLabel || 'Medium'} priority`;
        }
        const startedRow = node.querySelector('[data-board-timer-started-row]');
        const startedLabel = node.querySelector('[data-board-timer-started-label]');
        if (startedRow && startedLabel) {
          startedRow.hidden = !task.startedTimeLabel;
          startedLabel.textContent = task.startedTimeLabel || '';
        }
        const pauseForm = node.querySelector('[data-board-timer-pause-form]');
        if (pauseForm) pauseForm.action = `/tasks/${task.taskId}/timer/pause`;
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
      window.syncGlobalTimer?.();
    } catch {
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
  const boardColumn = (status) => status === 'BLOCKED' ? 'COMPLETED' : status;
  const csrfToken = document.querySelector('meta[name="_csrf"]')?.content;

  let draggedCard = null;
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
  let sourceColumn = null;
  let sourceIndex = -1;
  let sourceStatus = null;
  let placeholder = null;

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
    alert.innerHTML = `<span>${message}</span><button type="button" class="btn-close" data-bs-dismiss="alert" aria-label="Dismiss"></button>`;
    stack.appendChild(alert);
    setTimeout(() => {
      alert.classList.remove('show');
      setTimeout(() => alert.remove(), 250);
    }, 3500);
  };

  const createPlaceholder = (card) => {
    const el = document.createElement('div');
    el.className = 'kanban-drop-placeholder';
    const cardHeight = card ? card.getBoundingClientRect().height : 120;
    el.style.height = `${Math.max(cardHeight, 80)}px`;
    el.setAttribute('aria-hidden', 'true');
    el.innerHTML = `
      <div class="drop-placeholder-inner">
        <svg class="drop-placeholder-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round">
          <path d="M12 5v14M5 12h14"/>
        </svg>
        <span>Drop here</span>
      </div>
    `;
    return el;
  };

  const getDragAfterElement = (container, y) => {
    const draggableElements = [...container.querySelectorAll('.task-card:not(.is-dragging)')];
    return draggableElements.reduce((closest, child) => {
      const box = child.getBoundingClientRect();
      const offset = y - box.top - box.height / 2;
      if (offset < 0 && offset > closest.offset) {
        return { offset: offset, element: child };
      } else {
        return closest;
      }
    }, { offset: Number.NEGATIVE_INFINITY }).element;
  };

  const updateBoardCounts = () => {
    columns.forEach((col) => {
      const list = col.querySelector('.kanban-list');
      const badge = col.querySelector('.col-count-badge, .count-badge');
      const cards = list ? list.querySelectorAll('.task-card') : [];
      if (badge) badge.textContent = String(cards.length);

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
      actionToggle.textContent = canLogProgress ? 'Progress' : 'Status';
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

  const cleanupDrag = () => {
    dragEndTime = Date.now();
    if (draggedCard) {
      draggedCard.classList.remove('is-dragging');
      draggedCard.setAttribute('aria-grabbed', 'false');
      draggedCard = null;
    }
    if (placeholder && placeholder.parentNode) {
      placeholder.parentNode.removeChild(placeholder);
    }
    placeholder = null;

    columns.forEach((col) => {
      col.classList.remove('is-dragover');
      const list = col.querySelector('.kanban-list');
      if (list) {
        const cards = list.querySelectorAll('.task-card');
        const emptyEl = list.querySelector('.empty-column');
        if (emptyEl) {
          emptyEl.style.display = cards.length === 0 ? '' : 'none';
        }
      }
    });
  };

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
    if (boardUpdatePending) return;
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
      taskName: card.querySelector('.task-card-title')?.textContent.trim(),
      boardStatus: previousStatus,
      rollbackStatuses: card.dataset.rollbackStatuses || '',
      moveStatus: targetStatus,
      opener,
      onCancel: () => { boardUpdatePending = false; },
      onComplete: async (body) => {
        if (targetStatus) {
          body.set('expectedStatus', previousStatus);
          addBoardPosition(body, before, after);
        }
        if (csrfToken && !body.get('_csrf')) body.set('_csrf', csrfToken);
        try {
          const response = await window.sendFocusUpload(`/tasks/${card.dataset.taskId}/progress`, body);
          const data = await response.json().catch(() => null);
          if (!response.ok || !data?.success) {
            showToast(data?.error || 'Could not save the task update. Please try again.', 'error');
            return;
          }
          if (targetStatus) placeCard(card, data.status, before, after, data);
          const transition = body.get('completionTransition');
          const message = transition === 'REOPEN' ? 'Task reopened'
            : transition === 'REMOVE_COMPLETION' ? 'Task state restored'
            : targetStatus ? `Task moved to ${data.statusLabel}` : 'Progress update saved';
          if (targetStatus && !transition) {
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

  // Card dragstart via delegation on board container
  board.addEventListener('dragstart', (event) => {
    // Prevent dragging when clicking directly on interactive elements (links, forms, buttons)
    if (event.target.closest('a, button, input, select, textarea, form')) {
      return;
    }

    const card = event.target.closest('.task-card');
    if (!card) return;
    if (boardUpdatePending) {
      event.preventDefault();
      return;
    }

    draggedCard = card;
    sourceColumn = card.closest('.kanban-column');
    sourceStatus = card.dataset.taskStatus;
    const currentCards = Array.from(sourceColumn.querySelectorAll('.task-card'));
    sourceIndex = currentCards.indexOf(card);

    event.dataTransfer.effectAllowed = 'move';
    event.dataTransfer.setData('text/plain', card.dataset.taskId);

    // Create the shadow placeholder with matching dimensions
    placeholder = createPlaceholder(card);

    // Apply dragging styling asynchronously so the browser captures the crisp original image
    requestAnimationFrame(() => {
      card.classList.add('is-dragging');
      card.setAttribute('aria-grabbed', 'true');
    });
  });

  board.addEventListener('dragend', cleanupDrag);

  // Column dragover and drop handlers
  columns.forEach((column) => {
    const list = column.querySelector('.kanban-list');
    if (!list) return;

    column.addEventListener('dragover', (event) => {
      if (!draggedCard) return;
      event.preventDefault();
      event.dataTransfer.dropEffect = 'move';

      columns.forEach((col) => {
        if (col === column) {
          col.classList.add('is-dragover');
        } else {
          col.classList.remove('is-dragover');
        }
      });

      if (!placeholder) {
        placeholder = createPlaceholder(draggedCard);
      }

      // Hide empty notice while dragging over
      const emptyEl = list.querySelector('.empty-column');
      if (emptyEl) emptyEl.style.display = 'none';

      const afterElement = getDragAfterElement(list, event.clientY);
      if (afterElement == null) {
        if (placeholder.parentNode !== list || placeholder.nextSibling !== null) {
          list.appendChild(placeholder);
        }
      } else {
        if (placeholder.nextSibling !== afterElement) {
          list.insertBefore(placeholder, afterElement);
        }
      }
    });

    column.addEventListener('dragleave', (event) => {
      if (!column.contains(event.relatedTarget)) {
        column.classList.remove('is-dragover');
      }
    });

    column.addEventListener('drop', async (event) => {
      if (!draggedCard) return;
      event.preventDefault();
      column.classList.remove('is-dragover');

      const card = draggedCard;
      const previousStatus = sourceStatus;
      const sameColumn = column === sourceColumn;
      const targetStatus = sameColumn ? previousStatus : column.dataset.status;
      const index = sourceIndex;
      const siblings = Array.from(list.querySelectorAll('.task-card')).filter(sibling => sibling !== card);
      let before;
      let after;
      if (placeholder?.parentNode === list) {
        const children = Array.from(list.children);
        const placeholderIndex = children.indexOf(placeholder);
        before = children.slice(placeholderIndex + 1)
          .find(sibling => sibling !== card && sibling.classList.contains('task-card'));
        if (!before) {
          after = children.slice(0, placeholderIndex).reverse()
            .find(sibling => sibling !== card && sibling.classList.contains('task-card'));
        }
      }
      const destinationIndex = before ? siblings.indexOf(before) : siblings.length;
      cleanupDrag();

      if (!sameColumn) {
        promptBoardUpdate(card, targetStatus, card.querySelector('[data-board-action-toggle]'), before?.dataset.taskId, after?.dataset.taskId);
        return;
      }
      if (destinationIndex === index) return;

      await reorderCard(card, before?.dataset.taskId, after?.dataset.taskId);
    });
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
      throw new Error(data?.error || 'Could not update the timer. Please try again.');
    }
    return await res.json();
  };

  document.addEventListener('submit', async (e) => {
    const form = e.target.closest('.card-timer-ajax-form, .board-timer-action-form, .board-timer-quick-start-form');
    if (!form) return;
    e.preventDefault();
    try {
      const timerStatus = form.closest('.task-card')?.dataset.timerStatus || form.dataset.timerStatus;
      const stopping = form.action.endsWith('/timer/stop');
      const starting = form.action.endsWith('/timer/start') && timerStatus !== 'PAUSED';
      if ((starting || stopping) && !(await window.captureTimerNote(form, starting))) return;
      const data = await postBoardTimerAction(form);
      document.querySelectorAll('.board-timer-quick-start-form').forEach((candidate) => {
        if (candidate.action.endsWith(`/tasks/${data.taskId}/timer/start`)) {
          candidate.dataset.timerStatus = data.timerStatus;
        }
      });
      if (window.syncGlobalTimer) window.syncGlobalTimer();
      const card = form.closest('.task-card') || document.querySelector(`.task-card[data-task-id="${data.taskId}"]`);
      if (card) {
        syncCardTimerState(card, data);
      }

      showToast(`Timer ${data.timerStatus.toLowerCase()} for "${data.taskName}"`, 'success');
      await syncBoardActiveTimers();
    } catch (err) {
      console.error('Board timer error:', err);
      showToast(err.message || 'Could not update the timer. Please try again.', 'error');
      window.syncGlobalTimer?.();
      await syncBoardActiveTimers();
    }
  });
})();
