(() => {
  const start = document.getElementById('analytics-from');
  const end = document.getElementById('analytics-to');
  if (start && end) {
    const syncMinimumEnd = () => { end.min = start.value; };
    start.addEventListener('input', syncMinimumEnd);
    syncMinimumEnd();
  }

  const period = document.querySelector('.analytics-period');
  if (period) {
    document.addEventListener('click', (event) => {
      if (period.open && !period.contains(event.target)) period.open = false;
    });
    period.addEventListener('keydown', (event) => {
      if (event.key !== 'Escape' || !period.open) return;
      period.open = false;
      period.querySelector('summary').focus();
    });
  }

  const trend = document.querySelector('[data-analytics-trend]');
  if (!trend) return;
  const categoryTrend = trend.hasAttribute('data-category-trend');
  const dayTrend = trend.dataset.trendUnit === 'days';
  const categories = Array.from(trend.querySelectorAll('[data-category-name]'), (item) => ({
    input: item, name: item.dataset.categoryName, color: item.dataset.categoryColor
  }));
  const buttons = Array.from(trend.querySelectorAll('[data-series]'));
  const points = Array.from(trend.querySelectorAll('tbody tr'), (row) => ({
    label: row.cells[0].textContent,
    activities: Number(row.dataset.activities),
    seconds: Number(row.dataset.seconds),
    duration: row.cells[2]?.textContent,
    values: categoryTrend ? Array.from(row.cells).slice(1).map((cell) => ({
      value: Number(cell.dataset.categoryValue ?? cell.dataset.categorySeconds), label: cell.textContent
    })) : []
  }));
  if (!points.length) return;

  for (const plot of trend.querySelectorAll('.analytics-trend')) {
    const fixedSeries = plot.dataset.plotSeries;
    const barsOnly = fixedSeries === 'seconds';
    const canvas = plot.querySelector('canvas');
    const context = canvas.getContext('2d');
    if (!context) continue;
    const tip = plot.querySelector('output');

    const activeButton = buttons.find((button) => button.getAttribute('aria-pressed') === 'true');
    let series = categoryTrend ? (dayTrend ? 'days' : 'seconds') : fixedSeries || activeButton?.dataset.series || 'activities';
    const categoryPicker = trend.querySelector('.analytics-category-picker');
    const emptySelection = trend.querySelector('[data-category-selection-empty]');
    const visibleCategories = () => categories
      .map((category, index) => ({ ...category, index }))
      .filter((category) => category.input.checked);
    const linePatterns = [[], [7, 3], [3, 3], [9, 3, 2, 3], [12, 4], [2, 4]];
    let geometry;
    const draw = () => {
      const {width, height} = canvas.getBoundingClientRect();
      if (width < 80 || height < 40) return;
      const ratio = window.devicePixelRatio || 1;
      canvas.width = Math.round(width * ratio);
      canvas.height = Math.round(height * ratio);
      context.scale(ratio, ratio);
      const style = getComputedStyle(canvas);
      const accent = style.getPropertyValue('--analytics-accent').trim() || '#2563eb';
      const inset = {left: 43, right: width - 7, top: 9, bottom: height - 23};
      const lineSeries = categoryTrend
        ? visibleCategories().map((category) => ({
          color: category.color,
          pattern: linePatterns[category.index % linePatterns.length],
          value: (point) => point.values[category.index].value
        }))
        : [{color: accent, value: (point) => point[series]}];
      let rawMax = 0;
      for (const line of lineSeries) {
        for (const point of points) rawMax = Math.max(rawMax, line.value(point));
      }
      const unit = series === 'seconds' ? (rawMax > 3600 ? 900 : 60) : dayTrend ? 0.5 : 1;
      const step = Math.max(unit, Math.ceil(rawMax / (4 * unit)) * unit);
      const plotWidth = inset.right - inset.left;
      const xFor = (index) => fixedSeries
        ? inset.left + (index + .5) * plotWidth / points.length
        : points.length === 1 ? (inset.left + inset.right) / 2 : inset.left + index * plotWidth / (points.length - 1);
      const yFor = (value) => inset.bottom - value * (inset.bottom - inset.top) / (step * 4);
      geometry = {inset, xFor, yFor};

      context.lineWidth = 1;
      context.font = `500 ${style.fontSize} ${style.fontFamily}`;
      context.textBaseline = 'middle';
      context.strokeStyle = style.getPropertyValue('--analytics-border').trim() || '#e2e8f0';
      context.fillStyle = style.getPropertyValue('--analytics-muted').trim() || '#64748b';
      for (let tick = 0; tick <= 4; tick++) {
        const value = tick * step;
        const y = yFor(value);
        context.beginPath();
        context.moveTo(inset.left, y);
        context.lineTo(inset.right, y);
        context.stroke();
        context.textAlign = 'right';
        const label = series !== 'seconds' ? (dayTrend ? `${value}d` : String(value))
          : unit >= 900 ? `${value / 3600}h` : `${value / 60}m`;
        context.fillText(label, inset.left - 6, y);
      }

      const labelCount = Math.min(points.length, Math.max(2, Math.floor(plotWidth / (fixedSeries ? 42 : 64))));
      context.textAlign = 'center';
      for (let position = 0; position < labelCount; position++) {
        const index = labelCount === 1 ? 0 : Math.round(position * (points.length - 1) / (labelCount - 1));
        context.fillText(points[index].label, Math.min(width - 22, xFor(index)), height - 8);
      }

      const trace = (value) => {
        context.beginPath();
        points.forEach((point, index) => {
          const x = xFor(index);
          const y = yFor(value(point));
          if (index === 0) {
            context.moveTo(x, y);
          } else {
            const middle = (xFor(index - 1) + x) / 2;
            context.bezierCurveTo(middle, yFor(value(points[index - 1])), middle, y, x, y);
          }
        });
      };
      if (barsOnly) {
        context.fillStyle = style.getPropertyValue('--analytics-focus-bar').trim() || '#88b4fa';
        const barWidth = Math.min(36, plotWidth / points.length * .64);
        points.forEach((point, index) => {
          const y = yFor(point.seconds);
          context.fillRect(xFor(index) - barWidth / 2, y, barWidth, inset.bottom - y);
        });
      }

      if (points.length > 1 && !fixedSeries && !categoryTrend) {
        const gradient = context.createLinearGradient(0, inset.top, 0, inset.bottom);
        gradient.addColorStop(0, accent);
        gradient.addColorStop(1, 'transparent');
        trace(lineSeries[0].value);
        context.lineTo(inset.right, inset.bottom);
        context.lineTo(inset.left, inset.bottom);
        context.closePath();
        context.globalAlpha = .25;
        context.fillStyle = gradient;
        context.fill();
        context.globalAlpha = 1;
      }
      if (!barsOnly) {
        for (const line of lineSeries) {
          if (points.length > 1) {
            trace(line.value);
            context.lineWidth = 2;
            context.strokeStyle = line.color;
            if (line.pattern) context.setLineDash(line.pattern);
            context.stroke();
            if (line.pattern) context.setLineDash([]);
          }
          if (points.length <= 45) {
            context.fillStyle = line.color;
            points.forEach((point, index) => {
              context.beginPath();
              context.arc(xFor(index), yFor(line.value(point)), 2.6, 0, Math.PI * 2);
              context.fill();
            });
          }
        }
      }
    };

    if (!fixedSeries) buttons.forEach((button) => button.addEventListener('click', () => {
      series = button.dataset.series;
      buttons.forEach((item) => item.setAttribute('aria-pressed', item === button));
      tip.hidden = true;
      draw();
    }));
    if (categoryPicker) {
      categoryPicker.hidden = false;
      categoryPicker.addEventListener('change', () => {
        const hasSelection = visibleCategories().length > 0;
        plot.hidden = !hasSelection;
        emptySelection.hidden = hasSelection;
        tip.hidden = true;
        if (hasSelection) draw();
      });
    }
    canvas.addEventListener('pointermove', (event) => {
      if (!geometry) return;
      const {inset, xFor, yFor} = geometry;
      const fraction = (event.offsetX - inset.left) / (inset.right - inset.left);
      const nearest = fixedSeries ? Math.floor(fraction * points.length) : Math.round(fraction * (points.length - 1));
      const index = Math.min(points.length - 1, Math.max(0, nearest));
      const point = points[index];
      const unit = fixedSeries ? 'sessions' : 'activities';
      const value = series === 'seconds' ? point.duration : `${point.activities} ${unit}`;
      const selected = categoryTrend ? visibleCategories() : [];
      tip.textContent = categoryTrend
        ? [point.label, ...selected.map((category) => `${category.name}: ${point.values[category.index].label}`)].join('\n')
        : `${point.label} · ${value}`;
      tip.hidden = false;
      tip.style.left = `${Math.max(0, Math.min(plot.clientWidth - tip.offsetWidth, xFor(index) - tip.offsetWidth / 2))}px`;
      const seconds = categoryTrend ? selected.reduce((max, category) => Math.max(max, point.values[category.index].value), 0) : point[series];
      const y = canvas.offsetTop + yFor(seconds);
      tip.style.top = `${Math.max(0, y - tip.offsetHeight - 6)}px`;
    });
    canvas.addEventListener('pointerleave', () => { tip.hidden = true; });
    const hasSelection = !categoryTrend || visibleCategories().length > 0;
    plot.hidden = !hasSelection;
    if (emptySelection) emptySelection.hidden = hasSelection;
    new ResizeObserver(draw).observe(plot);
    new MutationObserver(draw).observe(document.documentElement, {attributeFilter: ['data-theme']});
    draw();
    document.fonts.ready.then(draw);
  }
})();
