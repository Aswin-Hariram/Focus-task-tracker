(() => {
  const notes = document.getElementById('taskNotes');
  if (notes) {
    const status = document.getElementById('taskNotesSaveStatus');
    const csrf = document.getElementById('taskNotesCsrf').value;
    const count = document.getElementById('taskNotesCount');
    const refreshCount = () => { count.textContent = `${notes.value.length} / ${notes.maxLength}`; };
    const showSaveStatus = (message, failed = false) => {
      status.textContent = message;
      status.classList.toggle('text-danger', failed);
    };
    refreshCount();
    window.addEventListener('pageshow', refreshCount);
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
        const response = await fetch(notes.dataset.saveUrl, {
          method: 'POST',
          body: new URLSearchParams({ description, _csrf: csrf }),
          keepalive: true
        });
        if (response.status !== 204 || response.redirected) throw new Error('Notes were not saved');
        savedNotes = description;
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

    notes.addEventListener('input', (event) => {
      refreshCount();
      if (!event.isComposing) scheduleSave();
    });
    notes.addEventListener('compositionend', scheduleSave);
    notes.addEventListener('blur', saveNotes);
    document.addEventListener('visibilitychange', () => {
      if (document.hidden) saveNotes();
    });
  }

  document.getElementById('progressComposerSetNow')?.addEventListener('click', () => {
    const now = new Date();
    const recordedAt = document.getElementById('progressComposerRecordedAt');
    recordedAt.value = new Date(now.getTime() - now.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
    recordedAt.dispatchEvent(new Event('input', { bubbles: true }));
  });

  const progressStatus = document.getElementById('progressStatus');
  const progressDescription = document.getElementById('progressDescription');
  const progressCount = document.querySelector('[data-count-for="progressDescription"]');
  if (progressStatus && progressDescription && progressCount) {
    const progressLimit = progressDescription.maxLength;
    const updateDescriptionLimit = () => {
      const completing = progressStatus.value === 'COMPLETED';
      const limit = completing ? 2000 : progressLimit;
      progressDescription.maxLength = limit;
      progressDescription.setCustomValidity(completing && progressDescription.value.length > limit
        ? 'Use 2,000 characters or fewer when completing a task.'
        : '');
      progressCount.textContent = `${progressDescription.value.length} / ${limit}`;
    };
    progressStatus.addEventListener('change', updateDescriptionLimit);
    progressDescription.addEventListener('input', updateDescriptionLimit);
    progressStatus.closest('.modal').addEventListener('show.bs.modal', updateDescriptionLimit);
    window.addEventListener('pageshow', updateDescriptionLimit);
    updateDescriptionLimit();
  }

  const resourceLinkComposer = document.getElementById('taskLinkComposer');
  const resourceAddLink = document.getElementById('taskResourceAddLink');
  if (resourceLinkComposer && resourceAddLink && typeof bootstrap !== 'undefined') {
    const composer = bootstrap.Collapse.getOrCreateInstance(resourceLinkComposer, { toggle: false });
    resourceAddLink.addEventListener('click', () => {
      composer.toggle();
    });
    resourceLinkComposer.addEventListener('shown.bs.collapse', () => {
      resourceAddLink.setAttribute('aria-expanded', 'true');
      document.getElementById('linkLabel')?.focus();
    });
    resourceLinkComposer.addEventListener('hidden.bs.collapse', () => {
      resourceAddLink.setAttribute('aria-expanded', 'false');
    });
  }

  const historyTimelineReturnUrl = () => document.getElementById('history-task')
    ? window.location.pathname + window.location.search + '#history-task'
    : undefined;

  document.addEventListener('click', (event) => {
    const trigger = event.target.closest('[data-history-add-progress]');
    if (!trigger) return;
    const timeline = trigger.closest('[data-timeline-root]');
    window.promptProgressUpdate?.({
      taskId: timeline.dataset.taskId,
      chooseStatus: true,
      taskName: timeline.dataset.taskName,
      redirectUrl: historyTimelineReturnUrl(),
      onCancel: () => trigger.focus()
    });
  });

  document.addEventListener('submit', (event) => {
    const url = historyTimelineReturnUrl();
    const form = event.target;
    if (!url || !form.matches('#renameAttachmentForm, #editSessionForm, #editIterationNoteForm, [data-timeline-root] form')) return;
    let field = form.elements.namedItem('redirectUrl');
    if (!field) {
      field = document.createElement('input');
      field.type = 'hidden';
      field.name = 'redirectUrl';
      form.appendChild(field);
    }
    field.value = url;
  }, true);

  const timelineModal = document.getElementById('timelineEntryModal');
  if (timelineModal && typeof bootstrap !== 'undefined') {
    const title = document.getElementById('timelineEntryTitle');
    const body = document.getElementById('timelineEntryBody');
    let opener;
    document.addEventListener('click', (event) => {
      const card = event.target.closest('[data-timeline-card]');
      const timeline = card?.closest('[data-timeline-root]');
      if (!timeline || (event.target.closest('a, button, summary, form, .dropdown-menu') &&
          !event.target.closest('[data-timeline-open]'))) return;

      opener = card.querySelector('[data-timeline-open]');
      if (card.dataset.progressEditUrl) {
        const trigger = opener;
        window.promptProgressUpdate?.({
          taskName: timeline.dataset.taskName,
          redirectUrl: historyTimelineReturnUrl(),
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
      if (!res.ok) {
        const payload = await res.json().catch(() => null);
        throw new Error(payload?.error || 'Timer request failed. Please try again.');
      }
      return await res.json();
    };

    formStart?.addEventListener('submit', async (e) => {
      e.preventDefault();
      try {
        if (timerStatus === 'STOPPED' && !(await window.captureTimerNote(formStart, true))) return;
        const data = await postTimerAction(formStart);
        timerStarted = data.timerStartedAtMillis ?? Date.now();
        timerAccumulated = data.timerAccumulatedSeconds || 0;
        totalSeconds = data.totalTimeSpentSeconds || 0;
        updateUIState('RUNNING');
        if (window.showToast) window.showToast('Timer started', 'success');
        if (window.syncGlobalTimer) window.syncGlobalTimer();
      } catch (err) {
        window.showToast?.(err.message, 'error');
      }
    });

    formPause?.addEventListener('submit', async (e) => {
      e.preventDefault();
      try {
        const data = await postTimerAction(formPause);
        timerStarted = null;
        timerAccumulated = data.timerAccumulatedSeconds || 0;
        totalSeconds = data.totalTimeSpentSeconds || 0;
        updateUIState('PAUSED');
        if (window.showToast) window.showToast('Timer paused', 'success');
        if (window.syncGlobalTimer) window.syncGlobalTimer();
      } catch (err) {
        console.error('Error pausing timer:', err);
        formPause.submit();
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
      populate(trigger, modalEl);
    });
    modalEl.addEventListener('shown.bs.modal', () => {
      modalEl.querySelector('input:not([type="hidden"]), textarea')?.focus();
    });
  };

  bindEditModal('renameAttachmentModal', 'renameAttachmentForm', (trigger) => {
    const input = document.getElementById('renameAttachmentInput');
    if (input) input.value = trigger.dataset.filename || '';
  });

  bindEditModal('editLinkModal', 'editLinkForm', (trigger) => {
    const label = document.getElementById('editLinkLabelInput');
    const url = document.getElementById('editLinkUrlInput');
    if (label) label.value = trigger.dataset.label || '';
    if (url) {
      url.value = trigger.dataset.url || '';
      url.dispatchEvent(new Event('input', { bubbles: true }));
    }
  });

  bindEditModal('editIterationNoteModal', 'editIterationNoteForm', (trigger) => {
    const title = document.getElementById('editIterationNoteTitle');
    const input = document.getElementById('editIterationNoteInput');
    if (title) title.textContent = trigger.dataset.iteration ? `Edit Iteration ${trigger.dataset.iteration} note` : 'Edit completion note';
    if (input) input.value = trigger.dataset.note || '';
  });

  bindEditModal('editSessionModal', 'editSessionForm', (trigger) => {
    const title = document.getElementById('editSessionTitle');
    const started = document.getElementById('editSessionStartedAt');
    const ended = document.getElementById('editSessionEndedAt');
    const note = document.getElementById('editSessionNote');
    if (title) title.textContent = trigger.dataset.sessionLabel ? `Edit ${trigger.dataset.sessionLabel}` : 'Edit work session';
    if (started) started.value = trigger.dataset.startedAt || '';
    if (ended) {
      ended.value = trigger.dataset.endedAt || '';
      ended.min = trigger.dataset.startedAt || '';
    }
    if (note) note.value = trigger.dataset.note || '';
  });

  const sessionStartInput = document.getElementById('editSessionStartedAt');
  const sessionEndInput = document.getElementById('editSessionEndedAt');
  sessionStartInput?.addEventListener('change', () => {
    if (sessionEndInput) sessionEndInput.min = sessionStartInput.value;
  });
})();
