// The Codes tab of the settings window. Loaded before settings.js, which defines `$`.
const codesEl = (tag, props = {}, ...children) => {
  const node = Object.assign(document.createElement(tag), props);
  node.append(...children);
  return node;
};

const act = (name, value) => window.focusLock.codesAction(name, value);

const codesMessage = (text) => ($('codes-message').textContent = text);

const DEVICE_NAMES = { android: 'Android phone', iphone: 'iPhone', mac: 'Mac', other: 'Other device' };

const deviceName = ({ kind, name }) => name || DEVICE_NAMES[kind];

const deviceTitle = (device) => {
  if (!device.self) return deviceName(device);
  return device.name ? `${device.name} (this Mac)` : 'This Mac';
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

const RELAY_MAIL_STATUS = { ...MAIL_STATUS, on: 'Checked by the relay, even while this Mac is asleep' };
const MAIL_CHECK_MS = 3000;

const RELAY_STATUS = { connected: 'Connected to', offline: 'Offline, trying again:', rejected: 'This Mac was removed from' };

const codeRow = (title, detail, ...buttons) =>
  codesEl('li', {}, codesEl('span', {}, title, codesEl('small', { textContent: detail })), ...buttons);

const rowButton = (text, onClick, label) => {
  const button = codesEl('button', { type: 'button', textContent: text });
  if (label) button.setAttribute('aria-label', label);
  button.addEventListener('click', onClick);
  return button;
};

// Answers with what was typed when it asks for text, otherwise true; false when cancelled.
const ask = ({ title, text, ok, value }) =>
  new Promise((resolve) => {
    const dialog = $('codes-dialog');
    $('codes-dialog-title').textContent = title;
    $('codes-dialog-text').textContent = text;
    $('codes-dialog-ok').textContent = ok;
    const input = $('codes-dialog-input');
    input.classList.toggle('hidden', value === undefined);
    input.value = value ?? '';
    dialog.returnValue = '';
    dialog.addEventListener('close', () => resolve(dialog.returnValue === 'ok' && (value === undefined || { text: input.value })), { once: true });
    dialog.showModal();
    if (value === undefined) return;
    input.focus();
    input.select();
  });

const askRow = ({ label, name, title, text, ok, action, id }) =>
  rowButton(
    label,
    async () => {
      if (!(await ask({ title, text, ok }))) return;
      const result = await act(action, id);
      codesMessage(result?.error ?? '');
    },
    name,
  );

const removeRow = (title, text, action, id) =>
  askRow({ label: 'Remove', name: `Remove ${title}`, title: `Remove ${title}?`, text, ok: 'Remove', action, id });

const MOVE_TEXT =
  'The relay then reads it even while this Mac is asleep. Its password moves to the relay, so whoever runs that server could open this mailbox.';

const moveRow = (address) =>
  askRow({ label: 'Move to relay…', name: `Move ${address} to the relay`, title: `Move ${address} to the relay?`, text: MOVE_TEXT, ok: 'Move', action: 'move-mail', id: address });

let mailCheck = null;

// The relay doesn't say when it has signed in, so a new mailbox is asked about until it has.
const followMail = (relayMailboxes) => {
  clearTimeout(mailCheck);
  if (relayMailboxes.some(({ status }) => status === 'connecting')) mailCheck = setTimeout(act, MAIL_CHECK_MS, 'refresh');
};

const renameRow = (device) =>
  rowButton(
    'Rename',
    async () => {
      const text = `Everyone connected sees this name.${device.kind === 'other' ? '' : ` Leave it empty to show “${DEVICE_NAMES[device.kind]}”.`}`;
      const answer = await ask({ title: `Rename ${deviceName(device)}`, text, ok: 'Save', value: device.name });
      if (!answer || answer.text.trim() === device.name) return;
      const result = await act('rename', { id: device.id, name: answer.text });
      codesMessage(result?.error ?? '');
    },
    `Rename ${deviceName(device)}`,
  );

const deviceDetail = (device) =>
  device.name && device.kind !== 'other' ? `${DEVICE_NAMES[device.kind]} · ${deviceState(device)}` : deviceState(device);

const removeDeviceRow = (device) =>
  removeRow(deviceName(device), 'It stops sending codes here and stops seeing new ones.', 'remove', device.id);

const deviceRow = (device) =>
  codeRow(
    deviceTitle(device),
    deviceDetail(device),
    // A Mac takes its name from the invite when it joins, so renaming the invite would be lost.
    ...(device.invited && !device.seen ? [] : [renameRow(device)]),
    ...(device.self ? [] : [removeDeviceRow(device)]),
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
    ...[...devices].sort((a, b) => b.self - a.self).map(deviceRow),
    codeRow('Add an Android phone', 'Yours, or someone you share codes with', rowButton('Add…', setup('android'), 'Add an Android phone')),
    codeRow('Add an iPhone', 'Set up once with the Shortcuts app', rowButton('Add…', setup('iphone'), 'Add an iPhone')),
    codeRow('Invite another Mac', 'For your other Mac, or another person', rowButton('Invite…', setup('mac'), 'Invite another Mac')),
  ];
};

const renderCodes = ({ relay, devices, messages, mailboxes, relayMailboxes, showCard, autoCopy }) => {
  followMail(relayMailboxes);
  $('code-sources').replaceChildren(
    ...(relay
      ? relayRows(devices)
      : [codeRow('Your phones', 'Connect once to share codes with your phones and other people', rowButton('Connect…', () => act('setup', 'connect')))]),
    messagesRow(messages),
    ...relayMailboxes.map(({ id, address, status }) =>
      codeRow(
        `Email: ${address}`,
        RELAY_MAIL_STATUS[status],
        removeRow(address, 'The relay forgets its password, and nobody connected gets its codes anymore.', 'remove-relay-mail', id),
      ),
    ),
    ...mailboxes.map(({ address, status }) =>
      codeRow(`Email: ${address}`, MAIL_STATUS[status], ...(relay ? [moveRow(address)] : []), removeRow(address, 'Focus forgets its password.', 'remove-mail', address)),
    ),
    codeRow(mailboxes.length + relayMailboxes.length ? 'Another email account' : 'Email', 'Gmail or any mailbox with IMAP', rowButton('Add…', () => act('setup', 'mail'), 'Add an email account')),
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
    const text = 'This Mac stops sharing and receiving codes. Phones and other people stay connected, and the relay keeps reading its mailboxes; remove them first if you want them gone.';
    if (await ask({ title: 'Disconnect this Mac?', text, ok: 'Disconnect' })) act('disconnect');
  });
  $('codes-dialog-cancel').addEventListener('click', () => $('codes-dialog').close());
  $('codes-dialog-ok').addEventListener('click', () => $('codes-dialog').close('ok'));
  $('codes-dialog-input').addEventListener('keydown', (event) => {
    if (event.key !== 'Enter') return;
    event.preventDefault();
    $('codes-dialog').close('ok');
  });
};
