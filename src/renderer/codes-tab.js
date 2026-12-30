// The Codes tab of the settings window. Loaded before settings.js, which defines `$`.
const codesEl = (tag, props = {}, ...children) => {
  const node = Object.assign(document.createElement(tag), props);
  node.append(...children);
  return node;
};

const act = (name, value) => window.focusLock.codesAction(name, value);

const codesMessage = (text) => ($('codes-message').textContent = text);

const DEVICE_NAMES = { android: 'Android phone', iphone: 'iPhone', mac: 'Mac', other: 'Other device' };

const deviceName = ({ kind, name }) => {
  if (!name) return DEVICE_NAMES[kind];
  return kind === 'other' ? name : `${name}'s ${DEVICE_NAMES[kind]}`;
};

const lastCode = (at) => {
  const minutes = Math.floor((Date.now() - at) / 60000);
  if (minutes < 1) return 'Last code just now';
  if (minutes < 60) return `Last code ${minutes} minute${minutes === 1 ? '' : 's'} ago`;
  if (minutes < 24 * 60) return `Last code ${Math.floor(minutes / 60)} h ago`;
  return `Last code on ${new Date(at).toLocaleDateString([], { day: 'numeric', month: 'short' })}`;
};

const deviceState = ({ kind, invited, seen, lastAt }) => {
  if (invited && !seen) return kind === 'mac' ? 'Invited, not joined yet' : 'Waiting for the phone';
  if (lastAt) return lastCode(lastAt);
  return kind === 'iphone' ? 'Waiting for its first text' : 'Connected, no codes yet';
};

const MAIL_STATUS = {
  connecting: 'Connecting…',
  on: 'Checked while this Mac is awake',
  offline: 'Offline, trying again',
  rejected: 'The password stopped working. Remove it and add it again.',
};

const RELAY_STATUS = { connected: 'Connected to', offline: 'Offline, trying again:', rejected: 'This Mac was removed from' };

const codeRow = (title, detail, ...buttons) =>
  codesEl('li', {}, codesEl('span', {}, title, codesEl('small', { textContent: detail })), ...buttons);

const rowButton = (text, onClick, label) => {
  const button = codesEl('button', { type: 'button', textContent: text });
  if (label) button.setAttribute('aria-label', label);
  button.addEventListener('click', onClick);
  return button;
};

const ask = ({ title, text, ok }) =>
  new Promise((resolve) => {
    const dialog = $('codes-dialog');
    $('codes-dialog-title').textContent = title;
    $('codes-dialog-text').textContent = text;
    $('codes-dialog-ok').textContent = ok;
    dialog.returnValue = '';
    dialog.addEventListener('close', () => resolve(dialog.returnValue === 'ok'), { once: true });
    dialog.showModal();
  });

const removeRow = (title, text, action, id) =>
  rowButton(
    'Remove',
    async () => {
      if (!(await ask({ title: `Remove ${title}?`, text, ok: 'Remove' }))) return;
      const result = await act(action, id);
      codesMessage(result?.error ?? '');
    },
    `Remove ${title}`,
  );

const deviceRow = (device) =>
  codeRow(
    deviceName(device),
    deviceState(device),
    removeRow(deviceName(device), 'It stops sending codes here and stops seeing new ones.', 'remove', device.id),
  );

const messagesRow = (status) => {
  if (status === 'off') {
    return codeRow('Messages on this Mac', 'Also catches iPhone texts if they show up in Messages here', rowButton('Turn on…', () => act('messages', true)));
  }
  const off = rowButton('Turn off', () => act('messages', false));
  if (status === 'on') return codeRow('Messages on this Mac', 'On. Only codes leave this Mac.', off);
  return codeRow(
    'Messages on this Mac',
    'macOS keeps texts private. Turn on Focus under Full Disk Access, then reopen Focus if asked.',
    rowButton('Open System Settings', () => act('full-disk-access')),
    off,
  );
};

const relayRows = (devices) => {
  const setup = (step) => () => act('setup', step);
  return [
    ...devices.filter(({ self }) => !self).map(deviceRow),
    codeRow('Add an Android phone', 'Yours, or someone you share codes with', rowButton('Add…', setup('android'), 'Add an Android phone')),
    codeRow('Add an iPhone', 'Set up once with the Shortcuts app', rowButton('Add…', setup('iphone'), 'Add an iPhone')),
    codeRow('Invite another Mac', 'For your other Mac, or another person', rowButton('Invite…', setup('mac'), 'Invite another Mac')),
  ];
};

const renderCodes = ({ relay, devices, messages, mailboxes, showCard, autoCopy }) => {
  $('code-sources').replaceChildren(
    ...(relay
      ? relayRows(devices)
      : [codeRow('Your phones', 'Connect once to share codes with your phones and other people', rowButton('Connect…', () => act('setup', 'connect')))]),
    messagesRow(messages),
    ...mailboxes.map(({ address, status }) =>
      codeRow(`Email: ${address}`, MAIL_STATUS[status], removeRow(address, 'Focus forgets its password.', 'remove-mail', address)),
    ),
    codeRow(mailboxes.length ? 'Another email account' : 'Email', 'Gmail or any mailbox with IMAP', rowButton('Add…', () => act('setup', 'mail'), 'Add an email account')),
  );
  $('codes-showCard').checked = showCard;
  $('codes-autoCopy').checked = autoCopy;
  $('codes-relay').textContent = relay ? `${RELAY_STATUS[relay.status]} ${relay.host}` : 'Not connected to a relay yet';
  $('codes-relay-actions').classList.toggle('hidden', !relay);
};

const initCodes = async () => {
  renderCodes(await window.focusLock.codesStatus());
  window.focusLock.onCodesUpdate(renderCodes);
  act('refresh');
  ['showCard', 'autoCopy'].forEach((name) =>
    $(`codes-${name}`).addEventListener('change', (event) => act(name, event.target.checked)),
  );
  $('codes-test').addEventListener('click', async () => {
    const result = await act('test');
    codesMessage(result?.error ?? 'Test code sent.');
  });
  $('codes-passphrase').addEventListener('click', async () => {
    await act('passphrase');
    codesMessage('Passphrase copied. Keep it in a password manager: it reconnects this relay if you lose this Mac.');
  });
  $('codes-disconnect').addEventListener('click', async () => {
    const text = 'This Mac stops sharing and receiving codes. Phones and other people stay connected; remove them first if you want them gone.';
    if (await ask({ title: 'Disconnect this Mac?', text, ok: 'Disconnect' })) act('disconnect');
  });
  $('codes-dialog-cancel').addEventListener('click', () => $('codes-dialog').close());
  $('codes-dialog-ok').addEventListener('click', () => $('codes-dialog').close('ok'));
};
