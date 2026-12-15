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
  const feed = document.querySelector('.history-feed');
  const eventLinks = () => feed?.querySelectorAll('a[data-select-event]') || [];
  const updateEventLinks = () => {
    for (const link of eventLinks()) {
      link.hash = stackedLayout.matches ? 'history-task' : '';
    }
  };
  stackedLayout.addEventListener('change', updateEventLinks);
  updateEventLinks();

  const panel = document.querySelector('#history-task');
  const scrollKey = 'focus.history.activityScroll';
  const saveScrollPosition = (url) => {
    try {
      sessionStorage.setItem(scrollKey, JSON.stringify({ url, top: window.scrollY }));
    } catch {
      // Full-page navigation still works without session storage.
    }
  };
  let moreRequest;
  feed?.addEventListener('click', async (event) => {
    const showMore = event.target.closest('[data-history-show-more]');
    if (!showMore || event.defaultPrevented || event.button !== 0
        || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    if (moreRequest) return;

    const entries = feed.querySelector('[data-history-entries]');
    const footer = showMore.closest('.history-feed-more');
    const url = new URL(showMore.href);
    const earlier = () => feed.querySelector('.history-earlier');
    if (earlier()) url.searchParams.set('earlierOpen', String(earlier().open));
    const controller = new AbortController();
    moreRequest = controller;
    showMore.setAttribute('aria-disabled', 'true');
    const label = showMore.textContent;
    const loading = document.createElement('span');
    loading.setAttribute('role', 'status');
    loading.innerHTML = '<span class="spinner-border spinner-border-sm me-1" aria-hidden="true"></span> Loading…';
    showMore.replaceChildren(loading);

    try {
      const response = await fetch(url, { signal: controller.signal });
      if (!response.ok) throw new Error('History request failed');
      const page = new DOMParser().parseFromString(await response.text(), 'text/html');
      const nextEntries = page.querySelector('#history-feed [data-history-entries]');
      if (controller.signal.aborted) return;
      if (!nextEntries) throw new Error('History entries missing');

      const nextEarlier = nextEntries.querySelector('.history-earlier');
      if (nextEarlier) nextEarlier.open = earlier()?.open ?? true;
      const nextFooter = page.querySelector('#history-feed .history-feed-more');
      const hadFocus = document.activeElement === showMore;
      const top = window.scrollY;
      entries.replaceWith(nextEntries);
      if (nextFooter) footer.replaceWith(nextFooter);
      else footer.remove();
      updateEventLinks();

      const currentUrl = new URL(window.location.href);
      currentUrl.searchParams.set('limit', url.searchParams.get('limit'));
      if (nextEarlier) currentUrl.searchParams.set('earlierOpen', String(nextEarlier.open));
      window.history.replaceState(window.history.state, '', currentUrl);
      if (hadFocus) {
        const focusTarget = nextFooter?.querySelector('[data-history-show-more]') || feed;
        if (focusTarget === feed) feed.tabIndex = -1;
        focusTarget.focus({ preventScroll: true });
      }
      if (window.scrollY !== top) window.scrollTo({ top, behavior: 'instant' });
    } catch {
      if (!controller.signal.aborted) {
        window.showToast?.('Could not load more activity. Try again.', 'error');
      }
    } finally {
      if (moreRequest === controller) moreRequest = null;
      if (showMore.isConnected) {
        showMore.removeAttribute('aria-disabled');
        showMore.textContent = label;
      }
    }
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
      moreRequest?.abort();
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
        const nextLink = Array.from(eventLinks()).find((link) => link.dataset.selectEvent === eventId);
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
      const { url, top } = JSON.parse(saved);
      if (url === window.location.href && !stackedLayout.matches) {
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
