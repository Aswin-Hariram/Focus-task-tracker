document.querySelectorAll('.eye').forEach(button => {
  const input = document.getElementById(button.getAttribute('aria-controls'));
  const label = button.getAttribute('aria-label');
  button.addEventListener('click', () => {
    const reveal = input.type === 'password';
    input.type = reveal ? 'text' : 'password';
    button.setAttribute('aria-label', reveal ? label.replace('Show', 'Hide') : label);
  });
});

document.querySelectorAll('form').forEach(form => {
  form.addEventListener('submit', () => {
    const button = form.querySelector('button[type="submit"]');
    if (!button || button.disabled) return;

    button.disabled = true;
    button.classList.add('is-loading');
    button.setAttribute('aria-busy', 'true');
    button.querySelector('span').textContent = button.dataset.loadingText;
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
