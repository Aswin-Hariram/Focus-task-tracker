(() => {
  const from = document.querySelector('#historyFrom');
  const to = document.querySelector('#historyTo');
  if (!from || !to) return;

  const setDateLimits = () => {
    to.min = from.value;
    from.max = to.value;
  };

  from.addEventListener('change', setDateLimits);
  to.addEventListener('change', setDateLimits);
  if (!from.value || !to.value || from.value <= to.value) setDateLimits();

  const stackedLayout = window.matchMedia('(max-width: 1024px)');
  const eventLinks = document.querySelectorAll('[data-select-event]');
  const updateEventLinks = () => {
    for (const link of eventLinks) {
      link.hash = stackedLayout.matches ? 'history-task' : '';
    }
  };
  stackedLayout.addEventListener('change', updateEventLinks);
  updateEventLinks();

  const feed = document.querySelector('.history-feed');
  const panel = document.querySelector('#history-task');
  const scrollKey = 'focus.history.activityScroll';
  const saveScrollPosition = (url, restoreOnMobile = false) => {
    try {
      sessionStorage.setItem(scrollKey, JSON.stringify({ url, top: window.scrollY, restoreOnMobile }));
    } catch {
      // Full-page navigation still works without session storage.
    }
  };
  const earlierSection = feed?.querySelector('.history-earlier');
  const showMore = feed?.querySelector('[data-history-show-more]');
  const syncEarlierState = () => {
    if (!earlierSection) return;
    const url = new URL(showMore.href);
    url.searchParams.set('earlierOpen', String(earlierSection.open));
    showMore.href = url.href;
  };
  if (earlierSection && showMore) {
    earlierSection.addEventListener('toggle', syncEarlierState);
    syncEarlierState();
  }

  showMore?.addEventListener('click', (event) => {
    if (event.defaultPrevented || event.button !== 0
        || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
    syncEarlierState();
    saveScrollPosition(showMore.href, true);
  });

  if (feed && panel) {
    const activityCard = ':is(.history-row, .history-timeline-card)';
    const currentCard = () => feed.querySelector(`${activityCard}[aria-current="true"]`);
    const alignPanel = () => {
      const selected = currentCard();
      const anchor = selected?.closest('.history-earlier:not([open])')?.querySelector('summary') || selected;
      const offset = anchor ? anchor.getBoundingClientRect().top - feed.getBoundingClientRect().top : 0;
      panel.style.setProperty('--history-selected-activity-offset', `${Math.max(0, offset)}px`);
    };
    const feedSize = new ResizeObserver(alignPanel);
    feedSize.observe(feed);
    alignPanel();

    let request;
    let animation;
    const showActivity = async (url, push) => {
      request?.abort();
      const controller = new AbortController();
      request = controller;
      try {
        const response = await fetch(url, { signal: controller.signal });
        if (!response.ok) throw new Error('History request failed');

        const page = new DOMParser().parseFromString(await response.text(), 'text/html');
        if (controller.signal.aborted) return;

        const nextPanel = page.querySelector('#history-task');
        const nextCard = page.querySelector(`.history-feed ${activityCard}[aria-current="true"]`);
        const eventId = nextCard?.matches('[data-select-event]')
          ? nextCard.dataset.selectEvent : nextCard?.querySelector('[data-select-event]')?.dataset.selectEvent;
        const nextLink = Array.from(eventLinks).find((link) => link.dataset.selectEvent === eventId);
        if (!nextPanel || !nextLink || stackedLayout.matches) throw new Error('History layout changed');

        if (push && url !== window.location.href) window.history.pushState(null, '', url);
        animation?.cancel();
        const previousTop = panel.getBoundingClientRect().top;
        currentCard()?.removeAttribute('aria-current');
        nextLink.closest(activityCard).setAttribute('aria-current', 'true');
        const earlier = nextLink.closest('.history-earlier');
        if (earlier) earlier.open = true;
        panel.replaceChildren(...nextPanel.childNodes);
        panel.dispatchEvent(new Event('history:panel-updated', { bubbles: true }));
        alignPanel();

        if (!window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
          const offset = previousTop - panel.getBoundingClientRect().top;
          const travel = Math.max(-32, Math.min(32, offset));
          animation = panel.animate([
            { transform: `translateY(${travel}px)`, opacity: .75 },
            { transform: 'translateY(0)', opacity: 1 }
          ], { duration: 180, easing: 'ease-out' });
        }
      } catch {
        if (controller.signal.aborted) return;
        if (!push) {
          window.location.reload();
          return;
        }
        saveScrollPosition(url);
        window.location.assign(url);
      }
    };

    feed.addEventListener('click', (event) => {
      const link = event.target.closest('a[data-select-event]');
      if (!link || stackedLayout.matches || event.defaultPrevented || event.button !== 0
          || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
      event.preventDefault();
      showActivity(link.href, true);
    });
    window.addEventListener('popstate', () => showActivity(window.location.href, false));
  }

  try {
    const saved = sessionStorage.getItem(scrollKey);
    sessionStorage.removeItem(scrollKey);
    if (saved) {
      const { url, top, restoreOnMobile } = JSON.parse(saved);
      if (url === window.location.href && (restoreOnMobile || !stackedLayout.matches)) {
        window.scrollTo({ top, behavior: 'instant' });
      }
    }
  } catch {
    // Ignore unavailable storage or an invalid saved position.
  }

  const workedTime = document.querySelector('#historyWorkedTime');
  const workedDays = document.querySelector('#historyWorkedDays');
  let poll;
  let pending = false;
  const refreshWorkSummary = async () => {
    if (document.hidden || pending) return;
    window.clearTimeout(poll);
    pending = true;
    const delay = 30000;
    try {
      const response = await fetch(workedTime.dataset.summaryUrl, { cache: 'no-store' });
      if (response.ok) {
        const summary = await response.json();
        workedTime.dataset.seconds = summary.seconds;
        workedTime.dispatchEvent(new Event('focus:worked-duration-update', { bubbles: true }));
        workedDays.textContent = summary.days;

      }
    } catch {
      // Keep the last successful summary until the next refresh.
    } finally {
      pending = false;
      if (!document.hidden) poll = window.setTimeout(refreshWorkSummary, delay);
    }
  };
  if (workedTime && workedDays) {
    document.addEventListener('visibilitychange', refreshWorkSummary);
    refreshWorkSummary();
  }
})();
