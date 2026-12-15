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

    const calendar = workspace.querySelector('[data-work-log-url]');
    if (calendar) {
        const Tooltip = window.bootstrap?.Tooltip;
        if (Tooltip) {
            for (const date of calendar.querySelectorAll('.lw-cell.LEAVE[title]')) {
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

    workspace.querySelector('.lw-settings')?.addEventListener('invalid', event => {
        const disclosure = event.target.closest('details');
        if (disclosure) disclosure.open = true;
    }, true);

    const reminder = workspace.querySelector('[data-reminder-switch]');
    if (reminder) {
        const toggle = reminder.querySelector('input');
        const time = workspace.querySelector('[data-reminder-time]');
        const sync = () => {
            time.disabled = !toggle.checked;
            time.required = toggle.checked;
            if (toggle.checked && !time.value) time.value = '10:00';
        };
        reminder.hidden = false;
        toggle.addEventListener('change', sync);
        sync();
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
            fields.classification.value = data.classification === 'HOLIDAY'
                ? 'NON_WORKING' : (data.classification || '');
            fields.reason.value = ['WEEKEND', 'PUBLIC_HOLIDAY', 'BREAK'].includes(data.reason)
                ? data.reason : (data.classification === 'HOLIDAY' ? 'PUBLIC_HOLIDAY' : 'WEEKEND');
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
