(() => {
  const setNoteExpanded = (button, expanded) => {
    const action = expanded ? 'Hide' : 'Show';
    button.textContent = action;
    button.setAttribute('aria-label', `${action} ${button.dataset.noteFold}`);
    button.setAttribute('aria-expanded', String(expanded));
    document.getElementById(button.getAttribute('aria-controls')).hidden = !expanded;
  };

  document.querySelectorAll('[data-note-fold]').forEach((button) => {
    button.addEventListener('click', () => setNoteExpanded(button, button.getAttribute('aria-expanded') !== 'true'));
  });

  const notes = document.getElementById('taskNotes');
  if (notes) {
    const view = document.getElementById('taskNotesView');
    const editor = document.getElementById('taskNotesEditor');
    const notesBody = document.getElementById('taskNotesBody');
    const toggle = document.getElementById('taskNotesToggle');
    const fold = document.querySelector('[data-note-fold][aria-controls="taskNotesBody"]');
    const toggleLabel = toggle?.querySelector('[data-notes-toggle-label]') || toggle;
    const toggleIconUse = toggle?.querySelector('use');
    const setToggleAppearance = (editing, hasNotes) => {
      if (toggleLabel) toggleLabel.textContent = editing ? 'Done' : (hasNotes ? 'Edit notes' : 'Add notes');
      if (toggleIconUse) {
        const iconName = editing ? 'check' : (hasNotes ? 'edit' : 'plus');
        const originalHref = toggleIconUse.dataset.focusSpriteHref || toggleIconUse.getAttribute('href') || '/images/icons.svg';
        const base = originalHref.split('#')[0] || '/images/icons.svg';
        toggleIconUse.dataset.focusSpriteHref = `${base}#${iconName}`;
        toggleIconUse.setAttribute('href', `${base}#${iconName}`);
      }
    };
    const status = document.getElementById('taskNotesSaveStatus');
    const getNotesCsrf = () => document.getElementById('taskNotesCsrf')?.value
      || document.querySelector('meta[name="_csrf"]')?.content || '';
    const csrf = getNotesCsrf();
    const count = document.getElementById('taskNotesCount');
    const refreshCount = () => { count.textContent = `${notes.value.length} / ${notes.maxLength}`; };
    const resizeNotes = () => {
      if (notes.getClientRects().length === 0) return;
      const scrollX = window.scrollX;
      const scrollY = window.scrollY;
      const style = window.getComputedStyle(notes);
      const borderHeight = style.boxSizing === 'border-box'
        ? (parseFloat(style.borderTopWidth) || 0) + (parseFloat(style.borderBottomWidth) || 0)
        : 0;
      notes.style.height = 'auto';
      if (notes.scrollHeight > 0) {
        notes.style.height = `${notes.scrollHeight + borderHeight}px`;
      }
      if (window.scrollX !== scrollX || window.scrollY !== scrollY) {
        window.scrollTo(scrollX, scrollY);
      }
    };
    const showSaveStatus = (message, failed = false) => {
      status.textContent = message;
      status.classList.toggle('text-danger', failed);
    };
    notes.rows = 1;
    refreshCount();
    resizeNotes();
    window.addEventListener('pageshow', () => {
      refreshCount();
      resizeNotes();
    });
    document.fonts?.ready?.then(resizeNotes);
    if (typeof ResizeObserver === 'function') {
      let lastWidth = notes.clientWidth;
      new ResizeObserver(() => {
        if (notes.clientWidth !== lastWidth) {
          lastWidth = notes.clientWidth;
          resizeNotes();
        }
      }).observe(notes);
    } else {
      window.addEventListener('resize', resizeNotes);
    }
    let savedNotes = notes.value;
    let saveTimer;
    let saving = false;

    const saveNotes = async () => {
      clearTimeout(saveTimer);
      saveTimer = undefined;
      if (saving || notes.value === savedNotes) return;

      const description = notes.value;
      saving = true;
      showSaveStatus('Saving…');
      try {
        const token = getNotesCsrf() || csrf;
        const response = await fetch(notes.dataset.saveUrl, {
          method: 'POST',
          headers: token ? { 'X-CSRF-TOKEN': token } : {},
          body: new URLSearchParams({ description, _csrf: token }),
          keepalive: true
        });
        if (response.status !== 204 || response.redirected) throw new Error('Notes were not saved');
        savedNotes = description;
        notes.defaultValue = description;
        const hasNotes = Boolean(description.trim());
        view.textContent = hasNotes ? description : '';
        view.hidden = !editor.hidden || !hasNotes;
        notesBody.hidden = editor.hidden && (!hasNotes || fold.getAttribute('aria-expanded') === 'false');
        fold.hidden = !hasNotes;
        if (editor.hidden) setToggleAppearance(false, hasNotes);
        view.dispatchEvent(new Event('notes:saved'));
        showSaveStatus('Saved');
      } catch {
        savedNotes = null;
        showSaveStatus('Couldn’t save notes. Edit the notes to retry.', true);
      } finally {
        saving = false;
        if (notes.value !== description && saveTimer === undefined) saveNotes();
      }
    };

    const scheduleSave = () => {
      clearTimeout(saveTimer);
      showSaveStatus('');
      saveTimer = setTimeout(saveNotes, 600);
    };

    toggle.addEventListener('click', () => {
      const editing = editor.hidden;
      const hasNotes = Boolean(notes.value.trim());
      editor.hidden = !editing;
      view.hidden = editing || !hasNotes;
      if (editing) setNoteExpanded(fold, true);
      fold.disabled = editing;
      notesBody.hidden = !editing && !hasNotes;
      toggle.setAttribute('aria-expanded', String(editing));
      setToggleAppearance(editing, hasNotes);
      if (editing) {
        resizeNotes();
        notes.focus();
      } else {
        saveNotes();
      }
    });

    notes.addEventListener('input', (event) => {
      refreshCount();
      resizeNotes();
      if (!event.isComposing) scheduleSave();
    });
    notes.addEventListener('compositionend', scheduleSave);
    notes.addEventListener('blur', saveNotes);
    document.addEventListener('visibilitychange', () => {
      if (document.hidden) saveNotes();
    });
  }

  const historyTimelineReturnUrl = () => document.getElementById('history-task')
    ? window.location.pathname + window.location.search + '#history-task'
    : undefined;

  document.addEventListener('click', (event) => {
    const trigger = event.target.closest('[data-detail-progress-trigger]');
    if (!trigger) return;
    const task = trigger.closest('[data-timeline-root]');
    const toggle = trigger.closest('.dropdown').querySelector('[data-bs-toggle="dropdown"]');
    bootstrap.Dropdown.getInstance(toggle)?.hide();
    window.promptProgressUpdate?.({
      taskId: task.dataset.taskId,
      taskName: task.dataset.taskName,
      boardStatus: task.dataset.taskStatus,
      rollbackStatuses: task.dataset.rollbackStatuses || '',
      moveStatus: trigger.dataset.progressStatus,
      redirectUrl: historyTimelineReturnUrl(),
      opener: toggle
    });
  });

  const iterationReturnUrl = (element) => {
    const selectedIter = document.querySelector('[data-timeline-root]')?.dataset.selectedIteration;
    if (element?.closest?.('#task-progress-timeline') && selectedIter) {
      return `${window.location.pathname}?iteration=${encodeURIComponent(selectedIter)}#task-progress-timeline`;
    }
    const iter = element?.closest?.('[data-iteration-details]')?.dataset.iterationDetails || selectedIter;
    if (iter) {
      return `${window.location.pathname}?iteration=${encodeURIComponent(iter)}#taskNotesTitle`;
    }
    const pastIter = element?.closest?.('[data-past-iteration-card]')?.dataset.pastIterationCard;
    if (pastIter) {
      return `${window.location.pathname}?iteration=${encodeURIComponent(pastIter)}#collapse-${encodeURIComponent(pastIter)}`;
    }
    return undefined;
  };

  const reminderModal = document.getElementById('taskReminderModal');
  if (reminderModal) {
    const form = reminderModal.querySelector('form');
    const reminder = form.elements.namedItem('reminder');
    reminderModal.addEventListener('show.bs.modal', (event) => {
      const entry = event.relatedTarget?.dataset;
      const progressId = entry?.reminderProgressId || '';
      form.elements.namedItem('progressId').value = progressId;
      reminder.value = entry?.reminderText || '';
      reminder.required = !progressId;
      reminder.setCustomValidity('');
      document.getElementById('taskReminderHelp').hidden = !progressId;
    });
    reminderModal.addEventListener('shown.bs.modal', () => reminder.focus());
    reminder.addEventListener('input', () => {
      reminder.setCustomValidity(reminder.required && !reminder.value.trim() ? 'Enter something to remember.' : '');
    });
  }

  const setHiddenRedirect = (form, url) => {
    if (!form) return;
    let field = form.elements.namedItem('redirectUrl');
    if (!url) {
      if (field instanceof HTMLElement) field.remove();
      return;
    }
    if (!field) {
      field = document.createElement('input');
      field.type = 'hidden';
      field.name = 'redirectUrl';
      form.appendChild(field);
    }
    field.value = url;
  };

  document.addEventListener('submit', (event) => {
    const deleteIterForm = event.target.closest?.('form[data-delete-iteration-form]');
    if (!deleteIterForm) return;
    const historyUrl = historyTimelineReturnUrl();
    if (historyUrl) {
      setHiddenRedirect(deleteIterForm, historyUrl);
    }
  }, true);

  document.addEventListener('submit', (event) => {
    const form = event.target;
    const url = historyTimelineReturnUrl() || iterationReturnUrl(form);
    if (!url || !form.matches('#renameAttachmentForm, #workSessionForm[action]:not([action=""]), #editIterationNoteForm, [data-timeline-root] form')) return;
    if (form.elements.namedItem('redirectUrl')?.value) return;
    setHiddenRedirect(form, url);
  }, true);

  const timelineModal = document.getElementById('timelineEntryModal');
  if (timelineModal && typeof bootstrap !== 'undefined') {
    const title = document.getElementById('timelineEntryTitle');
    const body = document.getElementById('timelineEntryBody');
    let opener;
    document.addEventListener('click', (event) => {
      const trigger = event.target.closest('[data-timeline-open]');
      const card = trigger?.closest('[data-timeline-card]');
      const timeline = card?.closest('[data-timeline-root]');
      if (!timeline) return;

      opener = trigger;
      if (card.dataset.progressEditUrl) {
        window.promptProgressUpdate?.({
          taskId: timeline.dataset.taskId,
          taskName: timeline.dataset.taskName,
          redirectUrl: historyTimelineReturnUrl() || iterationReturnUrl(card),
          editUrl: card.dataset.progressEditUrl,
          deleteUrl: card.dataset.progressDeleteUrl,
          progressId: card.dataset.progressId,
          initialDescription: card.dataset.progressDescription,
          initialReminder: card.dataset.progressReminder,
          initialRecordedAt: card.dataset.progressRecordedAt,
          milestone: card.dataset.progressMilestone === 'true',
          reopenAfter: card.dataset.timelineStatus === 'IN_PROGRESS' ? timeline.dataset.completedAt : null,
          nextIteration: Number(timeline.dataset.iteration) + 1,
          existingMaterials: card.querySelector('.timeline-materials'),
          onCancel: () => trigger.focus()
        });
        return;
      }

      title.textContent = opener.textContent;
      body.replaceChildren();
      card.querySelectorAll(':scope > .task-detail-entry > .timeline-copy, :scope .timeline-time, :scope > .task-detail-entry-extras').forEach((section) => {
        body.appendChild(section.cloneNode(true));
      });
      bootstrap.Modal.getOrCreateInstance(timelineModal).show(opener);
    });
    timelineModal.addEventListener('hidden.bs.modal', () => opener?.focus());
  }


  const link = document.getElementById('taskShareUrl');
  const copy = document.getElementById('copyTaskShareUrl');
  const feedback = document.getElementById('taskShareFeedback');
  if (link && copy && feedback) {
    // Session identifiers can appear in server-rendered links when cookies are unavailable.
    link.value = new URL(link.value.replace(/;jsessionid=[^/?#;]*/gi, ''), window.location.origin).href;

    copy.addEventListener('click', async () => {
      try {
        await navigator.clipboard.writeText(link.value);
        feedback.textContent = 'Task link copied.';
      } catch {
        link.focus();
        link.select();
        feedback.textContent = 'The link is selected. Copy it using your keyboard or device menu.';
      }
    });
  }

  const reworkPlanned = document.getElementById('reworkPlannedDate');
  const reworkDeadline = document.getElementById('reworkDeadline');
  if (reworkPlanned && reworkDeadline) {
    const isoDate = (value) => value.trim().replace(/^(\d{4})-(\d{1,2})-(\d{1,2})$/, (_, year, month, day) =>
      `${year}-${month.padStart(2, '0')}-${day.padStart(2, '0')}`);
    const syncDeadline = () => {
      const planned = isoDate(reworkPlanned.value);
      const deadline = isoDate(reworkDeadline.value);
      const isIsoDate = /^\d{4}-\d{2}-\d{2}$/;
      reworkDeadline.min = planned;
      reworkDeadline.setCustomValidity(isIsoDate.test(planned) && isIsoDate.test(deadline) && deadline < planned
        ? 'Deadline cannot be earlier than the planned date.'
        : '');
    };
    reworkPlanned.closest('.modal').addEventListener('show.bs.modal', syncDeadline);
    reworkPlanned.addEventListener('input', syncDeadline);
    reworkPlanned.addEventListener('change', syncDeadline);
    reworkDeadline.addEventListener('input', syncDeadline);
    reworkDeadline.addEventListener('change', syncDeadline);
  }

  // ==========================================================
  // Task Detail Interactive Timer (Start, Pause, Stop)
  // ==========================================================
  const timerSection = document.getElementById('taskDetailTimerSection');
  if (timerSection) {
    const taskId = timerSection.dataset.taskId;
    let timerStatus = timerSection.dataset.timerStatus || 'STOPPED';
    let timerStarted = timerSection.dataset.timerStarted ? Number(timerSection.dataset.timerStarted) : null;
    let timerAccumulated = parseInt(timerSection.dataset.timerAccumulated || '0', 10);
    let totalSeconds = parseInt(timerSection.dataset.totalSeconds || '0', 10);
    const priorSeconds = parseInt(timerSection.dataset.priorSeconds || '0', 10);

    const clockDigits = document.getElementById('timerClockDigits');
    const totalValue = document.getElementById('timerTotalValue');
    const pillRunning = document.getElementById('timerStatusPillRunning');
    const pillPaused = document.getElementById('timerStatusPillPaused');
    const pillStopped = document.getElementById('timerStatusPillStopped');
    const btnStart = document.getElementById('btnTimerStart');
    const btnPause = document.getElementById('btnTimerPause');
    const btnStop = document.getElementById('btnTimerStop');
    const btnStartLabel = document.getElementById('btnTimerStartLabel');
    const formStart = document.getElementById('formTimerStart');
    const formPause = document.getElementById('formTimerPause');
    const formStop = document.getElementById('formTimerStop');

    const formatTimerDigits = (secs) => {
      const s = Math.max(0, Math.floor(secs));
      const hours = Math.floor(s / 3600);
      const minutes = Math.floor((s % 3600) / 60);
      const seconds = s % 60;
      const pad = (n) => String(n).padStart(2, '0');
      return `${pad(hours)}:${pad(minutes)}:${pad(seconds)}`;
    };

    const getElapsedActiveSession = () => {
      if (timerStatus === 'RUNNING' && timerStarted) {
        const diff = Math.max(0, Math.floor((Date.now() - timerStarted) / 1000));
        return timerAccumulated + diff;
      }
      if (timerStatus === 'PAUSED') {
        return timerAccumulated;
      }
      return 0;
    };

    const updateDisplay = () => {
      const activeSession = getElapsedActiveSession();
      if (clockDigits) {
        clockDigits.textContent = formatTimerDigits(activeSession);
      }
      if (totalValue) {
        const effTotal = totalSeconds + (timerStatus !== 'STOPPED' ? activeSession : 0);
        totalValue.textContent = formatTimerDigits(effTotal);
      }
    };

    let tickInterval;
    const updateUIState = (status) => {
      timerStatus = status;
      timerSection.dataset.timerStatus = status;
      if (pillRunning) pillRunning.style.display = status === 'RUNNING' ? '' : 'none';
      if (pillPaused) pillPaused.style.display = status === 'PAUSED' ? '' : 'none';
      if (pillStopped) pillStopped.style.display = status === 'STOPPED' ? '' : 'none';

      if (btnStart) {
        btnStart.disabled = timerSection.dataset.timerCanStart !== 'true' || status === 'RUNNING';
        if (btnStartLabel) {
          btnStartLabel.textContent = status === 'PAUSED' ? 'Resume' : 'Start';
        }
      }
      if (btnPause) {
        btnPause.disabled = status !== 'RUNNING';
      }
      if (btnStop) {
        btnStop.disabled = status === 'STOPPED';
      }
      clearInterval(tickInterval);
      tickInterval = status === 'RUNNING' ? setInterval(updateDisplay, 1000) : undefined;
      updateDisplay();
    };

    updateUIState(timerStatus);

    const postTimerAction = async (form) => {
      const formData = new FormData(form);
      if (timerSection.dataset.timerIteration) formData.set('expectedTimerIteration', timerSection.dataset.timerIteration);
      if (timerSection.dataset.timerSession != null) formData.set('expectedTimerSession', timerSection.dataset.timerSession);
      const cookieMatch = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]*)/);
      const csrf = form.querySelector('input[name="_csrf"]')?.value
        || document.querySelector('meta[name="_csrf"]')?.content
        || (cookieMatch ? decodeURIComponent(cookieMatch[1]) : '');
      const res = await fetch(form.action, {
        method: 'POST',
        headers: {
          'X-Requested-With': 'XMLHttpRequest',
          'Accept': 'application/json',
          'X-CSRF-TOKEN': csrf || ''
        },
        body: formData
      });
      if (!res.ok) {
        const payload = await res.json().catch(() => null);
        const error = new Error(payload?.error || 'Timer request failed. Please try again.');
        error.status = res.status;
        throw error;
      }
      const data = await res.json();
      if (data.iteration != null) timerSection.dataset.timerIteration = String(data.iteration);
      if (data.timerSessionStartedAt != null) timerSection.dataset.timerSession = data.timerSessionStartedAt;
      return data;
    };

    const setTimerButtonsDisabled = (disabled) => {
      [formStart, formPause, formStop].forEach((form) => {
        const btn = form?.querySelector('button[type="submit"]');
        if (btn) btn.disabled = disabled;
      });
    };

    formStart?.addEventListener('submit', async (e) => {
      e.preventDefault();
      const submitBtn = formStart.querySelector('button[type="submit"]');
      if (submitBtn?.disabled) return;
      try {
        const starting = timerStatus === 'STOPPED';
        if (starting && !(await window.captureTimerNote(formStart, true))) return;
        setTimerButtonsDisabled(true);
        const data = await postTimerAction(formStart);
        if (starting) void window.notifyWorkSession?.(true, data);
        timerStarted = data.timerStartedAtMillis ?? Date.now();
        timerAccumulated = data.timerAccumulatedSeconds || 0;
        totalSeconds = Math.max(0, (data.totalTimeSpentSeconds || 0) - priorSeconds);
        if (formStop) {
          formStop.dataset.sessionNote = data.timerSessionNote ?? (formStart.querySelector('input[name="note"]')?.value || '');
        }
        updateUIState('RUNNING');
        if (window.showToast) window.showToast('Timer started', 'success');
        if (window.syncGlobalTimer) window.syncGlobalTimer();
      } catch (err) {
        if (err?.status !== 429) window.showToast?.(err.message, 'error');
      } finally {
        setTimerButtonsDisabled(false);
      }
    });

    formStop?.addEventListener('submit', async (e) => {
      e.preventDefault();
      const submitBtn = formStop.querySelector('button[type="submit"]');
      if (submitBtn?.disabled) return;
      if (!(await window.captureTimerNote(formStop, false))) return;
      setTimerButtonsDisabled(true);
      try {
        const data = await postTimerAction(formStop);
        await window.notifyWorkSession?.(false, data, true);
        window.showToast?.(`Timer stopped. Total time: ${data.formattedTotalTime}`, 'success');
        window.syncGlobalTimer?.();
        window.location.reload();
      } catch (err) {
        setTimerButtonsDisabled(false);
        if (err?.status !== 429) window.showToast?.(err.message || 'Could not stop timer. Please try again.', 'error');
      }
    });

    formPause?.addEventListener('submit', async (e) => {
      e.preventDefault();
      const submitBtn = formPause.querySelector('button[type="submit"]');
      if (submitBtn?.disabled) return;
      setTimerButtonsDisabled(true);
      try {
        const data = await postTimerAction(formPause);
        timerStarted = null;
        timerAccumulated = data.timerAccumulatedSeconds || 0;
        totalSeconds = Math.max(0, (data.totalTimeSpentSeconds || 0) - priorSeconds);
        updateUIState('PAUSED');
        if (window.showToast) window.showToast('Timer paused', 'success');
        if (window.syncGlobalTimer) window.syncGlobalTimer();
      } catch (err) {
        console.error('Error pausing timer:', err);
        if (err?.status !== 429) window.showToast?.('Could not confirm the pause. Refresh to check the timer.', 'error');
      } finally {
        setTimerButtonsDisabled(false);
      }
    });
  }

  const bindEditModal = (modalId, formId, populate) => {
    const modalEl = document.getElementById(modalId);
    const formEl = document.getElementById(formId);
    if (!modalEl || !formEl) return;
    modalEl.addEventListener('show.bs.modal', (event) => {
      const trigger = event.relatedTarget;
      if (!trigger) return;
      formEl.action = trigger.dataset.action || '';
      setHiddenRedirect(formEl, historyTimelineReturnUrl() || iterationReturnUrl(trigger));
      populate(trigger, modalEl);
    });
    modalEl.addEventListener('shown.bs.modal', () => {
      modalEl.querySelector('input:not([type="hidden"]), textarea')?.focus();
    });
    modalEl.addEventListener('hidden.bs.modal', () => {
      formEl.reset();
      formEl.removeAttribute('action');
      formEl.querySelectorAll('[data-draft-url] a').forEach((link) => {
        link.hidden = true;
        link.removeAttribute('href');
      });
    });
  };

  bindEditModal('renameAttachmentModal', 'renameAttachmentForm', (trigger) => {
    const input = document.getElementById('renameAttachmentInput');
    if (input) input.value = trigger.dataset.filename || '';
  });

  bindEditModal('taskLinkModal', 'taskLinkForm', (trigger) => {
    const isEdit = trigger.dataset.mode === 'edit';
    const title = document.getElementById('taskLinkTitle');
    const submit = document.getElementById('taskLinkSubmitBtn');
    const label = document.getElementById('taskLinkLabelInput');
    const url = document.getElementById('taskLinkUrlInput');
    if (title) title.textContent = isEdit ? 'Edit reference link' : 'Add reference link';
    if (submit) submit.textContent = isEdit ? 'Save changes' : 'Save link';
    if (label) label.value = isEdit ? (trigger.dataset.label || '') : '';
    if (url) {
      url.value = isEdit ? (trigger.dataset.url || '') : '';
      url.dispatchEvent(new Event('input', { bubbles: true }));
    }
  });

  const updateEditIterationNoteCounter = () => {
    const input = document.getElementById('editIterationNoteInput');
    const counter = document.getElementById('editIterationNoteCount');
    if (input && counter) {
      counter.textContent = `${input.value.length} / ${input.maxLength}`;
    }
  };
  document.getElementById('editIterationNoteInput')?.addEventListener('input', updateEditIterationNoteCounter);

  bindEditModal('editIterationNoteModal', 'editIterationNoteForm', (trigger) => {
    const title = document.getElementById('editIterationNoteTitle');
    const label = document.getElementById('editIterationNoteLabel');
    const input = document.getElementById('editIterationNoteInput');
    const field = trigger.dataset.field || 'completionNote';
    const isTaskNotes = field === 'taskNotes';
    const existingNote = trigger.dataset.note || '';
    const verb = existingNote.trim() ? 'Edit' : 'Add';
    if (title) {
      title.textContent = trigger.dataset.iteration
        ? `${verb} Iteration ${trigger.dataset.iteration} ${isTaskNotes ? 'notes' : 'completion note'}`
        : (isTaskNotes ? `${verb} iteration notes` : `${verb} completion note`);
    }
    if (label) label.textContent = isTaskNotes ? 'Notes' : 'Completion note';
    if (input) {
      input.name = field;
      input.maxLength = isTaskNotes ? 3000 : 2000;
      input.placeholder = isTaskNotes
        ? 'Add notes for this iteration'
        : 'Summarize what was completed in this iteration';
      input.value = existingNote;
      updateEditIterationNoteCounter();
    }
  });

  bindEditModal('workSessionModal', 'workSessionForm', (trigger) => {
    const title = document.getElementById('workSessionTitle');
    const times = document.getElementById('workSessionTimes');
    const started = document.getElementById('workSessionStartedAt');
    const ended = document.getElementById('workSessionEndedAt');
    const note = document.getElementById('workSessionNote');
    const hint = document.getElementById('workSessionStopHint');
    const submit = document.getElementById('workSessionSubmit');
    if (title) title.textContent = trigger.dataset.sessionLabel ? `Edit ${trigger.dataset.sessionLabel}` : 'Edit work session';
    if (times) times.hidden = false;
    if (hint) hint.hidden = true;
    if (submit) submit.textContent = 'Save session';
    if (started) {
      started.disabled = false;
      started.required = true;
      started.value = trigger.dataset.startedAt || '';
    }
    if (ended) {
      ended.disabled = false;
      ended.required = true;
      ended.value = trigger.dataset.endedAt || '';
      ended.min = trigger.dataset.startedAt || '';
    }
    if (note) {
      note.placeholder = 'What did you work on?';
      note.value = trigger.dataset.note || '';
    }
  });

  const sessionStartInput = document.getElementById('workSessionStartedAt');
  const sessionEndInput = document.getElementById('workSessionEndedAt');
  sessionStartInput?.addEventListener('change', () => {
    if (sessionEndInput) sessionEndInput.min = sessionStartInput.value;
  });
})();
