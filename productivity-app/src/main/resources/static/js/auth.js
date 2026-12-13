document.querySelectorAll('.eye').forEach(button => {
  const input = document.getElementById(button.getAttribute('aria-controls'));
  const label = button.getAttribute('aria-label');
  button.addEventListener('click', () => {
    const reveal = input.type === 'password';
    input.type = reveal ? 'text' : 'password';
    button.setAttribute('aria-label', reveal ? label.replace('Show', 'Hide') : label);
  });
});

document.querySelectorAll('button[data-loading-text]').forEach(button => {
  const label = button.querySelector('span');
  let idleText;

  const form = button.form;
  const pwd = form?.querySelector('#password');
  const confirm = form?.querySelector('#confirm');
  if (confirm && pwd) {
    const clearConfirmValidity = () => confirm.setCustomValidity('');
    confirm.addEventListener('input', clearConfirmValidity);
    pwd.addEventListener('input', clearConfirmValidity);
  }
  if (document.querySelectorAll('.rules li').length && pwd) {
    pwd.addEventListener('input', () => pwd.setCustomValidity(''));
  }

  form.addEventListener('submit', event => {
    if (button.disabled) {
      event.preventDefault();
      return;
    }
    if (document.querySelectorAll('.rules li').length && pwd && form.contains(pwd)) {
      const value = pwd.value;
      const valid = value.length >= 8 && /[A-Z]/.test(value) && /[0-9]/.test(value);
      if (!valid) {
        pwd.setCustomValidity('Password must be at least 8 characters with 1 uppercase letter and 1 number.');
        pwd.reportValidity();
        event.preventDefault();
        return;
      }
      pwd.setCustomValidity('');
    }
    if (confirm && pwd && form.contains(confirm)) {
      if (confirm.value !== pwd.value) {
        confirm.setCustomValidity('Passwords do not match.');
        confirm.reportValidity();
        event.preventDefault();
        return;
      }
      confirm.setCustomValidity('');
    }
    idleText = label.textContent;
    button.disabled = true;
    button.classList.add('is-loading');
    button.setAttribute('aria-busy', 'true');
    label.textContent = button.dataset.loadingText;
  });

  window.addEventListener('pageshow', () => {
    if (!button.classList.contains('is-loading')) return;
    button.disabled = false;
    button.classList.remove('is-loading');
    button.removeAttribute('aria-busy');
    label.textContent = idleText;
  });
});

const rules = document.querySelectorAll('.rules li');
if (rules.length) {
  const password = document.getElementById('password');
  password.addEventListener('input', () => {
    const value = password.value;
    [value.length >= 8, /[A-Z]/.test(value), /[0-9]/.test(value)]
      .forEach((met, index) => rules[index].classList.toggle('met', met));
  });
}

document.getElementById('chooseAuthRestoreFolder')?.addEventListener('click', async event => {
  const button = event.currentTarget;
  button.disabled = true;
  try {
    const token = document.querySelector('meta[name="_csrf"]')?.content
      || button.form?.querySelector('input[name="_csrf"]')?.value || '';
    const response = await fetch(button.dataset.url, {
      method: 'POST',
      headers: { 'X-CSRF-TOKEN': token }
    });
    if (!response.ok) throw new Error();
    const { folder } = await response.json();
    if (folder) document.getElementById('authRestoreFolder').value = folder;
  } catch {
    const hint = document.getElementById('authRestoreFolderHint');
    if (hint) hint.textContent = 'Enter the full folder path to continue.';
  } finally {
    button.disabled = false;
  }
});

const backupInput = document.getElementById('restoreBackupFile');
if (backupInput) {
  const select = document.getElementById('backupUser');
  const label = document.getElementById('backupUserLabel');
  const legacy = document.getElementById('legacyBackupIdentity');
  const password = document.getElementById('restorePassword');
  const passwordTitle = document.getElementById('restorePasswordTitle');
  const status = document.getElementById('backupUserStatus');
  const submit = backupInput.form.querySelector('[type="submit"]');
  let inspection;

  async function inspectBackup() {
    inspection?.abort();
    const request = new AbortController();
    inspection = request;
    const file = backupInput.files[0];
    const previousEmail = select.value;
    select.replaceChildren(new Option(file ? 'Reading backup users…' : 'Choose a backup first', ''));
    select.disabled = legacy.disabled = submit.disabled = true;
    label.style.display = '';
    legacy.style.display = 'none';
    submit.querySelector('span').textContent = 'Import selected user';
    passwordTitle.textContent = 'Original account password';
    password.placeholder = 'Enter the original account password';
    password.autocomplete = 'current-password';
    status.textContent = file ? 'Reading backup users…' : 'Choose a backup to see its users.';
    if (!file) return;
    try {
      const csrf = backupInput.form.elements.namedItem('_csrf')?.value
        || document.querySelector('meta[name="_csrf"]')?.content || '';
      const body = new FormData();
      body.append('backup', file);
      if (csrf) body.append('_csrf', csrf);
      const response = await fetch(backupInput.dataset.usersUrl, {
        method: 'POST',
        headers: csrf ? { 'X-CSRF-TOKEN': csrf } : {},
        body,
        signal: request.signal
      });
      if (!response.ok) {
        const message = {
          403: 'The restore session expired. Reload this page and choose the backup again.',
          413: 'This backup exceeds the account import upload limit.'
        }[response.status];
        throw new Error(message || 'Could not read accounts from this Focus backup ZIP.');
      }
      const users = await response.json();
      if (request.signal.aborted) return;
      if (!Array.isArray(users)) throw new Error('Focus returned an invalid backup preview.');
      if (users.length) {
        select.replaceChildren(new Option('Select a user', ''));
        for (const user of users) select.add(new Option(user.fullName ? user.fullName + ' (' + user.email + ')' : user.email, user.email));
        select.disabled = false;
        if (users.length === 1) select.value = users[0].email;
        else if (users.some(user => user.email === previousEmail)) select.value = previousEmail;
        submit.disabled = !select.value;
        status.textContent = 'Choose the account to import and enter its original password.';
      } else {
        label.style.display = 'none';
        legacy.disabled = false;
        legacy.style.display = '';
        passwordTitle.textContent = 'Create a password';
        password.placeholder = 'Create a password';
        password.autocomplete = 'new-password';
        status.textContent = 'This legacy backup has no user details. Create an account for the imported workspace.';
        submit.querySelector('span').textContent = 'Import workspace';
        submit.disabled = false;
      }
    } catch (error) {
      if (request.signal.aborted) return;
      backupInput.value = '';
      select.replaceChildren(new Option('Choose a backup first', ''));
      status.textContent = error instanceof TypeError ? 'Could not reach Focus. Choose the backup again to retry.' : error.message;
    }
  }
  select.addEventListener('change', () => { submit.disabled = !select.value; });
  backupInput.addEventListener('change', inspectBackup);
  window.addEventListener('pageshow', event => { if (event.persisted) inspectBackup(); });
  inspectBackup();
}
