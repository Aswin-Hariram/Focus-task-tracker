(() => {
  'use strict';

  window.animateSelectionFlow = function (previous, next) {
    if (!next?.animate || window.matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    const target = next.getBoundingClientRect();
    const origin = previous || target;
    const dx = origin.left + origin.width / 2 - target.left - target.width / 2;
    const dy = origin.top + origin.height / 2 - target.top - target.height / 2;
    const angle = Math.atan2(-dy, -dx);
    const diameter = Math.min(target.width, target.height);
    if (!diameter) return;
    const stretch = 1 + Math.min(1.8, Math.hypot(dx, dy) / diameter * 0.45);
    const shape = (remaining, length, thickness) =>
      `translate(${dx * remaining}px, ${dy * remaining}px) rotate(${angle}rad) scale(${length}, ${thickness})`;

    const marker = document.createElement('span');
    marker.className = 'selection-flow-marker';
    marker.style.setProperty('--flow-size', `${diameter}px`);
    marker.setAttribute('aria-hidden', 'true');
    next.appendChild(marker);
    const motion = marker.animate([
      { transform: shape(1, 0.76, 0.76), opacity: 0.28 },
      { transform: shape(0.54, stretch, 0.66), opacity: 0.48, offset: 0.42 },
      { transform: shape(0.03, 1.12, 0.90), opacity: 0.38, offset: 0.74 },
      { transform: shape(0, 0.96, 1.06), opacity: 0.22, offset: 0.86 },
      { transform: shape(0, 1, 1), opacity: 0 }
    ], { duration: 320, easing: 'cubic-bezier(.25,.65,.35,1)' });
    motion.onfinish = motion.oncancel = () => marker.remove();
  };

  const groups = [
    '.workspace-status-tabs', '.analytics-tabs', '.history-segments', '.history-panel-tabs',
    '.category-view-toggle', '.starred-view-toggle', '.starred-pills-row'
  ];
  const active = '[aria-current="page"], [aria-current="true"], [aria-pressed="true"]';
  const key = 'focus.pendingTabFlow';

  document.addEventListener('click', event => {
    if (event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
    const next = event.target.closest?.('a, button');
    const group = next?.closest(groups.join(','));
    if (!group || window.matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    const previous = group.querySelector(active);
    if (!previous || previous === next) return;

    if (next.matches('button, [data-trash-tab]')) {
      const origin = previous.getBoundingClientRect();
      requestAnimationFrame(() => {
        if (next.isConnected && next.matches(active)) window.animateSelectionFlow(origin, next);
      });
      return;
    }

    // Server-rendered tabs finish selecting on the destination page.
    const controls = Array.from(group.querySelectorAll('a'));
    try {
      sessionStorage.setItem(key, JSON.stringify({
        group: groups.find(selector => group.matches(selector)),
        from: controls.indexOf(previous), to: controls.indexOf(next), url: next.href
      }));
    } catch { /* Navigation works when tab storage is unavailable. */ }
  }, true);

  try {
    const pending = JSON.parse(sessionStorage.getItem(key));
    sessionStorage.removeItem(key);
    if (pending?.url === location.href && groups.includes(pending.group)) {
      const controls = document.querySelector(pending.group)?.querySelectorAll('a');
      const previous = controls?.[pending.from];
      const next = controls?.[pending.to];
      if (previous && next?.matches(active)) {
        requestAnimationFrame(() => window.animateSelectionFlow(previous.getBoundingClientRect(), next));
      }
    }
  } catch { /* No pending tab transition. */ }
})();
