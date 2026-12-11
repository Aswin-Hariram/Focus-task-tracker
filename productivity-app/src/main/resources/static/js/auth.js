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
  const idleText = label.textContent;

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
    button.disabled = true;
    button.classList.add('is-loading');
    button.setAttribute('aria-busy', 'true');
    label.textContent = button.dataset.loadingText;
  });

  window.addEventListener('pageshow', () => {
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
  const passwordLabel = document.getElementById('restorePasswordLabel');
  const passwordTitle = document.getElementById('restorePasswordTitle');
  const status = document.getElementById('backupUserStatus');
  const submit = backupInput.form.querySelector('[type="submit"]');
  let revision = 0;

  async function inspectBackup() {
    const current = ++revision;
    const file = backupInput.files[0];
    select.replaceChildren(new Option('Select a user', ''));
    select.disabled = legacy.disabled = password.disabled = submit.disabled = true;
    label.style.display = legacy.style.display = passwordLabel.style.display = 'none';
    password.value = '';
    password.type = 'password';
    passwordLabel.querySelector('.eye').setAttribute('aria-label', 'Show password');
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
        body
      });
      if (!response.ok) throw new Error();
      const users = await response.json();
      if (current !== revision) return;
      if (users.length) {
        for (const user of users) select.add(new Option(user.fullName ? user.fullName + ' (' + user.email + ')' : user.email, user.email));
        select.disabled = false;
        label.style.display = '';
        passwordTitle.textContent = 'Original account password';
        password.placeholder = 'Enter the original account password';
        password.autocomplete = 'current-password';
        status.textContent = 'Select the user whose workspace you want to import and enter their original account password.';
        submit.querySelector('span').textContent = 'Import selected user';
      } else {
        legacy.disabled = false;
        legacy.style.display = '';
        passwordTitle.textContent = 'Create a password';
        password.placeholder = 'Create a password';
        password.autocomplete = 'new-password';
        status.textContent = 'This legacy backup has no user details. Create an account for the imported workspace.';
        submit.querySelector('span').textContent = 'Import workspace';
      }
      password.disabled = false;
      passwordLabel.style.display = '';
      submit.disabled = false;
    } catch {
      if (current === revision) status.textContent = 'Could not read this backup. Choose a valid Focus backup ZIP.';
    }
  }
  backupInput.addEventListener('change', inspectBackup);
  window.addEventListener('pageshow', inspectBackup);
}
