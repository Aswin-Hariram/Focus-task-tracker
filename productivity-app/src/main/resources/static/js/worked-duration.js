(() => {
    const selector = '[data-worked-duration]';
    const update = button => {
        const seconds = Math.max(0, Math.floor(Number(button.dataset.seconds) || 0));
        const showDays = button.getAttribute('aria-pressed') === 'true';
        const days = showDays ? Math.floor(seconds / 86400) : 0;
        const hours = Math.floor((seconds - days * 86400) / 3600);
        const minutes = Math.floor(seconds / 60) % 60;
        const remainder = seconds % 60;
        const parts = [];
        if (showDays) parts.push(days + 'd');
        if (hours || showDays) parts.push(hours + 'h');
        if (minutes || hours || showDays) parts.push(minutes + 'm');
        if (button.hasAttribute('data-hide-seconds')) {
            if (!parts.length) parts.push('0m');
        } else if (remainder || !parts.length) {
            parts.push(remainder + 's');
        }
        const duration = parts.join(' ');
        button.textContent = duration;
        button.setAttribute('aria-label', duration + ', show duration in days');
        button.title = duration + ' · Show in ' + (showDays ? 'hours' : 'days');
    };

    for (const button of document.querySelectorAll(selector)) update(button);

    document.addEventListener('click', event => {
        const button = event.target.closest(selector);
        if (!button) return;
        button.setAttribute('aria-pressed', String(button.getAttribute('aria-pressed') !== 'true'));
        update(button);
    });

    document.addEventListener('focus:worked-duration-update', event => {
        if (event.target.matches(selector)) update(event.target);
    });
})();
