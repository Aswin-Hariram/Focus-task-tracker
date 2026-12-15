/**
 * Focus Modern Productivity SaaS - Calendar Date Picker
 * Universal interactive calendar date & datetime picker.
 *
 * Automatically enhances date and datetime-local inputs across the entire application.
 * Fully compatible with Thymeleaf, Spring Boot ISO formats (YYYY-MM-DD and YYYY-MM-DDTHH:mm),
 * Bootstrap modals, and Dark/Light themes.
 */
(() => {
  'use strict';

  const MONTH_NAMES = [
    'January', 'February', 'March', 'April', 'May', 'June',
    'July', 'August', 'September', 'October', 'November', 'December'
  ];

  const MONTH_SHORT = [
    'Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun',
    'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'
  ];

  const WEEKDAY_NAMES = ['Mo', 'Tu', 'We', 'Th', 'Fr', 'Sa', 'Su'];

  // Pad numbers with leading zero
  const pad = (n) => String(n).padStart(2, '0');

  // Parse YYYY-MM-DD or YYYY-MM-DDTHH:mm string into components
  function parseValue(val) {
    if (!val || typeof val !== 'string') return null;
    const trimmed = val.trim();
    // Check YYYY-MM-DDTHH:mm or YYYY-MM-DD HH:mm
    const dtMatch = trimmed.match(/^(\d{4})-(\d{1,2})-(\d{1,2})(?:[T\s](\d{1,2}):(\d{1,2}))?/);
    if (!dtMatch) return null;
    const year = parseInt(dtMatch[1], 10);
    const month = parseInt(dtMatch[2], 10) - 1; // 0-based
    const day = parseInt(dtMatch[3], 10);
    const hour = dtMatch[4] !== undefined ? parseInt(dtMatch[4], 10) : 0;
    const minute = dtMatch[5] !== undefined ? parseInt(dtMatch[5], 10) : 0;
    if (month < 0 || month > 11 || day < 1 || day > new Date(year, month + 1, 0).getDate() || hour > 23 || minute > 59) return null;
    return { year, month, day, hour, minute };
  }

  // Parse YYYY-MM-DD to Date object for min/max comparison (normalized to midnight)
  function parseDateBound(val) {
    const p = parseValue(val);
    if (!p) return null;
    return new Date(p.year, p.month, p.day, 0, 0, 0, 0);
  }

  function formatIsoDate(year, month, day) {
    return `${year}-${pad(month + 1)}-${pad(day)}`;
  }

  // Tamil Nadu state office holidays: G.O. 708 (2026), G.O. 613 (2027),
  // plus the statewide assembly election on 2026-04-23. April 1 is bank-only.
  const stateHolidays = new Set(`
    2026-01-01 2026-01-15 2026-01-16 2026-01-17 2026-01-26 2026-02-01
    2026-03-19 2026-03-21 2026-03-31 2026-04-03 2026-04-14 2026-04-23
    2026-05-01 2026-05-28 2026-06-26 2026-08-15 2026-08-26 2026-09-04
    2026-09-14 2026-10-02 2026-10-19 2026-10-20 2026-11-08 2026-12-25
    2027-01-01 2027-01-15 2027-01-16 2027-01-17 2027-01-22 2027-01-26
    2027-03-10 2027-03-26 2027-04-07 2027-04-14 2027-04-19 2027-05-01
    2027-05-17 2027-06-15 2027-08-15 2027-08-25 2027-09-04 2027-10-02
    2027-10-08 2027-10-09 2027-10-28 2027-12-25
  `.trim().split(/\s+/));

  function markCalendarDay(element, date) {
    const isoDate = formatIsoDate(date.getFullYear(), date.getMonth(), date.getDate());
    if (stateHolidays.has(isoDate)) element.dataset.dayKind = 'holiday';
    else if ([0, 6].includes(date.getDay())) element.dataset.dayKind = 'weekend';
    else delete element.dataset.dayKind;
  }

  function formatIsoDateTime(year, month, day, hour, minute) {
    return `${year}-${pad(month + 1)}-${pad(day)}T${pad(hour)}:${pad(minute)}`;
  }

  // FocusDatePicker Controller
  class FocusDatePickerController {
    constructor() {
      this.popover = null;
      this.activeInput = null;
      this.activeTrigger = null;
      this.mode = 'date'; // 'date' | 'datetime'
      this.viewYear = new Date().getFullYear();
      this.viewMonth = new Date().getMonth();
      this.selectedYear = null;
      this.selectedMonth = null;
      this.selectedDay = null;
      this.selectedHour = 12;
      this.selectedMinute = 0;
      this.minDate = null;
      this.maxDate = null;
      this.isSelectingMonthYear = false;
      this.isSelectingYears = false;
      this.yearStepperBase = this.viewYear;
      this.decadeBase = Math.floor(this.viewYear / 10) * 10;

      this.initDom();
      this.attachGlobalListeners();
    }

    initDom() {
      if (this.popover) return;
      const el = document.createElement('div');
      el.className = 'focus-datepicker-popover';
      if ('popover' in HTMLElement.prototype) el.popover = 'manual';
      el.inert = true;
      el.setAttribute('role', 'dialog');
      el.setAttribute('aria-modal', 'false');
      el.setAttribute('aria-label', 'Calendar date picker');
      el.innerHTML = `
        <div class="fdp-header">
          <button type="button" class="fdp-nav-btn fdp-prev-btn" aria-label="Previous month" title="Previous month">
            <svg viewBox="0 0 24 24"><polyline points="15 18 9 12 15 6"></polyline></svg>
          </button>
          <button type="button" class="fdp-title-btn" aria-label="Select month and year" title="Click to choose month or year">
            <span class="fdp-month-title"></span>
            <span class="fdp-year-title"></span>
            <svg class="fdp-chevron" viewBox="0 0 24 24"><polyline points="6 9 12 15 18 9"></polyline></svg>
          </button>
          <button type="button" class="fdp-nav-btn fdp-next-btn" aria-label="Next month" title="Next month">
            <svg viewBox="0 0 24 24"><polyline points="9 18 15 12 9 6"></polyline></svg>
          </button>
        </div>

        <div class="fdp-month-year-view" style="display: none;">
          <div class="fdp-year-stepper">
            <button type="button" class="fdp-year-nav fdp-prev-year" aria-label="Previous year">«</button>
            <span class="fdp-year-label is-clickable" title="Click to view years grid"></span>
            <button type="button" class="fdp-year-nav fdp-next-year" aria-label="Next year">»</button>
          </div>
          <div class="fdp-months-grid"></div>
        </div>

        <div class="fdp-years-view" style="display: none;">
          <div class="fdp-year-stepper">
            <button type="button" class="fdp-year-nav fdp-prev-decade" aria-label="Previous years">«</button>
            <span class="fdp-decade-label tabular-nums"></span>
            <button type="button" class="fdp-year-nav fdp-next-decade" aria-label="Next years">»</button>
          </div>
          <div class="fdp-years-grid"></div>
        </div>

        <div class="fdp-calendar-view">
          <div class="fdp-weekdays">
            ${WEEKDAY_NAMES.map(w => `<span>${w}</span>`).join('')}
          </div>
          <div class="fdp-days-grid"></div>
        </div>

        <div class="fdp-time-bar" style="display: none;">
          <div class="fdp-time-label">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><circle cx="12" cy="12" r="10"></circle><polyline points="12 6 12 12 16 14"></polyline></svg>
            <span>Time</span>
          </div>
          <div class="fdp-time-inputs">
            <select class="fdp-time-select fdp-hours" aria-label="Hour"></select>
            <span class="fdp-time-colon">:</span>
            <select class="fdp-time-select fdp-minutes" aria-label="Minute"></select>
          </div>
          <button type="button" class="fdp-now-btn" title="Set to current date and time">Now</button>
        </div>

        <div class="fdp-footer">
          <div class="fdp-footer-left">
            <button type="button" class="fdp-action-btn fdp-btn-today" title="Jump to today">Today</button>
            <button type="button" class="fdp-action-btn fdp-btn-clear" title="Clear selection">Clear</button>
          </div>
          <button type="button" class="fdp-action-btn fdp-action-btn-primary fdp-btn-apply">Done</button>
        </div>
      `;

      // Fill hours & minutes
      const hoursSelect = el.querySelector('.fdp-hours');
      for (let h = 0; h < 24; h++) {
        const opt = document.createElement('option');
        opt.value = String(h);
        opt.textContent = pad(h);
        hoursSelect.appendChild(opt);
      }

      const minSelect = el.querySelector('.fdp-minutes');
      for (let m = 0; m < 60; m += 1) {
        const opt = document.createElement('option');
        opt.value = String(m);
        opt.textContent = pad(m);
        minSelect.appendChild(opt);
      }

      // Populate month chips in month-year-view
      const monthsGrid = el.querySelector('.fdp-months-grid');
      MONTH_SHORT.forEach((name, idx) => {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'fdp-month-chip';
        btn.dataset.month = String(idx);
        btn.textContent = name;
        monthsGrid.appendChild(btn);
      });

      document.body.appendChild(el);
      this.popover = el;

      this.bindPopoverEvents();
    }

    bindPopoverEvents() {
      const p = this.popover;

      // Prev/Next month
      p.querySelector('.fdp-prev-btn').addEventListener('click', (e) => {
        e.preventDefault();
        e.stopPropagation();
        this.navigateMonth(-1);
      });

      p.querySelector('.fdp-next-btn').addEventListener('click', (e) => {
        e.preventDefault();
        e.stopPropagation();
        this.navigateMonth(1);
      });

      // Month/Year title button
      p.querySelector('.fdp-title-btn').addEventListener('click', (e) => {
        e.preventDefault();
        e.stopPropagation();
        this.toggleMonthYearView();
      });

      // Year stepper in month/year view
      p.querySelector('.fdp-prev-year').addEventListener('click', (e) => {
        e.preventDefault();
        e.stopPropagation();
        this.yearStepperBase--;
        this.renderMonthYearView();
      });

      p.querySelector('.fdp-next-year').addEventListener('click', (e) => {
        e.preventDefault();
        e.stopPropagation();
        this.yearStepperBase++;
        this.renderMonthYearView();
      });

      // Click year label in month/year view to toggle years grid
      p.querySelector('.fdp-year-label').addEventListener('click', (e) => {
        e.preventDefault();
        e.stopPropagation();
        this.isSelectingYears = true;
        this.decadeBase = Math.floor(this.yearStepperBase / 10) * 10;
        this.renderCalendar();
      });

      // Decade navigation in years view
      p.querySelector('.fdp-prev-decade').addEventListener('click', (e) => {
        e.preventDefault();
        e.stopPropagation();
        this.decadeBase = (typeof this.decadeBase === 'number' ? this.decadeBase : Math.floor(this.yearStepperBase / 10) * 10) - 12;
        this.renderYearsView();
      });

      p.querySelector('.fdp-next-decade').addEventListener('click', (e) => {
        e.preventDefault();
        e.stopPropagation();
        this.decadeBase = (typeof this.decadeBase === 'number' ? this.decadeBase : Math.floor(this.yearStepperBase / 10) * 10) + 12;
        this.renderYearsView();
      });

      // Year chip click in years grid
      p.querySelector('.fdp-years-grid').addEventListener('click', (e) => {
        const chip = e.target.closest('.fdp-year-chip');
        if (!chip) return;
        e.preventDefault();
        e.stopPropagation();
        const y = parseInt(chip.dataset.year, 10);
        this.yearStepperBase = y;
        this.viewYear = y;
        this.isSelectingYears = false;
        this.renderCalendar();
      });

      // Month chip click
      p.querySelector('.fdp-months-grid').addEventListener('click', (e) => {
        const chip = e.target.closest('.fdp-month-chip');
        if (!chip) return;
        e.preventDefault();
        e.stopPropagation();
        this.viewMonth = parseInt(chip.dataset.month, 10);
        this.viewYear = this.yearStepperBase;
        this.isSelectingMonthYear = false;
        this.isSelectingYears = false;
        this.renderCalendar();
      });

      // Days grid click
      p.querySelector('.fdp-days-grid').addEventListener('click', (e) => {
        const dayBtn = e.target.closest('.fdp-day');
        if (!dayBtn || dayBtn.classList.contains('is-disabled')) return;
        e.preventDefault();
        e.stopPropagation();
        const y = parseInt(dayBtn.dataset.year, 10);
        const m = parseInt(dayBtn.dataset.month, 10);
        const d = parseInt(dayBtn.dataset.day, 10);
        this.selectDate(y, m, d);
      });

      // Time select changes
      p.querySelector('.fdp-hours').addEventListener('change', (e) => {
        this.selectedHour = parseInt(e.target.value, 10);
      });

      p.querySelector('.fdp-minutes').addEventListener('change', (e) => {
        this.selectedMinute = parseInt(e.target.value, 10);
      });

      // "Now" button in time bar
      p.querySelector('.fdp-now-btn').addEventListener('click', (e) => {
        e.preventDefault();
        e.stopPropagation();
        this.selectToday();
      });

      // Footer actions
      p.querySelector('.fdp-btn-today').addEventListener('click', (e) => {
        e.preventDefault();
        e.stopPropagation();
        this.selectToday();
      });

      p.querySelector('.fdp-btn-clear').addEventListener('click', (e) => {
        e.preventDefault();
        e.stopPropagation();
        this.clearValue();
      });

      p.querySelector('.fdp-btn-apply').addEventListener('click', (e) => {
        e.preventDefault();
        e.stopPropagation();
        this.applyValueAndClose();
      });
    }

    attachGlobalListeners() {
      // Close on outside pointerdown
      document.addEventListener('pointerdown', (e) => {
        if (!this.isOpen()) return;
        if (this.popover.contains(e.target)) return;
        if (this.activeTrigger && this.activeTrigger.contains(e.target)) return;
        if (this.activeInput && this.activeInput.contains(e.target)) return;
        // Don't close if clicked inside the wrapper or its associated label
        const wrap = this.activeInput?.closest('.focus-datepicker-wrap');
        if (wrap && wrap.contains(e.target)) return;
        const label = e.target.closest?.('label');
        if (label && label.control === this.activeInput) return;
        this.close();
      });

      // Close on Escape, keyboard nav
      document.addEventListener('keydown', (e) => {
        if (!this.isOpen()) return;
        if (e.key === 'Escape') {
          e.preventDefault();
          this.close();
        }
      });

      // Keep modal dialogs open when Escape dismisses the calendar popover
      document.addEventListener('cancel', (e) => {
        if (this.isOpen() && e.target instanceof HTMLDialogElement && e.target.contains(this.activeInput)) {
          e.preventDefault();
          this.close();
        }
      }, true);

      document.addEventListener('close', (e) => {
        if (this.isOpen() && e.target instanceof HTMLDialogElement && e.target.contains(this.activeInput)) {
          this.close();
        }
      }, true);

      // Reposition on scroll or resize
      const repositionHandler = () => {
        if (this.isOpen()) this.reposition();
      };
      window.addEventListener('resize', repositionHandler, { passive: true });
      window.addEventListener('scroll', repositionHandler, { passive: true, capture: true });

      // Re-scan when Bootstrap modals open
      document.addEventListener('shown.bs.modal', (e) => {
        this.enhanceAll(e.target);
      });
    }

    isOpen() {
      return this.popover && this.popover.classList.contains('fdp-open');
    }

    navigateMonth(delta) {
      this.viewMonth += delta;
      if (this.viewMonth > 11) {
        this.viewMonth = 0;
        this.viewYear++;
      } else if (this.viewMonth < 0) {
        this.viewMonth = 11;
        this.viewYear--;
      }
      this.yearStepperBase = this.viewYear;
      this.renderCalendar();
    }

    toggleMonthYearView() {
      if (this.isSelectingYears) {
        this.isSelectingYears = false;
        this.isSelectingMonthYear = false;
      } else {
        this.isSelectingMonthYear = !this.isSelectingMonthYear;
      }
      this.isSelectingYears = false;
      this.yearStepperBase = this.viewYear;
      this.decadeBase = Math.floor(this.viewYear / 10) * 10;
      this.renderCalendar();
    }

    renderCalendar() {
      const p = this.popover;
      const header = p.querySelector('.fdp-header');
      const monthTitle = p.querySelector('.fdp-month-title');
      const yearTitle = p.querySelector('.fdp-year-title');
      const monthYearView = p.querySelector('.fdp-month-year-view');
      const yearsView = p.querySelector('.fdp-years-view');
      const calendarView = p.querySelector('.fdp-calendar-view');
      const timeBar = p.querySelector('.fdp-time-bar');

      monthTitle.textContent = MONTH_NAMES[this.viewMonth];
      yearTitle.textContent = String(this.viewYear);

      if (this.isSelectingYears) {
        header.classList.add('fdp-selecting-month-year');
        monthYearView.style.display = 'none';
        if (yearsView) yearsView.style.display = 'flex';
        calendarView.style.display = 'none';
        if (timeBar) timeBar.style.display = 'none';
        this.renderYearsView();
        return;
      }

      if (this.isSelectingMonthYear) {
        header.classList.add('fdp-selecting-month-year');
        monthYearView.style.display = 'flex';
        if (yearsView) yearsView.style.display = 'none';
        calendarView.style.display = 'none';
        if (timeBar) timeBar.style.display = 'none';
        this.renderMonthYearView();
        return;
      }

      header.classList.remove('fdp-selecting-month-year');
      monthYearView.style.display = 'none';
      if (yearsView) yearsView.style.display = 'none';
      calendarView.style.display = 'flex';

      // Time bar visibility
      if (this.mode === 'datetime') {
        timeBar.style.display = 'flex';
        p.querySelector('.fdp-hours').value = String(this.selectedHour);
        p.querySelector('.fdp-minutes').value = String(this.selectedMinute);
      } else {
        timeBar.style.display = 'none';
      }

      this.renderDaysGrid();
    }

    renderMonthYearView() {
      const p = this.popover;
      p.querySelector('.fdp-year-label').textContent = String(this.yearStepperBase);
      const chips = p.querySelectorAll('.fdp-month-chip');
      const now = new Date();
      chips.forEach((chip) => {
        const m = parseInt(chip.dataset.month, 10);
        chip.classList.toggle('is-current', now.getFullYear() === this.yearStepperBase && now.getMonth() === m);
        chip.classList.toggle('is-selected', this.viewYear === this.yearStepperBase && this.viewMonth === m);
      });
    }

    renderYearsView() {
      const p = this.popover;
      if (typeof this.decadeBase !== 'number') {
        this.decadeBase = Math.floor(this.yearStepperBase / 10) * 10;
      }
      const startYear = this.decadeBase;
      const endYear = startYear + 11;
      const decadeLabel = p.querySelector('.fdp-decade-label');
      if (decadeLabel) decadeLabel.textContent = `${startYear} – ${endYear}`;

      const grid = p.querySelector('.fdp-years-grid');
      if (!grid) return;
      grid.innerHTML = '';
      const nowYear = new Date().getFullYear();

      for (let y = startYear; y <= endYear; y++) {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'fdp-year-chip';
        if (y === this.yearStepperBase) btn.classList.add('is-selected');
        if (y === nowYear && y !== this.yearStepperBase) btn.classList.add('is-current');
        btn.dataset.year = String(y);
        btn.title = `Select ${y}`;
        btn.textContent = String(y);
        grid.appendChild(btn);
      }
    }

    renderDaysGrid() {
      const grid = this.popover.querySelector('.fdp-days-grid');
      grid.innerHTML = '';

      const y = this.viewYear;
      const m = this.viewMonth;

      // Day of week for 1st of month (0 = Sun, 1 = Mon ... 6 = Sat)
      // We want Monday = 0 ... Sunday = 6
      let startDayOfWeek = new Date(y, m, 1).getDay();
      startDayOfWeek = (startDayOfWeek + 6) % 7; // Convert to Mon=0...Sun=6

      const daysInMonth = new Date(y, m + 1, 0).getDate();
      const daysInPrevMonth = new Date(y, m, 0).getDate();

      const today = new Date();
      const todayYear = today.getFullYear();
      const todayMonth = today.getMonth();
      const todayDate = today.getDate();

      // Leading previous month days
      for (let i = startDayOfWeek - 1; i >= 0; i--) {
        const dayNum = daysInPrevMonth - i;
        const prevM = m === 0 ? 11 : m - 1;
        const prevY = m === 0 ? y - 1 : y;
        grid.appendChild(this.createDayButton(prevY, prevM, dayNum, true));
      }

      // Current month days
      for (let d = 1; d <= daysInMonth; d++) {
        const isToday = (todayYear === y && todayMonth === m && todayDate === d);
        const isSelected = (this.selectedYear === y && this.selectedMonth === m && this.selectedDay === d);
        grid.appendChild(this.createDayButton(y, m, d, false, isToday, isSelected));
      }

      // Trailing next month days (fill out the 7-column grid cleanly)
      const totalCells = startDayOfWeek + daysInMonth;
      const remainingCells = (7 - (totalCells % 7)) % 7;
      const targetCells = (totalCells + remainingCells <= 35) ? (35 - totalCells) : (42 - totalCells);

      for (let d = 1; d <= targetCells; d++) {
        const nextM = m === 11 ? 0 : m + 1;
        const nextY = m === 11 ? y + 1 : y;
        grid.appendChild(this.createDayButton(nextY, nextM, d, true));
      }
    }

    createDayButton(year, month, day, isOtherMonth, isToday = false, isSelected = false) {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'fdp-day';
      btn.dataset.year = String(year);
      btn.dataset.month = String(month);
      btn.dataset.day = String(day);
      btn.textContent = String(day);

      if (isOtherMonth) btn.classList.add('is-other-month');
      if (isToday) btn.classList.add('is-today');
      if (isSelected) btn.classList.add('is-selected');

      // Check min/max boundary (normalized to midnight)
      const thisDate = new Date(year, month, day, 0, 0, 0, 0);
      markCalendarDay(btn, thisDate);
      if (this.minDate && thisDate < this.minDate) {
        btn.classList.add('is-disabled');
        btn.disabled = true;
        btn.setAttribute('aria-disabled', 'true');
        btn.title = `Must be on or after ${formatIsoDate(this.minDate.getFullYear(), this.minDate.getMonth(), this.minDate.getDate())}`;
      } else if (this.maxDate && thisDate > this.maxDate) {
        btn.classList.add('is-disabled');
        btn.disabled = true;
        btn.setAttribute('aria-disabled', 'true');
        btn.title = `Must be on or before ${formatIsoDate(this.maxDate.getFullYear(), this.maxDate.getMonth(), this.maxDate.getDate())}`;
      }

      return btn;
    }

    selectDate(year, month, day) {
      const previous = this.popover.querySelector('.fdp-day.is-today');
      const origin = (this.popover.querySelector('.fdp-day.is-selected') || previous)?.getBoundingClientRect();
      this.selectedYear = year;
      this.selectedMonth = month;
      this.selectedDay = day;

      if (this.mode === 'date') {
        window.animateSelectionFlow(origin, this.popover.querySelector(`.fdp-day[data-year="${year}"][data-month="${month}"][data-day="${day}"]`));
        this.applyValueAndClose();
      } else {
        // datetime: keep open so user can adjust time or click Done
        this.viewYear = year;
        this.viewMonth = month;
        this.renderCalendar();
        window.animateSelectionFlow(origin, this.popover.querySelector('.fdp-day.is-selected'));
      }
    }

    selectToday() {
      const now = new Date();
      const day = new Date(now.getFullYear(), now.getMonth(), now.getDate());
      if ((this.minDate && day < this.minDate) || (this.maxDate && day > this.maxDate)) return;
      this.selectedYear = now.getFullYear();
      this.selectedMonth = now.getMonth();
      this.selectedDay = now.getDate();
      this.selectedHour = now.getHours();
      this.selectedMinute = now.getMinutes();
      this.viewYear = this.selectedYear;
      this.viewMonth = this.selectedMonth;
      this.applyValueAndClose();
    }

    clearValue() {
      if (this.activeInput) {
        this.activeInput.value = '';
        this.activeInput.dispatchEvent(new Event('input', { bubbles: true }));
        this.activeInput.dispatchEvent(new Event('change', { bubbles: true }));
      }
      this.close();
    }

    applyValueAndClose() {
      if (!this.activeInput) return;
      if (this.selectedYear != null && this.selectedMonth != null && this.selectedDay != null) {
        const chosen = new Date(this.selectedYear, this.selectedMonth, this.selectedDay);
        if ((this.minDate && chosen < this.minDate) || (this.maxDate && chosen > this.maxDate)) {
          this.close();
          return;
        }
        if (this.mode === 'datetime') {
          const hoursSelect = this.popover.querySelector('.fdp-hours');
          const minSelect = this.popover.querySelector('.fdp-minutes');
          if (hoursSelect) this.selectedHour = parseInt(hoursSelect.value, 10);
          if (minSelect) this.selectedMinute = parseInt(minSelect.value, 10);
          this.activeInput.value = formatIsoDateTime(
            this.selectedYear,
            this.selectedMonth,
            this.selectedDay,
            this.selectedHour,
            this.selectedMinute
          );
        } else {
          this.activeInput.value = formatIsoDate(
            this.selectedYear,
            this.selectedMonth,
            this.selectedDay
          );
        }
        this.activeInput.dispatchEvent(new Event('input', { bubbles: true }));
        this.activeInput.dispatchEvent(new Event('change', { bubbles: true }));
      }
      this.close();
    }

    open(input, triggerElement) {
      if (!input || input.disabled || input.matches?.(':disabled') || input.readOnly) return;
      this.initDom();

      const host = input.closest('dialog[open]') || document.body;
      if (this.popover.parentNode !== host) {
        if (typeof this.popover.hidePopover === 'function' && this.popover.matches?.(':popover-open')) {
          this.popover.hidePopover();
        }
        host.appendChild(this.popover);
      }

      this.activeInput = input;
      this.activeTrigger = triggerElement || input;

      const origType = input.dataset.originalType || input.type;
      this.mode = (origType === 'datetime-local' || input.dataset.datepickerMode === 'datetime') ? 'datetime' : 'date';

      // Read min / max bounds dynamically
      const minAttr = input.getAttribute('min') || input.min;
      const maxAttr = input.getAttribute('max') || input.max;
      this.minDate = minAttr ? parseDateBound(minAttr) : null;
      this.maxDate = maxAttr ? parseDateBound(maxAttr) : null;

      // Parse current input value
      const parsed = parseValue(input.value);
      if (parsed) {
        this.selectedYear = parsed.year;
        this.selectedMonth = parsed.month;
        this.selectedDay = parsed.day;
        this.selectedHour = parsed.hour;
        this.selectedMinute = parsed.minute;
        this.viewYear = parsed.year;
        this.viewMonth = parsed.month;
      } else {
        const now = new Date();
        this.selectedYear = null;
        this.selectedMonth = null;
        this.selectedDay = null;
        this.selectedHour = now.getHours();
        this.selectedMinute = now.getMinutes();
        this.viewYear = now.getFullYear();
        this.viewMonth = now.getMonth();
      }

      this.isSelectingMonthYear = false;
      this.isSelectingYears = false;
      this.yearStepperBase = this.viewYear;
      this.decadeBase = Math.floor(this.viewYear / 10) * 10;

      this.renderCalendar();

      if (typeof this.popover.showPopover === 'function' && !this.popover.matches?.(':popover-open')) {
        this.popover.showPopover();
      }
      this.popover.inert = false;
      this.popover.classList.add('fdp-open');
      this.reposition();
      this.activeInput.setAttribute('aria-expanded', 'true');
    }

    close() {
      if (!this.isOpen()) return;
      if (this.popover.contains(document.activeElement)) {
        (this.activeInput || this.activeTrigger)?.focus();
      }
      this.popover.inert = true;
      this.popover.classList.remove('fdp-open');
      if (typeof this.popover.hidePopover === 'function' && this.popover.matches?.(':popover-open')) {
        this.popover.hidePopover();
      }
      if (this.activeInput) {
        this.activeInput.setAttribute('aria-expanded', 'false');
      }
      this.activeInput = null;
      this.activeTrigger = null;
    }

    reposition() {
      if (!this.isOpen() || !this.activeTrigger) return;
      const targetRect = this.activeTrigger.getBoundingClientRect();
      const popoverWidth = this.popover.offsetWidth || 320;
      const popoverHeight = this.popover.offsetHeight || 340;

      // Vertical placement
      const spaceBelow = window.innerHeight - targetRect.bottom;
      const spaceAbove = targetRect.top;
      let top;

      if (spaceBelow < popoverHeight && spaceAbove > spaceBelow) {
        // Place above
        top = Math.max(12, targetRect.top - popoverHeight - 6);
      } else {
        // Place below
        top = Math.min(window.innerHeight - popoverHeight - 12, targetRect.bottom + 6);
      }
      top = Math.max(12, top);

      // Horizontal placement
      let left = targetRect.left;
      if (window.innerWidth <= 520) {
        left = Math.round((window.innerWidth - popoverWidth) / 2);
      } else if (this.activeInput.hasAttribute('data-datepicker-side') && targetRect.left - popoverWidth >= 18) {
        left = targetRect.left - popoverWidth - 6;
        top = Math.max(12, Math.min(targetRect.top, window.innerHeight - popoverHeight - 12));
      }
      if (left + popoverWidth > window.innerWidth - 12) {
        left = window.innerWidth - popoverWidth - 12;
      }
      if (left < 12) left = 12;

      this.popover.style.top = `${Math.round(top)}px`;
      this.popover.style.left = `${Math.round(left)}px`;
    }

    // Enhance all date inputs under root element
    enhanceAll(root = document) {
      root.querySelectorAll('.week-day-number[data-date]').forEach((element) => {
        markCalendarDay(element, parseDateBound(element.dataset.date));
      });
      const selector = 'input[type="date"], input[type="datetime-local"], input[data-datepicker]';
      const inputs = root.querySelectorAll(selector);
      inputs.forEach((input) => this.enhanceInput(input));
    }

    enhanceInput(input) {
      if (!input || input.hasAttribute('data-native-datepicker') || input.dataset.focusDatepickerEnhanced === 'true') return;

      const origType = input.getAttribute('type') || 'date';
      input.dataset.originalType = origType;
      input.dataset.focusDatepickerEnhanced = 'true';

      const isDatetime = (origType === 'datetime-local' || input.dataset.datepickerMode === 'datetime');
      input.type = 'text';
      input.setAttribute('autocomplete', 'off');
      input.setAttribute('spellcheck', 'false');
      input.setAttribute('placeholder', isDatetime ? 'YYYY-MM-DD HH:MM' : 'YYYY-MM-DD');
      if (window.matchMedia?.('(pointer: coarse)').matches) {
        input.setAttribute('inputmode', 'none');
      }

      // Special case: Daily Board date-strip-picker input
      if (input.classList.contains('date-strip-input')) {
        const form = input.closest('.date-strip-picker');
        const boardBtn = form?.querySelector('.date-strip-current');

        const openHandler = (e) => {
          e.preventDefault();
          input.value = input.defaultValue;
          this.open(input, boardBtn || input);
        };

        if (boardBtn) {
          boardBtn.hidden = false;
          form.classList.add('date-strip-picker-enhanced');
          boardBtn.addEventListener('click', openHandler);
        }

        input.addEventListener('click', openHandler);
        input.showPicker = () => this.open(input, boardBtn || input);
        return;
      }

      // Standard form inputs: wrap with .focus-datepicker-wrap and append toggle button
      const wrap = document.createElement('div');
      wrap.className = 'focus-datepicker-wrap';
      if (input.classList.contains('form-control-sm')) {
        wrap.classList.add('focus-datepicker-sm');
      }

      // Forward margin utilities if any
      ['mb-1', 'mb-2', 'mb-3', 'mb-4', 'mt-1', 'mt-2', 'mt-3', 'w-100'].forEach(cls => {
        if (input.classList.contains(cls)) {
          wrap.classList.add(cls);
          input.classList.remove(cls);
        }
      });

      input.parentNode.insertBefore(wrap, input);
      wrap.appendChild(input);
      input.classList.add('focus-datepicker-input');

      // Add Calendar icon button
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'focus-datepicker-btn';
      btn.setAttribute('tabindex', '-1');
      btn.setAttribute('aria-label', isDatetime ? 'Open calendar and time picker' : 'Open calendar date picker');
      btn.setAttribute('title', isDatetime ? 'Choose date & time' : 'Choose date');
      btn.innerHTML = `
        <svg viewBox="0 0 24 24">
          <rect x="3" y="4" width="18" height="18" rx="2" ry="2"></rect>
          <line x1="16" y1="2" x2="16" y2="6"></line>
          <line x1="8" y1="2" x2="8" y2="6"></line>
          <line x1="3" y1="10" x2="21" y2="10"></line>
        </svg>
      `;
      wrap.appendChild(btn);

      // Event triggers
      const openHandler = (e) => {
        e.preventDefault();
        this.open(input, wrap);
      };

      btn.addEventListener('click', openHandler);
      input.addEventListener('click', openHandler);

      // Keyboard opening
      input.addEventListener('keydown', (e) => {
        if (e.key === 'ArrowDown' || (e.altKey && e.key === 'ArrowDown')) {
          e.preventDefault();
          this.open(input, wrap);
        }
      });

      // Override showPicker API so any external scripts seamlessly trigger our UI
      input.showPicker = () => this.open(input, wrap);

      // Input blur validation: sync typed input into standard ISO format if valid
      input.addEventListener('blur', () => {
        if (!input.value) return;
        const p = parseValue(input.value);
        if (p) {
          input.value = isDatetime
            ? formatIsoDateTime(p.year, p.month, p.day, p.hour, p.minute)
            : formatIsoDate(p.year, p.month, p.day);
        }
      });
    }
  }

  // Instantiate and expose globally
  let controller = null;
  function getController() {
    if (!controller) {
      controller = new FocusDatePickerController();
    }
    return controller;
  }

  window.FocusDatePicker = {
    init: (root) => getController().enhanceAll(root),
    open: (input, trigger) => getController().open(input, trigger),
    close: () => getController().close()
  };

  // Run on DOM ready
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', () => {
      getController().enhanceAll(document);
    });
  } else {
    getController().enhanceAll(document);
  }
})();
