const $ = (id) => document.getElementById(id);

const hintText = ({ copied, leaving, hidden }) => {
  if (copied) return 'Paste it where you need it';
  if (leaving) return 'Still in the menu bar for 10 minutes';
  return hidden ? '' : 'or press ⌥⌘C';
};

const render = (view) => {
  if (!view) return;
  $('title').textContent = view.title;
  $('code').textContent = view.code;
  $('code').classList.toggle('muted', view.hidden);
  $('detail').textContent = view.detail;
  $('copy').textContent = view.copied ? 'Copied ✓' : 'Copy';
  $('show').classList.toggle('hidden', !view.hidden);
  $('hint').textContent = hintText(view);
  $('card').classList.toggle('leaving', view.leaving);
};

$('close').addEventListener('click', () => window.close());
$('copy').addEventListener('click', () => window.focusLock.copyCode());
$('show').addEventListener('click', () => window.focusLock.showCode());

new ResizeObserver(() => window.focusLock.resizeCodeCard($('card').offsetHeight)).observe($('card'));
window.focusLock.onCodeCard(render);
window.focusLock.codeCard().then(render);
