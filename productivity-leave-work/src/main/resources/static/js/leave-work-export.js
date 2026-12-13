(() => {
    const months = document.querySelectorAll('.report-month');
    window.addEventListener('beforeprint', () => {
        for (const month of months) {
            const content = month.querySelector('.report-content');
            content.style.zoom = '';
            const footerHeight = month.querySelector('.report-footer').getBoundingClientRect().height;
            const pageHeight = parseFloat(getComputedStyle(month).width) * (276 / 190) - footerHeight;
            if (content.getBoundingClientRect().height > pageHeight) {
                let fits = 0;
                let overflows = 1;
                for (let attempt = 0; attempt < 8; attempt += 1) {
                    const scale = (fits + overflows) / 2;
                    content.style.zoom = String(scale);
                    if (content.getBoundingClientRect().height <= pageHeight - 4) fits = scale;
                    else overflows = scale;
                }
                content.style.zoom = String(fits);
            }
        }
    });
    window.addEventListener('afterprint', () => {
        for (const content of document.querySelectorAll('.report-content')) content.style.zoom = '';
    });
    document.querySelector('#print-report').addEventListener('click', () => window.print());
})();
