(() => {
  let checking = false;

  async function reconcileMaterials() {
    if (document.hidden || checking) return;
    const root = document.querySelector('[data-storage-materials]');
    if (!root) return;
    const url = root.dataset.storageMaterials;
    const files = root.querySelectorAll('[data-storage-file]');
    const links = root.querySelectorAll('[data-storage-link]');
    if (!files.length && !links.length) return;

    checking = true;
    try {
      const response = await fetch(url, {cache: 'no-store'});
      if (response.status !== 200 || !root.isConnected) return;
      const materials = await response.json();
      const visibleFiles = new Set(materials.files.map(String));
      const visibleLinks = new Set(materials.links.map(String));
      const changedGroups = new Set();
      const changedTimelines = new Set();
      const removeMissing = (rows, visible, key) => {
        rows.forEach(row => {
          if (visible.has(row.dataset[key])) return;
          const group = row.closest('.task-resource-group');
          if (group) changedGroups.add(group);
          const timelineGroup = row.closest('.timeline-materials');
          if (timelineGroup) changedTimelines.add(timelineGroup);
          row.remove();
        });
      };
      removeMissing(files, visibleFiles, 'storageFile');
      removeMissing(links, visibleLinks, 'storageLink');
      changedGroups.forEach(group => {
        const count = group.querySelectorAll('[data-storage-file], [data-storage-link]').length;
        group.querySelector('.task-resource-count').textContent = count;
        group.querySelector('[data-resource-empty]').hidden = count > 0;
        group.querySelector('.task-resource-items')?.classList.toggle('d-none', count === 0);
      });
      changedTimelines.forEach(container => {
        const remaining = container.querySelectorAll('[data-storage-file], [data-storage-link]').length;
        if (remaining === 0) container.remove();
      });
    } catch {
      // Keep the current view if the local service is unavailable.
    } finally {
      checking = false;
    }
  }

  document.addEventListener('visibilitychange', reconcileMaterials);
  window.addEventListener('focus', reconcileMaterials);
  window.setInterval(reconcileMaterials, 5000);
})();
