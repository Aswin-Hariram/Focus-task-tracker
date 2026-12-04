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

  const clearActiveTimer = (card, status) => {
    if (!card || status !== 'COMPLETED') return;
    card.dataset.timerStatus = 'STOPPED';
    const startForm = card.querySelector('.card-timer-start-form');
    if (startForm) {
      startForm.hidden = false;
      const timerButton = startForm.querySelector('button');
      timerButton.disabled = false;
      timerButton.title = 'Start timer';
      timerButton.querySelector('.card-timer-label').textContent = 'Timer';
    }
    card.dataset.timerRunning = 'false';
    card.classList.remove('task-card-timer-active');
    const badgeRunning = card.querySelector('.board-timer-badge-running');
    if (badgeRunning) badgeRunning.style.display = 'none';
    const badgePaused = card.querySelector('.board-timer-badge-paused');
    if (badgePaused) badgePaused.style.display = 'none';
    card.querySelector('.task-meta-time')?.classList.remove('timer-active-badge');
    const activeBody = document.querySelector(`.board-active-timer-body[data-active-task-id="${card.dataset.taskId}"]`);
    if (activeBody) activeBody.remove();
    window.syncGlobalTimer?.();
  };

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

  const placeCard = (card, status, before, after) => {
    const list = board.querySelector(`.kanban-column[data-status="${boardColumn(status)}"] .kanban-list`);
    const anchor = Array.from(list.querySelectorAll('.task-card'))
      .find(sibling => sibling.dataset.taskId === (before || after));
    const positions = captureCardPositions(card.parentElement, list);
    list.insertBefore(card, before ? anchor || null : anchor?.nextElementSibling || null);
    card.dataset.taskStatus = status;
    updateCardStatusDisplay(card, status);
    clearActiveTimer(card, status);
    updateBoardCounts();
    animateCardPositions(positions);
  };

  const addBoardPosition = (body, before, after) => {
    body.set('date', board.dataset.date);
    if (before) body.set('before', before);
    else if (after) body.set('after', after);
  };

  const promptBoardUpdate = (card, targetStatus, opener, before, after) => {
    if (boardUpdatePending) return;
    boardUpdatePending = true;
    const previousStatus = card.dataset.taskStatus;
    const originalNext = card.nextElementSibling?.dataset.taskId;
    const originalPrevious = card.previousElementSibling?.dataset.taskId;
    window.promptProgressUpdate({
      taskId: card.dataset.taskId,
      taskName: card.querySelector('.task-card-title')?.textContent.trim(),
      boardStatus: previousStatus,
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
          if (targetStatus) placeCard(card, data.status, before, after);
          const transition = body.get('completionTransition');
          const message = transition === 'REOPEN' ? 'Task reopened'
            : transition === 'REMOVE_COMPLETION' ? 'Task state restored'
            : targetStatus ? `Task moved to ${data.statusLabel}` : 'Progress update saved';
          if (targetStatus && !transition) {
            showToast(message, 'success', {
              actionText: 'Move back',
              onAction: () => {
                if (card.dataset.taskStatus === data.status) {
                  promptBoardUpdate(card, previousStatus, opener, originalNext, originalPrevious);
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
      if (placeholder?.parentNode === list) {
        const children = Array.from(list.children);
        before = children.slice(children.indexOf(placeholder) + 1)
          .find(sibling => sibling !== card && sibling.classList.contains('task-card'));
      }
      const destinationIndex = before ? siblings.indexOf(before) : siblings.length;
      cleanupDrag();

      if (!sameColumn) {
        promptBoardUpdate(card, targetStatus, card.querySelector('[data-board-action-toggle]'), before?.dataset.taskId);
        return;
      }
      if (destinationIndex === index) return;

      const body = new URLSearchParams({ status: previousStatus, expectedStatus: previousStatus });
      addBoardPosition(body, before?.dataset.taskId);
      if (csrfToken) body.set('_csrf', csrfToken);
      boardUpdatePending = true;
      try {
        const response = await fetch(`/tasks/${card.dataset.taskId}/progress`, {
          method: 'POST', headers: { Accept: 'application/json' }, body
        });
        if (!response.ok) throw new Error('Board reorder failed');
        placeCard(card, previousStatus, before?.dataset.taskId);
      } catch (error) {
        console.error(error);
        showToast('Could not reorder the task. Please try again.', 'error');
      } finally {
        boardUpdatePending = false;
      }
    });
  });

  board.addEventListener('click', (event) => {
    const trigger = event.target.closest('.open-progress-modal-btn');
    const card = trigger?.closest('.task-card');
    if (card?.dataset.taskStatus !== 'IN_PROGRESS') return;
    event.preventDefault();
    const menuToggle = trigger.closest('.dropdown')?.querySelector('[data-bs-toggle="dropdown"]');
    if (menuToggle) bootstrap.Dropdown.getInstance(menuToggle)?.hide();
    promptBoardUpdate(card, trigger.dataset.progressStatus, menuToggle || trigger);
  });

  board.addEventListener('keydown', (event) => {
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
    if (!res.ok) throw new Error('Timer action failed');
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
        card.dataset.timerStatus = data.timerStatus;
        card.dataset.timerStarted = data.timerStartedAtMillis ?? '';
        card.dataset.timerAccumulated = data.timerAccumulatedSeconds || '0';
        card.dataset.totalSeconds = data.totalTimeSpentSeconds || '0';
        card.dataset.timerRunning = data.timerStatus === 'RUNNING' ? 'true' : 'false';

        card.classList.toggle('task-card-timer-active', data.timerStatus === 'RUNNING');
        const badgeRunning = card.querySelector('.board-timer-badge-running');
        const badgePaused = card.querySelector('.board-timer-badge-paused');
        if (badgeRunning) badgeRunning.style.display = data.timerStatus === 'RUNNING' ? '' : 'none';
        if (badgePaused) badgePaused.style.display = data.timerStatus === 'PAUSED' ? '' : 'none';

        const metaTime = card.querySelector('.task-meta-time');
        if (metaTime) {
          metaTime.classList.toggle('timer-active-badge', data.timerStatus === 'RUNNING');
          const metaSpan = metaTime.querySelector('span');
          if (metaSpan) metaSpan.textContent = data.formattedCompactTime;
        }

        const startForm = card.querySelector('.card-timer-start-form');
        if (startForm) {
          const timerButton = startForm.querySelector('button');
          startForm.hidden = data.timerStatus === 'RUNNING';
          timerButton.disabled = startForm.hidden;
          timerButton.title = timerButton.disabled ? 'Timer is running'
            : data.timerStatus === 'PAUSED' ? 'Resume timer' : 'Start timer';
          timerButton.querySelector('.card-timer-label').textContent = data.timerStatus === 'PAUSED' ? 'Resume' : 'Timer';
        }


      }

      showToast(`Timer ${data.timerStatus.toLowerCase()} for "${data.taskName}"`, 'success');

      // Refresh board active timers section if needed
      setTimeout(() => {
        if (data.timerStatus === 'STOPPED' || form.closest('.board-active-timer')) {
          window.location.reload();
        }
      }, 500);
    } catch (err) {
      console.error('Board timer error:', err);
      form.submit();
    }
  });
})();
