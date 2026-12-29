(() => {
  const linkSelector = [
    'a[data-progress-link-id]', '.task-detail-reference a[target="_blank"]',
    '[data-draft-link] a', '[data-saved-link-open]', '.progress-dialog-link-row a[data-open]'
  ].join(', ');

  function referenceBrand(href) {
    if (!href) return null;
    let url;
    try {
      url = new URL(href);
    } catch {
      return null;
    }
    if (!['https:', 'http:'].includes(url.protocol)) return null;
    const host = url.hostname;
    const path = url.pathname.toLowerCase();
    const on = domain => host === domain || host.endsWith(`.${domain}`);

    if ((on('docs.google.com') && path.startsWith('/spreadsheets/')) ||
        on('sheets.google.com') || on('sheets.new')) return 'google-sheets.ico';
    if ((on('docs.google.com') && path.startsWith('/document/')) || on('docs.new')) return 'google-docs.ico';
    if (on('drive.google.com') || on('drive.new')) return 'google-drive.png';
    if (on('github.com')) return 'github.png';
    if (on('gitlab.com')) return 'gitlab.png';
    if (on('bitbucket.org')) return 'bitbucket.ico';
    if (on('dropbox.com')) return 'dropbox.ico';

    const zohoHost = host.match(/^(?:(.+)\.)?(?:zoho\.(?:com(?:\.au|\.cn)?|eu|in|jp|ca|sa|uk)|zohocloud\.ca)$/);
    if (zohoHost) {
      const products = {
        sheet: 'sheet', writer: 'writer', workdrive: 'workdrive', drive: 'workdrive',
        desk: 'desk', creator: 'creator', catalyst: 'catalyst'
      };
      const subdomains = zohoHost[1]?.split('.') || [];
      const service = [...subdomains, path.split('/')[1]].find(part => Object.hasOwn(products, part));
      return service ? `zoho-${products[service]}.png` : 'zoho.ico';
    }
    return null;
  }

  function updateLinkIcon(link) {
    const row = link.closest('[data-draft-link], [data-saved-link-id], .task-detail-reference, .progress-dialog-link-row') || link;
    const fallback = row.querySelector('svg');
    if (!fallback) return;

    const filename = referenceBrand(link.getAttribute('href'));
    const existing = fallback.previousElementSibling;
    const brand = existing?.matches('.reference-brand') ? existing : null;
    if (!filename) {
      brand?.remove();
      return;
    }

    const src = `/images/link-brands/${filename}`;
    if (brand?.getAttribute('src') === src) return;
    brand?.remove();

    const logo = document.createElement('img');
    logo.className = 'reference-brand';
    logo.alt = '';
    logo.hidden = true;
    logo.addEventListener('load', () => { logo.hidden = false; }, { once: true });
    logo.addEventListener('error', () => logo.remove(), { once: true });
    logo.src = src;
    fallback.before(logo);
  }

  document.querySelectorAll(linkSelector).forEach(updateLinkIcon);
  new MutationObserver(records => {
    for (const record of records) {
      if (record.type === 'attributes') {
        if (record.target.matches(linkSelector)) updateLinkIcon(record.target);
        continue;
      }
      for (const node of record.addedNodes) {
        if (node.nodeType !== Node.ELEMENT_NODE) continue;
        if (node.matches(linkSelector)) updateLinkIcon(node);
        node.querySelectorAll(linkSelector).forEach(updateLinkIcon);
      }
    }
  }).observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['href'] });
})();

(() => {
  document.getElementById('openSignOut')?.addEventListener('click', () => {
    document.getElementById('signOutDialog').showModal();
  });

  document.querySelectorAll('[data-panel-width]').forEach((divider) => {
    const sidebar = divider.dataset.panelWidth === 'sidebar';
    const container = sidebar ? document.documentElement : divider.parentElement;
    const panel = document.getElementById(divider.getAttribute('aria-controls'));
    if (!container || !panel) return;
    const property = sidebar ? '--navigation-width' : '--feed-width';
    const storageKey = 'focus.panelWidth.' + divider.dataset.panelWidth;
    const bounds = () => {
      const rem = parseFloat(getComputedStyle(document.documentElement).fontSize) || 16;
      if (sidebar) {
        const min = 12 * rem;
        return [min, Math.max(min, window.innerWidth * 0.36)];
      }
      const width = container.clientWidth;
      const minRight = Math.min(19 * rem, width * 0.48);
      const minLeft = Math.max(width * 0.28, minRight);
      return [minLeft, Math.max(minLeft, width - 1.25 * rem - minRight)];
    };
    const sync = () => {
      const [min, max] = bounds();
      divider.setAttribute('aria-valuemin', Math.round(min));
      divider.setAttribute('aria-valuemax', Math.round(max));
      divider.setAttribute('aria-valuenow', Math.round(panel.getBoundingClientRect().width));
    };
    const resize = (width) => {
      if (!sidebar && container.clientWidth <= 0) return;
      const [min, max] = bounds();
      const pixels = Math.max(min, Math.min(max, width));
      container.style.setProperty(property, sidebar ? pixels + 'px' : (100 * pixels / container.clientWidth) + '%');
    };
    const save = () => {
      try {
        const value = container.style.getPropertyValue(property);
        if (value) localStorage.setItem(storageKey, value);
      } catch {}
    };
    try {
      const saved = localStorage.getItem(storageKey);
      if (saved && /^\d+(?:\.\d+)?(?:px|%)$/.test(saved) && CSS.supports('width', saved)) {
        container.style.setProperty(property, saved);
      }
    } catch {}
    const observer = new ResizeObserver(sync);
    observer.observe(panel);
    if (!sidebar) observer.observe(container);
    let origin;
    const stopResize = () => {
      if (origin === undefined) return;
      origin = undefined;
      document.documentElement.classList.remove('is-resizing-panels');
      save();
    };
    divider.addEventListener('pointerdown', (event) => {
      if (!event.isPrimary || event.button !== 0) return;
      event.preventDefault();
      origin = panel.getBoundingClientRect().width - event.clientX;
      document.documentElement.classList.add('is-resizing-panels');
      divider.setPointerCapture(event.pointerId);
    });
    divider.addEventListener('pointermove', (event) => {
      if (origin !== undefined && divider.hasPointerCapture(event.pointerId)) {
        resize(origin + event.clientX);
      }
    });
    divider.addEventListener('lostpointercapture', stopResize);
    divider.addEventListener('pointercancel', stopResize);
    divider.addEventListener('keydown', (event) => {
      if (!['ArrowLeft', 'ArrowRight'].includes(event.key)) return;
      event.preventDefault();
      resize(panel.getBoundingClientRect().width + (event.key === 'ArrowRight' ? 16 : -16));
      save();
    });
  });

  const download = document.querySelector('.download-menu');
  if (download) {
    document.addEventListener('click', (event) => {
      if (download.open && !download.contains(event.target)) download.open = false;
    });
    download.addEventListener('keydown', (event) => {
      if (event.key !== 'Escape' || !download.open) return;
      download.open = false;
      download.querySelector('summary').focus();
    });
    download.addEventListener('click', (event) => {
      if (event.target.closest('.download-menu-option')) {
        download.querySelector('summary').focus();
        download.open = false;
      }
    });
  }

  const sessionNotificationKey = 'focus.pendingWorkSessionNotification';
  let sessionNotificationPermission;

  function requestSessionNotificationPermission() {
    if (window.Notification?.permission === 'default' && !sessionNotificationPermission) {
      try {
        sessionNotificationPermission = Notification.requestPermission().catch(() => 'denied');
      } catch {
        // Timer actions still work if the browser blocks the permission prompt.
      }
    }
  }

  function showSessionNotification({ title, body }) {
    try {
      new Notification(title, { body });
    } catch {
      // Some browsers expose the API without supporting page notifications.
    }
  }

  window.notifyWorkSession = async (starting, data, afterReload = false) => {
    if (!data?.success || data.timerStatus !== (starting ? 'RUNNING' : 'STOPPED')) return;
    if (window.Notification?.permission === 'default') await sessionNotificationPermission;
    if (window.Notification?.permission !== 'granted') return;
    const notification = {
      title: starting ? 'Work session started' : 'Work session stopped',
      body: data.taskName || ''
    };
    if (afterReload) {
      try {
        sessionStorage.setItem(sessionNotificationKey, JSON.stringify(notification));
        return;
      } catch {
        // Show it on this page if session storage is unavailable.
      }
    }
    showSessionNotification(notification);
  };

  try {
    const pending = sessionStorage.getItem(sessionNotificationKey);
    if (pending) {
      sessionStorage.removeItem(sessionNotificationKey);
      if (window.Notification?.permission === 'granted') showSessionNotification(JSON.parse(pending));
    }
  } catch {
    // The browser may block session storage.
  }

  window.captureTimerNote = (timerForm, starting) => new Promise((resolve) => {
    const dialog = document.getElementById('workSessionModal');
    const form = document.getElementById('workSessionForm');
    const times = document.getElementById('workSessionTimes');
    const startedAt = document.getElementById('workSessionStartedAt');
    const endedAt = document.getElementById('workSessionEndedAt');
    const input = document.getElementById('workSessionNote');
    const hint = document.getElementById('workSessionStopHint');
    if (!dialog || !form || !input || !window.bootstrap?.Modal) {
      requestSessionNotificationPermission();
      resolve(true);
      return;
    }
    const modal = bootstrap.Modal.getOrCreateInstance(dialog);
    const trigger = document.activeElement;
    form.setAttribute('action', '');
    if (times) times.hidden = true;
    [startedAt, endedAt].forEach((field) => {
      if (!field) return;
      field.disabled = true;
      field.required = false;
      field.value = '';
    });
    if (hint) hint.hidden = starting;
    document.getElementById('workSessionTitle').textContent = starting ? 'Start work session' : 'Stop work session';
    document.getElementById('workSessionSubmit').textContent = starting ? 'Start session' : 'Stop and save';
    input.placeholder = starting ? 'What will you work on?' : 'What did you work on?';
    input.maxLength = 500;
    input.value = '';
    let confirmed = false;
    const save = (event) => {
      event.preventDefault();
      requestSessionNotificationPermission();
      const note = timerForm.querySelector('input[name="note"]') || document.createElement('input');
      note.type = 'hidden';
      note.name = 'note';
      note.value = input.value;
      timerForm.append(note);
      confirmed = true;
      modal.hide();
    };
    form.addEventListener('submit', save);
    dialog.addEventListener('shown.bs.modal', () => input.focus(), { once: true });
    dialog.addEventListener('hidden.bs.modal', () => {
      form.removeEventListener('submit', save);
      trigger?.focus();
      resolve(confirmed);
    }, { once: true });
    modal.show();
  });

  function initResizableTable(table) {
    const storageKey = 'focus.tableColumnWidths.' + table.dataset.resizableColumns;
    const headers = Array.from(table.tHead.rows[0].cells);
    const group = document.createElement('colgroup');
    const columns = headers.map(() => group.appendChild(document.createElement('col')));
    const minimumWidths = headers.map((header) => {
      const minimum = Number.parseFloat(getComputedStyle(header).minWidth) || 0;
      return Math.max(80, minimum);
    });
    let widths;

    const applyWidths = () => {
      columns.forEach((column, index) => { column.style.width = `${widths[index]}px`; });
      const total = widths.reduce((sum, width) => sum + width, 0);
      table.style.width = `max(100%, ${total}px)`;
      table.classList.add('table-columns-sized');
    };

    const setWidth = (index, width) => {
      widths ||= headers.map((header) => Math.round(header.getBoundingClientRect().width));
      widths[index] = Math.min(1600, Math.max(minimumWidths[index], Math.round(width)));
      applyWidths();
    };

    const saveWidths = () => {
      try {
        localStorage.setItem(storageKey, JSON.stringify(widths));
      } catch {}
    };

    table.prepend(group);
    try {
      const saved = JSON.parse(localStorage.getItem(storageKey));
      if (Array.isArray(saved) && saved.length === columns.length
          && saved.every(width => Number.isSafeInteger(width) && width > 0)) {
        widths = saved;
        applyWidths();
      }
    } catch {}

    headers.forEach((header, index) => {
      if (header.hasAttribute('data-fixed-column')) return;
      const name = header.textContent.trim();
      const handle = document.createElement('button');
      handle.type = 'button';
      handle.className = 'table-column-resize';
      handle.setAttribute('aria-label', `Resize ${name} column with the left and right arrow keys`);
      handle.title = `Resize ${name}`;
      header.classList.add('table-resizable-heading');
      header.appendChild(handle);

      let drag;
      handle.addEventListener('pointerdown', (event) => {
        if (!event.isPrimary || event.button !== 0) return;
        drag = { id: event.pointerId, x: event.clientX, width: widths?.[index] ?? header.getBoundingClientRect().width };
        handle.setPointerCapture(event.pointerId);
      });
      handle.addEventListener('pointermove', (event) => {
        if (drag?.id !== event.pointerId) return;
        const offset = event.clientX - drag.x;
        if (!offset && !drag.changed) return;
        setWidth(index, drag.width + offset);
        drag.changed = true;
      });
      handle.addEventListener('lostpointercapture', () => {
        if (drag?.changed) saveWidths();
        drag = undefined;
      });
      handle.addEventListener('keydown', (event) => {
        if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') return;
        event.preventDefault();
        const step = event.shiftKey ? 32 : 8;
        const width = widths?.[index] ?? header.getBoundingClientRect().width;
        setWidth(index, width + (event.key === 'ArrowLeft' ? -step : step));
        saveWidths();
      });
    });
  }
  document.querySelectorAll('table[data-resizable-columns]').forEach(initResizableTable);

  const sidebar = document.querySelector('#appSidebar');
  if (window.bootstrap?.Dropdown) {
    document.querySelectorAll('[data-bs-toggle="dropdown"][data-bs-boundary="viewport"]').forEach((trigger) => {
      bootstrap.Dropdown.getOrCreateInstance(trigger, {
        popperConfig: (config) => ({ ...config, strategy: 'fixed' })
      });
    });
  }
  const sidebarButtons = Array.from(document.querySelectorAll('[data-sidebar-toggle]'));
  const sidebarButton = sidebarButtons[0];
  if (sidebar && sidebarButtons.length > 0) {
    const root = document.documentElement;
    const mobileSidebar = window.matchMedia('(max-width: 991.98px)');
    const sidebarPreference = 'focus-sidebar-collapsed';
    const isOpen = () => mobileSidebar.matches
      ? document.body.classList.contains('sidebar-open')
      : !root.classList.contains('sidebar-collapsed');

    const syncSidebar = () => {
      const open = isOpen();
      if (!open && sidebar.contains(document.activeElement)) sidebarButton.focus();
      sidebar.inert = !open;
      sidebarButtons.forEach((btn) => {
        btn.setAttribute('aria-expanded', String(open));
        btn.setAttribute('aria-label', open ? 'Close sidebar' : 'Open sidebar');
        btn.title = open ? 'Close sidebar (Shift+Esc)' : 'Open sidebar (Shift+Esc)';
      });
    };

    const closeMobileSidebar = () => {
      document.body.classList.remove('sidebar-open');
      syncSidebar();
    };

    const toggleSidebar = () => {
      if (mobileSidebar.matches) {
        document.body.classList.toggle('sidebar-open');
      } else {
        const collapsed = root.classList.toggle('sidebar-collapsed');
        const sidebarMeta = document.querySelector('meta[name="workspace-sidebar"]');
        if (sidebarMeta) sidebarMeta.content = String(collapsed);
        try {
          localStorage.setItem(sidebarPreference, String(collapsed));
        } catch {
          // The toggle still works for this page when storage is unavailable.
        }
        saveWorkspacePreference({ sidebarCollapsed: collapsed });
      }
      syncSidebar();
      if (mobileSidebar.matches && isOpen()) sidebar.querySelector('[data-sidebar-close]')?.focus();
    };

    sidebarButtons.forEach((btn) => {
      btn.addEventListener('click', toggleSidebar);
    });
    document.querySelectorAll('[data-sidebar-close]').forEach((button) => {
      button.addEventListener('click', closeMobileSidebar);
    });
    mobileSidebar.addEventListener('change', closeMobileSidebar);
    document.addEventListener('keydown', (event) => {
      if (event.key !== 'Escape' || event.repeat) return;
      if (event.shiftKey && !event.ctrlKey && !event.metaKey && !event.altKey) {
        if (document.querySelector('.modal.show, dialog[open]')) return;
        event.preventDefault();
        toggleSidebar();
        return;
      }
      if (!event.shiftKey && mobileSidebar.matches && isOpen()) closeMobileSidebar();
    });
    window.addEventListener('pageshow', (event) => {
      if (!event.persisted) return;
      try {
        root.classList.toggle('sidebar-collapsed', localStorage.getItem(sidebarPreference) === 'true');
      } catch {
        // Keep the current preference when storage is unavailable.
      }
      closeMobileSidebar();
    });
    syncSidebar();
  }

  sidebar?.querySelector('a.active')?.setAttribute('aria-current', 'page');

  const csrfMeta = document.querySelector('meta[name="_csrf"]');
  const csrfToken = csrfMeta?.content;

  const getCsrfToken = () => {
    const meta = document.querySelector('meta[name="_csrf"]')?.content;
    if (meta && meta !== '') return meta;
    const cookieMatch = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]*)/);
    return cookieMatch ? decodeURIComponent(cookieMatch[1]) : (csrfToken || '');
  };

  const saveWorkspacePreference = (payload) => {
    if (!document.querySelector('meta[name="workspace-theme"]')) return;
    const token = getCsrfToken();
    if (!token || typeof fetch !== 'function') return;
    fetch('/settings/preferences', {
      method: 'POST',
      keepalive: true,
      headers: {
        'Content-Type': 'application/json',
        'X-CSRF-TOKEN': token
      },
      body: JSON.stringify(payload)
    }).catch(() => {});
  };

  const ensureCsrf = (form) => {
    const token = getCsrfToken();
    if (!token) return;
    const method = (form.getAttribute('method') || '').toUpperCase();
    if (method !== 'POST') return;
    if (!form.querySelector('input[name="_csrf"]')) {
      const input = document.createElement('input');
      input.type = 'hidden';
      input.name = '_csrf';
      input.value = token;
      form.appendChild(input);
    }
    if (form.enctype && form.enctype.includes('multipart') && form.action && !form.action.includes('_csrf=')) {
      const separator = form.action.includes('?') ? '&' : '?';
      form.action += separator + '_csrf=' + encodeURIComponent(token);
    }
  };

  document.querySelectorAll('form').forEach(ensureCsrf);

  const uploadNotice = document.getElementById('uploadNotice');
  const uploadNoticeTitle = document.getElementById('uploadNoticeTitle');
  const uploadNoticeProgress = document.getElementById('uploadNoticeProgress');
  const pendingUploads = new Set();

  uploadNotice?.addEventListener('cancel', (event) => event.preventDefault());

  const hasUploadFiles = (formData) => Array.from(formData.values())
    .some(entry => entry instanceof File && entry.name);

  function updateUploadNotice() {
    if (!uploadNotice) return;
    const upload = pendingUploads.values().next().value;
    if (!upload) {
      if (uploadNotice.open) uploadNotice.close();
      return;
    }
    uploadNoticeTitle.textContent = upload.title;
    if (upload.percent == null) {
      uploadNoticeProgress.removeAttribute('value');
    } else {
      uploadNoticeProgress.value = upload.percent;
    }
    if (!uploadNotice.open) uploadNotice.showModal();
  }

  function startUploadNotice(title) {
    const upload = { title, percent: null };
    pendingUploads.add(upload);
    updateUploadNotice();
    return upload;
  }

  function finishUploadNotice(upload) {
    pendingUploads.delete(upload);
    updateUploadNotice();
  }

  function showFormUpload(form) {
    ensureCsrf(form);
    if (form.enctype !== 'multipart/form-data' || !hasUploadFiles(new FormData(form))) return;
    const restoring = form.querySelector('input[type="file"][name="backup"]');
    startUploadNotice(restoring ? 'Uploading and restoring backup…' : 'Uploading and saving files…');
  }

  window.sendFocusUpload = (url, formData) => {
    const headers = { 'X-Requested-With': 'XMLHttpRequest', 'Accept': 'application/json' };
    const token = getCsrfToken();
    if (token) headers['X-CSRF-TOKEN'] = token;
    if (!hasUploadFiles(formData)) return fetch(url, { method: 'POST', headers, body: formData });

    const upload = startUploadNotice('Uploading files…');
    return new Promise((resolve, reject) => {
      const xhr = new XMLHttpRequest();
      xhr.open('POST', url);
      Object.entries(headers).forEach(([name, value]) => xhr.setRequestHeader(name, value));
      xhr.upload.onprogress = (event) => {
        if (!event.lengthComputable) return;
        upload.percent = Math.floor(100 * event.loaded / event.total);
        updateUploadNotice();
      };
      xhr.upload.onload = () => {
        upload.title = 'Saving files…';
        upload.percent = null;
        updateUploadNotice();
      };
      xhr.onload = () => resolve({
        ok: xhr.status >= 200 && xhr.status < 300,
        status: xhr.status,
        json: async () => JSON.parse(xhr.responseText)
      });
      xhr.onerror = () => reject(new Error('The upload connection was interrupted.'));
      xhr.onabort = () => reject(new Error('The upload was cancelled.'));
      xhr.send(formData);
    }).finally(() => finishUploadNotice(upload));
  };

  window.addEventListener('pageshow', (event) => {
    if (!event.persisted) return;
    pendingUploads.clear();
    updateUploadNotice();
  });

  /* ==========================================================
   * Filter State (Filters are not persisted across visits)
   * ========================================================== */
  const clearStoredFilters = (storage) => {
    try {
      for (let i = storage.length - 1; i >= 0; i--) {
        const key = storage.key(i);
        if (key && key.startsWith('focus_filter_')) {
          storage.removeItem(key);
        }
      }
    } catch (e) {}
  };
  clearStoredFilters(sessionStorage);
  clearStoredFilters(localStorage);

  const FilterMemory = {
    get() { return null; },
    getJSON() { return null; },
    set() {},
    remove() {}
  };

  window.FilterMemory = FilterMemory;

  const stripClearFilterParam = () => {
    const path = window.location.pathname;
    if (path !== '/tasks' && path !== '/history') return;
    const params = new URLSearchParams(window.location.search);
    if (!params.has('clear')) return;
    params.delete('clear');
    const searchStr = params.toString();
    window.history.replaceState(null, '', path + (searchStr ? '?' + searchStr : ''));
  };

  document.getElementById('taskPageSize')?.addEventListener('change', (event) => {
    event.target.form.requestSubmit();
  });

  const tasksSearchForm = document.querySelector('.tasks-list-search');
  const tasksSearchInput = tasksSearchForm?.querySelector('input[name="query"]');
  const tasksFiltersForm = document.getElementById('tasksFiltersForm');
  const tasksFiltersQuery = document.getElementById('tasksFiltersQuery');
  if (tasksSearchForm && tasksSearchInput && tasksFiltersForm && tasksFiltersQuery) {
    const syncTaskSearch = () => {
      tasksFiltersQuery.value = tasksSearchInput.value;
      tasksFiltersQuery.disabled = tasksSearchInput.value.trim() === '';
    };
    tasksSearchInput.addEventListener('input', syncTaskSearch);
    tasksFiltersForm.addEventListener('submit', syncTaskSearch);
    tasksSearchForm.addEventListener('submit', (event) => {
      event.preventDefault();
      syncTaskSearch();
      tasksFiltersForm.requestSubmit();
    });
    syncTaskSearch();
  }

  stripClearFilterParam();

  const greetingTitle = document.querySelector('.dashboard-container .greeting-title');
  if (greetingTitle) {
    const updateGreeting = () => {
      const hour = new Date().getHours();
      const greeting = hour >= 5 && hour < 12 ? 'Good Morning'
        : hour >= 12 && hour < 17 ? 'Good Afternoon'
        : 'Good Evening';
      const text = greetingTitle.textContent.replace(/^Good (Morning|Afternoon|Evening)\b/, greeting);
      if (text !== greetingTitle.textContent) greetingTitle.textContent = text;
    };
    updateGreeting();
    window.setInterval(updateGreeting, 60000);
    window.addEventListener('focus', updateGreeting);
  }

  const scrollDashboardCalendar = () => {
    const monthCalendar = document.getElementById('dashboardCalendarWeeks');
    if (!monthCalendar) return;
    const openingWeek = monthCalendar.querySelector('[data-opening-week]');
    if (openingWeek) monthCalendar.scrollTop = openingWeek.offsetTop;
  };
  scrollDashboardCalendar();

  // Dashboard Calendar Month & Year Picker Functions
  const updateMonthChips = (picker, year) => {
    const pad = (n) => String(n).padStart(2, '0');
    const selectedDateStr = picker.dataset.selectedDate || '';
    const todayStr = picker.dataset.todayDate || '';

    picker.querySelectorAll('.week-month-chip').forEach((chip) => {
      const month = parseInt(chip.dataset.month, 10);
      const parameter = picker.dataset.dateParameter || 'date';
      const monthValue = `${String(year).padStart(4, '0')}-${pad(month)}`;
      const url = new URL(chip.href);
      url.searchParams.set(parameter, parameter === 'date' ? `${monthValue}-01` : monthValue);
      chip.href = url.href;

      const isSelected = selectedDateStr.startsWith(`${year}-${pad(month)}`);
      const isCurrent = todayStr.startsWith(`${year}-${pad(month)}`);
      chip.classList.toggle('is-selected', isSelected);
      chip.classList.toggle('is-current', isCurrent && !isSelected);
    });
  };

  const renderPickerYears = (picker, explicitStart) => {
    if (!picker) return;
    const yearDisplay = picker.querySelector('.week-year-display');
    const activeYear = parseInt(yearDisplay?.textContent.trim(), 10) || new Date().getFullYear();
    const todayYear = new Date().getFullYear();

    let startYear;
    if (typeof explicitStart === 'number') {
      startYear = explicitStart;
    } else if (picker.dataset.decadeStart) {
      startYear = parseInt(picker.dataset.decadeStart, 10);
    } else {
      startYear = Math.floor(activeYear / 10) * 10;
    }
    picker.dataset.decadeStart = String(startYear);

    const endYear = startYear + 11;
    const decadeDisplay = picker.querySelector('.week-decade-display');
    if (decadeDisplay) {
      decadeDisplay.textContent = `${startYear} – ${endYear}`;
    }

    const grid = picker.querySelector('.week-years-grid');
    if (!grid) return;

    grid.innerHTML = '';
    for (let y = startYear; y <= endYear; y++) {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'week-year-chip';
      if (y === activeYear) btn.classList.add('is-selected');
      if (y === todayYear && y !== activeYear) btn.classList.add('is-current');
      btn.dataset.year = String(y);
      btn.title = `Select ${y}`;
      btn.textContent = String(y);
      grid.appendChild(btn);
    }
  };

  function flowBetweenControls(previous, next) {
    if (previous && next && previous !== next) {
      window.animateSelectionFlow(previous.getBoundingClientRect(), next);
    }
  }

  document.addEventListener('shown.bs.tab', event => {
    if (event.target.closest('.instructions-tabs')) flowBetweenControls(event.relatedTarget, event.target);
  });

  const switchMonthPickerTab = (picker, tabName, animate = true) => {
    if (!picker) return;
    const monthsView = picker.querySelector('.week-picker-view-months');
    const yearsView = picker.querySelector('.week-picker-view-years');
    const tabBtns = picker.querySelectorAll('.week-picker-tab');

    if (animate) flowBetweenControls(picker.querySelector('.week-picker-tab.active'),
      Array.from(tabBtns).find(btn => btn.dataset.tab === tabName));
    tabBtns.forEach((btn) => {
      btn.classList.toggle('active', btn.dataset.tab === tabName);
    });

    if (tabName === 'years') {
      if (monthsView) monthsView.style.display = 'none';
      if (yearsView) yearsView.style.display = '';
      renderPickerYears(picker);
    } else {
      if (yearsView) yearsView.style.display = 'none';
      if (monthsView) monthsView.style.display = '';
    }
  };

  // Initialize years grid if picker exists on page load
  const initialMonthPicker = document.querySelector('.week-month-picker');
  if (initialMonthPicker) {
    renderPickerYears(initialMonthPicker);
  }

  // When month picker dropdown is opened, reset to months view and refresh years
  document.addEventListener('show.bs.dropdown', (event) => {
    if (event.target.matches('[data-month-picker-toggle]')) {
      const picker = event.target.nextElementSibling;
      if (picker) {
        switchMonthPickerTab(picker, 'months', false);
        renderPickerYears(picker);
      }
    }
  });

  // Handle clicks inside dashboard month & year picker
  document.addEventListener('click', (event) => {
    // 1. Tab switching between Months and Years
    const tabBtn = event.target.closest('.week-picker-tab');
    if (tabBtn) {
      event.preventDefault();
      event.stopPropagation();
      const picker = tabBtn.closest('.week-month-picker');
      if (picker) switchMonthPickerTab(picker, tabBtn.dataset.tab);
      return;
    }

    // 2. Year title toggle button in Months view -> opens Years view
    const toggleYearBtn = event.target.closest('.week-year-toggle-btn');
    if (toggleYearBtn) {
      event.preventDefault();
      event.stopPropagation();
      const picker = toggleYearBtn.closest('.week-month-picker');
      if (picker) switchMonthPickerTab(picker, 'years');
      return;
    }

    // 3. Stepping years in Months view (prev/next year)
    const prevYearBtn = event.target.closest('.week-year-prev');
    const nextYearBtn = event.target.closest('.week-year-next');
    if (prevYearBtn || nextYearBtn) {
      event.preventDefault();
      event.stopPropagation();
      const picker = (prevYearBtn || nextYearBtn).closest('.week-month-picker');
      if (!picker) return;
      const yearDisplay = picker.querySelector('.week-year-display');
      if (!yearDisplay) return;
      let year = parseInt(yearDisplay.textContent.trim(), 10) || new Date().getFullYear();
      year += prevYearBtn ? -1 : 1;
      yearDisplay.textContent = String(year);
      updateMonthChips(picker, year);
      picker.dataset.decadeStart = String(Math.floor(year / 10) * 10);
      return;
    }

    // 4. Stepping decades in Years view (prev/next 12-year range)
    const decadePrev = event.target.closest('.week-decade-prev');
    const decadeNext = event.target.closest('.week-decade-next');
    if (decadePrev || decadeNext) {
      event.preventDefault();
      event.stopPropagation();
      const picker = (decadePrev || decadeNext).closest('.week-month-picker');
      if (!picker) return;
      const currentStart = parseInt(picker.dataset.decadeStart, 10) || (Math.floor((parseInt(picker.querySelector('.week-year-display')?.textContent, 10) || new Date().getFullYear()) / 10) * 10);
      const newStart = currentStart + (decadePrev ? -12 : 12);
      renderPickerYears(picker, newStart);
      return;
    }

    // 5. Selecting a year chip in the 12-year grid
    const yearChip = event.target.closest('.week-year-chip');
    if (yearChip) {
      event.preventDefault();
      event.stopPropagation();
      const picker = yearChip.closest('.week-month-picker');
      if (!picker) return;
      const chosenYear = parseInt(yearChip.dataset.year, 10);
      const yearDisplay = picker.querySelector('.week-year-display');
      if (yearDisplay) yearDisplay.textContent = String(chosenYear);
      updateMonthChips(picker, chosenYear);
      picker.dataset.decadeStart = String(Math.floor(chosenYear / 10) * 10);
      switchMonthPickerTab(picker, 'months');
      return;
    }
  });

  let calendarRequest;
  async function navigateCalendar(url, push) {
    calendarRequest?.abort();
    const request = new AbortController();
    calendarRequest = request;
    try {
      const response = await fetch(url, { signal: request.signal, cache: 'no-store' });
      if (!response.ok) throw new Error('Calendar request failed');
      const page = new DOMParser().parseFromString(await response.text(), 'text/html');
      if (request.signal.aborted) return;
      const regions = ['.week-strip-card', '.dashboard-metrics-grid', '.todays-work-card', '.completion-card', '.overdue-card']
        .map(selector => [document.querySelector(selector), page.querySelector(selector)]);
      if (regions.some(([current, next]) => !current || !next)) throw new Error('Missing dashboard content');
      const oldGrid = document.getElementById('dashboardCalendarWeeks');
      const selected = oldGrid.querySelector('.is-selected');
      const origin = selected?.getBoundingClientRect();
      const scrollTop = oldGrid.scrollTop;
      const restoreFocus = regions[0][0].contains(document.activeElement);
      completionRefresh?.abort();
      for (const [current, next] of regions) current.replaceWith(next);
      if (push && url !== location.href) history.pushState(null, '', url);
      const calendar = regions[0][1];
      window.FocusDatePicker?.init(calendar);
      initDashboardTasks();
      document.querySelectorAll('.todays-work-card table[data-resizable-columns]').forEach(initResizableTable);
      const next = calendar.querySelector('.week-day-number.is-selected');
      const grid = calendar.querySelector('#dashboardCalendarWeeks');
      if (selected?.dataset.date.slice(0, 7) === next?.dataset.date.slice(0, 7)) grid.scrollTop = scrollTop;
      else scrollDashboardCalendar();
      if (restoreFocus) next?.focus({ preventScroll: true });
      window.animateSelectionFlow(origin, next);
    } catch (error) {
      if (!request.signal.aborted) location.assign(url);
    }
  }

  document.addEventListener('click', event => {
    const link = event.target.closest('.week-strip-card a[href]');
    if (!link || event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    navigateCalendar(link.href, true);
  });

  window.addEventListener('popstate', () => {
    if (document.getElementById('dashboardCalendarWeeks')) navigateCalendar(location.href, false);
    else window.location.reload();
  });

  const taskEditor = document.querySelector('.task-editor');
  if (taskEditor) {
    const description = taskEditor.querySelector('#description');
    const counter = taskEditor.querySelector('#task-description-count');
    const reopenNotes = taskEditor.querySelector('[data-reopen-task-notes]');
    const status = taskEditor.querySelector('#status');
    if (reopenNotes && status && taskEditor.dataset.originalStatus === 'COMPLETED') {
      const currentNotes = taskEditor.querySelector('[data-existing-task-notes]');
      const newNotes = reopenNotes.querySelector('textarea');
      const reopenCounter = reopenNotes.querySelector('#task-reopen-notes-count');
      const transitionGroup = taskEditor.querySelector('[data-completion-transition-group]');
      const syncIterationNotes = () => {
        const selectedTransition = transitionGroup?.querySelector('input[name="completionTransition"]:checked')?.value || 'REOPEN';
        const reopeningNewIter = status.value !== 'COMPLETED' && selectedTransition === 'REOPEN';
        currentNotes.hidden = description.disabled = reopeningNewIter;
        reopenNotes.hidden = newNotes.disabled = !reopeningNewIter;
        if (reopenCounter && newNotes) {
          reopenCounter.textContent = `${newNotes.value.length} / ${newNotes.maxLength}`;
        }
      };
      newNotes?.addEventListener('input', () => {
        if (reopenCounter) reopenCounter.textContent = `${newNotes.value.length} / ${newNotes.maxLength}`;
      });
      transitionGroup?.querySelectorAll('input[name="completionTransition"]').forEach((input) => {
        input.addEventListener('change', syncIterationNotes);
      });
      status.addEventListener('change', syncIterationNotes);
      syncIterationNotes();
    }
    if (status) {
      const completionNoteGroup = taskEditor.querySelector('[data-completion-note-group]');
      const completionNoteInput = taskEditor.querySelector('#completionNote');
      const transitionGroup = taskEditor.querySelector('[data-completion-transition-group]');
      const transitionInputs = transitionGroup ? transitionGroup.querySelectorAll('input[name="completionTransition"]') : [];
      const syncCompletionControls = () => {
        const isCompleted = status.value === 'COMPLETED';
        if (completionNoteGroup && completionNoteInput) {
          completionNoteGroup.hidden = completionNoteInput.disabled = !isCompleted;
        }
        if (transitionGroup) {
          const showTransition = taskEditor.dataset.originalStatus === 'COMPLETED' && !isCompleted;
          transitionGroup.hidden = !showTransition;
          transitionInputs.forEach((input) => { input.disabled = !showTransition; });
        }
      };
      status.addEventListener('change', syncCompletionControls);
      syncCompletionControls();
    }
    const plannedDate = taskEditor.querySelector('#plannedDate');
    const deadline = taskEditor.querySelector('#deadline');
    description.addEventListener('input', () => {
      counter.textContent = `${description.value.length} / ${description.maxLength}`;
    });
    plannedDate.addEventListener('change', () => {
      deadline.min = plannedDate.value;
    });

    const categorySelect = taskEditor.querySelector('#categoryId');
    const categoryModal = document.getElementById('createCategoryModal');
    const categoryForm = document.getElementById('createCategoryForm');
    if (categorySelect && categoryModal && categoryForm && window.bootstrap?.Modal) {
      const categoryName = categoryForm.querySelector('#quickCategoryName');
      const categoryColor = categoryForm.querySelector('#quickCategoryColor');
      const categoryError = categoryForm.querySelector('#quickCategoryError');
      const categorySubmit = categoryForm.querySelector('#quickCategorySubmit');
      const modal = bootstrap.Modal.getOrCreateInstance(categoryModal);

      categoryModal.addEventListener('shown.bs.modal', () => categoryName.focus());
      categoryModal.addEventListener('hidden.bs.modal', () => {
        categoryForm.reset();
        categoryColor.value = '#2563EB';
        categoryColor.dispatchEvent(new Event('input', { bubbles: true }));
        categoryError.hidden = true;
        categoryError.textContent = '';
        categoryName.classList.remove('is-invalid');
      });
      categoryForm.addEventListener('submit', async (event) => {
        event.preventDefault();
        categoryError.hidden = true;
        categoryName.classList.remove('is-invalid');
        categorySubmit.disabled = true;

        try {
          const selectedIcon = categoryForm.querySelector('input[name="icon"]:checked')?.value || null;
          const response = await fetch(categorySelect.dataset.quickCreateUrl, {
            method: 'POST',
            headers: {
              'Content-Type': 'application/json',
              'Accept': 'application/json',
              'X-Requested-With': 'XMLHttpRequest',
              'X-CSRF-TOKEN': getCsrfToken()
            },
            body: JSON.stringify({ name: categoryName.value, color: categoryColor.value, icon: selectedIcon })
          });
          const data = await response.json().catch(() => null);
          if (!response.ok || !data?.id) {
            throw new Error(data?.error || 'Could not create the category. Please try again.');
          }

          const option = new Option(data.name, data.id, true, true);
          categorySelect.add(option);
          categorySelect.value = String(data.id);
          categorySelect.dispatchEvent(new Event('change', { bubbles: true }));
          modal.hide();
          window.showToast?.(`Category "${data.name}" created`, 'success');
        } catch (error) {
          categoryError.textContent = error.message || 'Could not create the category. Please try again.';
          categoryError.hidden = false;
          categoryName.classList.add('is-invalid');
          categoryName.focus();
        } finally {
          categorySubmit.disabled = false;
        }
      });
    }
  }


  const formatFileSize = (bytes) => {
    if (bytes < 1024) return `${bytes} B`;
    const units = ['KB', 'MB', 'GB', 'TB'];
    let unit = 0;
    let size = bytes / 1024;
    while (size >= 1024 && unit < units.length - 1) {
      size /= 1024;
      unit += 1;
    }
    return `${new Intl.NumberFormat(undefined, { maximumFractionDigits: 1 }).format(size)} ${units[unit]}`;
  };

  const maxUploadBytesMeta = document.querySelector('meta[name="workspace-upload-limit"]')?.content;
  const maxUploadBytes = maxUploadBytesMeta ? Number(maxUploadBytesMeta) : -1;
  const isFileOverUploadLimit = (file) =>
    Number.isFinite(maxUploadBytes) && maxUploadBytes > 0 && file && file.size > maxUploadBytes;
  const uploadLimitErrorMessage = (file) =>
    `File "${file.name}" (${formatFileSize(file.size)}) exceeds the ${formatFileSize(maxUploadBytes)} upload limit.`;

  const selectedPreviewTemplate = document.getElementById('selectedFilePreviewButton');
  const selectedPreviewUrls = new WeakMap();
  const selectedPreviewTypes = new Set([
    'application/pdf', 'image/png', 'image/jpeg', 'image/gif', 'image/webp', 'image/avif', 'image/bmp',
    'audio/mpeg', 'audio/ogg', 'audio/wav', 'audio/mp4', 'video/mp4', 'video/webm', 'video/ogg'
  ]);
  const selectedTextTypes = new Set([
    'text/plain', 'text/csv', 'text/markdown', 'text/tab-separated-values', 'application/json'
  ]);

  function configureSelectedPreview(button, file) {
    const canPreview = Boolean(file) && (
      window.FocusFilePreview
        ? window.FocusFilePreview.canPreview(file.name, file.type)
        : (selectedTextTypes.has(file.type) || selectedPreviewTypes.has(file.type))
    );
    button.hidden = !canPreview;
    button.onclick = null;
    if (!canPreview) return;
    button.title = 'Preview file';
    button.setAttribute('aria-label', `Preview ${file.name}`);
    button.onclick = () => {
      if (window.FocusFilePreview) {
        window.FocusFilePreview.open({
          name: file.name,
          contentType: file.type,
          sizeBytes: file.size,
          sourceLabel: 'Selected file',
          loadBlob: async () => file,
          onDownload: () => {
            const url = URL.createObjectURL(file);
            const anchor = document.createElement('a');
            anchor.href = url;
            anchor.download = file.name || 'file';
            document.body.appendChild(anchor);
            anchor.click();
            anchor.remove();
            setTimeout(() => URL.revokeObjectURL(url), 1000);
          }
        });
        return;
      }
      const type = selectedTextTypes.has(file.type) ? 'text/plain' : file.type;
      let url = selectedPreviewUrls.get(file);
      if (!url) {
        const preview = type === file.type ? file : file.slice(0, file.size, type);
        url = URL.createObjectURL(preview);
        selectedPreviewUrls.set(file, url);
      }
      window.open(url, '_blank', 'noopener,noreferrer');
    };
  }

  function addSelectedPreview(file, before) {
    const button = selectedPreviewTemplate.content.firstElementChild.cloneNode(true);
    configureSelectedPreview(button, file);
    if (!button.hidden) before.before(button);
  }

  const getFileBadge = (file) => {
    if (!file) return 'FILE';
    const name = file.name || file.originalName || '';
    const type = (file.type || file.contentType || '').toLowerCase();
    const extension = name.includes('.') ? name.split('.').pop().toLowerCase() : '';
    if (extension === 'pdf' || type === 'application/pdf') return 'PDF';
    if (type.startsWith('image/') || /^(png|jpe?g|webp|gif|svg|avif|heic|heif|bmp|tiff?|ico)$/.test(extension)) return 'IMG';
    if (/^(zip|rar|7z|tar|gz|bz2|xz|tgz|dmg|iso)$/.test(extension)) return 'ZIP';
    if (/^(docx?|odt|rtf)$/.test(extension)) return 'DOC';
    if (extension === 'csv') return 'CSV';
    if (/^(xlsx?|ods)$/.test(extension)) return 'XLS';
    if (/^(pptx?|odp)$/.test(extension)) return 'PPT';
    if (type.startsWith('text/') || /^(txt|md|json|xml|log|sql|java|py|js|ts|css|html)$/.test(extension)) return 'TXT';
    return 'FILE';
  };

  const renderStoredFileBadges = (root) => root.querySelectorAll('.task-editor-file-type').forEach((badge) => {
    const filename = badge.dataset.filename || '';
    const contentType = badge.dataset.contentType || '';
    const type = getFileBadge({ name: filename, type: contentType });
    badge.dataset.fileType = type;
    const icon = badge.querySelector('.supporting-file-icon');
    if (icon) {
      icon.dataset.fileType = type;
      const text = icon.querySelector('.supporting-file-type');
      if (text) text.textContent = type;
    }
  });

  renderStoredFileBadges(document);
  document.addEventListener('history:panel-updated', (event) => renderStoredFileBadges(event.target));

  if (typeof DataTransfer === 'function') {
    document.querySelectorAll('[data-supporting-files]').forEach((picker) => {
      const input = picker.querySelector('input');
      const upload = input.id === 'attachmentFile'
        ? document.getElementById('taskEditorDropzone') || picker.querySelector('.supporting-files-upload')
        : picker.querySelector('[data-supporting-files-trigger], #progressModalAddFilesBtn, .supporting-files-upload');
      if (!upload) return;
      const list = picker.querySelector('ul');
      const template = picker.querySelector('template');
      let selected = Array.from(input.files);

      const setFiles = (files) => {
        const transfer = new DataTransfer();
        files.forEach((file) => transfer.items.add(file));
        input.files = transfer.files;
        selected = Array.from(input.files);
      };

      const render = () => {
        list.replaceChildren();
        list.hidden = selected.length === 0;
        selected.forEach((file, index) => {
          const row = template.content.cloneNode(true);
          const badge = getFileBadge(file);
          const icon = row.querySelector('.supporting-file-icon');
          if (icon) icon.dataset.fileType = badge;
          const text = row.querySelector('.supporting-file-type');
          if (text) text.textContent = badge;
          row.querySelector('.supporting-file-name').textContent = file.name;
          row.querySelector('.supporting-file-size').textContent = formatFileSize(file.size) + (input.id === 'attachmentFile' ? ' · Added just now' : '');
          const remove = row.querySelector('.supporting-file-remove');
          const download = row.querySelector('.board-draft-download');
          addSelectedPreview(file, download || remove);
          if (download) {
            download.setAttribute('aria-label', `Download ${file.name}`);
            download.addEventListener('click', () => {
              const link = document.createElement('a');
              const url = URL.createObjectURL(file);
              link.href = url;
              link.download = file.name;
              link.click();
              setTimeout(() => URL.revokeObjectURL(url), 1000);
            });
          }
          remove.setAttribute('aria-label', `Remove ${file.name}`);
          remove.addEventListener('click', () => {
            setFiles(selected.filter((_, fileIndex) => fileIndex !== index));
            render();
            const next = list.querySelectorAll('.supporting-file-remove')[Math.min(index, selected.length - 1)];
            (next || upload).focus();
          });
          list.appendChild(row);
        });
      };

      const addFiles = (incoming) => {
        const valid = [];
        let firstError = null;
        Array.from(incoming).forEach((file) => {
          if (isFileOverUploadLimit(file)) {
            if (!firstError) firstError = uploadLimitErrorMessage(file);
          } else {
            valid.push(file);
          }
        });
        if (firstError) window.showToast?.(firstError, 'error');
        if (!valid.length) {
          setFiles(selected);
          return;
        }
        setFiles([...selected, ...valid]);
        render();
      };

      upload.addEventListener('click', () => input.click());
      const dropTarget = upload.closest('#task-editor-file-panel') || picker;
      window.FocusFramework.bindFileIntake(dropTarget, addFiles, {
        pasteTarget: input.form || dropTarget,
        enabled: () => upload.getClientRects().length > 0 && !input.matches(':disabled')
      });

      input.addEventListener('change', () => {
        addFiles(input.files);
      });
      input.form?.addEventListener('reset', () => {
        queueMicrotask(() => {
          selected = Array.from(input.files);
          render();
        });
      });

      input.hidden = true;
      upload.hidden = false;
      render();
    });
  }

  // Direct Task Attachments with File Uploading Pop-up and Cancel Option
  const taskUploadForms = Array.from(document.querySelectorAll('[data-task-upload-form]'));
  const fileUploadModalEl = document.getElementById('fileUploadModal');

  if (taskUploadForms.length > 0 && fileUploadModalEl && typeof bootstrap !== 'undefined') {
    const uploadModal = bootstrap.Modal.getOrCreateInstance(fileUploadModalEl);
    const modalTitle = document.getElementById('fileUploadModalTitle');
    const countEl = document.getElementById('fileUploadCount');
    const totalSizeEl = document.getElementById('fileUploadTotalSize');
    const listEl = document.getElementById('fileUploadList');
    const progressSection = document.getElementById('fileUploadProgressSection');
    const progressBar = document.getElementById('fileUploadProgressBar');
    const percentEl = document.getElementById('fileUploadPercent');
    const statusTextEl = document.getElementById('fileUploadStatusText');
    const errorAlert = document.getElementById('fileUploadErrorAlert');
    const errorMessage = document.getElementById('fileUploadErrorMessage');
    const submitBtn = document.getElementById('fileUploadSubmitBtn');
    const cancelBtn = document.getElementById('fileUploadCancelBtn');
    const closeBtn = document.getElementById('fileUploadModalCloseBtn');

    let activeXhr = null;
    let activeForm = null;
    let activeInput = null;

    const resetModalState = ({ clearFiles = true } = {}) => {
      if (activeXhr) {
        try { activeXhr.abort(); } catch (e) {}
        activeXhr = null;
      }
      if (clearFiles && activeInput) activeInput.value = '';
      if (progressSection) progressSection.style.display = 'none';
      if (progressBar) {
        progressBar.style.width = '0%';
        progressBar.className = 'progress-bar progress-bar-striped progress-bar-animated bg-primary';
      }
      progressBar?.parentElement.setAttribute('aria-valuenow', '0');
      if (closeBtn) closeBtn.disabled = false;
      if (percentEl) percentEl.textContent = '0%';
      if (errorAlert) errorAlert.style.display = 'none';
      if (submitBtn) {
        submitBtn.disabled = false;
        submitBtn.style.display = '';
      }
      if (cancelBtn) {
        cancelBtn.disabled = false;
        cancelBtn.style.display = '';
        cancelBtn.innerHTML = '<svg class="btn-icon me-1" style="width:0.9rem;height:0.9rem;" aria-hidden="true" viewBox="0 0 24 24"><use href="/images/icons.svg?v=9#close"/></svg> Cancel upload';
      }
    };

    const showUploadModal = (form, input, files) => {
      if (!files || !files.length) return;
      const oversized = Array.from(files).find(isFileOverUploadLimit);
      if (oversized) {
        input.value = '';
        window.showToast?.(uploadLimitErrorMessage(oversized), 'error');
        return;
      }
      activeForm = form;
      activeInput = input;
      resetModalState({ clearFiles: false });

      let totalBytes = 0;
      listEl.innerHTML = '';
      Array.from(files).forEach((file) => {
        totalBytes += file.size;
        const li = document.createElement('li');
        li.className = 'list-group-item d-flex justify-content-between align-items-center py-2 px-3 small';
        li.innerHTML = `
          <div class="d-flex align-items-center text-truncate me-2">
            <svg class="btn-icon me-2 text-primary" style="width:1rem;height:1rem;flex-shrink:0;" viewBox="0 0 24 24"><use href="/images/icons.svg?v=9#file-text"/></svg>
            <span class="text-truncate fw-medium text-body"></span>
          </div>
          <span class="badge bg-light text-secondary border tabular-nums ms-auto" style="flex-shrink:0;">${formatFileSize(file.size)}</span>
        `;
        li.querySelector('.text-truncate.fw-medium').textContent = file.name;
        addSelectedPreview(file, li.lastElementChild);
        listEl.appendChild(li);
      });

      countEl.textContent = `${files.length} file${files.length > 1 ? 's' : ''} selected`;
      totalSizeEl.textContent = formatFileSize(totalBytes);
      modalTitle.textContent = `Upload ${files.length} File${files.length > 1 ? 's' : ''}`;
      uploadModal.show();
    };

    const cancelAndClose = () => {
      const wasUploading = activeXhr !== null;
      resetModalState();
      uploadModal.hide();
      if (wasUploading && window.showToast) {
        window.showToast('File upload cancelled.', 'info');
      }
    };

    cancelBtn?.addEventListener('click', cancelAndClose);
    closeBtn?.addEventListener('click', cancelAndClose);

    submitBtn?.addEventListener('click', () => {
      const files = activeInput?.files;
      if (!activeForm || !files || !files.length) return;

      submitBtn.disabled = true;
      if (errorAlert) errorAlert.style.display = 'none';
      if (progressSection) progressSection.style.display = '';
      if (statusTextEl) statusTextEl.textContent = 'Uploading files…';
      if (cancelBtn) {
        cancelBtn.innerHTML = '<svg class="btn-icon me-1" style="width:0.9rem;height:0.9rem;" aria-hidden="true" viewBox="0 0 24 24"><use href="/images/icons.svg?v=9#close"/></svg> Cancel upload';
      }

      const formData = new FormData(activeForm);
      const xhr = new XMLHttpRequest();
      activeXhr = xhr;

      xhr.upload.onprogress = (e) => {
        if (e.lengthComputable) {
          const percent = Math.min(100, Math.floor((e.loaded / e.total) * 100));
          if (progressBar) progressBar.style.width = `${percent}%`;
          progressBar?.parentElement.setAttribute('aria-valuenow', String(percent));
          if (percentEl) percentEl.textContent = `${percent}%`;
        }
      };

      xhr.upload.onload = () => {
        if (progressBar) progressBar.style.width = '100%';
        progressBar?.parentElement.setAttribute('aria-valuenow', '100');
        if (percentEl) percentEl.textContent = '100%';
        if (statusTextEl) statusTextEl.textContent = 'Saving files…';
        if (cancelBtn) cancelBtn.disabled = true;
        if (closeBtn) closeBtn.disabled = true;
      };

      const showUploadError = (message) => {
        activeXhr = null;
        submitBtn.disabled = false;
        if (cancelBtn) cancelBtn.disabled = false;
        if (closeBtn) closeBtn.disabled = false;
        if (progressSection) progressSection.style.display = 'none';
        if (progressBar) {
          progressBar.style.width = '0%';
          progressBar.className = 'progress-bar progress-bar-striped progress-bar-animated bg-primary';
        }
        progressBar?.parentElement.setAttribute('aria-valuenow', '0');
        if (percentEl) percentEl.textContent = '0%';
        if (errorAlert) errorAlert.style.display = '';
        if (errorMessage) errorMessage.textContent = message;
      };

      xhr.onload = () => {
        activeXhr = null;
        if (xhr.status >= 200 && xhr.status < 300 && xhr.response?.success) {
          if (progressBar) {
            progressBar.style.width = '100%';
            progressBar.className = 'progress-bar bg-success';
          }
          if (percentEl) percentEl.textContent = '100%';
          if (statusTextEl) statusTextEl.textContent = 'Upload completed!';
          if (cancelBtn) cancelBtn.style.display = 'none';
          if (submitBtn) submitBtn.style.display = 'none';
          if (window.showToast) window.showToast('Files uploaded successfully.', 'success');
          const nextUrl = xhr.response?.redirectUrl || activeForm?.dataset.redirectUrl;
          setTimeout(() => {
            uploadModal.hide();
            if (nextUrl) {
              const targetUrl = new URL(nextUrl, window.location.href);
              if (targetUrl.pathname + targetUrl.search === window.location.pathname + window.location.search) {
                window.location.reload();
              } else {
                window.location.assign(targetUrl.href);
              }
            } else {
              window.location.reload();
            }
          }, 600);
        } else {
          showUploadError(xhr.response?.error || `Upload failed (HTTP ${xhr.status}). Please try again.`);
        }
      };

      xhr.onerror = () => showUploadError('The connection was interrupted. Check the task before retrying.');

      xhr.onabort = () => {
        activeXhr = null;
      };

      const csrf = activeForm.querySelector('input[name="_csrf"]')?.value || getCsrfToken();
      xhr.open('POST', activeForm.action);
      xhr.responseType = 'json';
      if (csrf) xhr.setRequestHeader('X-CSRF-TOKEN', csrf);
      xhr.setRequestHeader('X-Requested-With', 'XMLHttpRequest');
      xhr.send(formData);
    });

    taskUploadForms.forEach((form) => {
      const input = form.querySelector('[data-task-upload-input]');
      const trigger = form.querySelector('[data-task-upload-trigger]');
      if (!input || !trigger) return;
      input.classList.add('d-none');
      trigger.hidden = false;
      trigger.addEventListener('click', () => input.click());
      window.FocusFramework.bindFileInput(form, input);
      input.addEventListener('change', () => {
        if (input.files && input.files.length) {
          showUploadModal(form, input, input.files);
        }
      });
    });
  }


  // Global Toast & Undo Notification System
  let activeUndoHandler = null;
  const taskUndoToasts = new Map();

  window.showToast = function(message, type = 'success', options = {}) {
    if (type === 'danger' || type === 'warning') type = 'error';
    let stack = document.querySelector('.flash-stack');
    if (!stack) {
      stack = document.createElement('div');
      stack.className = 'flash-stack';
      stack.setAttribute('aria-live', 'polite');
      document.body.appendChild(stack);
    }

    const {
      actionText = null,
      onAction = null,
      duration = actionText ? 6000 : 3500,
      dismissible = true,
      taskId = null
    } = options;

    const toast = document.createElement('div');
    toast.className = `undo-toast undo-toast-${type}`;
    toast.setAttribute('role', type === 'error' ? 'alert' : 'status');
    toast.style.setProperty('--undo-duration', `${duration}ms`);

    let iconSvg = '';
    if (type === 'error') {
      iconSvg = `<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="10"/><line x1="12" y1="8" x2="12" y2="12"/><line x1="12" y1="16" x2="12.01" y2="16"/></svg>`;
    } else {
      iconSvg = `<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round"><polyline points="20 6 9 17 4 12"/></svg>`;
    }

    const hasAction = actionText && typeof onAction === 'function';
    const taskUndoKey = hasAction && taskId != null ? String(taskId) : null;
    let actionButtonHtml = '';
    if (hasAction) {
      actionButtonHtml = `
        <button type="button" class="btn-undo-action" >
          <svg class="undo-icon" viewBox="0 0 24 24" width="13" height="13" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path d="M3 7v6h6"/>
            <path d="M21 17a9 9 0 0 0-9-9 9 9 0 0 0-6 2.3L3 13"/>
          </svg>
          <span></span>
        </button>
      `;
    }

    let closeButtonHtml = '';
    if (dismissible) {
      closeButtonHtml = `
        <button type="button" class="undo-toast-close" aria-label="Dismiss notification">
          <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <line x1="18" y1="6" x2="6" y2="18"></line>
            <line x1="6" y1="6" x2="18" y2="18"></line>
          </svg>
        </button>
      `;
    }

    const progressBarHtml = duration > 0 ? `<div class="undo-toast-progress-bar" aria-hidden="true"></div>` : '';

    toast.innerHTML = `
      <div class="undo-toast-body">
        <div class="undo-toast-icon-wrap" aria-hidden="true">${iconSvg}</div>
        <div class="undo-toast-message">
          <span class="undo-toast-text"></span>
        </div>
      </div>
      <div class="undo-toast-actions">
        ${actionButtonHtml}
        ${closeButtonHtml}
      </div>
      ${progressBarHtml}
    `;

    toast.querySelector('.undo-toast-text').textContent = message;
    const action = toast.querySelector('.btn-undo-action');
    if (action) {
      action.querySelector('span').textContent = actionText;
      action.setAttribute('aria-label', actionText + ' action');
    }
    taskUndoToasts.get(taskUndoKey)?.(true);
    stack.appendChild(toast);

    let dismissTimer = null;
    let remainingTime = duration;
    let startTime = Date.now();

    const startTimer = () => {
      if (duration <= 0) return;
      startTime = Date.now();
      dismissTimer = setTimeout(dismiss, remainingTime);
    };

    const pauseTimer = () => {
      if (dismissTimer) {
        clearTimeout(dismissTimer);
        dismissTimer = null;
        remainingTime -= (Date.now() - startTime);
      }
    };

    const resumeTimer = () => {
      if (remainingTime > 0) {
        startTimer();
      } else {
        dismiss();
      }
    };

    const dismiss = (immediate = false) => {
      pauseTimer();
      if (taskUndoToasts.get(taskUndoKey) === dismiss) {
        taskUndoToasts.delete(taskUndoKey);
      }
      if (activeUndoHandler === executeAction) {
        activeUndoHandler = null;
      }
      if (toast.inert) return;
      toast.inert = true;
      if (immediate) {
        toast.remove();
        return;
      }
      toast.classList.add('is-leaving');
      const transitions = toast.getAnimations?.() ?? [];
      if (transitions.length) {
        Promise.allSettled(transitions.map((transition) => transition.finished)).then(() => toast.remove());
      } else {
        toast.remove();
      }
    };

    const executeAction = async () => {
      if (toast.inert) return;
      const btn = toast.querySelector('.btn-undo-action');
      if (btn) {
        btn.disabled = true;
        btn.innerHTML = `<span>Undoing…</span>`;
      }
      pauseTimer();
      try {
        await onAction(toast);
      } catch (err) {
        console.error('Undo action failed:', err);
      } finally {
        dismiss();
      }
    };

    if (hasAction) {
      if (taskUndoKey !== null) taskUndoToasts.set(taskUndoKey, dismiss);
      activeUndoHandler = executeAction;
      const undoBtn = toast.querySelector('.btn-undo-action');
      undoBtn?.addEventListener('click', (e) => {
        e.preventDefault();
        executeAction();
      });
    }

    toast.querySelector('.undo-toast-close')?.addEventListener('click', (e) => {
      e.preventDefault();
      dismiss();
    });

    toast.addEventListener('mouseenter', pauseTimer);
    toast.addEventListener('mouseleave', resumeTimer);

    startTimer();

    return {
      dismiss,
      toast
    };
  };

  window.showUndoToast = function(message, onUndo, options = {}) {
    return window.showToast(message, options.type || 'success', {
      ...options,
      actionText: options.actionText || 'Undo',
      onAction: onUndo
    });
  };

  // Keyboard shortcut: Cmd+Z / Ctrl+Z triggers active undo action
  document.addEventListener('keydown', (event) => {
    if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'z' && !event.shiftKey) {
      if (activeUndoHandler) {
        const tag = document.activeElement?.tagName;
        if (tag !== 'INPUT' && tag !== 'TEXTAREA') {
          event.preventDefault();
          activeUndoHandler();
        }
      }
    }
  });

  // Automatically convert any server-rendered flash messages into sleek popups
  document.querySelectorAll('.flash-stack .alert').forEach((alert) => {
    if (alert.querySelector('[data-trash-undo-restore]')) return;
    const text = alert.querySelector('span')?.textContent?.trim() || alert.textContent.trim();
    const isError = alert.classList.contains('alert-danger');
    const deletedTaskId = alert.dataset.deletedTaskId;
    const deletedTaskName = alert.dataset.deletedTaskName;
    alert.remove();

    if (text) {
      if (deletedTaskId) {
        const taskLabel = deletedTaskName ? `Task "${deletedTaskName}"` : 'Task';
        window.showToast(`${taskLabel} moved to Trash`, 'success', {
          actionText: 'Undo',
          taskId: deletedTaskId,
          duration: 7000,
          onAction: async () => {
            try {
              const token = getCsrfToken();
              const res = await fetch(`/tasks/${deletedTaskId}/undo-delete`, {
                method: 'POST',
                headers: {
                  'Content-Type': 'application/x-www-form-urlencoded',
                  'Accept': 'application/json',
                  'X-Requested-With': 'XMLHttpRequest',
                  'X-CSRF-TOKEN': token || ''
                },
                body: token ? `_csrf=${encodeURIComponent(token)}` : ''
              });

              let data = null;
              try {
                data = await res.json();
              } catch (_) {}

              if (res.ok && (data?.success !== false)) {
                window.showToast(data?.message || `${taskLabel} restored successfully`, 'success');
                setTimeout(() => window.location.reload(), 600);
              } else {
                window.showToast(data?.message || 'Could not restore task', 'error');
              }
            } catch (err) {
              console.error('Undo delete task failed:', err);
              window.showToast('Could not restore task', 'error');
            }
          }
        });
      } else {
        window.showToast(text, isError ? 'error' : 'success', {
          duration: 4500,
          dismissible: true
        });
      }
    }
  });

  // Enterprise Accessible Confirmation Dialog (Delete & Modify)
  let confirmationOpen = false;
  window.focusConfirm = function({ title, message, proceedLabel = 'Proceed', cancelLabel = 'Cancel', alternateLabel, isDestructive = true, variant }) {
    return new Promise((resolve) => {
      const modalEl = document.getElementById('focusConfirmModal');
      if (!modalEl || typeof bootstrap === 'undefined') {
        resolve(alternateLabel ? false : window.confirm(message || 'Are you sure?'));
        return;
      }

      if (confirmationOpen) {
        resolve(false);
        return;
      }
      confirmationOpen = true;
      const modal = bootstrap.Modal.getOrCreateInstance(modalEl);
      const trigger = document.activeElement;
      const isUnstar = variant === 'unstar';
      modalEl.classList.toggle('focus-confirm-unstar', isUnstar);
      const titleEl = document.getElementById('focusConfirmModalTitle');
      const msgEl = document.getElementById('focusConfirmModalMessage');
      const proceedBtn = document.getElementById('focusConfirmProceedBtn');
      const cancelBtn = document.getElementById('focusConfirmCancelBtn');
      const alternateBtn = document.getElementById('focusConfirmAlternateBtn');
      const iconBadge = document.getElementById('focusConfirmIconBadge');

      if (titleEl) titleEl.textContent = title || (isDestructive ? 'Delete Confirmation' : 'Confirm Modification');
      if (msgEl) msgEl.textContent = message || 'Are you sure you want to proceed?';
      if (cancelBtn) cancelBtn.textContent = cancelLabel;
      if (alternateBtn) {
        alternateBtn.hidden = !alternateLabel;
        alternateBtn.textContent = alternateLabel || '';
      }
      if (proceedBtn) {
        proceedBtn.disabled = true;
        proceedBtn.textContent = proceedLabel;
        proceedBtn.className = isDestructive ? 'btn btn-danger btn-sm px-3' : 'btn btn-primary btn-sm px-3';
      }

      if (iconBadge) {
        if (isUnstar) {
          iconBadge.className = 'confirm-icon-badge confirm-icon-unstar mx-auto mb-3';
          iconBadge.innerHTML = `
            <svg width="36" height="36" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M10.1 5.8L12 2L15.1 8.3L22 9.3L17.4 13.8M18 17L18.2 21L12 17.7L5.8 21L7 14.1L2 9.3L6.2 8.7"/>
              <path d="M2 2L22 22"/>
            </svg>
          `;
        } else if (variant === 'iteration-delete') {
          iconBadge.className = 'confirm-icon-badge mx-auto mb-3';
          iconBadge.innerHTML = `
            <svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M3 12a9 9 0 1 0 3-6.7L3 8m0-5v5h5"/>
              <path d="M12 7v5l3 2"/>
            </svg>
          `;
        } else if (isDestructive) {
          iconBadge.className = 'confirm-icon-badge mx-auto mb-3';
          iconBadge.innerHTML = `
            <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="M10.29 3.86L1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"/>
              <line x1="12" y1="9" x2="12" y2="13"/>
              <line x1="12" y1="17" x2="12.01" y2="17"/>
            </svg>
          `;
        } else {
          iconBadge.className = 'confirm-icon-badge confirm-icon-modify mx-auto mb-3';
          iconBadge.innerHTML = `
            <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7"/>
              <path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z"/>
            </svg>
          `;
        }
      }

      let confirmed = false;

      const handleProceed = () => {
        confirmed = true;
        modal.hide();
      };

      const handleAlternate = () => {
        confirmed = 'alternate';
        modal.hide();
      };

      const handleHidden = () => {
        proceedBtn?.removeEventListener('click', handleProceed);
        alternateBtn?.removeEventListener('click', handleAlternate);
        modalEl.removeEventListener('hidden.bs.modal', handleHidden);
        confirmationOpen = false;
        if (!confirmed) trigger?.focus();
        resolve(confirmed);
      };

      proceedBtn?.addEventListener('click', handleProceed, { once: true });
      alternateBtn?.addEventListener('click', handleAlternate, { once: true });
      modalEl.addEventListener('hidden.bs.modal', handleHidden, { once: true });

      modalEl.addEventListener('shown.bs.modal', () => {
        if (proceedBtn) proceedBtn.disabled = false;
        cancelBtn?.focus();
      }, { once: true });
      modal.show();
    });
  };

  window.focusConfirmUnstar = () => window.focusConfirm({
    title: 'Unstar this task?',
    message: 'The task will stay in your tasks after it’s removed from Starred.',
    proceedLabel: 'Unstar',
    isDestructive: false,
    variant: 'unstar'
  });

  /* ==========================================================
   * 429 Too Many Requests Popup & Global HTTP Interception
   * ========================================================== */
  let rateLimitTimerId = null;

  function parseRateLimitPayload(bodyText, contentType, retryAfterHeader, resetHeader) {
    let scope = 'Global Default';
    let retryAfter = Number.parseInt(retryAfterHeader || resetHeader || '', 10);
    let message = '';

    if (contentType && contentType.includes('application/json') && bodyText) {
      try {
        const data = JSON.parse(bodyText);
        if (data?.scope) scope = String(data.scope);
        if (Number.isFinite(Number(data?.retry_after))) {
          retryAfter = Number(data.retry_after);
        }
        if (data?.message) {
          message = String(data.message);
          if (!data?.scope) {
            const match = message.match(/Rate limit exceeded for (.+?)\.\s*(?:Try|Please)/i);
            if (match?.[1]) scope = match[1].trim();
          }
        }
      } catch {}
    } else if (bodyText) {
      const strongMatch = bodyText.match(/Rate limit exceeded for\s*<strong>([^<]+)<\/strong>/i);
      if (strongMatch?.[1]) {
        const decoder = document.createElement('textarea');
        decoder.innerHTML = strongMatch[1].trim();
        scope = decoder.value || scope;
      }
      if (!Number.isFinite(retryAfter)) {
        const secMatch = bodyText.match(/Please wait\s*(?:<[^>]+>)?(\d+)\s*seconds?/i);
        if (secMatch?.[1]) retryAfter = Number.parseInt(secMatch[1], 10);
      }
    }

    if (!Number.isFinite(retryAfter) || retryAfter < 0) retryAfter = 0;
    return { scope, retryAfter, message };
  }

  function renderRateLimitMessage(msgEl, scope, secondsRemaining) {
    if (!msgEl) return;
    msgEl.replaceChildren();
    msgEl.append('Rate limit exceeded for ');
    const strong = document.createElement('strong');
    strong.textContent = scope || 'Global Default';
    msgEl.append(strong);
    if (secondsRemaining > 0) {
      const unit = secondsRemaining === 1 ? 'second' : 'seconds';
      msgEl.append('. Please wait ');
      const waitSpan = document.createElement('span');
      waitSpan.id = 'rateLimitWait';
      waitSpan.textContent = `${secondsRemaining} ${unit}`;
      msgEl.append(waitSpan, ' before trying again.');
    } else {
      msgEl.append('. You can try again now.');
    }
  }

  window.showRateLimitModal = function({ scope = 'Global Default', retryAfter = 0, message = '' } = {}) {
    const modalEl = document.getElementById('rateLimitModal');
    if (!modalEl || typeof bootstrap === 'undefined') {
      const fallback = message || `Rate limit exceeded for ${scope}. Please wait before trying again.`;
      window.showToast?.(fallback, 'error');
      return;
    }

    if (rateLimitTimerId !== null) {
      clearInterval(rateLimitTimerId);
      rateLimitTimerId = null;
    }

    const msgEl = document.getElementById('rateLimitModalMessage');
    let remaining = Number.isFinite(Number(retryAfter)) ? Math.max(0, Math.floor(Number(retryAfter))) : 0;
    renderRateLimitMessage(msgEl, scope, remaining);

    if (remaining > 0) {
      rateLimitTimerId = window.setInterval(() => {
        remaining -= 1;
        if (remaining <= 0) {
          clearInterval(rateLimitTimerId);
          rateLimitTimerId = null;
          renderRateLimitMessage(msgEl, scope, 0);
          return;
        }
        const waitEl = document.getElementById('rateLimitWait');
        if (waitEl) {
          waitEl.textContent = `${remaining} ${remaining === 1 ? 'second' : 'seconds'}`;
        }
      }, 1000);
    }

    document.querySelectorAll('.modal.show').forEach((openModal) => {
      if (openModal !== modalEl) {
        bootstrap.Modal.getInstance(openModal)?.hide();
      }
    });

    if (!modalEl.dataset.rateLimitBound) {
      modalEl.dataset.rateLimitBound = 'true';
      modalEl.addEventListener('hidden.bs.modal', () => {
        if (rateLimitTimerId !== null) {
          clearInterval(rateLimitTimerId);
          rateLimitTimerId = null;
        }
      });
    }

    if (!modalEl.classList.contains('show')) {
      bootstrap.Modal.getOrCreateInstance(modalEl).show();
    }
  };

  if (typeof window.fetch === 'function') {
    const nativeFetch = window.fetch.bind(window);
    window.fetch = async (...args) => {
      const response = await nativeFetch(...args);
      if (response.ok && !/^(GET|HEAD)$/i.test(args[1]?.method || args[0]?.method || 'GET')) {
        document.dispatchEvent(new CustomEvent('focus:work-write', { detail: args[0]?.url || args[0] }));
      }
      if (response.status === 429) {
        try {
          const clone = response.clone();
          const contentType = clone.headers.get('Content-Type') || '';
          const retryAfterHeader = clone.headers.get('Retry-After');
          const resetHeader = clone.headers.get('X-RateLimit-Reset');
          const bodyText = await clone.text();
          window.showRateLimitModal(parseRateLimitPayload(bodyText, contentType, retryAfterHeader, resetHeader));
        } catch {
          window.showRateLimitModal();
        }
      }
      return response;
    };
  }

  if (typeof window.XMLHttpRequest === 'function') {
    const nativeXhrOpen = window.XMLHttpRequest.prototype.open;
    const xhrWrites = new WeakMap();
    window.XMLHttpRequest.prototype.open = function(method, url, ...args) {
      xhrWrites.set(this, /^(GET|HEAD)$/i.test(method) ? null : url);
      return nativeXhrOpen.call(this, method, url, ...args);
    };
    const nativeXhrSend = window.XMLHttpRequest.prototype.send;
    window.XMLHttpRequest.prototype.send = function(...args) {
      this.addEventListener('load', () => {
        const writeUrl = xhrWrites.get(this);
        if (writeUrl && this.status >= 200 && this.status < 300) {
          document.dispatchEvent(new CustomEvent('focus:work-write', { detail: writeUrl }));
        }
        if (this.status !== 429) return;
        try {
          const contentType = this.getResponseHeader('Content-Type') || '';
          const retryAfterHeader = this.getResponseHeader('Retry-After');
          const resetHeader = this.getResponseHeader('X-RateLimit-Reset');
          const bodyText = typeof this.response === 'string'
            ? this.response
            : (typeof Blob !== 'undefined' && this.response instanceof Blob)
              || (typeof ArrayBuffer !== 'undefined' && this.response instanceof ArrayBuffer)
              ? ''
              : this.response && typeof this.response === 'object'
                ? JSON.stringify(this.response)
                : (this.responseType === '' || this.responseType === 'text' ? (this.responseText || '') : '');
          window.showRateLimitModal(parseRateLimitPayload(bodyText, contentType, retryAfterHeader, resetHeader));
        } catch {
          window.showRateLimitModal();
        }
      });
      return nativeXhrSend.apply(this, args);
    };
  }

  document.addEventListener('submit', async (event) => {
    const form = event.target;
    if (event.defaultPrevented) return;

    const statusConfirmForm = !form.dataset.statusConfirmed && form.matches('[data-status-confirm="true"]');
    if (statusConfirmForm) {
      const statusField = form.elements.namedItem('status');
      const originalStatus = form.dataset.originalStatus;
      if (statusField && statusField.value && statusField.value !== originalStatus) {
        event.preventDefault();
        const taskNameField = form.elements.namedItem('name');
        const taskName = taskNameField?.value?.trim() || 'this task';
        const newStatus = statusField.options[statusField.selectedIndex]?.text || statusField.value;
        const confirmed = await window.focusConfirm({
          title: 'Change task status?',
          message: `Change ${taskName} from ${originalStatus.replaceAll('_', ' ').toLowerCase()} to ${newStatus}? Supporting notes and materials in this form will be saved.`,
          proceedLabel: `Change to ${newStatus}`,
          isDestructive: false
        });
        if (!confirmed) return;
        form.dataset.confirmed = 'true';
        form.dataset.statusConfirmed = 'true';
        form.requestSubmit();
        return;
      }
    }

    const directStatusForm = form.matches('[data-overdue-completion]')
      || (!form.dataset.statusConfirmed && form.action.match(/\/tasks\/\d+\/status(?:$|\?)/));
    if (directStatusForm && window.promptProgressUpdate) {
      event.preventDefault();
      const actionMatch = form.action.match(/\/tasks\/(\d+)\/status/);
      const statusField = form.elements.namedItem('status');
      const taskId = actionMatch?.[1];
      const targetStatus = statusField?.value || 'COMPLETED';
      const row = form.closest('tr');
      const taskName = row?.querySelector('.overdue-task-name, .task-name, .tasks-name')?.textContent?.trim()
        || 'this task';
      window.promptProgressUpdate({
        taskId,
        taskName,
        moveStatus: targetStatus,
        redirectUrl: form.elements.namedItem('redirectUrl')?.value || window.location.pathname,
        opener: form.querySelector('button[type="submit"]'),
        onComplete: async (body) => {
          if (!body.get('_csrf')) {
            const csrf = form.elements.namedItem('_csrf')?.value || getCsrfToken();
            if (csrf) body.set('_csrf', csrf);
          }
          body.set('keepCurrentStatus', 'true');
          const response = await window.sendFocusUpload(`/tasks/${taskId}/progress`, body);
          if (!response.ok) {
            if (response.status !== 429) {
              showToast('Could not change the task status. Please try again.', 'error');
            }
            return false;
          }
          window.location.href = form.elements.namedItem('redirectUrl')?.value || `/tasks/${taskId}`;
        },
        onCancel: () => form.querySelector('button[type="submit"]')?.focus()
      });
      return;
    }

    if (!form.matches('[data-confirm]') || form.dataset.confirmed === 'true') return;
    event.preventDefault();
    let message = form.dataset.confirm;
    if (form.hasAttribute('data-iteration-delete-preview')) {
      if (form.dataset.previewPending === 'true') return;
      form.dataset.previewPending = 'true';
      try {
        const url = new URL(form.action);
        url.pathname = url.pathname.replace(/\/delete$/, '/deletion-preview');
        for (const name of ['expectedIterationId', 'expectedTaskVersion']) {
          const value = form.elements.namedItem(name)?.value;
          if (value) url.searchParams.set(name, value);
        }
        const response = await fetch(url, { headers: { Accept: 'application/json' }, cache: 'no-store' });
        const impact = await response.json();
        if (!response.ok) throw new Error(impact.error || 'Could not review the iteration. Refresh the task and try again.');
        let revision = form.elements.namedItem('iterationRemovalRevision');
        if (!revision) {
          revision = document.createElement('input');
          revision.type = 'hidden';
          revision.name = 'iterationRemovalRevision';
          form.append(revision);
        }
        revision.value = impact.revision;
        message = `${message} Affected records include ${impact.sessions} work sessions (${impact.seconds} seconds), ${impact.updates} progress updates, ${impact.files} files, and ${impact.links} links.`;
      } catch (error) {
        showToast(error.message, 'error');
        return;
      } finally {
        delete form.dataset.previewPending;
      }
    }
    const lower = message.toLowerCase();
    const movingToTrash = form.hasAttribute('data-trash-task');
    const isDel = movingToTrash || lower.includes('delete') || lower.includes('permanently') || lower.includes('remove');
    const isMod = lower.includes('modify') || lower.includes('save') || lower.includes('changes') || lower.includes('update') || lower.includes('edit');

    const title = movingToTrash ? 'Move to Trash?' : isDel ? 'Confirm Delete' : (isMod ? 'Confirm Modification' : 'Confirm Action');
    const proceedLabel = movingToTrash ? 'Move to Trash' : isDel ? 'Delete' : (isMod ? 'Save changes' : 'Proceed');
    let isDestructive = isDel || lower.includes('replace') || lower.includes('restore');

    const confirmed = form.dataset.confirmVariant === 'unstar'
      ? await window.focusConfirmUnstar()
      : await window.focusConfirm({ title, message, proceedLabel, isDestructive });
    if (confirmed) {
      form.dataset.confirmed = 'true';
      const action = form.getAttribute('action') || '';
      const row = form.closest('tr');
      if (action.match(/\/tasks\/\d+\/delete$/) && row && !row.closest('#dashboardTaskList')) {
        if (row.dataset.deleting === 'true') return;
        row.dataset.deleting = 'true';
        const taskId = action.match(/\/tasks\/(\d+)\/delete$/)[1];
        const taskName = row.querySelector('.tasks-name a, .task-title-link')?.textContent?.trim() || 'Task';
        const csrf = form.querySelector('input[name="_csrf"]')?.value || getCsrfToken();

        try {
          const formData = new URLSearchParams();
          if (csrf) formData.append('_csrf', csrf);

          const res = await fetch(action, {
            method: 'POST',
            headers: {
              'Content-Type': 'application/x-www-form-urlencoded',
              'Accept': 'application/json',
              'X-Requested-With': 'XMLHttpRequest',
              'X-CSRF-TOKEN': csrf || ''
            },
            body: formData.toString()
          });

          const data = await res.json().catch(() => null);
          if (res.status === 429) return;
          if (!res.ok || !data?.success) throw new Error(data?.message || 'Could not delete the task.');

          window.syncGlobalTimer?.();
          const tabs = row.closest('main')?.querySelector('.workspace-status-tabs');
          for (const count of tabs?.querySelectorAll('[data-task-count]') || []) {
            if (count.dataset.taskCount === 'ALL' || count.dataset.taskCount === row.dataset.taskStatus) {
              count.textContent = Math.max(0, Number(count.textContent) - 1);
            }
          }
          if (row.contains(document.activeElement)) {
            const nearbyRow = row.nextElementSibling || row.previousElementSibling;
            nearbyRow?.querySelector('.tasks-name a, .task-title-link')?.focus();
          }
          row.inert = true;
          const hideRow = () => { row.hidden = true; };
          if (row.animate && !window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
            const motion = getComputedStyle(row);
            const duration = Number.parseFloat(motion.getPropertyValue('--motion-fast')) || 150;
            const easing = motion.getPropertyValue('--ease-exit').trim() || 'ease-out';
            row.animate([{ opacity: 1 }, { opacity: 0 }], { duration, easing })
              .finished.then(hideRow, hideRow);
          } else {
            hideRow();
          }

          window.showToast(`Task "${taskName}" moved to Trash`, 'success', {
            actionText: 'Undo',
            taskId,
            duration: 7000,
            onAction: async () => {
              try {
                const token = csrf || getCsrfToken();
                const revertRes = await fetch(`/tasks/${taskId}/undo-delete`, {
                  method: 'POST',
                  headers: {
                    'Content-Type': 'application/x-www-form-urlencoded',
                    'Accept': 'application/json',
                    'X-Requested-With': 'XMLHttpRequest',
                    'X-CSRF-TOKEN': token || ''
                  },
                  body: token ? `_csrf=${encodeURIComponent(token)}` : ''
                });

                let data = null;
                try {
                  data = await revertRes.json();
                } catch (_) {}

                if (revertRes.ok && (data?.success !== false)) {
                  window.showToast(data?.message || `Task "${taskName}" restored`, 'success');
                  setTimeout(() => window.location.reload(), 600);
                } else {
                  window.showToast(data?.message || 'Could not restore task', 'error');
                }
              } catch (err) {
                console.error('Undo delete failed:', err);
                window.showToast('Could not restore task', 'error');
              }
            }
          });
          return;
        } catch (err) {
          delete row.dataset.deleting;
          delete form.dataset.confirmed;
          window.showToast(err.message || 'Could not delete the task.', 'error');
          return;
        }
      }
      if (form.requestSubmit) {
        form.requestSubmit();
      } else {
        showFormUpload(form);
        form.submit();
      }
    }
  });

  // Discard modifications confirmation for edit forms
  const taskForm = document.querySelector('form[action*="/tasks/save"]');
  if (taskForm) {
    let isDirty = false;
    taskForm.querySelectorAll('input:not([type="hidden"]), textarea, select').forEach((input) => {
      input.addEventListener('change', () => { isDirty = true; });
      input.addEventListener('input', () => { isDirty = true; });
    });

    taskForm.querySelectorAll('a[href*="/tasks"]').forEach((cancelBtn) => {
      cancelBtn.addEventListener('click', async (e) => {
        if (isDirty) {
          e.preventDefault();
          const discard = await window.focusConfirm({
            title: 'Discard Modifications',
            message: 'You have unsaved modifications. Are you sure you want to discard them?',
            proceedLabel: 'Discard',
            isDestructive: true
          });
          if (discard) {
            window.location.href = cancelBtn.href;
          }
        }
      });
    });
  }

  document.addEventListener('submit', (event) => {
    const form = event.target;
    if (!(form instanceof HTMLFormElement) || form.method === 'dialog') return;
    if (event.defaultPrevented) return;
    if (form.classList.contains('is-submitting')) {
      event.preventDefault();
      return;
    }
    showFormUpload(form);
    form.classList.add('is-submitting');
    form.setAttribute('aria-busy', 'true');
    form.querySelectorAll('button[type="submit"]:enabled').forEach((button) => {
      // Keep named submitters enabled so their name and value reach the server.
      if (button === event.submitter && button.name) return;
      button.dataset.submitGuard = 'true';
      button.disabled = true;
    });
  });

  window.addEventListener('pageshow', () => {
    document.querySelectorAll('form.is-submitting').forEach(form => {
      form.classList.remove('is-submitting');
      form.removeAttribute('aria-busy');
      form.querySelectorAll('[data-submit-guard]').forEach(button => {
        button.disabled = false;
        delete button.dataset.submitGuard;
      });
    });
  });

  const deadline = document.querySelector('#deadline');
  const planned = document.querySelector('#plannedDate');
  planned?.addEventListener('change', () => { if (deadline) deadline.min = planned.value; });

  // Theme management
  const setTheme = window.FocusTheme.set;

  document.querySelectorAll('[data-theme-set]').forEach((btn) => {
    btn.addEventListener('click', () => {
      setTheme(btn.dataset.themeSet);
    });
  });

  if (document.querySelector('[data-workspace-reset="true"]')) setTheme('auto', false);

  const themePromptChecks = [];
  if (window.bootstrap?.Modal) {
    document.querySelectorAll('[data-theme-prompt]').forEach((prompt) => {
      const period = prompt.dataset.themePrompt;
      const applyButton = prompt.querySelector('[data-theme-prompt-apply]');
      const target = applyButton.dataset.themePromptApply;
      const promptKey = `focus-${period}-theme-prompt`;
      const modal = bootstrap.Modal.getOrCreateInstance(prompt);
      let shownDay;
      let previousFocus;

      function showPrompt() {
        const now = new Date();
        const hour = now.getHours();
        const inPromptWindow = period === 'morning' ? hour >= 5 && hour < 12 : hour >= 18;
        if (document.hidden || !inPromptWindow || document.documentElement.dataset.theme === target
            || document.querySelector('.modal.show, dialog[open]')) return;

        const today = `${now.getFullYear()}-${now.getMonth() + 1}-${now.getDate()}`;
        if (shownDay === today) return;
        try {
          if (localStorage.getItem(promptKey) === today) return;
          localStorage.setItem(promptKey, today);
        } catch {
          // Still limit the prompt to once per day while this page is open.
        }
        shownDay = today;
        previousFocus = document.activeElement;
        modal.show();
      }

      themePromptChecks.push(() => {
        if (navigator.locks) {
          navigator.locks.request(promptKey, showPrompt).catch(showPrompt);
        } else {
          showPrompt();
        }
      });
      applyButton.addEventListener('click', () => setTheme(target));
      prompt.addEventListener('hidden.bs.modal', () => {
        const focusTarget = previousFocus === document.body ? document.querySelector('[data-theme-toggle]') : previousFocus;
        focusTarget?.focus();
      });
    });
  }
  if (themePromptChecks.length) {
    const checkThemePrompts = () => themePromptChecks.forEach((check) => check());
    document.addEventListener('visibilitychange', checkThemePrompts);
    window.addEventListener('focus', checkThemePrompts);
    window.setInterval(checkThemePrompts, 30000);
    checkThemePrompts();
  }

  const searchInput = document.querySelector('#topbarSearchInput');
  const searchPanel = document.querySelector('#topbarSearchSuggestions');
  if (searchInput && searchPanel) {
    const form = searchInput.form;
    const field = form.elements.field;
    const clear = form.querySelector('.search-clear');
    const results = searchPanel.querySelector('.search-suggestions-results');
    const status = searchPanel.querySelector('.search-suggestions-status');
    const viewAll = searchPanel.querySelector('.search-suggestions-all');
    const moreButton = searchPanel.querySelector('.search-suggestions-more');
    const scrollEnd = results.querySelector('.search-scroll-end');
    const star = searchPanel.querySelector('[data-search-star]');
    const taskIcon = searchPanel.querySelector('[data-search-task-icon]');
    const groups = Object.fromEntries([...results.querySelectorAll('[data-search-results]')]
      .map((list) => [list.dataset.searchResults, list]));
    const facetBar = searchPanel.querySelector('.search-facets');
    const pageHeading = searchPanel.querySelector('#searchPageGroup');
    const pages = [...searchPanel.querySelector('[data-search-pages]').content.querySelectorAll('li')];
    const leaveIcon = searchPanel.querySelector('[data-search-leave-icon]');
    const rememberIcon = searchPanel.querySelector('[data-search-remember-icon]');
    const facets = [...searchPanel.querySelectorAll('[data-search-field]')];
    const isMac = /Mac|iPhone|iPad/.test(navigator.platform);
    form.querySelector('.search-kbd').textContent = isMac ? '⌘ K' : 'Ctrl K';
    searchPanel.querySelector('[data-search-new-tab]').textContent = isMac ? '⌘ ↵' : 'Ctrl ↵';
    clear.hidden = !searchInput.value;
    let search;
    let debounce;
    let currentCounts;

    const scrollObserver = new IntersectionObserver(([entry]) => {
      if (entry?.isIntersecting && search?.started && !search.sources.some((source) => source.failed)) {
        loadMore();
      }
    }, { root: results });

    const cancelRequest = () => {
      clearTimeout(debounce);
      scrollObserver.unobserve(scrollEnd);
      search?.controller.abort();
      search = undefined;
    };

    const closeSearch = () => {
      cancelRequest();
      searchPanel.hidden = true;
    };

    const updateFacets = (counts = {}) => {
      facets.forEach((button) => {
        const key = button.dataset.searchField;
        button.setAttribute('aria-pressed', String(key === field.value));
        button.querySelector('[data-search-count]').textContent = counts[key] == null ? '' : `(${counts[key]})`;
      });
    };

    const appendExcerpt = (element, excerpt) => {
      const highlight = document.createElement('mark');
      highlight.textContent = excerpt.match;
      element.append(excerpt.before, highlight, excerpt.after);
    };

    const renderSearchHit = (match) => {
      const item = document.createElement('li');
      const link = document.createElement('a');
      link.href = match.url;

      const indicator = document.createElement('span');
      indicator.className = 'search-result-star';
      indicator.classList.toggle('is-starred', match.starred);
      if (match.starred) indicator.setAttribute('aria-label', 'Starred');
      indicator.append((match.starred ? star : taskIcon).content.cloneNode(true));

      const body = document.createElement('span');
      body.className = 'search-result-body';
      const name = document.createElement('strong');
      if (match.evidence?.title) {
        appendExcerpt(name, match.evidence.text);
      } else {
        name.textContent = match.name;
      }
      const category = document.createElement('small');
      category.textContent = match.category;
      body.append(name, category);
      if (match.evidence && !match.evidence.title) {
        const snippet = document.createElement('small');
        const label = document.createElement('b');
        label.textContent = match.evidence.field;
        snippet.append(label, ' · ');
        appendExcerpt(snippet, match.evidence.text);
        body.append(snippet);
      }

      const badge = document.createElement('span');
      badge.className = 'status-pill status-' + match.status;
      badge.textContent = match.statusLabel;
      link.append(indicator, body, badge);
      item.append(link);
      return item;
    };

    const renderExtraHit = (match, iconTemplate) => {
      const item = document.createElement('li');
      const link = document.createElement('a');
      link.href = match.url;
      const body = document.createElement('span');
      body.className = 'search-result-body';
      const title = document.createElement('strong');
      title.textContent = match.name;
      const detail = document.createElement('small');
      detail.textContent = match.detail;
      body.append(title, detail);
      link.append(iconTemplate.content.cloneNode(true), body);
      item.append(link);
      return item;
    };

    const renderGroup = (list, items) => {
      list.replaceChildren(...items);
      list.parentElement.hidden = items.length === 0;
    };

    const appendMatches = (session, group, matches, render) => {
      const list = groups[group];
      const urls = session.seen[group] ??= new Set();
      const rows = [];
      matches.forEach((match) => {
        if (urls.has(match.url)) return;
        urls.add(match.url);
        rows.push(render(match));
      });
      list.append(...rows);
      list.parentElement.hidden = list.childElementCount === 0;
      return rows;
    };

    const updateSearchState = (session) => {
      const canContinue = session.sources.some((source) => source.more);
      const failed = session.sources.some((source) => source.failed);
      const shown = Object.values(groups).reduce((total, list) => total + list.childElementCount, 0);
      scrollObserver.unobserve(scrollEnd);
      scrollEnd.hidden = !canContinue || failed;
      if (!scrollEnd.hidden) scrollObserver.observe(scrollEnd);

      status.textContent = failed ? 'Some results are unavailable.'
        : shown ? `Showing ${shown} ${shown === 1 ? 'result' : 'results'}`
        : 'No matches. Try a different term or filter.';
      if (!canContinue && document.activeElement === moreButton) searchInput.focus();
      moreButton.hidden = !canContinue;
      moreButton.removeAttribute('aria-disabled');
      moreButton.textContent = failed ? 'Retry loading' : 'Load more';
    };

    const loadPage = async (session, source) => {
      const url = new URL(source.endpoint, window.location.href);
      url.searchParams.set('query', session.query);
      url.searchParams.set('page', source.page);
      if (source.field) url.searchParams.set('field', source.field);
      const response = await fetch(url, { signal: session.controller.signal });
      if (!response.ok) throw new Error('Search request failed');
      const preview = await response.json();
      if (session !== search) return [];

      const firstPage = source.page === 0;
      source.more = preview.hasMore;
      source.page += 1;
      source.failed = false;
      if (firstPage) {
        if (source.field) session.taskCounts = preview.counts;
        else session.extraCounts[source.key] = preview.count;
        if (session.taskCounts) {
          const extraSources = session.sources.filter((s) => !s.field);
          const allExtrasReady = extraSources.every((s) => session.extraCounts[s.key] !== undefined);
          const extraTotal = extraSources.reduce((sum, s) => sum + (session.extraCounts[s.key] ?? 0), 0);
          const all = session.field === 'all'
            ? (allExtrasReady ? session.taskCounts.all + session.pages + extraTotal : undefined)
            : currentCounts?.all;
          currentCounts = {
            ...session.taskCounts,
            remember: session.extraCounts.remember ?? currentCounts?.remember,
            all
          };
          updateFacets(currentCounts);
        } else if (source.key === 'remember') {
          currentCounts = { ...currentCounts, remember: preview.count };
          updateFacets(currentCounts);
        }
      }

      if (!source.field) {
        const icon = source.key === 'remember' ? rememberIcon : leaveIcon;
        return appendMatches(session, source.key, preview.matches, (match) => renderExtraHit(match, icon));
      }
      if (source.field === 'attachment' || source.field === 'link') {
        return appendMatches(session, source.field, preview.matches, renderSearchHit);
      }
      const matches = source.field === 'all' ? preview.matches.filter((match) =>
        !['Attachment', 'Link title', 'Link URL'].includes(match.evidence?.field)) : preview.matches;
      return [
        ...appendMatches(session, 'tasks', matches, renderSearchHit),
        ...appendMatches(session, 'attachment', preview.attachments ?? [], renderSearchHit),
        ...appendMatches(session, 'link', preview.links ?? [], renderSearchHit)
      ];
    };

    const loadMore = () => {
      const session = search;
      if (!session?.started) return Promise.resolve([]);
      if (session.pending) return session.pending;
      const retry = session.sources.some((source) => source.failed);
      const sources = session.sources.filter((source) => source.more && (!retry || source.failed));
      if (!sources.length) return Promise.resolve([]);

      moreButton.setAttribute('aria-disabled', 'true');
      moreButton.textContent = 'Loading…';
      session.pending = Promise.all(sources.map(async (source) => {
        try {
          return await loadPage(session, source);
        } catch {
          if (session === search) source.failed = true;
          return [];
        }
      })).then((rows) => {
        if (session !== search) return [];
        session.pending = undefined;
        updateSearchState(session);
        return rows.flat();
      });
      return session.pending;
    };

    const showResults = (counts = currentCounts) => {
      cancelRequest();
      const query = searchInput.value.trim();
      const searchField = field.value;
      const allFields = searchField === 'all';
      clear.hidden = !searchInput.value;
      searchPanel.hidden = false;
      facetBar.hidden = !query;
      Object.values(groups).forEach((list) => renderGroup(list, []));
      scrollEnd.hidden = true;
      results.scrollTop = 0;
      moreButton.hidden = true;
      viewAll.hidden = !query || searchField === 'remember';
      updateFacets(counts);

      const terms = query.toLowerCase().match(/[\p{L}\p{N}]+/gu) || [];
      const matchingPages = pages.filter((page) => !query || (allFields && terms.length
        && terms.every((term) => page.firstElementChild.dataset.searchKeywords.includes(term))));
      renderGroup(groups.pages, matchingPages.map((page) => page.cloneNode(true)));
      pageHeading.textContent = query ? 'Pages' : 'Quick links';
      status.textContent = query ? 'Searching workspace…' : '';
      if (!query) return;

      const sources = searchField === 'remember'
        ? (form.dataset.rememberSearchUrl ? [{ endpoint: form.dataset.rememberSearchUrl, key: 'remember', page: 0, more: true }] : [])
        : [{ endpoint: form.dataset.suggestionsUrl, field: searchField, page: 0, more: true }];
      if (allFields) {
        sources.push({ endpoint: form.dataset.leaveSearchUrl, key: 'leave', page: 0, more: true });
        if (form.dataset.rememberSearchUrl) {
          sources.push({ endpoint: form.dataset.rememberSearchUrl, key: 'remember', page: 0, more: true });
        }
      }
      const session = {
        query, field: searchField, sources, pages: matchingPages.length,
        extraCounts: {}, seen: {}, controller: new AbortController()
      };
      search = session;
      debounce = setTimeout(() => {
        if (session !== search) return;
        session.started = true;
        loadMore();
      }, 160);
    };

    moreButton.addEventListener('click', () => loadMore());
    searchInput.addEventListener('focus', () => {
      if (searchPanel.hidden) showResults();
    });
    searchInput.addEventListener('click', () => {
      if (searchPanel.hidden) showResults();
    });
    searchInput.addEventListener('input', (event) => {
      clear.hidden = !searchInput.value;
      if (event.isComposing) {
        closeSearch();
        return;
      }
      if (!searchInput.value.trim()) field.value = 'all';
      currentCounts = undefined;
      showResults();
    });
    clear.addEventListener('click', () => {
      searchInput.value = '';
      field.value = 'all';
      currentCounts = undefined;
      searchInput.focus();
      showResults();
    });
    facets.forEach((button) => {
      button.addEventListener('click', () => {
        if (field.value === button.dataset.searchField) return;
        field.value = button.dataset.searchField;
        showResults(currentCounts);
      });
    });
    form.addEventListener('focusout', (event) => {
      if (event.relatedTarget && !form.contains(event.relatedTarget)) closeSearch();
    });
    document.addEventListener('pointerdown', (event) => {
      if (!form.contains(event.target)) closeSearch();
    });
    form.addEventListener('keydown', (event) => {
      if (event.isComposing) return;
      if (searchPanel.hidden && event.target === searchInput && event.key === 'ArrowDown') {
        showResults(currentCounts);
      }
      if (searchPanel.hidden) return;
      if (event.key === 'Escape') {
        event.preventDefault();
        searchInput.focus();
        closeSearch();
        return;
      }
      const links = [...results.querySelectorAll('a')];
      const current = links.indexOf(event.target);
      if (!links.length || (event.target !== searchInput && current < 0)) return;
      if (event.key === 'Enter' && !event.shiftKey && !event.altKey) {
        event.preventDefault();
        const link = links[Math.max(0, current)];
        if (event.metaKey || event.ctrlKey) {
          window.open(link.href, '_blank', 'noopener');
        } else {
          link.click();
        }
      } else if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
        event.preventDefault();
        const next = event.key === 'ArrowDown' ? current + 1 : (current < 0 ? links.length - 1 : current - 1);
        if (next === links.length && search?.sources.some((source) => source.more)) {
          const origin = event.target;
          loadMore().then((rows) => {
            if (document.activeElement === origin) rows[0]?.querySelector('a').focus();
          });
        } else {
          (links[next] || searchInput).focus();
        }
      }
    });
    document.addEventListener('keydown', (event) => {
      if (!event.isComposing && !event.defaultPrevented && (event.metaKey || event.ctrlKey)
          && !event.altKey && !event.shiftKey && event.key.toLowerCase() === 'k') {
        event.preventDefault();
        searchInput.focus();
        searchInput.select();
        if (searchPanel.hidden) showResults();
      }
    });
  }

  function parseReferenceUrl(value) {
    const candidate = value.trim();
    if (!/^https?:\/\//i.test(candidate) || /[\s\\]/u.test(candidate)) return null;
    try {
      const url = new URL(candidate);
      if (url.hostname) return url;
    } catch {
      // The input can contain a partial URL while the user is editing it.
    }
    return null;
  }

  function updateDraftUrl(group) {
    const url = parseReferenceUrl(group.querySelector('input').value);
    const open = group.querySelector('a');
    open.hidden = !url;
    if (url) open.href = url.href;
    else open.removeAttribute('href');
  }

  document.querySelectorAll('[data-draft-url]').forEach(updateDraftUrl);
  document.addEventListener('input', (event) => {
    const group = event.target.closest('[data-draft-url]');
    if (group) updateDraftUrl(group);
  });
  document.addEventListener('reset', (event) => {
    queueMicrotask(() => event.target.querySelectorAll('[data-draft-url]').forEach(updateDraftUrl));
  });

  // Single-link composer helper: adds links one by one and turns each into a row item on confirm.
  const setupOneByOneLinks = ({ containerId, addBtnId, listId, templateId, hideAddWhenComposing = false, onSync }) => {
    const container = document.getElementById(containerId);
    const addBtn = document.getElementById(addBtnId);
    const list = document.getElementById(listId);
    const template = document.getElementById(templateId);
    if (!container || !addBtn || !list || !template) return null;

    const rows = Array.from(container.querySelectorAll('.link-row'));
    const composer = rows[0];
    if (!composer) return null;
    const urlInput = composer.querySelector('[name="linkUrls"]');
    const labelInput = composer.querySelector('[name="linkLabels"]');
    const confirmBtn = composer.querySelector('.confirm-link-btn');
    const cancelBtn = composer.querySelector('.remove-link-btn');
    if (!urlInput || !labelInput || !confirmBtn || !cancelBtn) return null;

    const syncUi = () => {
      list.hidden = list.children.length === 0;
      onSync?.(list);
    };

    const setComposing = (open) => {
      container.hidden = !open;
      urlInput.disabled = !open;
      labelInput.disabled = !open;
      if (hideAddWhenComposing) {
        addBtn.hidden = open;
      } else {
        addBtn.disabled = open;
      }
    };

    const clearComposer = () => {
      urlInput.value = '';
      labelInput.value = '';
      urlInput.setCustomValidity('');
      labelInput.setCustomValidity('');
      const draftGroup = urlInput.closest('[data-draft-url]');
      if (draftGroup) updateDraftUrl(draftGroup);
    };

    const appendCommittedRow = (rawUrl, rawLabel) => {
      const parsed = parseReferenceUrl(rawUrl);
      if (!parsed) return false;
      const trimmedUrl = rawUrl.trim();
      const trimmedLabel = (rawLabel || '').trim();
      if (trimmedUrl.length > 1000 || trimmedLabel.length > 120) return false;

      const displayLabel = trimmedLabel || parsed.hostname;
      const fragment = template.content.cloneNode(true);
      const card = fragment.querySelector('[data-draft-link]');
      if (!card) return false;

      const title = card.querySelector('strong');
      const subtitle = card.querySelector('small');
      if (title) title.textContent = displayLabel;
      if (subtitle) subtitle.textContent = trimmedUrl;

      const openLink = card.querySelector('a');
      if (openLink) {
        openLink.href = parsed.href;
        openLink.setAttribute('aria-label', `Open ${displayLabel} in a new tab`);
      }

      const removeBtn = card.querySelector('button');
      if (removeBtn) {
        removeBtn.setAttribute('aria-label', `Remove ${displayLabel}`);
        removeBtn.addEventListener('click', () => {
          const draftItems = Array.from(list.querySelectorAll('[data-draft-link]'));
          const idx = draftItems.indexOf(card);
          card.remove();
          syncUi();
          const remaining = list.querySelectorAll('[data-draft-link] button');
          const nextTarget = remaining[Math.min(idx, remaining.length - 1)] || (!addBtn.hidden && !addBtn.disabled ? addBtn : urlInput);
          nextTarget?.focus();
        });
      }

      const hiddenUrl = document.createElement('input');
      hiddenUrl.type = 'hidden';
      hiddenUrl.name = 'linkUrls';
      hiddenUrl.value = trimmedUrl;
      const hiddenLabel = document.createElement('input');
      hiddenLabel.type = 'hidden';
      hiddenLabel.name = 'linkLabels';
      hiddenLabel.value = trimmedLabel;
      card.append(hiddenUrl, hiddenLabel);

      list.appendChild(card);
      return true;
    };

    const commitComposer = () => {
      urlInput.setCustomValidity('');
      labelInput.setCustomValidity('');
      const trimmedUrl = urlInput.value.trim();
      const trimmedLabel = labelInput.value.trim();
      const parsed = parseReferenceUrl(trimmedUrl);

      if (!trimmedUrl) {
        urlInput.setCustomValidity('Enter a URL');
        urlInput.reportValidity();
        urlInput.focus();
        return false;
      }
      if (!parsed) {
        urlInput.setCustomValidity('Enter a valid URL starting with http:// or https://');
        urlInput.reportValidity();
        urlInput.focus();
        return false;
      }
      if (trimmedUrl.length > 1000) {
        urlInput.setCustomValidity('URL must be 1,000 characters or fewer');
        urlInput.reportValidity();
        urlInput.focus();
        return false;
      }
      if (trimmedLabel.length > 120) {
        labelInput.setCustomValidity('Link label must be 120 characters or fewer');
        labelInput.reportValidity();
        labelInput.focus();
        return false;
      }

      appendCommittedRow(trimmedUrl, trimmedLabel);
      clearComposer();
      setComposing(false);
      syncUi();
      addBtn.focus();
      return true;
    };

    let pendingInvalid = null;
    rows.forEach((row) => {
      const rowUrl = row.querySelector('[name="linkUrls"]')?.value || '';
      const rowLabel = row.querySelector('[name="linkLabels"]')?.value || '';
      if (!appendCommittedRow(rowUrl, rowLabel) && !pendingInvalid && (rowUrl.trim() || rowLabel.trim())) {
        pendingInvalid = { url: rowUrl, label: rowLabel };
      }
      if (row !== composer) row.remove();
    });

    if (pendingInvalid) {
      urlInput.value = pendingInvalid.url;
      labelInput.value = pendingInvalid.label;
      const draftGroup = urlInput.closest('[data-draft-url]');
      if (draftGroup) updateDraftUrl(draftGroup);
      setComposing(true);
    } else {
      clearComposer();
      setComposing(false);
    }
    syncUi();

    urlInput.addEventListener('input', () => urlInput.setCustomValidity(''));
    labelInput.addEventListener('input', () => labelInput.setCustomValidity(''));

    [urlInput, labelInput].forEach((input) => {
      input.addEventListener('keydown', (event) => {
        if (event.key === 'Enter' && !event.isComposing) {
          event.preventDefault();
          event.stopPropagation();
          commitComposer();
        }
      });
    });

    addBtn.addEventListener('click', (event) => {
      event.preventDefault();
      if (!container.hidden) {
        urlInput.focus();
        return;
      }
      clearComposer();
      setComposing(true);
      urlInput.focus();
    });

    confirmBtn.addEventListener('click', (event) => {
      event.preventDefault();
      commitComposer();
    });

    cancelBtn.addEventListener('click', (event) => {
      event.preventDefault();
      clearComposer();
      setComposing(false);
      syncUi();
      addBtn.focus();
    });

    return {
      reset() {
        list.querySelectorAll('[data-draft-link]').forEach((card) => card.remove());
        clearComposer();
        setComposing(false);
        syncUi();
      }
    };
  };

  const bindModalMaterialCounts = (formId, prefix) => {
    const form = document.getElementById(formId);
    const files = document.getElementById(`${prefix}Files`);
    if (!form || !files) return () => {};
    const fileCount = document.getElementById(`${prefix}FileCount`);
    const linkCount = document.getElementById(`${prefix}LinkCount`);
    const savedFiles = document.querySelector(`#${prefix}ExistingFiles [data-existing-items]`);
    const savedLinks = document.querySelector(`#${prefix}ExistingLinks [data-existing-items]`);
    const draftLinks = document.getElementById(`${prefix}LinksContainer`);
    const committedLinks = document.getElementById(`${prefix}DraftLinks`);
    const updateCounts = () => {
      const totalFiles = files.files.length + (savedFiles ? savedFiles.querySelectorAll('[data-remove]:not(:checked)').length : 0);
      const totalLinks = (committedLinks ? committedLinks.querySelectorAll('[data-draft-link]').length : 0)
        + (draftLinks ? Array.from(draftLinks.querySelectorAll('[name="linkUrls"]:not(:disabled)'))
          .filter((input) => parseReferenceUrl(input.value)).length : 0)
        + (savedLinks ? savedLinks.querySelectorAll('[data-remove]:not(:checked)').length : 0);
      if (fileCount) fileCount.textContent = totalFiles ? ` (${totalFiles})` : '';
      if (linkCount) linkCount.textContent = totalLinks ? ` (${totalLinks})` : '';
    };
    const observer = new MutationObserver(updateCounts);
    [files.closest('[data-supporting-files]')?.querySelector('ul'), savedFiles, savedLinks, draftLinks, committedLinks]
      .filter(Boolean)
      .forEach((list) => observer.observe(list, { childList: true, subtree: true }));
    form.addEventListener('input', updateCounts);
    form.addEventListener('click', (event) => {
      if (event.target.closest('[data-remove-toggle]')) updateCounts();
    });
    updateCounts();
    return updateCounts;
  };

  let updateProgressMaterialCounts = () => {};
  const progressLinkComposer = setupOneByOneLinks({
    containerId: 'progressModalLinksContainer',
    addBtnId: 'progressModalAddLinkBtn',
    listId: 'progressModalDraftLinks',
    templateId: 'progressModalDraftLinkRow',
    onSync: () => updateProgressMaterialCounts()
  });
  updateProgressMaterialCounts = bindModalMaterialCounts('progressUpdateForm', 'progressModal');

  let updateReworkMaterialCounts = () => {};
  const reworkLinkComposer = setupOneByOneLinks({
    containerId: 'reworkModalLinksContainer',
    addBtnId: 'reworkModalAddLinkBtn',
    listId: 'reworkModalDraftLinks',
    templateId: 'reworkModalDraftLinkRow',
    onSync: () => updateReworkMaterialCounts()
  });
  updateReworkMaterialCounts = bindModalMaterialCounts('reworkForm', 'reworkModal');
  const reworkModal = document.getElementById('reworkModal');
  const reworkForm = document.getElementById('reworkForm');
  if (reworkModal && reworkForm) {
    reworkModal.addEventListener('hidden.bs.modal', () => {
      reworkForm.reset();
      reworkLinkComposer?.reset();
      updateReworkMaterialCounts();
    });
  }

  const taskLinkCards = document.getElementById('taskEditorLinkCards');
  const taskLinkDivider = document.getElementById('taskEditorLinkDivider');
  setupOneByOneLinks({
    containerId: 'taskEditorLinkRows',
    addBtnId: 'taskEditorAddLink',
    listId: 'taskEditorLinkCards',
    templateId: 'taskEditorDraftLinkCard',
    hideAddWhenComposing: true,
    onSync: (list) => {
      if (taskLinkDivider) taskLinkDivider.hidden = list.hidden;
    }
  });

  if (taskLinkCards) {

    taskLinkCards.querySelectorAll('[data-saved-link-id]').forEach((item) => {
      const editBtn = item.querySelector('[data-edit-link]');
      const fields = item.querySelector('[data-link-edit-fields]');
      const urlInput = item.querySelector('[data-existing-link-url]');
      const labelInput = item.querySelector('[data-existing-link-label]');
      const openLink = item.querySelector('[data-saved-link-open]');
      const removeBox = item.querySelector('input[name="removeLinkIds"]');
      const titleEl = item.querySelector('.task-editor-item-info strong');
      const urlEl = item.querySelector('.task-editor-item-info small');
      if (!editBtn || !fields || !urlInput || !labelInput) return;

      const syncSavedLink = () => {
        const parsed = parseReferenceUrl(urlInput.value);
        const trimmedUrl = urlInput.value.trim();
        const label = labelInput.value.trim() || (parsed ? parsed.hostname : '') || trimmedUrl || 'Reference link';
        if (titleEl) titleEl.textContent = label;
        if (urlEl) urlEl.textContent = trimmedUrl;
        editBtn.setAttribute('aria-label', `Edit ${label}`);
        if (openLink) {
          openLink.hidden = !parsed;
          if (parsed) {
            openLink.href = parsed.href;
            openLink.setAttribute('aria-label', `Open ${label} in a new tab`);
          } else {
            openLink.removeAttribute('href');
          }
        }
      };

      const setFieldsVisible = (show) => {
        fields.hidden = !show;
        editBtn.setAttribute('aria-expanded', String(show));
      };

      editBtn.addEventListener('click', () => {
        const show = fields.hidden;
        setFieldsVisible(show);
        if (show) urlInput.focus();
      });
      urlInput.addEventListener('input', syncSavedLink);
      labelInput.addEventListener('input', syncSavedLink);
      urlInput.addEventListener('invalid', () => setFieldsVisible(true));
      removeBox?.addEventListener('change', () => {
        const removed = removeBox.checked;
        urlInput.disabled = removed;
        labelInput.disabled = removed;
        editBtn.disabled = removed;
        if (removed) setFieldsVisible(false);
      });
      syncSavedLink();
    });
  }


  const materialSwitch = document.querySelector('.task-editor-material-switch');
  if (materialSwitch) {
    const filePanel = document.getElementById('task-editor-file-panel');
    const linkPanel = document.getElementById('task-editor-link-panel');
    const buttons = materialSwitch.querySelectorAll('[data-material-tab]');

    const showPanel = (tab) => {
      filePanel.hidden = tab !== 'files';
      linkPanel.hidden = tab !== 'links';
      buttons.forEach((button) => {
        button.setAttribute('aria-pressed', String(button.dataset.materialTab === tab));
      });
    };

    buttons.forEach((button) => button.addEventListener('click', () => {
      flowBetweenControls(materialSwitch.querySelector('[aria-pressed="true"]'), button);
      showPanel(button.dataset.materialTab);
    }));
    linkPanel.addEventListener('invalid', () => showPanel('links'), true);
    materialSwitch.hidden = false;
    showPanel(document.getElementById('taskEditorLinkRows').hidden ? 'files' : 'links');
  }


  document.querySelectorAll('[data-count-for]').forEach((count) => {
    const field = document.getElementById(count.dataset.countFor);
    const refresh = () => { count.textContent = `${field.value.length} / ${field.maxLength}`; };
    field.addEventListener('input', refresh);
    field.closest('.modal').addEventListener('show.bs.modal', refresh);
    refresh();
  });

  // Global Task Progress Update Modal Helper
  document.getElementById('timelineDeleteDialog')?.addEventListener('keydown', event => {
    if (event.key === 'Escape') event.stopPropagation();
  });

  async function chooseTimelineResources(milestone, parent) {
    const dialog = document.getElementById('timelineDeleteDialog');
    if (!dialog || dialog.open) return '';
    const originalParent = dialog.parentElement;
    if (parent) parent.append(dialog);
    dialog.querySelector('h2').textContent = milestone ? 'Remove the note and keep the milestone?' : 'Delete this update?';
    dialog.returnValue = '';
    const closed = new Promise(resolve => dialog.addEventListener('close', resolve, { once: true }));
    dialog.showModal();
    await closed;
    if (parent) originalParent.append(dialog);
    return dialog.returnValue;
  }

  function submitTimelineDeletion(form, disposition) {
    const input = document.createElement('input');
    input.type = 'hidden';
    input.name = 'resourceDisposition';
    input.value = disposition;
    form.append(input);
    form.requestSubmit();
  }

  document.addEventListener('click', async event => {
    const form = event.target.closest('[data-choose-resource-action]')?.closest('[data-timeline-delete]');
    if (!form) return;
    const choice = await chooseTimelineResources(form.dataset.milestone === 'true');
    if (choice) submitTimelineDeletion(form, choice);
  });

  window.promptProgressUpdate = function({ taskId, taskName, initialDescription, initialRecordedAt, milestone = false, reopenAfter, nextIteration, moveStatus, editUrl, deleteUrl, progressId, existingMaterials, redirectUrl, boardDate, historicalBoard, boardStatus, backwardBoardMove, rollbackStatuses, opener, onRecordedAtChange, onComplete, onCancel }) {
    const modalEl = document.getElementById('progressUpdateModal');
    if (!modalEl || typeof bootstrap === 'undefined') {
      if (onComplete) onComplete(new FormData());
      return;
    }

    const modal = bootstrap.Modal.getOrCreateInstance(modalEl);
    const form = document.getElementById('progressUpdateForm');
    const taskNameEl = document.getElementById('progressModalTaskName');
    const taskIdInput = document.getElementById('progressModalTaskId');
    const redirectUrlInput = document.getElementById('progressModalRedirectUrl');
    const descInput = document.getElementById('progressModalDescription');

    form.reset();
    descInput.value = initialDescription || '';
    descInput.required = Boolean(editUrl && !milestone);
    document.getElementById('progressModalRequiredDetails').hidden = !descInput.required;
    document.getElementById('progressModalOptionalDetails').hidden = descInput.required;

    const localNow = () => new Date(Date.now() - new Date().getTimezoneOffset() * 60000).toISOString().slice(0, 16);
    const now = localNow();
    const recordedAtInput = document.getElementById('progressModalRecordedAt');
    const setNowBtn = document.getElementById('progressModalSetNowBtn');
    if (recordedAtInput) {
      recordedAtInput.disabled = false;
      document.getElementById('progressModalDateHelp').textContent = milestone
        ? 'Correct when this milestone happened.'
        : 'Use the date and time the work happened.';
      const defaultRecordedAt = boardDate && boardDate < now.slice(0, 10)
        ? boardDate + now.slice(10)
        : now;
      recordedAtInput.value = initialRecordedAt || defaultRecordedAt;
      if (setNowBtn) {
        setNowBtn.onclick = (e) => {
          e.preventDefault();
          recordedAtInput.value = localNow();
          recordedAtInput.dispatchEvent(new Event('input', { bubbles: true }));
          recordedAtInput.dispatchEvent(new Event('change', { bubbles: true }));
        };
      }
    }

    const deleteBtn = document.getElementById('progressModalDeleteBtn');
    if (deleteBtn) {
      let resolvedDeleteUrl = deleteUrl;
      if (!resolvedDeleteUrl && editUrl) {
        const match = editUrl.match(/\/tasks\/(\d+)\/progress\/(\d+)\/edit/);
        if (match) {
          resolvedDeleteUrl = `/tasks/${match[1]}/progress/${match[2]}/delete`;
        }
      }
      if (resolvedDeleteUrl) {
        deleteBtn.hidden = false;
        deleteBtn.querySelector('[data-progress-delete-label]').textContent = milestone ? 'Remove note' : 'Delete update';
        deleteBtn.onclick = async (e) => {
          e.preventDefault();
          const choice = await chooseTimelineResources(milestone, modalEl);
          if (choice) {
            modal.hide();
            const deleteForm = document.createElement('form');
            deleteForm.method = 'POST';
            deleteForm.action = resolvedDeleteUrl;
            const csrf = form.querySelector('input[name="_csrf"]')?.value;
            if (csrf) {
              const csrfInput = document.createElement('input');
              csrfInput.type = 'hidden';
              csrfInput.name = '_csrf';
              csrfInput.value = csrf;
              deleteForm.appendChild(csrfInput);
            }
            if (redirectUrl) {
              const returnInput = document.createElement('input');
              returnInput.type = 'hidden';
              returnInput.name = 'redirectUrl';
              returnInput.value = redirectUrl;
              deleteForm.appendChild(returnInput);
            }
            document.body.appendChild(deleteForm);
            submitTimelineDeletion(deleteForm, choice);
          }
        };
      } else {
        deleteBtn.hidden = true;
      }
    }
    const existingFiles = document.getElementById('progressModalExistingFiles');
    const existingLinks = document.getElementById('progressModalExistingLinks');
    const fileItems = existingFiles.querySelector('[data-existing-items]');
    const linkItems = existingLinks.querySelector('[data-existing-items]');
    fileItems.replaceChildren();
    linkItems.replaceChildren();

    if (editUrl && existingMaterials) {
      const fileTemplate = document.getElementById('progressModalFileRow');
      const linkTemplate = document.getElementById('progressModalLinkRow');

      const bindRemoval = (row, input, name, controls) => {
        const button = row.querySelector('[data-remove-toggle]');
        button.setAttribute('aria-label', name);
        button.addEventListener('click', () => {
          input.checked = !input.checked;
          button.setAttribute('aria-pressed', String(input.checked));
          controls.forEach((control) => { control.disabled = input.checked; });
        });
      };

      existingMaterials.querySelectorAll('[data-progress-file-id]').forEach((file) => {
        const id = file.dataset.progressFileId;
        const name = file.dataset.filename;
        const row = fileTemplate.content.cloneNode(true);
        const badge = getFileBadge({ name, type: file.dataset.contentType });
        row.querySelector('.supporting-file-icon').dataset.fileType = badge;
        row.querySelector('.supporting-file-type').textContent = badge;
        const title = row.querySelector('strong');
        const size = row.querySelector('small');
        title.textContent = name;
        title.title = name;
        size.textContent = formatFileSize(Number(file.dataset.sizeBytes));
        const download = row.querySelector('[data-download]');
        download.href = file.href;
        download.setAttribute('aria-label', `Download ${name}`);
        const preview = row.querySelector('[data-preview]');
        if (file.dataset.previewable === 'true') {
          const url = new URL(file.href);
          url.searchParams.set('preview', 'true');
          preview.href = url.href;
          preview.dataset.filePreview = '';
          preview.dataset.previewName = name;
          preview.dataset.previewType = file.dataset.contentType || '';
          preview.dataset.previewSize = file.dataset.sizeBytes || '0';
          preview.dataset.previewSource = 'Progress attachment';
          preview.dataset.downloadUrl = file.href;
          preview.hidden = false;
          preview.setAttribute('aria-label', `Preview ${name}`);
        }
        const replacement = row.querySelector('[data-replacement]');
        const replace = row.querySelector('[data-replace]');
        const replacementPreview = row.querySelector('[data-replacement-preview]');
        replacement.name = `replaceFile.${id}`;
        replace.setAttribute('aria-label', `Replace ${name}`);
        replace.title = 'Replace file by browsing, dropping onto this row, or pasting a file here';
        replace.addEventListener('click', () => replacement.click());
        window.FocusFramework.bindFileInput(replace.closest('.progress-material-card'), replacement);
        replacement.addEventListener('change', () => {
          const selected = replacement.files[0];
          if (selected && isFileOverUploadLimit(selected)) {
            replacement.value = '';
            window.showToast?.(uploadLimitErrorMessage(selected), 'error');
            return;
          }
          preview.hidden = Boolean(selected) || file.dataset.previewable !== 'true';
          configureSelectedPreview(replacementPreview, selected);
          title.textContent = selected?.name || name;
          title.title = title.textContent;
          size.textContent = selected
            ? `${formatFileSize(selected.size)} · Replacement on save`
            : formatFileSize(Number(file.dataset.sizeBytes));
        });
        const remove = row.querySelector('[data-remove]');
        remove.name = `removeFile.${id}`;
        bindRemoval(row, remove, `Remove ${name} on save`, [replacement, replace, replacementPreview]);
        fileItems.appendChild(row);
      });

      existingMaterials.querySelectorAll('[data-progress-link-id]').forEach((link) => {
        const id = link.dataset.progressLinkId;
        const row = linkTemplate.content.cloneNode(true);
        const url = row.querySelector('[data-existing-url]');
        const label = row.querySelector('[data-existing-label]');
        const edit = row.querySelector('[data-edit]');
        const fields = row.querySelector('[data-link-fields]');
        const open = row.querySelector('[data-open]');
        const remove = row.querySelector('[data-remove]');
        url.name = `existingLinkUrl.${id}`;
        url.value = link.getAttribute('href');
        label.name = `existingLinkLabel.${id}`;
        label.value = link.querySelector('.timeline-material-label').textContent;
        open.href = link.href;
        remove.name = `removeLink.${id}`;
        const renderLink = () => {
          edit.querySelector('strong').textContent = label.value || url.value || 'Reference link';
          edit.querySelector('small').textContent = url.value;
          edit.setAttribute('aria-label', `Edit link ${label.value || url.value}`);
          const parsed = parseReferenceUrl(url.value);
          open.setAttribute('aria-label', `Open ${label.value.trim() || parsed?.hostname || 'link'} in a new tab`);
          open.hidden = !parsed;
          if (parsed) open.href = parsed.href;
          else open.removeAttribute('href');
        };
        const showFields = (show) => {
          fields.hidden = !show;
          edit.setAttribute('aria-expanded', String(show));
        };
        edit.addEventListener('click', () => {
          showFields(fields.hidden);
          if (!fields.hidden) url.focus();
        });
        url.addEventListener('input', renderLink);
        label.addEventListener('input', renderLink);
        url.addEventListener('invalid', () => showFields(true));
        bindRemoval(row, remove, `Remove link ${label.value} on save`, [url, label, edit]);
        row.querySelector('[data-remove-toggle]').addEventListener('click', () => {
          if (remove.checked) showFields(false);
        });
        renderLink();
        linkItems.appendChild(row);
      });
    }
    existingFiles.hidden = fileItems.children.length === 0;
    existingLinks.hidden = linkItems.children.length === 0;
    const status = moveStatus || '';
    const progressActions = {
      '': {
        title: 'Log progress update', icon: 'message-square', tone: 'info', context: 'Add details about the latest progress for',
        details: 'Progress details', placeholder: 'Describe the progress made or the next steps.',
        submit: 'Save progress update'
      },
      YET_TO_START: {
        title: 'Move to Yet to start', icon: 'clock', tone: 'primary', context: 'Moving to Yet to start',
        details: 'Reason for moving', placeholder: 'Describe why the task is moving to Yet to start.',
        submit: 'Move to Yet to start'
      },
      IN_PROGRESS: {
        title: 'Move to In progress', icon: 'hourglass', tone: 'warning', context: 'Moving to In progress',
        details: 'Work in progress', placeholder: 'Describe the work underway.',
        submit: 'Move to In progress'
      },
      COMPLETED: {
        title: 'Complete task', icon: 'check', tone: 'success', context: 'Completing',
        details: 'Completion notes', placeholder: 'Describe what was completed.',
        submit: 'Complete task'
      },
      BLOCKED: {
        title: 'Move to Blocked', icon: 'slash', tone: 'danger', context: 'Moving to Blocked',
        details: 'Reason for blocking / closing', placeholder: 'Describe why this task is blocked or closed...',
        submit: 'Move to Blocked'
      }
    };
    const logAction = progressActions[''];
    const editingMilestone = Boolean(editUrl && milestone);
    const milestoneAction = {
      ...logAction,
      title: 'Edit Milestone',
      tone: 'primary',
      context: 'Update progress, next steps, and resources for this task.',
      placeholder: 'Describe the progress made or the next steps…',
      submit: 'Save changes'
    };
    const editAction = { ...logAction, title: 'Edit progress update', context: 'Editing timeline for', submit: 'Save changes' };
    const boardLabels = {
      YET_TO_START: 'Yet to start', IN_PROGRESS: 'In progress',
      COMPLETED: 'Completed', BLOCKED: 'Blocked'
    };
    modalEl.classList.toggle('board-status-dialog', Boolean(boardStatus));
    const artwork = document.getElementById('boardStatusArt');
    const intro = document.getElementById('boardStatusIntro');
    const summary = document.getElementById('boardStatusSummary');
    const options = document.getElementById('boardStatusOptions');
    [artwork, intro, summary, document.getElementById('boardStatusWave'), document.getElementById('boardStatusClose')]
      .forEach(element => { element.hidden = !boardStatus; });
    const completedMove = boardStatus === 'COMPLETED' && status && status !== boardStatus;
    const pastBoard = historicalBoard ?? Boolean(boardDate && boardDate < localNow().slice(0, 10));
    const pastBackwardMove = pastBoard && backwardBoardMove;
    options.hidden = options.disabled = pastBoard ? !pastBackwardMove : !(completedMove || backwardBoardMove);
    options.querySelector('legend').textContent = completedMove
      ? 'Choose how to move this completed task' : 'Choose how to move this task back';
    const removeCompletionRadio = options.querySelector('input[value="REMOVE_COMPLETION"]');
    const reopenCompletionRadio = options.querySelector('input[value="REOPEN"]');
    if (removeCompletionRadio) {
      const removeHint = removeCompletionRadio.closest('.board-status-option')?.querySelector('small');
      if (removeHint && !removeHint.dataset.defaultText) {
        removeHint.dataset.defaultText = removeHint.textContent;
      }
      const allowedRollbacks = Array.isArray(rollbackStatuses)
        ? rollbackStatuses
        : (typeof rollbackStatuses === 'string' ? rollbackStatuses.split(',').filter(Boolean) : null);
      const hasRollbackTarget = !allowedRollbacks || allowedRollbacks.includes(status);
      const canSetStatusDirectly = Boolean(boardDate && boardDate <= localNow().slice(0, 10) && backwardBoardMove);
      const canRemoveCompletion = !options.hidden && (canSetStatusDirectly || hasRollbackTarget);
      removeCompletionRadio.disabled = !canRemoveCompletion;
      removeCompletionRadio.closest('.board-status-option')?.classList.toggle('opacity-50', !canRemoveCompletion);
      if (reopenCompletionRadio) {
        reopenCompletionRadio.checked = !options.hidden && !pastBackwardMove;
        const reopenOption = reopenCompletionRadio.closest('.board-status-option');
        reopenOption.querySelector('strong').textContent = pastBackwardMove ? 'Rework' : completedMove ? 'Start a new iteration' : 'Reopen';
        reopenOption.querySelector('small').textContent = pastBackwardMove
          ? 'Start a new iteration and remove later status changes. Work sessions and notes in this iteration stay.' : completedMove
          ? 'Keep the previous completion and history, and continue the task as a new iteration.'
          : 'Keep the status history and record the move in the current iteration.';
        removeCompletionRadio.closest('.board-status-option').querySelector('strong').textContent =
          pastBackwardMove ? 'Undo' : canSetStatusDirectly && !hasRollbackTarget
            ? 'Move within this iteration' : completedMove ? 'Move back' : 'Undo status changes';
      }
      if (removeHint) {
        removeHint.textContent = pastBackwardMove
          ? 'Continue this iteration and remove later status changes. Its work sessions and notes stay.'
          : canSetStatusDirectly && !hasRollbackTarget
            ? 'Set the selected status and continue the same iteration.' : canRemoveCompletion || options.hidden
          ? (completedMove ? removeHint.dataset.defaultText : 'Go back to the last time this task was in this status. Your notes and attachments stay.')
          : `This task hasn’t been in ${boardLabels[status] || status} before.`;
      }
    }
    const refreshBoardDate = () => {
      document.getElementById('boardStatusDate').textContent = recordedAtInput.value.replace('T', ' ') || 'Not set';
      onRecordedAtChange?.(recordedAtInput.value, document.getElementById('progressModalDateHelp'));
    };
    const completionActionLabel = () => {
      if (options.hidden || !status) return;
      const selectedTransition = options.querySelector('input[name="completionTransition"]:checked')?.value;
      if (!selectedTransition) return;
      const reopening = (completedMove || pastBackwardMove) && selectedTransition === 'REOPEN';
      if (reopening && !pastBoard && boardDate && recordedAtInput && !initialRecordedAt && recordedAtInput.value.startsWith(boardDate)) {
        recordedAtInput.value = localNow();
        refreshBoardDate();
      }
      const action = progressActions[status] || logAction;
      document.getElementById('progressModalDetailsLabel').textContent = reopening ? 'Notes for the new iteration' : action.details;
      descInput.placeholder = reopening ? 'What needs attention in this iteration?' : action.placeholder;
      const destination = reopening ? 'YET_TO_START' : status;
      const to = document.getElementById('boardStatusTo');
      to.dataset.status = destination;
      to.textContent = boardLabels[destination] || destination;
      const statusLabel = boardLabels[status] || status;
      document.getElementById('progressModalSubmitLabel').textContent = selectedTransition === 'REMOVE_COMPLETION'
        ? `Move back to ${statusLabel}`
        : reopening ? `Start new iteration in ${boardLabels.YET_TO_START}` : `Reopen in ${statusLabel}`;
    };
    options.querySelectorAll('input[name="completionTransition"]').forEach((input) => {
      input.addEventListener('change', completionActionLabel);
    });
    if (boardStatus) {
      const illustration = (status || 'progress').toLowerCase().replaceAll('_', '-');
      artwork.src = new URL(`board-status-${illustration}.svg`, artwork.src);
      artwork.decode?.().catch(() => {});
      intro.textContent = status === 'COMPLETED' ? 'Mark this task as completed and capture the final details.'
        : status ? 'Update the task status and capture any details about the change.'
        : 'Capture progress, next steps, and supporting materials.';
      document.getElementById('boardStatusTask').textContent = taskName || `Task #${taskId}`;
      const from = document.getElementById('boardStatusFrom');
      const to = document.getElementById('boardStatusTo');
      from.dataset.status = boardStatus;
      from.textContent = boardLabels[boardStatus];
      to.dataset.status = status;
      to.textContent = boardLabels[status] || '';
      to.hidden = document.getElementById('boardStatusArrow').hidden = !status;
      refreshBoardDate();
      recordedAtInput.addEventListener('input', refreshBoardDate);
      recordedAtInput.addEventListener('change', refreshBoardDate);
    }
    const renderStatus = (nextStatus) => {
      const action = editUrl ? (editingMilestone ? milestoneAction : editAction) : progressActions[nextStatus] || logAction;
      descInput.maxLength = !editUrl && nextStatus === 'COMPLETED' ? 2000 : 3000;
      modalEl.classList.toggle('progress-dialog-milestone', editingMilestone);
      modalEl.dataset.progressTone = action.tone;
      document.getElementById('progressModalStatus').value = nextStatus;
      document.getElementById('progressModalTitle').textContent = action.title;
      document.getElementById('progressModalContext').textContent = action.context;
      document.getElementById('progressModalDetailsLabel').textContent = action.details;
      document.getElementById('progressModalSubmitLabel').textContent = action.submit;
      descInput.placeholder = action.placeholder;
      const icon = document.getElementById('progressModalIcon');
      const iconHref = icon.getAttribute('href').split('#')[0] + '#' + action.icon;
      icon.setAttribute('href', iconHref);
      descInput.setCustomValidity(descInput.value.length > descInput.maxLength
        ? `Use ${descInput.maxLength.toLocaleString()} characters or fewer.` : '');
      descInput.dispatchEvent(new Event('input', { bubbles: true }));
    };
    renderStatus(status);
    completionActionLabel();
    const expectedStatusInput = document.getElementById('progressModalExpectedStatus');
    expectedStatusInput.disabled = Boolean(boardDate) || options.hidden;
    expectedStatusInput.value = boardStatus || '';
    const clearDescriptionValidity = () => {
      if (descInput.value.length <= descInput.maxLength) descInput.setCustomValidity('');
    };
    descInput.addEventListener('input', clearDescriptionValidity);

    progressLinkComposer?.reset();
    updateProgressMaterialCounts();
    if (taskNameEl) taskNameEl.textContent = taskName || `Task #${taskId}`;
    if (taskIdInput) taskIdInput.value = taskId;
    if (redirectUrlInput) redirectUrlInput.value = redirectUrl || (window.location.pathname + window.location.search);
    form.action = editUrl || `/tasks/${taskId}/progress`;

    let isSubmitted = false;
    let savingEdit = false;

    const handleSubmit = async (e) => {
      e.preventDefault();
      if (savingEdit) return;
      const newDate = recordedAtInput?.value;
      if (reopenAfter && newDate && newDate !== initialRecordedAt && newDate > reopenAfter) {
        const message = `This date is after completion. Reopen as iteration ${nextIteration}? The previous timeline and its files and links stay intact. Note text and new files or links will be saved to the new iteration.`;
        const confirmed = await window.focusConfirm({
          title: 'Reopen task as a new iteration?',
          message,
          proceedLabel: 'Reopen task',
          isDestructive: false
        });
        if (!confirmed) return;
        document.getElementById('progressModalConfirmedCompletion').value = reopenAfter;
      }
      const wasRecordedAtDisabled = recordedAtInput ? recordedAtInput.disabled : false;
      if (editUrl && recordedAtInput?.value === initialRecordedAt) recordedAtInput.disabled = true;
      const formData = new FormData(form);
      if (editUrl && !onComplete) {
        const submit = e.submitter || form.querySelector('button[type="submit"]');
        savingEdit = true;
        if (submit) submit.disabled = true;
        try {
          const response = await window.sendFocusUpload(form.action, formData);
          const result = await response.json().catch(() => null);
          if (!response.ok || !result?.success) {
            throw new Error(result?.error || result?.message || 'Could not save the timeline entry.');
          }
          isSubmitted = true;
          window.location.assign(redirectUrlInput?.value || `/tasks/${taskId}`);
        } catch (error) {
          window.showToast?.(error.message, 'error');
          savingEdit = false;
          if (submit) submit.disabled = false;
          if (recordedAtInput) recordedAtInput.disabled = wasRecordedAtDisabled;
        }
        return;
      }
      if (onComplete) {
        const submit = e.submitter || form.querySelector('button[type="submit"]');
        savingEdit = true;
        if (submit) submit.disabled = true;
        try {
          if (await onComplete(formData) === false) return;
        } catch {
          return;
        } finally {
          savingEdit = false;
          if (submit) submit.disabled = false;
          if (recordedAtInput) recordedAtInput.disabled = wasRecordedAtDisabled;
        }
      }
      form.removeEventListener('submit', handleSubmit);
      isSubmitted = true;
      modal.hide();
      if (!onComplete) {
        document.dispatchEvent(new CustomEvent('focus:work-submit', { detail: form.action }));
        showFormUpload(form);
        form.submit();
      }
    };

    const lastUpdate = document.getElementById('progressModalLastUpdate');
    const lastUpdateValue = document.getElementById('progressModalLastUpdateValue');
    const lastUpdateRequest = new AbortController();
    lastUpdate.hidden = Boolean(editUrl || !taskId);
    lastUpdateValue.textContent = 'Loading…';
    if (!lastUpdate.hidden) {
      fetch(`/tasks/${encodeURIComponent(taskId)}/progress/latest`, {
        signal: lastUpdateRequest.signal,
        cache: 'no-store'
      })
        .then(response => {
          if (!response.ok) throw new Error('Could not load the last update');
          return response.json();
        })
        .then(({ recordedAt }) => {
          if (lastUpdateRequest.signal.aborted) return;
          lastUpdateValue.textContent = recordedAt
            ? new Date(recordedAt).toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' })
            : 'No updates yet';
        })
        .catch(() => {
          if (!lastUpdateRequest.signal.aborted) lastUpdateValue.textContent = 'Unavailable';
        });
    }

    const handleHidden = () => {
      lastUpdateRequest.abort();
      form.removeEventListener('submit', handleSubmit);
      modalEl.removeEventListener('hidden.bs.modal', handleHidden);
      options.querySelectorAll('input[name="completionTransition"]').forEach((input) => {
        input.removeEventListener('change', completionActionLabel);
      });
      descInput.removeEventListener('input', clearDescriptionValidity);
      if (boardStatus) {
        recordedAtInput.removeEventListener('input', refreshBoardDate);
        recordedAtInput.removeEventListener('change', refreshBoardDate);
        opener?.focus();
      }
      if (!isSubmitted && onCancel) {
        onCancel();
      }
    };

    form.addEventListener('submit', handleSubmit);
    modalEl.addEventListener('hidden.bs.modal', handleHidden, { once: true });

    modalEl.addEventListener('shown.bs.modal', () => {
      const focusTarget = editUrl || boardStatus
        ? (options.hidden ? descInput : options.querySelector('input:checked'))
        : modalEl;
      focusTarget?.focus();
    }, { once: true });
    modal.show(opener);
  };

  let completionRefresh;
  function initDashboardTasks() {
    const dashboardTaskList = document.getElementById('dashboardTaskList');
    const dashboardRows = [...(dashboardTaskList?.querySelectorAll('tbody tr') ?? [])];
    const dashboardPageSize = document.getElementById('dashboardPageSize');
    const dashboardPrevPage = document.getElementById('dashboardPrevPage');
    const dashboardNextPage = document.getElementById('dashboardNextPage');
    let dashboardPage = 0;

    function dashboardVisibleRows() {
      return dashboardRows.filter((row) => row.dataset.removed !== 'true');
    }

    function renderDashboardPage() {
      const rows = dashboardVisibleRows();
      const pageSize = Number(dashboardPageSize.value);
      const pageCount = Math.max(1, Math.ceil(rows.length / pageSize));
      dashboardPage = Math.min(dashboardPage, pageCount - 1);
      const start = dashboardPage * pageSize;
      const end = Math.min(start + pageSize, rows.length);
      const pageRows = new Set(rows.slice(start, end));

      dashboardRows.forEach((row) => { row.hidden = !pageRows.has(row); });
      dashboardTaskList.querySelector('.table-responsive').hidden = rows.length === 0;
      dashboardTaskList.querySelector('.tasks-pagination').hidden = rows.length === 0;
      document.getElementById('dashboardEmptyState').hidden = rows.length > 0;
      document.getElementById('dashboardTaskRange').textContent =
        `Showing ${start + 1}–${end} of ${rows.length} tasks`;
      dashboardPrevPage.hidden = dashboardNextPage.hidden = pageCount === 1;
      dashboardPrevPage.disabled = dashboardPage === 0;
      dashboardNextPage.disabled = dashboardPage === pageCount - 1;
    }

    if (dashboardPageSize) {
      dashboardTaskList.querySelectorAll('[data-bs-toggle="dropdown"]').forEach((toggle) => {
        window.bootstrap.Dropdown.getOrCreateInstance(toggle, {
          popperConfig: (config) => ({ ...config, strategy: 'fixed' })
        });
      });
      document.getElementById('dashboardPaginationControls').hidden = false;
      dashboardPageSize.addEventListener('change', () => {
        dashboardPage = 0;
        renderDashboardPage();
      });
      dashboardPrevPage.addEventListener('click', () => {
        dashboardPage -= 1;
        renderDashboardPage();
      });
      dashboardNextPage.addEventListener('click', () => {
        dashboardPage += 1;
        renderDashboardPage();
      });
      renderDashboardPage();
    }

    async function refreshDashboardCompletion() {
      completionRefresh?.abort();
      const controller = new AbortController();
      completionRefresh = controller;
      try {
        const response = await fetch(window.location.href, { signal: controller.signal, cache: 'no-store' });
        if (!response.ok || controller.signal.aborted) return;
        const html = await response.text();
        if (controller.signal.aborted) return;
        const page = new DOMParser().parseFromString(html, 'text/html');
        for (const selector of ['.completion-card', '.metric-card-green .metric-card-value']) {
          const updated = page.querySelector(selector);
          if (updated) document.querySelector(selector)?.replaceWith(updated);
        }
      } catch {
        // The row and the completion totals have already been updated locally.
      }
    }

    dashboardTaskList?.addEventListener('click', (event) => {
      const btn = event.target.closest('[data-dashboard-toggle-status]');
      if (!btn || btn.disabled) return;

      const row = btn.closest('tr');
      const taskId = row.dataset.taskId;
      const taskName = row.querySelector('.tasks-name a').textContent.trim();
      const previousStatus = row.dataset.status;
      if (previousStatus === 'COMPLETED') {
        window.promptProgressUpdate({
          taskId,
          taskName,
          boardStatus: previousStatus,
          rollbackStatuses: row.dataset.rollbackStatuses || '',
          moveStatus: 'YET_TO_START',
          opener: btn,
          onComplete: async (formData) => {
            try {
              const response = await window.sendFocusUpload(`/tasks/${taskId}/progress`, formData);
              const data = await response.json().catch(() => null);
              if (!response.ok || !data?.success) {
                throw new Error(data?.error || 'Could not reopen the task.');
              }
              await navigateCalendar(location.href, false);
              const msg = formData.get('completionTransition') === 'REMOVE_COMPLETION'
                ? `Task "${taskName}" completion removed`
                : `Task "${taskName}" reopened`;
              window.showToast?.(msg, 'success');
              return true;
            } catch (error) {
              window.showToast?.(error.message, 'error');
              return false;
            }
          }
        });
        return;
      }

      const statusPill = row.querySelector('.status-pill');
      const previousLabel = statusPill.textContent;
      const progress = row.querySelector('.tasks-progress progress');
      const progressLabel = row.querySelector('.tasks-progress span');
      const previousProgress = progress?.value ?? 0;

      function updateRow(status) {
        if (!dashboardTaskList.isConnected) return;
        const completed = status === 'COMPLETED';
        const percent = status === previousStatus ? previousProgress : completed ? 100 : 50;
        row.dataset.status = status;
        row.dataset.removed = row.dataset.plannedForDate !== 'true'
          && dashboardTaskList.dataset.isToday !== 'true';
        statusPill.className = `status-pill status-${status}`;
        statusPill.textContent = status === previousStatus ? previousLabel : completed ? 'Completed' : 'In progress';
        btn.textContent = completed ? 'Reopen task' : 'Mark completed';
        if (progress && progressLabel) {
          progress.value = percent;
          progress.classList.toggle('is-completed', completed);
          progressLabel.textContent = `${percent}%`;
        }
        renderDashboardPage();

        const rows = dashboardVisibleRows().filter((taskRow) => !taskRow.hasAttribute('data-past-iteration'));
        const completedCount = rows.filter((taskRow) => taskRow.dataset.status === 'COMPLETED').length;
        const activeCount = rows.filter((taskRow) => taskRow.dataset.status === 'IN_PROGRESS').length;

        const card = document.querySelector('.completion-card');
        if (!card) return;
        const rate = rows.length ? Math.round(completedCount * 100 / rows.length) : 0;
        const activeRate = rows.length ? Math.min(100 - rate, Math.round(activeCount * 100 / rows.length)) : 0;
        card.querySelector('.completion-rate-value').textContent = `${rate}%`;
        card.querySelector('.progress-track').setAttribute('aria-valuenow', rate);
        card.querySelector('.progress-fill-green').style.flexBasis = `${rate}%`;
        card.querySelector('.completion-fill-active').style.flexBasis = `${activeRate}%`;
        card.querySelector('[data-completion-count="completed"]').textContent = completedCount;
        card.querySelector('[data-completion-count="active"]').textContent = activeCount;
        card.querySelector('[data-completion-count="remaining"]').textContent = rows.length - completedCount - activeCount;
        refreshDashboardCompletion();
      }

      async function saveStatus(status, formData = new FormData(), offerUndo = false) {
        btn.disabled = true;
        formData.set('status', status);
        if (!formData.has('expectedStatus')) {
          formData.set('expectedStatus', offerUndo ? previousStatus : 'COMPLETED');
        }
        const token = getCsrfToken();
        if (token) formData.set('_csrf', token);
        try {
          const response = await window.sendFocusUpload(`/tasks/${taskId}/progress`, formData);
          const data = await response.json().catch(() => null);
          if (!response.ok || (data && data.success === false)) {
            throw new Error(data?.error || 'Could not update task status');
          }
          if (typeof data?.rollbackStatuses === 'string') {
            row.dataset.rollbackStatuses = data.rollbackStatuses;
          }
          updateRow(status);
          const message = status === 'COMPLETED' ? 'marked as completed' : 'updated';
          window.showToast?.(`Task "${taskName}" ${message}`, 'success', offerUndo ? {
            actionText: 'Undo',
            taskId,
            onAction: () => {
              if (!btn.disabled && row.dataset.status === status) {
                const undoData = new FormData();
                undoData.set('expectedStatus', 'COMPLETED');
                undoData.set('completionTransition', 'REMOVE_COMPLETION');
                return saveStatus(previousStatus, undoData, false);
              }
            }
          } : {});
          return true;
        } catch (err) {
          window.showToast?.(err?.message || 'Could not update task status', 'error');
          return false;
        } finally {
          btn.disabled = false;
        }
      }

      window.promptProgressUpdate({
        taskId,
        taskName,
        moveStatus: 'COMPLETED',
        onComplete: (formData) => saveStatus('COMPLETED', formData, true)
      });
    });
  }
  initDashboardTasks();

  // ==========================================================
  // Global Topbar Active Timer Manager
  // ==========================================================
  const topbarTimer = document.getElementById('topbarActiveTimer');
  if (topbarTimer) {
    const waterReminderInterval = 150 * 60 * 1000;
    const waterReminderKey = 'focus.waterReminder.nextAt';
    let waterReminderAt = Date.now() + waterReminderInterval;

    const checkWaterReminder = () => {
      const now = Date.now();
      try {
        const saved = Number(localStorage.getItem(waterReminderKey));
        if (Number.isFinite(saved) && saved > 0) waterReminderAt = saved;
        else localStorage.setItem(waterReminderKey, String(waterReminderAt));
      } catch {
        // Use the in-memory schedule when browser storage is unavailable.
      }
      if (now < waterReminderAt) return;

      waterReminderAt += (Math.floor((now - waterReminderAt) / waterReminderInterval) + 1) * waterReminderInterval;
      try {
        localStorage.setItem(waterReminderKey, String(waterReminderAt));
      } catch {
        // The in-memory schedule still prevents repeat reminders.
      }
      const body = 'Time to drink some water.';
      window.showToast(body, 'info', { duration: 10000 });
      if (document.hidden && window.Notification?.permission === 'granted') {
        showSessionNotification({ title: 'Drink water', body });
      }
    };

    checkWaterReminder();
    setInterval(checkWaterReminder, 1000);
    document.addEventListener('visibilitychange', checkWaterReminder);

    const clockEl = document.getElementById('topbarTimerClock');
    const taskLink = document.getElementById('topbarTimerTaskName');
    const pauseForm = document.getElementById('topbarPauseForm');
    const stopForm = document.getElementById('topbarStopForm');

    const singleContainer = document.getElementById('topbarSingleTimer');
    const multiContainer = document.getElementById('topbarMultiTimer');
    const multiCountEl = document.getElementById('topbarActiveCount');
    const multiListEl = document.getElementById('topbarMultiTimerList');

    let hasActive = topbarTimer.dataset.hasActive === 'true';
    let activeCount = parseInt(topbarTimer.dataset.count || '0', 10);
    let taskId = topbarTimer.dataset.taskId;
    let timerStarted = topbarTimer.dataset.timerStarted ? Number(topbarTimer.dataset.timerStarted) : null;
    let timerAccumulated = parseInt(topbarTimer.dataset.timerAccumulated || '0', 10);

    const secondsPerHour = 3600;
    const hoursPerBreak = 2;
    const breakInterval = hoursPerBreak * secondsPerHour;
    let reminderTimers = hasActive && activeCount === 1 ? [{
      taskId,
      taskName: taskLink?.textContent,
      timerStartedAtMillis: timerStarted,
      timerAccumulatedSeconds: timerAccumulated
    }] : [];
    const deliveredReminders = new Map();

    const remindToRest = () => {
      for (const timer of reminderTimers) {
        if (!timer.timerStartedAtMillis) continue;
        const accumulated = timer.timerAccumulatedSeconds || 0;
        const elapsed = accumulated + Math.max(0, Date.now() - timer.timerStartedAtMillis) / 1000;
        const interval = Math.floor(elapsed / breakInterval);
        if (interval <= Math.floor(accumulated / breakInterval)) continue;

        const key = `focus.restReminder.${timer.taskId}`;
        const hours = interval * hoursPerBreak;
        const reminder = `${timer.timerStartedAtMillis}:${hours}`;
        if (deliveredReminders.get(key) === reminder) continue;
        deliveredReminders.set(key, reminder);
        try {
          if (localStorage.getItem(key) === reminder) continue;
          localStorage.setItem(key, reminder);
        } catch {
          // Keep reminders working when browser storage is unavailable.
        }

        const title = 'Time to take a break';
        const body = `You’ve worked for ${hours} hours${timer.taskName ? ` on “${timer.taskName}”` : ''}. Take a short break.`;
        window.showToast(body, 'success', { duration: 10000 });
        if (document.hidden && window.Notification?.permission === 'granted') {
          showSessionNotification({ title, body });
        }
      }
    };

    const pad = (n) => String(n).padStart(2, '0');
    const formatClock = (secs) => {
      const s = Math.max(0, Math.floor(secs));
      const hours = Math.floor(s / 3600);
      const minutes = Math.floor((s % 3600) / 60);
      const seconds = s % 60;
      return `${pad(hours)}:${pad(minutes)}:${pad(seconds)}`;
    };

    const updateTopbarClock = () => {
      if (!hasActive || !timerStarted) return;
      const elapsed = timerAccumulated + Math.max(0, Math.floor((Date.now() - timerStarted) / 1000));
      if (clockEl) clockEl.textContent = formatClock(elapsed);
    };

    setInterval(() => {
      updateTopbarClock();
      remindToRest();
    }, 1000);
    updateTopbarClock();
    remindToRest();

    window.syncGlobalTimer = async () => {
      try {
        const res = await fetch('/tasks/timer/active', {
          cache: 'no-store',
          headers: { 'Accept': 'application/json', 'X-Requested-With': 'XMLHttpRequest' }
        });
        if (!res.ok || res.redirected) return false;
        const data = await res.json();
        reminderTimers = data.hasActive ? (data.activeTasks || [data]) : [];
        topbarTimer.dataset.hasActive = String(Boolean(data.hasActive));
        if (data.hasActive) {
          if (!hasActive) topbarTimer.classList.add('timer-just-started');
          hasActive = true;
          activeCount = data.count || 1;
          topbarTimer.style.display = '';

          if (activeCount > 1 && multiContainer) {
            if (singleContainer) singleContainer.style.display = 'none';
            multiContainer.style.display = '';
            if (multiCountEl) multiCountEl.textContent = `${activeCount} active timers`;
            if (multiListEl && data.activeTasks) {
              const csrf = getCsrfToken();
              const svgNs = 'http://www.w3.org/2000/svg';
              const makeTimerForm = (actionUrl, label, cls, note, shapeFn) => {
                const form = document.createElement('form');
                form.action = actionUrl;
                form.method = 'post';
                form.className = 'd-inline';
                if (note !== null) form.dataset.sessionNote = note;
                if (csrf) {
                  const hidden = document.createElement('input');
                  hidden.type = 'hidden';
                  hidden.name = '_csrf';
                  hidden.value = csrf;
                  form.appendChild(hidden);
                }
                const button = document.createElement('button');
                button.type = 'submit';
                button.className = cls;
                button.title = label;
                button.setAttribute('aria-label', `${label} timer`);
                const svg = document.createElementNS(svgNs, 'svg');
                svg.setAttribute('viewBox', '0 0 24 24');
                svg.setAttribute('width', '10');
                svg.setAttribute('height', '10');
                svg.setAttribute('fill', 'currentColor');
                shapeFn(svg, svgNs);
                button.appendChild(svg);
                form.appendChild(button);
                return form;
              };
              const items = data.activeTasks.map((t) => {
                const taskNum = Number(t.taskId);
                const li = document.createElement('li');
                li.className = 'p-2 border-bottom last-border-0';
                li.dataset.multiTaskId = String(taskNum);
                const row = document.createElement('div');
                row.className = 'd-flex justify-content-between align-items-center gap-2';
                const link = document.createElement('a');
                link.href = `/tasks/${taskNum}`;
                link.className = 'fw-semibold text-decoration-none small text-truncate';
                link.style.maxWidth = '140px';
                link.textContent = t.taskName || '';
                const actions = document.createElement('div');
                actions.className = 'd-flex align-items-center gap-1';
                actions.appendChild(makeTimerForm(`/tasks/${taskNum}/timer/pause`, 'Pause',
                  'icon-button topbar-timer-btn', null, (svg, ns) => {
                    for (const x of [6, 14]) {
                      const rect = document.createElementNS(ns, 'rect');
                      rect.setAttribute('x', String(x));
                      rect.setAttribute('y', '4');
                      rect.setAttribute('width', '4');
                      rect.setAttribute('height', '16');
                      rect.setAttribute('rx', '1');
                      svg.appendChild(rect);
                    }
                  }));
                actions.appendChild(makeTimerForm(`/tasks/${taskNum}/timer/stop`, 'Stop',
                  'icon-button topbar-timer-btn topbar-timer-btn-stop', t.timerSessionNote || '', (svg, ns) => {
                    const rect = document.createElementNS(ns, 'rect');
                    rect.setAttribute('x', '5');
                    rect.setAttribute('y', '5');
                    rect.setAttribute('width', '14');
                    rect.setAttribute('height', '14');
                    rect.setAttribute('rx', '2');
                    svg.appendChild(rect);
                  }));
                row.append(link, actions);
                li.appendChild(row);
                return li;
              });
              multiListEl.replaceChildren(...items);
            }
          } else {
            if (multiContainer) multiContainer.style.display = 'none';
            if (singleContainer) singleContainer.style.display = '';
            taskId = data.taskId;
            timerStarted = data.timerStartedAtMillis ?? Date.now();
            timerAccumulated = data.timerAccumulatedSeconds || 0;
            if (taskLink) {
              taskLink.textContent = data.taskName;
              taskLink.href = `/tasks/${data.taskId}`;
            }
            if (pauseForm) pauseForm.action = `/tasks/${data.taskId}/timer/pause`;
            if (stopForm) {
              stopForm.action = `/tasks/${data.taskId}/timer/stop`;
              stopForm.dataset.sessionNote = data.timerSessionNote || '';
            }
            updateTopbarClock();
          }
        } else {
          hasActive = false;
          topbarTimer.classList.remove('timer-just-started');
          topbarTimer.style.display = 'none';
        }
        return true;
      } catch (err) {
        console.error('Error syncing global timer:', err);
        return false;
      }
    };

    if (activeCount > 1) window.syncGlobalTimer();
    document.addEventListener('visibilitychange', () => {
      if (!document.hidden) window.syncGlobalTimer();
    });

    const handleTopbarAction = async (form, actionLabel) => {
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
      if (!res.ok) throw new Error(`${actionLabel} failed`);
      return await res.json();
    };

    topbarTimer.addEventListener('submit', async (e) => {
      const form = e.target.closest('form');
      if (!form) return;
      e.preventDefault();
      const isPause = form.action.includes('/pause');
      if (!isPause && !(await window.captureTimerNote(form, false))) return;
      const actionLabel = isPause ? 'Pause' : 'Stop';
      try {
        const data = await handleTopbarAction(form, actionLabel);
        const reloadPage = /\/tasks\/\d+\/?$/.test(window.location.pathname)
          || (document.querySelector('.board-active-timer') && !window.syncBoardActiveTimers);
        if (!isPause) await window.notifyWorkSession(false, data, reloadPage);
        if (window.showToast) {
          window.showToast(isPause ? `Timer paused for "${data.taskName}"` : `Timer stopped for "${data.taskName}". Total time: ${data.formattedTotalTime}`, 'success');
        }
        await window.syncGlobalTimer();
        document.dispatchEvent(new CustomEvent('focus:timer-updated', { detail: data }));
        if (reloadPage) {
          setTimeout(() => window.location.reload(), 300);
        }
      } catch (err) {
        console.error('Topbar timer error:', err);
        window.showToast?.('Could not confirm the timer change. Refresh to check its status.', 'error');
      }
    });
  }
})();
