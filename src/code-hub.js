const codes = require('./codes');
const relayClient = require('./relay');
const messagesWatcher = require('./messages');
const mailWatcher = require('./mail');

const FRESH_MS = 2 * 60 * 1000;
const PAIR_MS = 5 * 60 * 1000;
const INVITE_MS = 60 * 60 * 1000;
const SWEEP_MS = 60 * 1000;
const GIVE_UP_MS = 30 * 24 * 60 * 60 * 1000;
const SEND_RETRY_MS = [0, 3000, 15 * 1000, 60 * 1000];
const MAX_MAILBOXES = 5;

const NO_CODES = { relay: null, invites: [], leaving: [], mailboxes: [], messages: false, showCard: true, autoCopy: false };

const CONNECT_ERRORS = {
  'already-set-up': 'This relay is already set up. Enter its recovery passphrase, or start over and add your phones again.',
  'wrong-passphrase': "That passphrase doesn't open this relay.",
  'wrong-key': "This relay's key doesn't match its passphrase, so Focus didn't connect. Someone may have changed the relay.",
  'not-a-relay': "That address answers, but it isn't a relay.",
  'bad-invite': "That isn't an invite for a Mac. Copy the whole invite and paste it again.",
};

const connectError = (error) =>
  CONNECT_ERRORS[error.message] ??
  ([401, 403].includes(error.status) ? 'The relay refused that setup key.' : 'Could not reach the relay. Check the address and your connection.');

const RENAME_ERRORS = {
  unknown_endpoint: "Your relay can't rename devices yet. It updates itself within 6 hours, or when you restart it.",
  not_found: "That device isn't connected anymore.",
  missing_label: 'Enter a name.',
};

const MAILBOX_ERRORS = {
  unknown_endpoint: "Your relay can't read email yet. It updates itself within 6 hours, or when you restart it.",
  invalid_mailbox: 'Check the mail server name. It should look like imap.example.com.',
  too_many_mailboxes: 'This relay already reads as many mailboxes as it can. Remove one first.',
};

const mailboxError = ({ message, detail, status }) =>
  MAILBOX_ERRORS[message] ??
  (message === 'mailbox_refused' && detail
    ? detail
    : [401, 403].includes(status)
      ? 'This Mac was removed from the relay. Connect it again first.'
      : 'Could not reach the relay. Try again.');

const failure = (error) => ({ ok: false, error });

const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

// Owns everything that brings codes in: the relay connection, the Messages database and the mailboxes.
const createHub = ({
  settings: saved,
  save,
  onChange,
  onNew,
  relay = relayClient,
  messages = messagesWatcher,
  mail = mailWatcher,
  now = Date.now,
}) => {
  let settings = { ...NO_CODES, ...saved };
  let entries = [];
  let relayStatus = 'offline';
  let messagesStatus = 'off';
  let listener = null;
  let texts = null;
  let devices = [];
  let relayMailboxes = [];
  let sweeper = null;
  const announced = new Map();
  const mailboxes = new Map();

  const update = (changes) => {
    settings = { ...settings, ...changes };
    save(settings);
    onChange();
  };

  const current = () => codes.mergeEntries(entries, now());

  const add = (entry) => {
    entries = codes.addEntry(entries, entry, now());
    const code = current().find((item) => item.code === entry.code.toUpperCase());
    const before = announced.get(code?.code);
    if (code && now() - code.lastAt < FRESH_MS && !(before && code.lastAt - before <= codes.MERGE_WINDOW_MS)) {
      announced.set(code.code, code.lastAt);
      onNew(code);
    }
    onChange();
  };

  const share = async (entry) => {
    for (const delay of SEND_RETRY_MS) {
      if (delay) await wait(delay);
      if (!settings.relay) return false;
      try {
        await relay.send(settings.relay, entry);
        return true;
      } catch {
        // Offline or the relay is restarting; the code is useful for minutes, so try again.
      }
    }
    return false;
  };

  const receive = (message) => {
    const entry = codes.toEntry(message);
    if (!entry || now() - entry.at > codes.CODE_TTL_MS) return;
    add(entry);
    share(entry);
  };

  const startRelay = () => {
    listener?.stop();
    listener = null;
    relayStatus = 'offline';
    if (!settings.relay) return;
    refresh();
    listener = relay.listen(settings.relay, {
      onEntry: (entry, deviceId) => {
        devices = devices.map((device) => (device.id === deviceId ? { ...device, seen: true, lastAt: entry.at } : device));
        add(entry);
      },
      onStatus: (status) => {
        if (status === relayStatus) return;
        relayStatus = status;
        onChange();
      },
    });
  };

  const startMessages = () => {
    texts?.stop();
    texts = null;
    messagesStatus = 'off';
    if (!settings.messages) return;
    texts = messages.watch({
      onMessage: receive,
      onStatus: (status) => {
        if (status === messagesStatus) return;
        messagesStatus = status;
        onChange();
      },
    });
  };

  const startMailbox = (account) => {
    const box = { status: 'connecting' };
    mailboxes.set(account.address, box);
    box.watcher = mail.watch(account, {
      onMessage: receive,
      onStatus: (status) => {
        box.status = status;
        onChange();
      },
    });
  };

  const stopMailbox = (address) => {
    mailboxes.get(address)?.watcher.stop();
    mailboxes.delete(address);
  };

  const start = () => {
    startRelay();
    startMessages();
    [...mailboxes.keys()].forEach(stopMailbox);
    settings.mailboxes.forEach(startMailbox);
    sweeper ??= setInterval(sweep, SWEEP_MS).unref();
  };

  // A phone keeps the device its invite made; a Mac makes its own when it joins.
  const isUnused = (kind, device) => Boolean(device) && (device.halfRemoved || !(kind === 'android' && device.seen));

  // Open invites would otherwise outlive the only Mac that knows when they run out. They are kept, with the token that
  // can revoke them, until the relay has confirmed.
  const useRelay = async (connected, { leave = false } = {}) => {
    const { relay: previous, invites } = settings;
    const left = previous && (invites.length || leave)
      ? [{ url: previous.url, token: previous.token, invites, self: leave ? previous.device.id : null, until: now() + GIVE_UP_MS }]
      : [];
    devices = [];
    relayMailboxes = [];
    update({ relay: connected, invites: [], leaving: [...settings.leaving, ...left] });
    startRelay();
    // A new relay is ready to use even while the old one doesn't answer.
    const finished = finishLeaving();
    if (leave) await finished;
  };

  const revokeLeft = async ({ url, token, invites, self }) => {
    const left = { url, token };
    const listed = invites.length ? await relay.listDevices(left) : [];
    for (const { id, kind } of invites) {
      if (isUnused(kind, listed.find((device) => device.id === id))) await relay.removeDevice(left, id);
    }
    if (self) await relay.removeDevice(left, self, { itself: true });
  };

  const finishLeaving = async () => {
    for (const item of settings.leaving) {
      // A refused token means this Mac is off that relay already.
      const done = await revokeLeft(item).then(() => true, (error) => [401, 403].includes(error?.status));
      if (done || item.until <= now()) update({ leaving: settings.leaving.filter((other) => other !== item) });
    }
  };

  // Connections look open after sleep but are dead; codes seen before are not announced again.
  const wake = () => {
    startRelay();
    mailboxes.forEach(({ watcher }) => watcher.reconnect());
  };

  const connect = async ({ url: input, setupKey, passphrase, replace } = {}) => {
    const url = relayClient.parseUrl(input);
    if (!url) return failure('Enter the relay address, starting with https://.');
    if (!String(setupKey ?? '').trim()) return failure('Enter the setup key.');
    try {
      await useRelay(
        await relay.connect({
          url,
          setupKey: String(setupKey).trim(),
          passphrase: String(passphrase ?? '').trim(),
          replace: replace === true,
        }),
      );
      return { ok: true };
    } catch (error) {
      return { ...failure(connectError(error)), alreadySetUp: ['already-set-up', 'wrong-passphrase'].includes(error.message) };
    }
  };

  const join = async (invite) => {
    try {
      await useRelay(await relay.join(invite));
      return { ok: true };
    } catch (error) {
      return failure(
        [401, 403].includes(error.status) ? 'That invite was already used or has run out. Ask for a new one.' : connectError(error),
      );
    }
  };

  // Other people's devices stay connected; only this Mac leaves.
  const disconnect = async () => {
    if (settings.relay) await useRelay(null, { leave: true });
  };

  const refresh = async () => {
    const { relay: connected } = settings;
    if (!connected) return false;
    try {
      // A relay that hasn't updated yet has no mailboxes, which must not hide its devices.
      const [listed, listedMail] = await Promise.all([
        relay.listDevices(connected),
        relay.listMailboxes(connected).catch((error) => (error.status === 404 ? [] : relayMailboxes)),
      ]);
      if (settings.relay !== connected) return false;
      devices = listed;
      relayMailboxes = listedMail;
      onChange();
      return true;
    } catch {
      return false;
    }
  };

  const dropInvite = (id) => update({ invites: settings.invites.filter((invite) => invite.id !== id) });

  // Invites nobody used stop working, even if Focus was closed while they ran out.
  const sweep = async () => {
    await finishLeaving();
    const { relay: connected, invites } = settings;
    const expired = invites.filter(({ until }) => until <= now());
    if (!expired.length || !(await refresh())) return;
    for (const { id, kind } of expired) {
      if (isUnused(kind, devices.find((item) => item.id === id))) {
        if (!(await relay.removeDevice(connected, id).then(() => true, () => false))) continue;
      }
      dropInvite(id);
    }
    await refresh();
  };

  const pair = async (kind, name) => {
    if (!settings.relay) return failure('Connect a relay first.');
    try {
      const { id, ...details } = await (kind === 'iphone' ? relay.pairIphone(settings.relay, name) : relay.invite(settings.relay, kind, name));
      // The iPhone's key goes into Shortcuts by hand, so it has no deadline.
      if (kind !== 'iphone') {
        update({ invites: [...settings.invites, { id, kind, until: now() + (kind === 'mac' ? INVITE_MS : PAIR_MS) }] });
      }
      await refresh();
      return { ok: true, id, ...details };
    } catch {
      return failure('Could not reach the relay. Try again.');
    }
  };

  const checkPairing = async (id) => {
    const invite = settings.invites.find((item) => item.id === id);
    if (invite && invite.until <= now()) {
      await sweep();
      return 'expired';
    }
    if (!(await refresh())) return 'waiting';
    const device = devices.find((item) => item.id === id);
    // A Mac replaces its invite with keys of its own when it joins.
    const connected = invite?.kind === 'mac' ? !device : Boolean(device?.seen);
    if (connected && invite) dropInvite(id);
    if (connected) return 'connected';
    return device ? 'waiting' : 'expired';
  };

  const cancelPairing = async (id) => {
    const invite = settings.invites.find((item) => item.id === id);
    if (invite?.kind !== 'android' || (await checkPairing(id)) !== 'waiting') return;
    await relay.removeDevice(settings.relay, id).then(() => dropInvite(id), () => {});
    await refresh();
  };

  const removeDevice = async (id) => {
    if (!settings.relay || id === settings.relay.device.id || !devices.some((device) => device.id === id)) return { ok: true };
    try {
      await relay.removeDevice(settings.relay, id);
    } catch {
      return failure('Could not reach the relay, so that device is still connected. Try again.');
    }
    dropInvite(id);
    await refresh();
    return { ok: true };
  };

  const forgetMailbox = (address) => {
    stopMailbox(address);
    update({ mailboxes: settings.mailboxes.filter((box) => box.address !== address) });
  };

  const renameDevice = async ({ id, name } = {}) => {
    const device = devices.find((item) => item.id === id);
    if (!settings.relay || !device) return failure(RENAME_ERRORS.not_found);
    try {
      await relay.renameDevice(settings.relay, device, name);
    } catch (error) {
      return failure(RENAME_ERRORS[error.message] ?? 'Could not reach the relay. Try again.');
    }
    await refresh();
    return { ok: true };
  };

  // This Mac stops reading a mailbox only once the relay has taken it over.
  const giveToRelay = async (account) => {
    const { relay: connected } = settings;
    try {
      await relay.addMailbox(connected, account);
    } catch (error) {
      return failure(mailboxError(error));
    }
    forgetMailbox(account.address);
    await refresh();
    return { ok: true };
  };

  const addMailbox = async ({ address: input, password, host: typedHost } = {}) => {
    const address = mail.parseAddress(input);
    if (!address) return failure('Enter an email address.');
    if (!String(password ?? '')) return failure('Enter the password.');
    if (!settings.relay && !settings.mailboxes.some((box) => box.address === address) && settings.mailboxes.length >= MAX_MAILBOXES) {
      return failure(`Focus checks up to ${MAX_MAILBOXES} mailboxes.`);
    }
    const host = String(typedHost ?? '').trim() || (await mail.hostFor(address));
    const account = { address, host, password: mail.cleanPassword(host, password) };
    if (settings.relay) return giveToRelay(account);
    const error = await mail.check(account);
    if (error) return failure(error);
    stopMailbox(address);
    update({ mailboxes: [...settings.mailboxes.filter((box) => box.address !== address), account] });
    startMailbox(account);
    return { ok: true };
  };

  const moveMailbox = async (address) => {
    const account = settings.mailboxes.find((box) => box.address === address);
    return account && settings.relay ? giveToRelay(account) : { ok: true };
  };

  const removeRelayMailbox = async (id) => {
    if (!settings.relay || !relayMailboxes.some((box) => box.id === id)) return { ok: true };
    try {
      await relay.removeMailbox(settings.relay, id);
    } catch {
      return failure('Could not reach the relay, so it still reads that mailbox. Try again.');
    }
    await refresh();
    return { ok: true };
  };

  const setMessages = (on) => {
    update({ messages: on });
    startMessages();
    onChange();
  };

  const setOption = (name, value) => {
    if (['showCard', 'autoCopy'].includes(name)) update({ [name]: value === true });
  };

  const sendTest = async (code) => {
    const entry = { code, source: 'mac', from: 'Focus test', at: now() };
    add(entry);
    if (!settings.relay) return { ok: true };
    try {
      await relay.send(settings.relay, entry);
      return { ok: true };
    } catch {
      return failure('Shown here, but the relay could not be reached.');
    }
  };

  // Never carries a key, a password or a code.
  const status = () => ({
    relay: settings.relay && { host: new URL(settings.relay.url).host, status: relayStatus },
    devices: devices.map(({ kind, id, name, lastAt, seen }) => ({
      kind,
      id,
      name,
      lastAt,
      seen,
      self: id === settings.relay?.device.id,
      invited: settings.invites.some((invite) => invite.id === id && invite.until > now()),
    })),
    messages: settings.messages ? messagesStatus : 'off',
    mailboxes: settings.mailboxes.map(({ address }) => ({ address, status: mailboxes.get(address)?.status ?? 'offline' })),
    relayMailboxes: relayMailboxes.map(({ id, address, status }) => ({ id, address, status })),
    showCard: settings.showCard,
    autoCopy: settings.autoCopy,
  });

  return {
    start,
    wake,
    current,
    status,
    connect,
    join,
    refresh,
    disconnect,
    sweep,
    pair,
    checkPairing,
    cancelPairing,
    removeDevice,
    renameDevice,
    addMailbox,
    moveMailbox,
    removeMailbox: forgetMailbox,
    removeRelayMailbox,
    setMessages,
    setOption,
    sendTest,
    passphrase: () => settings.relay?.passphrase ?? null,
  };
};

module.exports = { NO_CODES, createHub };
