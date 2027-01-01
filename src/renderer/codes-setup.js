const $ = (id) => document.getElementById(id);
const setup = window.focusLock.codesSetup;
const step = (name) => document.querySelector(`[data-step="${name}"]`);

const CHECK_MS = 2000;
const COPIED_MS = 2000;
const TRUST = 'Everyone connected sees every code that arrives, from every phone and mailbox, including bank codes. Only add people you trust.';

const WHO = {
  android: { title: 'Add an Android phone', text: `The phone sends its codes here and shows everyone's. ${TRUST}` },
  iphone: { title: 'Add an iPhone', text: 'An iPhone only sends its codes. They show on every Mac and Android phone connected here.' },
  mac: { title: 'Invite another Mac', text: TRUST },
};

const PAIRING = {
  android: { waiting: 'Waiting for the phone…', connected: 'Connected ✓', expired: 'This code ran out. Close this and add the phone again.' },
  iphone: { waiting: 'Waiting for the first text…', connected: 'First text received ✓', expired: 'This iPhone was removed.' },
  mac: { waiting: 'Waiting for them to join. You can close this.', connected: 'They joined ✓', expired: 'This invite ran out. Make a new one.' },
};

const show = (name) => {
  document.querySelectorAll('[data-step]').forEach((node) => node.classList.toggle('hidden', node !== step(name)));
  step(name).querySelector('input, textarea')?.focus();
};

const onSubmit = (name, handler) => {
  const form = step(name);
  const error = form.querySelector('.error');
  const button = form.querySelector('[type="submit"]');
  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    error.textContent = '';
    button.disabled = true;
    const result = await handler(Object.fromEntries(new FormData(form)));
    button.disabled = false;
    if (result && !result.ok) error.textContent = result.error ?? 'That did not work. Try again.';
  });
};

const finish = (title, text) => {
  $('done-title').textContent = title;
  $('done-text').textContent = text;
  show('done');
};

const query = new URLSearchParams(window.location.search);
let pairKind = query.get('step');
let pairing = {};

const watchPairing = async (kind) => {
  const status = step(kind).querySelector('.pairing');
  const state = await setup('check');
  status.textContent = PAIRING[kind][state];
  status.className = `pairing ${state}`;
  if (state === 'waiting') setTimeout(watchPairing, CHECK_MS, kind);
  if (state === 'expired') $('qr').classList.add('hidden');
};

onSubmit('connect', async (values) => {
  const result = await setup('connect', { ...values, replace: values.replace === 'on' });
  $('already').classList.toggle('hidden', !result.alreadySetUp && $('already').classList.contains('hidden'));
  if (result.ok) finish("You're connected", 'Now add a phone, so its codes show up here.');
  return result;
});

onSubmit('join', async ({ invite }) => {
  const result = await setup('join', invite);
  if (result.ok) finish("You've joined", 'Codes shared here now show on this Mac. Add your own phone to share its codes too.');
  return result;
});

onSubmit('mail', async (values) => {
  const result = await setup('mail', values);
  if (result.ok) window.close();
  return result;
});

onSubmit('who', async ({ name }) => {
  const result = await setup('pair', { kind: pairKind, name });
  if (!result?.ok) return result ?? { ok: false };
  pairing = result;
  if (result.qr) $('qr').src = result.qr;
  show(pairKind);
  watchPairing(pairKind);
  return result;
});

document.querySelectorAll('[data-close]').forEach((button) => button.addEventListener('click', () => window.close()));
document.querySelectorAll('[data-go]').forEach((button) => button.addEventListener('click', () => show(button.dataset.go)));
document.querySelectorAll('[data-copy]').forEach((button) => {
  const label = button.textContent;
  button.addEventListener('click', async () => {
    await setup('copy', pairing[button.dataset.copy]);
    button.textContent = 'Copied ✓';
    setTimeout(() => (button.textContent = label), COPIED_MS);
  });
});
$('guide').addEventListener('click', () => setup('guide'));
$('done-android').addEventListener('click', () => setup('next', 'android'));
$('done-iphone').addEventListener('click', () => setup('next', 'iphone'));

if (query.has('relay')) {
  $('mail-reader').textContent = 'Your relay reads new mail, even while this Mac is asleep,';
  $('mail-password').textContent =
    'Kept on the relay. Whoever runs that server could open this mailbox, and everyone connected sees its codes.';
}

if (WHO[pairKind]) {
  $('who-title').textContent = WHO[pairKind].title;
  $('who-text').textContent = WHO[pairKind].text;
  show('who');
} else show(pairKind);
