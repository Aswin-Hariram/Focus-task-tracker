(() => {
    const workspace = document.querySelector('.lw');
    if (!workspace) return;

    const dayDialog = workspace.querySelector('#lw-day-dialog');
    const requestDialog = workspace.querySelector('#lw-request-dialog');
    const updateNoteCount = form => {
        form.querySelector('[data-note-count]').textContent = form.elements.note.value.length + ' / 200';
    };
    const formatDate = date => new Intl.DateTimeFormat(undefined, { dateStyle: 'long', timeZone: 'UTC' })
        .format(new Date(date + 'T00:00:00Z'));

    const holidayDate = workspace.querySelector('#lw-holiday-date');
    if (holidayDate) {
        const dialog = workspace.querySelector('#lw-holiday-dialog');
        const type = dialog.querySelector('#lw-holiday-type');
        const reason = dialog.querySelector('#lw-holiday-reason');
        const removeBtn = dialog.querySelector('[data-remove-holiday]');
        const list = workspace.querySelector('#lw-holidays');
        const gutter = workspace.querySelector('[data-holiday-gutter]');
        const resetBtn = workspace.querySelector('[data-reset-holidays]');
        const initialHolidays = list.value;
        const weekdayInputs = [...workspace.querySelectorAll('.lw-working-week input[name="weekdays"]')];
        const initialWeekdays = weekdayInputs.map(input => input.checked);
        const holidayListEl = workspace.querySelector('[data-holiday-list]');
        const holidayEmptyEl = workspace.querySelector('[data-holiday-empty]');
        const holidayCountEl = workspace.querySelector('[data-holiday-count]');
        const syncGutter = () => {
            if (!gutter) return;
            const count = Math.max(1, list.value.split(/\r?\n/).length);
            gutter.textContent = Array.from({ length: count }, (_, i) => i + 1).join('\n');
        };
        const shortHolidayDate = new Intl.DateTimeFormat(undefined, { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC' });
        const iconUse = name => {
            const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
            svg.setAttribute('viewBox', '0 0 24 24');
            svg.setAttribute('aria-hidden', 'true');
            const use = document.createElementNS('http://www.w3.org/2000/svg', 'use');
            use.setAttribute('href', `/images/icons.svg?v=8#${name}`);
            svg.append(use);
            return svg;
        };
        const parseEntries = () => list.value
            .split(/\r?\n/)
            .map(raw => raw.trim())
            .filter(Boolean)
            .map(line => {
                const match = line.match(/^(\d{4}-\d{2}-\d{2})(?:\s*\|\s*([^|]*))?(?:\s*\|\s*(.*))?$/);
                if (!match) return null;
                const kind = match[2]?.trim().toLowerCase() === 'optional' ? 'Optional' : 'Company';
                return { date: match[1], type: kind, reason: match[3]?.trim() || '' };
            })
            .filter(Boolean)
            .sort((a, b) => a.date.localeCompare(b.date));
        const formatHolidayShort = iso => {
            const parsed = new Date(iso + 'T00:00:00Z');
            return Number.isNaN(parsed.getTime()) ? iso : shortHolidayDate.format(parsed);
        };
        const lines = () => list.value.split(/\r?\n/);
        const matchesDate = (line, target) => line.split('|', 1)[0].trim() === target;
        const removeDate = target => {
            list.value = lines().filter(line => line.trim() && !matchesDate(line, target)).join('\n');
            renderHolidayList();
        };
        const renderHolidayList = () => {
            syncGutter();
            if (!holidayListEl) return;
            const entries = parseEntries();
            if (holidayCountEl) holidayCountEl.textContent = String(entries.length);
            if (holidayEmptyEl) holidayEmptyEl.hidden = entries.length > 0;
            holidayListEl.replaceChildren(...entries.map(entry => {
                const li = document.createElement('li');
                li.className = 'lw-holiday-item';

                const dateEl = document.createElement('span');
                dateEl.className = 'lw-holiday-item-date';
                dateEl.textContent = formatHolidayShort(entry.date);

                const badge = document.createElement('span');
                badge.className = `lw-holiday-badge ${entry.type === 'Optional' ? 'is-optional' : 'is-company'}`;
                badge.textContent = entry.type;

                const reasonEl = document.createElement('span');
                reasonEl.className = `lw-holiday-item-reason${entry.reason ? '' : ' is-empty'}`;
                reasonEl.textContent = entry.reason || 'No reason added';
                reasonEl.title = entry.reason || '';

                const actions = document.createElement('span');
                actions.className = 'lw-holiday-item-actions';

                const editBtn = document.createElement('button');
                editBtn.type = 'button';
                editBtn.className = 'lw-holiday-item-btn';
                editBtn.setAttribute('aria-label', `Edit ${entry.date}`);
                editBtn.title = 'Edit holiday';
                editBtn.append(iconUse('edit'));
                editBtn.addEventListener('click', () => {
                    holidayDate.value = entry.date;
                    openHoliday(entry.date);
                });

                const delBtn = document.createElement('button');
                delBtn.type = 'button';
                delBtn.className = 'lw-holiday-item-btn is-danger';
                delBtn.setAttribute('aria-label', `Remove ${entry.date}`);
                delBtn.title = 'Remove holiday';
                delBtn.append(iconUse('trash'));
                delBtn.addEventListener('click', () => removeDate(entry.date));

                actions.append(editBtn, delBtn);
                li.append(dateEl, badge, reasonEl, actions);
                return li;
            }));
        };
        let opener = null;
        let activeDate = '';
        const closeHolidayDialog = () => {
            if (dialog.open) dialog.close();
            if (opener?.isConnected && opener.focus) opener.focus();
            opener = null;
        };
        const openHoliday = (targetDate = holidayDate.value) => {
            if (!targetDate) {
                holidayDate.showPicker?.();
                return;
            }
            if (dialog.open) return;
            opener = document.activeElement;
            activeDate = targetDate;
            const existing = lines().find(line => matchesDate(line, activeDate));
            const entry = existing?.match(/^[^|]+(?:\|([^|]*))?(?:\|(.*))?$/);
            type.value = entry?.[1]?.trim().toLowerCase() === 'optional' ? 'Optional' : 'Company';
            reason.value = entry?.[2]?.trim() || '';
            if (removeBtn) removeBtn.hidden = !existing;
            dialog.querySelector('[data-holiday-date-label]').textContent = formatDate(activeDate);
            dialog.showModal();
            reason.focus();
        };
        holidayDate.addEventListener('change', () => {
            if (holidayDate.value) openHoliday(holidayDate.value);
        });
        workspace.querySelector('[data-edit-holiday]').addEventListener('click', () => openHoliday());
        list.addEventListener('input', renderHolidayList);
        list.addEventListener('scroll', () => {
            if (gutter) gutter.scrollTop = list.scrollTop;
        });
        resetBtn?.addEventListener('click', () => {
            list.value = initialHolidays;
            weekdayInputs.forEach((input, idx) => { input.checked = initialWeekdays[idx]; });
            renderHolidayList();
        });
        dialog.querySelector('[data-cancel-holiday]').addEventListener('click', closeHolidayDialog);
        dialog.addEventListener('cancel', event => {
            event.preventDefault();
            closeHolidayDialog();
        });
        dialog.addEventListener('click', event => {
            if (event.target === dialog) closeHolidayDialog();
        });
        removeBtn?.addEventListener('click', () => {
            if (activeDate) removeDate(activeDate);
            closeHolidayDialog();
        });
        dialog.addEventListener('keydown', event => {
            if (event.key === 'Enter' && event.target === reason) {
                event.preventDefault();
                dialog.querySelector('[data-apply-holiday]').click();
            }
        });
        dialog.querySelector('[data-apply-holiday]').addEventListener('click', () => {
            const target = activeDate || holidayDate.value;
            if (!target) return;
            const entry = [target, type.value, reason.value.trim()].join(' | ');
            const entries = lines();
            const index = entries.findIndex(line => matchesDate(line, target));
            if (index < 0) entries.push(entry);
            else entries[index] = entry;
            list.value = entries.filter(line => line.trim()).join('\n');
            renderHolidayList();
            closeHolidayDialog();
        });
        renderHolidayList();
    }

    const calendar = workspace.querySelector('[data-work-log-url]');
    if (calendar) {
        const Tooltip = window.bootstrap?.Tooltip;
        if (Tooltip) {
            for (const date of calendar.querySelectorAll('.lw-cell[title]:is(.LEAVE, .HOLIDAY, :has(.lw-optional-holiday))')) {
                const tooltip = new Tooltip(date, { container: 'body', customClass: 'lw-leave-tooltip' });
                date.addEventListener('keydown', (event) => {
                    if (event.key === 'Escape') tooltip.hide();
                });
            }
        }

        const panel = workspace.querySelector('.lw-today-panel');
        const error = workspace.querySelector('[data-work-log-error]');
        let pendingRequest;
        calendar.addEventListener('click', async event => {
            const dateLink = event.target.closest('a.lw-cell');
            if (!dateLink || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
            event.preventDefault();
            pendingRequest?.abort();
            const request = new AbortController();
            pendingRequest = request;
            const url = new URL(calendar.dataset.workLogUrl, location.href);
            url.searchParams.set('date', dateLink.dataset.day);
            panel.setAttribute('aria-busy', 'true');
            error.hidden = true;
            try {
                const response = await fetch(url, { signal: request.signal, cache: 'no-store' });
                if (!response.ok) throw new Error('Work log request failed');
                const markup = await response.text();
                if (request.signal.aborted) return;
                const updatedPanel = new DOMParser().parseFromString(markup, 'text/html').querySelector('.lw-today-panel');
                if (!updatedPanel) throw new Error('Work log panel is missing');
                panel.replaceChildren(...updatedPanel.childNodes);
                calendar.querySelector('[aria-current="date"]')?.removeAttribute('aria-current');
                dateLink.setAttribute('aria-current', 'date');
                history.replaceState(history.state, '', dateLink.href);
            } catch (failure) {
                if (!request.signal.aborted) error.hidden = false;
            } finally {
                if (pendingRequest === request) {
                    pendingRequest = null;
                    panel.removeAttribute('aria-busy');
                }
            }
        });
    }

    const updatesDialog = workspace.querySelector('#lw-day-updates-dialog');
    if (updatesDialog) {
        const heading = updatesDialog.querySelector('[data-updates-heading]');
        const status = updatesDialog.querySelector('[data-updates-status]');
        const body = updatesDialog.querySelector('[data-updates-body]');
        let pendingUpdates;

        updatesDialog.addEventListener('close', () => pendingUpdates?.abort());
        updatesDialog.addEventListener('click', (event) => {
            if (event.target === updatesDialog) updatesDialog.close();
        });
        workspace.addEventListener('click', async (event) => {
            const button = event.target.closest('[data-day-updates]');
            if (!button) return;
            pendingUpdates?.abort();
            const request = new AbortController();
            pendingUpdates = request;
            heading.textContent = formatDate(button.dataset.updatesDate);
            body.replaceChildren();
            status.hidden = false;
            status.textContent = 'Loading updates…';
            updatesDialog.showModal();

            try {
                const response = await fetch(button.dataset.dayUpdates, { signal: request.signal, cache: 'no-store' });
                if (!response.ok) throw new Error('Task updates request failed');
                const markup = await response.text();
                if (request.signal.aborted) return;
                const list = new DOMParser().parseFromString(markup, 'text/html').querySelector('[data-day-update-list]');
                if (!list) throw new Error('Task updates are missing');
                body.append(list);
                status.hidden = true;
            } catch {
                if (!request.signal.aborted) status.textContent = 'Couldn’t load updates. Close and select the date’s updates again.';
            } finally {
                if (pendingUpdates === request) pendingUpdates = undefined;
            }
        });
    }

    const rangeForm = workspace.querySelector('[data-date-range]');
    if (rangeForm) {
        const { from, to } = rangeForm.elements;
        const message = rangeForm.querySelector('[data-range-message]');
        const isoDate = /^\d{4}-\d{2}-\d{2}$/;
        rangeForm.addEventListener('change', () => {
            const complete = isoDate.test(from.value) && isoDate.test(to.value);
            const reversed = complete && from.value > to.value;
            message.hidden = !reversed;
            if (complete && !reversed) rangeForm.requestSubmit();
        });
    }

    const settingsForm = workspace.querySelector('.lw-settings');
    if (settingsForm) {
        settingsForm.addEventListener('invalid', event => {
            const disclosure = event.target.closest('details');
            if (disclosure) disclosure.open = true;
        }, true);

        const reminder = settingsForm.querySelector('[data-reminder-switch]');
        if (reminder) {
            const toggle = reminder.querySelector('input');
            const time = settingsForm.querySelector('[data-reminder-time]');
            const syncReminder = () => {
                time.disabled = !toggle.checked;
                time.required = toggle.checked;
                if (toggle.checked && !time.value) time.value = '09:00';
            };
            reminder.hidden = false;
            toggle.addEventListener('change', syncReminder);
            syncReminder();
        }

        // Snapshot persisted form values so we can warn before discarding unsaved edits.
        const snapshotSettings = () => {
            const entries = [];
            for (const el of settingsForm.elements) {
                if (!el.name || el.name === '_csrf' || el.name === 'month') continue;
                if (el.type === 'checkbox' || el.type === 'radio') {
                    entries.push(`${el.name}:${el.value}=${el.checked}`);
                } else {
                    entries.push(`${el.name}=${el.disabled ? '' : el.value}`);
                }
            }
            return entries.join('&');
        };
        const statusEl = settingsForm.querySelector('[data-settings-status]');
        const statusText = statusEl?.querySelector('span');
        let lastSaved = snapshotSettings();
        let saveTimer = null;
        let isSaving = false;
        let pendingSave = false;
        let hasUnsaved = false;

        const setStatus = (message, state = '') => {
            if (statusText) statusText.textContent = message;
            if (statusEl) {
                statusEl.classList.remove('is-dirty', 'is-saving', 'is-saved', 'is-error');
                if (state) statusEl.classList.add(state);
            }
        };

        const validateGroups = () => {
            for (const [groupName, label] of [['locations', 'work location'], ['reasons', 'inactivity reason']]) {
                const boxes = [...settingsForm.querySelectorAll(`input[name="${groupName}"]`)];
                if (boxes.length && !boxes.some(box => box.checked)) {
                    const disclosure = boxes[0].closest('details');
                    if (disclosure) disclosure.open = true;
                    setStatus(`Enable at least one ${label} to save.`, 'is-error');
                    return false;
                }
            }
            for (const el of settingsForm.elements) {
                if (el.name && !el.disabled && !el.checkValidity()) {
                    setStatus(el.validationMessage || 'Finish entering a valid value to save.', 'is-dirty');
                    return false;
                }
            }
            return true;
        };

        const runAutoSave = async () => {
            clearTimeout(saveTimer);
            const current = snapshotSettings();
            if (current === lastSaved) {
                hasUnsaved = false;
                return;
            }
            if (!validateGroups()) {
                hasUnsaved = true;
                return;
            }
            if (isSaving) {
                pendingSave = true;
                return;
            }
            isSaving = true;
            hasUnsaved = true;
            setStatus('Saving changes…', 'is-saving');
            try {
                const response = await fetch(settingsForm.action, {
                    method: 'POST',
                    body: new URLSearchParams(new FormData(settingsForm)),
                    credentials: 'same-origin',
                    headers: { Accept: 'text/html' }
                });
                if (!response.ok) throw new Error('Could not save settings.');
                const html = await response.text();
                const doc = new DOMParser().parseFromString(html, 'text/html');
                const errorBanner = doc.querySelector('.alert-danger, [role="alert"].flash-error, .flash-message.is-error');
                if (errorBanner) {
                    const msg = errorBanner.textContent.trim() || 'Could not save settings.';
                    setStatus(msg, 'is-error');
                    hasUnsaved = true;
                    return;
                }
                lastSaved = current;
                hasUnsaved = snapshotSettings() !== lastSaved;
                if (!hasUnsaved) {
                    setStatus('All changes saved.', 'is-saved');
                }
            } catch (error) {
                hasUnsaved = true;
                setStatus(error.message || 'Could not save settings. Check your connection.', 'is-error');
            } finally {
                isSaving = false;
                if (pendingSave) {
                    pendingSave = false;
                    runAutoSave();
                }
            }
        };

        const scheduleSave = delay => {
            hasUnsaved = snapshotSettings() !== lastSaved;
            if (!hasUnsaved) {
                setStatus('All changes saved.', 'is-saved');
                clearTimeout(saveTimer);
                return;
            }
            setStatus('Saving changes…', 'is-saving');
            clearTimeout(saveTimer);
            saveTimer = setTimeout(runAutoSave, delay);
        };

        settingsForm.addEventListener('change', event => {
            if (event.target.id === 'lw-holiday-date') return;
            scheduleSave(150);
        });
        settingsForm.addEventListener('input', event => {
            if (event.target.id === 'lw-holiday-date') return;
            scheduleSave(450);
        });
        settingsForm.addEventListener('click', event => {
            if (event.target.closest('[data-apply-holiday], [data-remove-holiday], [data-reset-holidays], .lw-holiday-item-btn.is-danger')) {
                setTimeout(() => scheduleSave(100), 0);
            }
        });
        settingsForm.addEventListener('submit', event => {
            event.preventDefault();
            runAutoSave();
        });
        window.addEventListener('beforeunload', event => {
            if ((hasUnsaved || isSaving) && snapshotSettings() !== lastSaved) {
                event.preventDefault();
                event.returnValue = '';
            }
        });
    }

    const previewLocation = workspace.querySelector('[data-preview-location]');
    previewLocation?.addEventListener('change', () => {
        const tile = previewLocation.closest('[data-location-preview]');
        for (const option of previewLocation.options) tile.classList.toggle(option.value, option.selected);
        tile.querySelector('use').setAttribute('href', previewLocation.selectedOptions[0].dataset.icon);
    });

    workspace.addEventListener('click', event => {
        const close = event.target.closest('[data-dialog-close]');
        if (close) close.closest('dialog').close();

        const open = event.target.closest('[data-open-dialog]');
        if (open) document.getElementById(open.dataset.openDialog).showModal();

        const logToggle = event.target.closest('[data-expand-logs]');
        if (logToggle) {
            const expand = logToggle.getAttribute('aria-expanded') === 'false';
            logToggle.setAttribute('aria-expanded', String(expand));
            logToggle.firstChild.textContent = expand ? 'Show fewer ' : 'View all ';
            for (const row of workspace.querySelectorAll('[data-extra-log]')) row.hidden = !expand;
        }

        const menuTrigger = event.target.closest('[data-menu-trigger]');
        if (menuTrigger) {
            const menu = document.getElementById(menuTrigger.getAttribute('popovertarget'));
            const bounds = menuTrigger.getBoundingClientRect();
            menu.style.setProperty('--menu-right', Math.max(8, window.innerWidth - bounds.right) + 'px');
            if (window.innerHeight - bounds.bottom >= 235) {
                menu.style.top = bounds.bottom + 4 + 'px';
                menu.style.bottom = 'auto';
            } else {
                menu.style.top = 'auto';
                menu.style.bottom = window.innerHeight - bounds.top + 4 + 'px';
            }
        }

        const remove = event.target.closest('[data-confirm-delete], [data-clear-day]');
        if (remove && !window.confirm(remove.hasAttribute('data-clear-day')
            ? 'Clear this day’s classification?'
            : 'Delete this request? Any workday classifications set by the request will be cleared. Tasks and task activity will be kept.')) {
            event.preventDefault();
        }
    });

    if (dayDialog) {
        const form = dayDialog.querySelector('form');
        const fields = form.elements;
        const sync = () => {
            const type = fields.classification.value;
            const isLeave = type === 'LEAVE';
            form.querySelector('[data-day-leave]').hidden = !isLeave;
            form.querySelector('[data-day-balance]').hidden = !isLeave;
            form.querySelector('[data-day-non-working]').hidden = type !== 'NON_WORKING';
            form.querySelector('[data-day-note-label]').textContent = isLeave ? 'Reason' : 'Note (optional)';
            fields.note.required = isLeave;
            const choice = form.querySelector('[name="classification"]:checked');
            const summary = form.querySelector('[data-day-summary]');
            const label = choice?.closest('label').querySelector('strong').textContent;
            summary.textContent = label ? formatDate(fields.day.value) + ' · ' + label : 'Choose a classification.';
            form.querySelector('[data-day-save]').disabled = !choice;
            updateNoteCount(form);
        };
        form.addEventListener('input', sync);

        workspace.addEventListener('click', event => {
            const button = event.target.closest('button[data-day]');
            if (!button) return;
            const data = button.dataset;
            form.reset();
            fields.day.value = data.day;
            fields.classification.value = data.classification || '';
            fields.reason.value = data.reason === 'BREAK' ? 'BREAK' : 'WEEKEND';
            fields.category.value = data.category || (data.reason === 'SICK' ? 'SICK' : 'ANNUAL');
            fields.halfDay.value = data.halfDay || 'false';
            fields.note.value = data.note || '';
            form.querySelector('[data-day-heading]').textContent = formatDate(data.day);
            form.querySelector('[data-clear-day]').hidden = data.logged !== 'true';
            const linked = Boolean(data.requestId);
            form.querySelector('[data-day-linked]').hidden = !linked;
            form.querySelector('[data-day-editor]').hidden = linked;
            const link = form.querySelector('[data-request-link]');
            const url = new URL(link.href);
            url.searchParams.set('month', data.day.slice(0, 7));
            url.hash = 'request-' + data.requestId;
            link.href = url;
            sync();
            dayDialog.showModal();
        });
    }

    if (requestDialog) {
        const selectAll = workspace.querySelector('[data-select-requests]');
        const selectedRows = [...workspace.querySelectorAll('[data-select-request]')];
        const rejectButton = workspace.querySelector('[data-reject-selection]');
        const syncSelection = () => {
            if (!rejectButton) return;
            const count = selectedRows.filter(row => row.checked).length;
            selectAll.checked = count === selectedRows.length;
            selectAll.indeterminate = count > 0 && !selectAll.checked;
            rejectButton.hidden = count === 0;
            rejectButton.textContent = 'Reject selected (' + count + ')';
        };
        selectAll.addEventListener('change', () => {
            for (const row of selectedRows) row.checked = selectAll.checked;
            syncSelection();
        });
        for (const row of selectedRows) row.addEventListener('change', syncSelection);
        rejectButton?.form.addEventListener('submit', event => {
            if (!window.confirm('Reject the selected requests?')) event.preventDefault();
        });
        syncSelection();

        workspace.addEventListener('change', event => {
            const filter = event.target.closest('[data-request-filter]');
            if (!filter) return;
            if (filter.hasAttribute('data-history-type')) {
                const isCategory = filter.selectedOptions[0].hasAttribute('data-category-option');
                filter.form.elements.category.value = isCategory ? filter.value : '';
                filter.form.elements.status.value = isCategory ? '' : filter.value;
            }
            filter.form.requestSubmit();
        });
        const sectionLinks = [...workspace.querySelectorAll('.lw-request-jumps a')];
        const updateSection = () => {
            const current = sectionLinks.find(link => link.hash === window.location.hash) || sectionLinks[0];
            for (const link of sectionLinks) {
                link.classList.toggle('selected', link === current);
                if (link === current) link.setAttribute('aria-current', 'location');
                else link.removeAttribute('aria-current');
            }
        };
        window.addEventListener('hashchange', updateSection);
        updateSection();

        const form = requestDialog.querySelector('form');
        const fields = form.elements;
        const body = form.querySelector('[data-request-fields]');
        const title = form.querySelector('#lw-request-title');
        const description = form.querySelector('[data-request-description]');
        const summary = form.querySelector('[data-request-summary]');
        const instructions = form.querySelector('[data-request-instructions]');
        const submit = form.querySelector('[data-request-submit]');
        const close = form.querySelector('[data-request-close]');
        const duration = form.querySelector('[data-duration]');
        const durationCard = form.querySelector('[data-duration-card]');
        const durationMeta = form.querySelector('[data-duration-meta]');
        const workweek = Number(body.dataset.workingDays);
        const holidays = new Set(Array.from(body.querySelector('template').content.children, node => node.textContent));
        const kindTones = { LEAVE: 'LEAVE', WFH: 'WFH_TAKEN', OTHER: 'OTHERS' };
        const shortDate = new Intl.DateTimeFormat(undefined, { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC' });
        const parseIsoDate = value => {
            if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) return null;
            const parsed = new Date(value + 'T00:00:00Z');
            return Number.isNaN(parsed.getTime()) || parsed.toISOString().slice(0, 10) !== value ? null : parsed;
        };
        const formatPeriod = (startValue, endValue) => startValue === endValue
            ? shortDate.format(new Date(startValue + 'T00:00:00Z'))
            : shortDate.format(new Date(startValue + 'T00:00:00Z')) + ' – ' + shortDate.format(new Date(endValue + 'T00:00:00Z'));
        const syncDurationTone = (kind, empty = false) => {
            if (!durationCard) return;
            for (const tone of ['LEAVE', 'WFH_TAKEN', 'OTHERS', 'HOLIDAY']) durationCard.classList.remove(tone);
            durationCard.classList.add(empty ? 'HOLIDAY' : (kindTones[kind] || 'OFFICE'));
        };
        let approvedPeriod;


        const sync = () => {
            const isLeave = fields.kind.value === 'LEAVE';
            form.querySelector('[data-request-leave]').hidden = !isLeave;
            fields.category.disabled = !isLeave;
            const start = parseIsoDate(fields.start.value);
            const end = parseIsoDate(fields.end.value);
            fields.start.setCustomValidity(start ? '' : 'Choose a valid start date.');
            const span = start && end ? (end - start) / 86400000 : NaN;
            const validPeriod = Number.isFinite(span) && span >= 0 && span < 366;
            fields.end.min = start ? fields.start.value : '';
            let working = 0;
            if (validPeriod) {
                for (const date = new Date(start); date <= end; date.setUTCDate(date.getUTCDate() + 1)) {
                    const weekday = (date.getUTCDay() + 6) % 7;
                    if ((workweek & (1 << weekday)) && !holidays.has(date.toISOString().slice(0, 10))) working++;
                }
            }
            if (approvedPeriod && approvedPeriod.start === fields.start.value && approvedPeriod.end === fields.end.value) {
                working = approvedPeriod.days / (approvedPeriod.halfDay === 'true' ? 0.5 : 1);
            }
            fields.end.setCustomValidity(!end ? 'Choose a valid end date.'
                : span < 0 ? 'To must be on or after From.'
                : span >= 366 ? 'Choose a period of up to 366 calendar days.'
                : !working ? 'Choose a period that includes a working day.' : '');
            fields.halfDay.setCustomValidity(fields.halfDay.checked && span !== 0
                ? 'A half-day request must cover one date.' : '');
            const days = fields.halfDay.checked && working ? 0.5 : working;
            duration.textContent = validPeriod ? days + (days === 1 ? ' day' : ' days') : '—';
            if (durationMeta) {
                if (!start || !end) {
                    durationMeta.textContent = 'Select valid request dates';
                } else if (span < 0) {
                    durationMeta.textContent = 'To date must be on or after From';
                } else if (span >= 366) {
                    durationMeta.textContent = 'Maximum 366 calendar days per request';
                } else {
                    const periodLabel = formatPeriod(fields.start.value, fields.end.value);
                    const calendarDays = Math.round(span) + 1;
                    if (!working) {
                        durationMeta.textContent = periodLabel + ' · No working days in range';
                    } else if (fields.halfDay.checked) {
                        durationMeta.textContent = periodLabel + ' · Half day';
                    } else if (working < calendarDays) {
                        durationMeta.textContent = periodLabel + ' · ' + calendarDays + ' calendar days';
                    } else {
                        durationMeta.textContent = periodLabel + (working === 1 ? ' · Full day' : ' · Working days');
                    }
                }
            }
            syncDurationTone(fields.kind.value, !validPeriod || !working);
            updateNoteCount(form);
        };
        form.addEventListener('input', event => {
            if (body.disabled) return;
            if (event.target === fields.start && parseIsoDate(fields.start.value)
                && (!parseIsoDate(fields.end.value) || fields.end.value < fields.start.value)) {
                fields.end.value = fields.start.value;
            }
            sync();
        });
        form.addEventListener('submit', event => {
            if (body.disabled) event.preventDefault();
        });
        workspace.addEventListener('click', event => {
            const button = event.target.closest('[data-request-edit], [data-request-details]');
            if (!button) return;
            window.FocusDatePicker?.init(requestDialog);
            const row = button.closest('tr');
            const data = row?.dataset || {};
            const viewing = button.hasAttribute('data-request-details');
            const approved = Boolean(data.status && data.status !== 'PENDING' && data.status !== 'REJECTED');
            button.closest('[popover]')?.hidePopover();
            form.reset();
            body.disabled = viewing;
            fields.id.value = data.id || '';
            fields.kind.value = data.kind || 'LEAVE';
            approvedPeriod = approved ? data : null;
            for (const choice of fields.kind) choice.disabled = approved && !choice.checked;
            fields.category.value = data.category || (viewing ? '' : 'ANNUAL');
            fields.start.value = data.start || workspace.dataset.today;
            fields.end.value = data.end || fields.start.value;
            fields.note.value = data.note || '';
            fields.halfDay.checked = data.halfDay === 'true';
            title.textContent = viewing ? 'View Leave Request' : approved ? 'Edit Taken Leave Log'
                : data.id ? 'Edit Leave Request' : 'New Leave Request';
            description.textContent = viewing ? 'Review the saved request and its outcome.'
                : 'Request leave or work from home for a specific period.';
            submit.hidden = viewing;
            submit.disabled = viewing;
            submit.textContent = data.id ? 'Save Changes' : 'Submit Request';
            close.textContent = viewing ? 'Close' : 'Cancel';
            summary.hidden = !viewing;
            instructions.hidden = viewing;
            if (viewing) {
                for (const output of summary.querySelectorAll('[data-detail]')) {
                    const field = output.dataset.detail;
                    output.textContent = data[field] || row.querySelector('[data-field="' + field + '"]')?.textContent.trim() || '—';
                }
                form.querySelector('[data-request-leave]').hidden = fields.kind.value !== 'LEAVE';
                duration.textContent = data.duration;
                if (durationMeta) {
                    const period = data.start && data.end ? formatPeriod(data.start, data.end) + ' · ' : '';
                    durationMeta.textContent = period + (data.halfDay === 'true' ? 'Half day' : 'Full day');
                }
                syncDurationTone(fields.kind.value, false);
                updateNoteCount(form);
            } else {
                sync();
            }
            requestDialog.showModal();
        });
    }
})();
