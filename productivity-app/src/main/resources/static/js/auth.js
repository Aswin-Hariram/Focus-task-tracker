document.querySelectorAll('.eye').forEach(button => {
  const input = document.getElementById(button.getAttribute('aria-controls'));
  const label = button.getAttribute('aria-label');
  button.addEventListener('click', () => {
    const reveal = input.type === 'password';
    input.type = reveal ? 'text' : 'password';
    button.setAttribute('aria-label', reveal ? label.replace('Show', 'Hide') : label);
  });
});

function startSubmitLoading(button) {
  const label = button?.querySelector('span');
  if (!button || !label || !button.dataset.loadingText) return;
  if (!button.classList.contains('is-loading')) button.dataset.idleText = label.textContent;
  button.disabled = true;
  button.classList.add('is-loading');
  button.setAttribute('aria-busy', 'true');
  label.textContent = button.dataset.loadingText;
}

function resetSubmitLoading(button) {
  const label = button?.querySelector('span');
  if (!button || !label) return;
  button.disabled = false;
  button.classList.remove('is-loading');
  button.removeAttribute('aria-busy');
  if (button.dataset.idleText) label.textContent = button.dataset.idleText;
}

document.querySelectorAll('button[data-loading-text]').forEach(button => {
  const label = button.querySelector('span');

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

  if (form?.id !== 'restoreAccountForm') {
    form.addEventListener('submit', event => {
      if (event.defaultPrevented || button.disabled) {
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
      startSubmitLoading(button);
    });
  }

  window.addEventListener('pageshow', () => {
    if (!button.classList.contains('is-loading')) return;
    button.disabled = false;
    button.classList.remove('is-loading');
    button.removeAttribute('aria-busy');
    if (button.dataset.idleText) label.textContent = button.dataset.idleText;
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
  window.FocusFramework.bindFileInput(backupInput.closest('label'), backupInput, backupInput.form);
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
    status.textContent = file ? 'Reading backup users…' : 'Choose, drop or paste a backup ZIP to see its users.';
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
  const form = backupInput.form;
  const legacyEmailInput = legacy.querySelector('input[name="email"]');
  const replaceInput = document.getElementById('restoreReplaceExisting');
  const replaceDialog = document.getElementById('replaceWorkspaceDialog');
  const replaceEmailEl = document.getElementById('replaceWorkspaceEmail');
  const confirmReplaceBtn = document.getElementById('confirmReplaceWorkspace');
  const cancelReplaceBtn = document.getElementById('cancelReplaceWorkspace');
  const closeReplaceBtn = document.getElementById('closeReplaceWorkspace');

  function getOrCreateRestoreAlert() {
    let alert = form.parentElement?.querySelector('[role="alert"]');
    if (!alert) {
      alert = document.createElement('p');
      alert.setAttribute('role', 'alert');
      form.parentElement?.insertBefore(alert, form);
    }
    return alert;
  }

  function showRestoreError(message) {
    const alert = getOrCreateRestoreAlert();
    alert.textContent = message;
    alert.hidden = false;
  }

  function clearRestoreError() {
    const alert = form.parentElement?.querySelector('[role="alert"]');
    if (alert) {
      alert.textContent = '';
      alert.hidden = true;
    }
  }

  function resetReplaceConfirmation() {
    if (replaceInput) replaceInput.value = 'false';
  }

  function askReplaceWorkspace(email) {
    if (!replaceDialog || typeof replaceDialog.showModal !== 'function') {
      return Promise.resolve(window.confirm(
        `${email} is already registered. Do you want to replace its workspace with the imported contents?`
      ));
    }
    if (replaceEmailEl) replaceEmailEl.textContent = email;
    return new Promise(resolve => {
      let settled = false;
      const finish = confirmed => {
        if (settled) return;
        settled = true;
        confirmReplaceBtn?.removeEventListener('click', onConfirm);
        cancelReplaceBtn?.removeEventListener('click', onCancel);
        closeReplaceBtn?.removeEventListener('click', onCancel);
        replaceDialog.removeEventListener('cancel', onDialogCancel);
        replaceDialog.removeEventListener('click', onBackdropClick);
        replaceDialog.removeEventListener('close', onClose);
        if (replaceDialog.open) replaceDialog.close();
        resolve(confirmed);
      };
      const onConfirm = () => finish(true);
      const onCancel = () => finish(false);
      const onDialogCancel = event => {
        event.preventDefault();
        finish(false);
      };
      const onBackdropClick = event => {
        if (event.target === replaceDialog) finish(false);
      };
      const onClose = () => finish(false);

      confirmReplaceBtn?.addEventListener('click', onConfirm);
      cancelReplaceBtn?.addEventListener('click', onCancel);
      closeReplaceBtn?.addEventListener('click', onCancel);
      replaceDialog.addEventListener('cancel', onDialogCancel);
      replaceDialog.addEventListener('click', onBackdropClick);
      replaceDialog.addEventListener('close', onClose);
      replaceDialog.showModal();
      cancelReplaceBtn?.focus();
    });
  }

  const backupProgress = window.FocusBackupProgress?.init();

  function submitRestoreWithProgress(csrf) {
    const file = backupInput.files?.[0];
    if (!backupProgress || !file) {
      startSubmitLoading(submit);
      form.submit();
      return;
    }
    const token = csrf || form.elements.namedItem('_csrf')?.value
      || document.querySelector('meta[name="_csrf"]')?.content || '';
    startSubmitLoading(submit);
    backupProgress.startImport({
      form,
      file,
      csrfToken: token,
      subtitle: 'Please wait while we restore your account and workspace into Focus.',
      onCancel: () => {
        resetSubmitLoading(submit);
        resetReplaceConfirmation();
        submit.focus();
      },
      onError: () => {
        resetSubmitLoading(submit);
        resetReplaceConfirmation();
      },
      onResponse: (xhr, ui) => {
        if (xhr.status >= 200 && xhr.status < 300) {
          let errorMsg = null;
          let stayedOnRestoreForm = false;
          try {
            const doc = new DOMParser().parseFromString(xhr.responseText, 'text/html');
            stayedOnRestoreForm = Boolean(doc.querySelector('#restoreAccountForm'));
            errorMsg = doc.querySelector('[role="alert"]')?.textContent?.trim();
          } catch {}

          if (stayedOnRestoreForm) {
            const message = errorMsg || 'Could not restore this account. Please verify your details and backup archive.';
            showRestoreError(message);
            resetSubmitLoading(submit);
            resetReplaceConfirmation();
            ui.fail(message);
            return;
          }

          ui.complete(() => {
            window.location.href = xhr.responseURL || '/';
          });
          return;
        }
        const message = {
          403: 'The restore session expired. Reload this page and choose the backup again.',
          429: 'Too many restore attempts. Please wait a moment and try again.'
        }[xhr.status] || 'Could not import backup. Please verify the ZIP archive and try again.';
        resetSubmitLoading(submit);
        resetReplaceConfirmation();
        ui.fail(message);
      }
    });
  }

  form.addEventListener('submit', async event => {
    if (event.defaultPrevented || submit.disabled) {
      event.preventDefault();
      return;
    }
    if (replaceInput?.value === 'true') {
      event.preventDefault();
      submitRestoreWithProgress();
      return;
    }
    const checkUrl = form.dataset.checkUrl;
    if (!checkUrl) {
      event.preventDefault();
      submitRestoreWithProgress();
      return;
    }
    event.preventDefault();
    clearRestoreError();
    const activeEmail = !legacy.disabled ? (legacyEmailInput?.value || '') : select.value;
    const csrf = form.elements.namedItem('_csrf')?.value
      || document.querySelector('meta[name="_csrf"]')?.content || '';
    submit.disabled = true;
    submit.setAttribute('aria-busy', 'true');
    try {
      const response = await fetch(checkUrl, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8',
          ...(csrf ? { 'X-CSRF-TOKEN': csrf } : {})
        },
        body: new URLSearchParams({
          email: activeEmail,
          password: password.value || ''
        }).toString()
      });
      const data = await response.json().catch(() => null);
      if (!response.ok) {
        const message = {
          403: 'The restore session expired. Reload this page and choose the backup again.',
          429: 'Too many restore attempts. Please wait a moment and try again.'
        }[response.status] || data?.error || 'Could not verify this account. Please try again.';
        throw new Error(message);
      }
      if (!data?.registered) {
        resetReplaceConfirmation();
        submitRestoreWithProgress(csrf);
        return;
      }
      submit.disabled = false;
      submit.removeAttribute('aria-busy');
      if (!data.passwordValid) {
        showRestoreError(data.error || 'This email is already registered. Enter its current password to replace its contents.');
        password.focus();
        return;
      }
      const confirmed = await askReplaceWorkspace(data.email || activeEmail.trim());
      if (!confirmed) {
        resetReplaceConfirmation();
        submit.focus();
        return;
      }
      if (replaceInput) replaceInput.value = 'true';
      submitRestoreWithProgress(csrf);
    } catch (error) {
      submit.disabled = false;
      submit.removeAttribute('aria-busy');
      showRestoreError(error instanceof TypeError ? 'Could not reach Focus. Please try again.' : error.message);
    }
  });

  select.addEventListener('change', () => {
    submit.disabled = !select.value;
    resetReplaceConfirmation();
  });
  legacyEmailInput?.addEventListener('input', resetReplaceConfirmation);
  password.addEventListener('input', resetReplaceConfirmation);
  backupInput.addEventListener('change', () => {
    resetReplaceConfirmation();
    inspectBackup();
  });
  window.addEventListener('pageshow', event => {
    resetReplaceConfirmation();
    if (event.persisted) inspectBackup();
  });
  inspectBackup();
}
