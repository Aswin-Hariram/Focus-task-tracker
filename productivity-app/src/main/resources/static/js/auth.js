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

  button.form.addEventListener('submit', event => {
    if (button.disabled) {
      event.preventDefault();
      return;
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
