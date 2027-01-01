const $ = (id) => document.getElementById(id);

let verifyMode = 'otp';
let pendingAction = 'save';
let recipient = '';
let settings = null;
let saved = '';
let modeStatus = { canStart: false, running: null, choices: [] };
let openCards = new Set();

const MAX_MODES = 8;
const DEFAULT_MINUTES = 25;
const MODE_STATUS_MS = 5000;

const KINDS = {
  block: {
    name: 'Blocked while it runs',
    help: 'Everything works as usual. Start the mode to block its apps and sites for a set time. Good for Work or Study.',
    card: 'Blocks its apps and sites while it runs.',
    verb: 'blocked',
  },
  allow: {
    name: 'Locked until you start it',
    help: 'Its apps and sites are blocked normally. Start the mode to use only them for a set time. Good for games or videos.',
    card: 'Held back until you start it. While it runs, only its apps and sites are open.',
    verb: 'allowed',
  },
};

const el = (tag, props = {}, ...children) => {
  const node = Object.assign(document.createElement(tag), props);
  node.append(...children);
  return node;
};

const field = (label, control) => el('label', { className: 'field' }, label, control);

// Not a <label>: clicking one would press the first entry's remove button.
const listField = (label, editor) => el('div', { className: 'field' }, label, editor);

let cardCount = 0;

const modeSummary = (kind, sites, apps) =>
  sites || apps
    ? [apps ? `${plural(apps, 'app')} ${KINDS[kind].verb}` : null, sites ? `${plural(sites, 'site')} ${KINDS[kind].verb}` : null].filter(Boolean).join(' · ')
    : 'Nothing added yet, so it does nothing. Choose Edit to add apps and sites.';

const kindChoice = (group, kind) =>
  el(
    'div',
    { className: 'kinds' },
    ...Object.entries(KINDS).map(([value, { name, help }]) =>
      el(
        'label',
        {},
        el('input', { type: 'radio', name: group, value, checked: value === kind }),
        el('span', {}, el('strong', { textContent: name }), el('small', { textContent: help })),
      ),
    ),
  );

const chooseMinutes = (group, choices) =>
  el(
    'div',
    { className: 'choices-row' },
    ...choices.map((minutes) =>
      el('label', {}, el('input', { type: 'radio', name: group, value: minutes, checked: minutes === DEFAULT_MINUTES }), el('span', { textContent: `${minutes} min` })),
    ),
  );

const modeCard = (mode, { builtIn = false, open = false } = {}) => {
  const group = `mode-${(cardCount += 1)}`;
  const title = el('h2');
  const text = el('p', { className: 'muted' });
  const summary = el('p', { className: 'summary' });
  const sites = listEditor({ values: mode.sites, placeholder: 'youtube.com', label: 'Add a website' });
  const apps = listEditor({ values: mode.apps, placeholder: 'Discord', label: 'Add an app', suggestionsId: 'app-names' });
  const name = el('input', { type: 'text', maxLength: 24, value: mode.name, placeholder: 'Work, Study…' });
  const kinds = kindChoice(group, mode.kind);
  const kind = () => (builtIn ? mode.kind : kinds.querySelector(':checked').value);
  const start = el('button', { type: 'button', className: 'primary', textContent: 'Start' });
  const edit = el('button', { type: 'button', className: 'edit' });
  const remove = el('button', { type: 'button', className: 'danger end', textContent: 'Delete' });
  const times = el('div', { className: 'mode-times hidden' });
  const editor = el('div', {}, ...(builtIn ? [] : [field('Name', name), kinds]), listField('Websites', sites), listField('Apps', apps));
  const card = el('div', { className: 'card' }, title, text, summary, el('div', { className: 'buttons' }, start, edit, ...(builtIn ? [] : [remove])), times, editor);

  const toggle = (show) => {
    editor.classList.toggle('hidden', !show);
    edit.textContent = show ? 'Done' : 'Edit';
    edit.setAttribute('aria-expanded', String(show));
    remove.classList.toggle('hidden', !show);
    if (show) times.classList.add('hidden');
    openCards[show ? 'add' : 'delete'](mode.id);
  };

  const refresh = () => {
    title.textContent = name.value.trim() || 'New mode';
    text.textContent = KINDS[kind()].card;
    summary.textContent = modeSummary(kind(), sites.values().length, apps.values().length);
    const unsaved = isDirty();
    start.disabled = !settings.editable || !modeStatus.canStart || unsaved || !(sites.values().length + apps.values().length);
    start.title = modeStatus.focusing ? 'Finish your pomodoro first' : unsaved ? 'Save your changes first' : '';
    if (start.disabled) times.classList.add('hidden');
  };

  start.addEventListener('click', () => {
    const minutes = chooseMinutes(`${group}-minutes`, modeStatus.choices);
    const go = el('button', { type: 'button', className: 'primary', textContent: `Start ${mode.name}` });
    const cancel = el('button', { type: 'button', className: 'quiet', textContent: 'Cancel' });
    go.addEventListener('click', async () => {
      go.disabled = true;
      await window.focusLock.startMode(mode.id, Number(minutes.querySelector(':checked').value));
      times.classList.add('hidden');
      await refreshModeStatus();
      window.scrollTo({ top: 0, behavior: 'smooth' });
    });
    cancel.addEventListener('click', () => times.classList.add('hidden'));
    times.replaceChildren(el('small', { className: 'muted', textContent: 'How long?' }), minutes, el('div', { className: 'buttons' }, go, cancel));
    times.classList.remove('hidden');
    toggle(false);
    minutes.querySelector(':checked').focus();
  });
  edit.addEventListener('click', () => toggle(editor.classList.contains('hidden')));
  remove.addEventListener('click', async () => {
    const title = `Delete ${name.value.trim() || 'this mode'}?`;
    if (!(await ask({ title, text: 'Its apps and sites are no longer covered by it once you save.', ok: 'Delete' }))) return;
    card.remove();
    refreshForm();
  });
  toggle(open);
  return Object.assign(card, {
    refresh,
    focusName: () => name.focus(),
    read: () => ({ ...(builtIn ? { builtIn } : { name: name.value, kind: kind() }), sites: sites.values(), apps: apps.values() }),
  });
};

const modeCards = () => [...$('modes').children];

const readForm = () => {
  const [entertainment, ...modes] = modeCards().map((card) => card.read());
  return {
    schedule: { start: $('start').value.trim(), end: $('end').value.trim() },
    newPasscode: $('new').value,
    confirmPasscode: $('confirm').value,
    blockedSites: entertainment.sites,
    blockedApps: entertainment.apps,
    modes,
    clickupToken: $('clickup-token').value,
    clickupTeamId: $('clickup-team').value,
    clickupListId: $('clickup-list').value,
    aiApiKey: $('ai-key').value,
    whatsappRecipient: $('wa-recipient').value,
  };
};

const isDirty = () => JSON.stringify(readForm()) !== saved;

const refreshForm = () => {
  modeCards().forEach((card) => card.refresh());
  $('add-mode').disabled = !settings.editable || modeCards().length > MAX_MODES;
  const dirty = isDirty();
  const first = !settings.hasPasscode;
  $('save-bar').classList.toggle('hidden', !settings.editable || (!dirty && !first && !$('messages').children.length));
  $('save-state').textContent = dirty ? 'Unsaved changes' : first ? 'Set a passcode to turn Focus on.' : '';
  $('undo').classList.toggle('hidden', !dirty);
  $('save').classList.toggle('hidden', !dirty);
};

const renderModeStatus = () => {
  const { running } = modeStatus;
  $('running').classList.toggle('hidden', !running);
  if (running) {
    $('running-title').textContent = `${running.name} is running`;
    $('running-text').textContent = `Until ${clock(running.until)}.`;
    $('running-end').textContent = `End ${running.name}`;
  }
  modeCards().forEach((card) => card.refresh());
};

const refreshModeStatus = async () => {
  modeStatus = (await window.focusLock.modeStatus()) ?? modeStatus;
  renderModeStatus();
};

const fillForm = (next) => {
  settings = next;
  const wasOpen = openCards;
  openCards = new Set();
  $('start').value = settings.schedule.start;
  $('end').value = settings.schedule.end;
  const entertainment = { id: 'entertainment', name: 'Entertainment', kind: 'allow', sites: settings.blockedSites, apps: settings.blockedApps };
  $('modes').replaceChildren(
    modeCard(entertainment, { builtIn: true, open: wasOpen.has(entertainment.id) }),
    ...(settings.modes ?? []).map((mode) => modeCard(mode, { open: wasOpen.has(mode.id) })),
  );
  $('new').value = $('confirm').value = $('clickup-token').value = $('ai-key').value = '';
  $('clickup-team').value = settings.clickupTeamId ?? '';
  $('clickup-list').value = settings.clickupListId ?? '';
  $('wa-recipient').value = recipient = settings.whatsappRecipient ?? '';
  $('wa-link').disabled = !recipient;
  $('clickup-state').textContent =
    settings.hasClickupToken && settings.clickupTeamId
      ? 'Connected. Your pomodoro tasks come from ClickUp.'
      : 'Pick tasks assigned to you and create new ones. Without it, a pomodoro just uses the goal you type.';
  $('clickup-label').textContent = settings.hasClickupToken ? 'API token (saved, type to replace)' : 'API token';
  $('clickup-token').placeholder = settings.hasClickupToken ? '••••••••' : 'pk_…';
  $('ai-key').placeholder = settings.hasAiToken ? '••••••••' : 'sk-…';
  $('ai-key-label').textContent = settings.hasAiToken ? 'DeepSeek API key (saved, type to replace)' : 'DeepSeek API key';
  $('new-label').textContent = settings.hasPasscode ? 'New passcode' : '4-digit passcode';
  saved = JSON.stringify(readForm());
  refreshForm();
};

const showTab = (name) => {
  document.querySelectorAll('[data-tab]').forEach((tab) => tab.setAttribute('aria-selected', tab.dataset.tab === name));
  document.querySelectorAll('[data-panel]').forEach((panel) => panel.classList.toggle('hidden', panel.dataset.panel !== name));
  window.scrollTo(0, 0);
};

const showMessages = (messages, className) => {
  $('messages').replaceChildren(...messages.map((textContent) => el('li', { textContent, className })));
  refreshForm();
};

const WHATSAPP_STATUS = {
  linked: 'Linked. Codes are sent from your account.',
  connecting: 'Connecting…',
  qr: 'Scan this with WhatsApp to link it.',
  unlinked: 'Not linked, so nothing unlocks once the passcode is used.',
};

const renderWhatsApp = ({ status, qr }) => {
  $('wa-status').textContent = WHATSAPP_STATUS[status] ?? status;
  $('wa-qr').classList.toggle('hidden', !qr);
  $('wa-qr-help').classList.toggle('hidden', !qr);
  if (qr) {
    $('wa-qr').src = qr;
    $('wa-qr').scrollIntoView({ block: 'center' });
  }
  $('wa-link').classList.toggle('hidden', status !== 'unlinked');
  $('wa-unlink').classList.toggle('hidden', status !== 'linked');
};

const SAVED_MS = 2000;

const flashSaved = () => {
  $('save-bar').classList.remove('hidden');
  $('save-state').textContent = 'Saved';
  setTimeout(refreshForm, SAVED_MS);
};

const save = async (approval = {}) => {
  const result = await window.focusLock.saveSettings({ ...readForm(), ...approval });
  if (result.ok) {
    $('messages').replaceChildren();
    fillForm(await window.focusLock.getSettings());
    await refreshModeStatus();
    flashSaved();
  }
  return result;
};

const approvalRequest = () => (pendingAction === 'unlink' ? { unlink: true } : readForm());

const submitApproval = (approval) =>
  pendingAction === 'unlink' ? window.focusLock.unlinkWhatsApp(approval) : save(approval);

const setVerifyMode = (whatsappAvailable) => {
  verifyMode = whatsappAvailable ? 'otp' : 'passcode';
  const code = $('code');
  code.type = whatsappAvailable ? 'text' : 'password';
  code.maxLength = whatsappAvailable ? 6 : 4;
  code.pattern = whatsappAvailable ? '\\d{6}' : '\\d{4}';
  code.placeholder = whatsappAvailable ? '6-digit code' : 'Passcode';
  $('send-code').classList.toggle('hidden', !whatsappAvailable);
  $('verify-hint').textContent = whatsappAvailable
    ? `These changes loosen blocking. Send a code to ${recipient} on WhatsApp and enter it here.`
    : "These changes loosen blocking. WhatsApp isn't linked, so enter the passcode instead.";
};

const openVerify = ({ changes, whatsapp }, action) => {
  pendingAction = action;
  $('changes').replaceChildren(...changes.map((text) => Object.assign(document.createElement('li'), { textContent: text })));
  setVerifyMode(whatsapp);
  $('code').value = '';
  $('confirm-error').textContent = '';
  $('confirm-dialog').showModal();
};

const sendCode = async () => {
  $('send-code').disabled = true;
  const result = await window.focusLock.sendSettingsOtp(approvalRequest());
  $('confirm-error').textContent = result.ok ? '' : result.error;
  if (result.ok) $('verify-hint').textContent = `Code sent to ${recipient}. It's valid for 5 minutes.`;
  setTimeout(() => ($('send-code').disabled = false), result.resendMs ?? 0);
  $('code').focus();
};

const init = async () => {
  document.querySelectorAll('[data-tab]').forEach((tab) => tab.addEventListener('click', () => showTab(tab.dataset.tab)));
  fillForm(await window.focusLock.getSettings());
  $('version').textContent = `Focus ${settings.version}`;
  showTab(settings.hasPasscode ? 'modes' : 'passcode');
  await refreshModeStatus();
  setInterval(refreshModeStatus, MODE_STATUS_MS);
  renderWhatsApp(settings.whatsapp);
  await initCodes();
  window.focusLock.onWhatsAppUpdate(renderWhatsApp);
  if (!settings.editable) {
    $('locked').classList.remove('hidden');
    document.querySelectorAll('input, textarea, button:not([data-tab], .edit)').forEach((el) => (el.disabled = true));
    return;
  }

  window.focusLock.installedApps().then((names) => $('app-names').replaceChildren(...names.map((name) => new Option(name))));
  $('form').addEventListener('input', () => {
    $('messages').replaceChildren();
    refreshForm();
  });
  $('undo').addEventListener('click', () => {
    $('messages').replaceChildren();
    fillForm(settings);
  });
  $('running-end').addEventListener('click', async () => {
    await window.focusLock.endMode();
    await refreshModeStatus();
  });
  $('add-mode').addEventListener('click', () => {
    const card = modeCard({ id: `new-${Date.now()}`, name: '', kind: 'block', sites: [], apps: [] }, { open: true });
    $('modes').append(card);
    refreshForm();
    card.focusName();
    card.scrollIntoView({ block: 'center' });
  });

  $('wa-link').addEventListener('click', async () => {
    renderWhatsApp({ status: 'connecting' });
    const result = await window.focusLock.linkWhatsApp();
    if (!result.ok) {
      renderWhatsApp({ status: 'unlinked' });
      if (result.error) $('wa-status').textContent = result.error;
    }
  });
  $('wa-unlink').addEventListener('click', async () => {
    const result = await window.focusLock.unlinkWhatsApp({});
    if (result.reason === 'verify') openVerify(result, 'unlink');
  });

  $('form').addEventListener('submit', async (event) => {
    event.preventDefault();
    $('messages').replaceChildren();
    $('save').disabled = true;
    const result = await save();
    $('save').disabled = false;
    if (result.reason === 'verify') openVerify(result, 'save');
    else if (!result.ok) showMessages(result.errors, 'error');
  });

  $('confirm-cancel').addEventListener('click', () => $('confirm-dialog').close());
  $('send-code').addEventListener('click', sendCode);
  $('confirm-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    $('confirm-save').disabled = true;
    const code = $('code').value;
    const result = await submitApproval(verifyMode === 'otp' ? { otp: code } : { currentPasscode: code });
    $('confirm-save').disabled = false;
    if (result.ok) {
      $('confirm-dialog').close();
    } else if (result.reason === 'verify') {
      setVerifyMode(result.whatsapp);
      $('confirm-error').textContent = result.errors.join(' ');
      $('code').select();
    } else {
      $('confirm-dialog').close();
      showMessages(result.errors, 'error');
    }
  });
};

init();
