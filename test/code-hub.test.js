const test = require('node:test');
const assert = require('node:assert/strict');
const { createHub } = require('../src/code-hub');

const RELAY = {
  url: 'https://codes.example.com',
  token: 'secret-token',
  publicKey: 'public',
  privateKey: 'secret-private',
  passphrase: 'SECRET-PASS',
  device: { id: 'focus-mac-1', secret: 'secret-device' },
};
const device = (kind, extra = {}) => ({ kind, id: `focus-${kind}-1`, name: '', lastAt: 0, seen: false, ...extra });

const setUp = (settings = {}, overrides = {}) => {
  const log = { sent: [], news: [], removed: [], saved: null, devices: [device('mac')], mailboxes: [], clock: 1_000_000 };
  const add = (kind, name) => {
    log.devices.push(device(kind, { name }));
    return `focus-${kind}-1`;
  };
  const watchers = {};
  const watcher = (name) => (first, second) => {
    watchers[name] = second ?? first;
    return { stop: () => (watchers[name] = null) };
  };
  const hub = createHub({
    settings,
    save: (next) => (log.saved = next),
    onChange: () => {},
    onNew: (code) => log.news.push(code.code),
    now: () => log.clock,
    relay: {
      listen: watcher('relay'),
      send: async (_relay, entry) => log.sent.push(entry),
      connect: async () => RELAY,
      join: async () => RELAY,
      invite: async (_relay, kind, name) => ({ id: kind === 'mac' ? add('invite', name) : add(kind, name), text: 'qr' }),
      pairIphone: async (_relay, name) => ({ id: add('iphone', name), address: 'a', key: 'k' }),
      listDevices: async () => [...log.devices],
      renameDevice: async (_relay, { id }, name) => (log.devices = log.devices.map((item) => (item.id === id ? { ...item, name } : item))),
      removeDevice: async (_relay, id) => {
        log.removed.push(id);
        log.devices = log.devices.filter((item) => item.id !== id);
      },
      listMailboxes: async () => [...log.mailboxes],
      addMailbox: async (_relay, { address }) => log.mailboxes.push({ id: 'box-1', address, status: 'on' }),
      removeMailbox: async () => (log.mailboxes = []),
      ...overrides.relay,
    },
    messages: { watch: watcher('messages') },
    mail: {
      watch: watcher('mail'),
      check: async () => null,
      parseAddress: (address) => address,
      hostFor: async () => 'imap.example.com',
      cleanPassword: (_host, password) => password,
      ...overrides.mail,
    },
  });
  hub.start();
  return { hub, log, watchers };
};

test('a text on the Mac is shown and shared once, and its echo changes nothing', () => {
  const { hub, log, watchers } = setUp({ relay: RELAY, messages: true });
  watchers.messages.onMessage({ source: 'mac', sender: 'AX-GITHUB', text: 'Your OTP is 482913', at: log.clock });
  assert.deepEqual(log.news, ['482913']);
  assert.equal(log.sent.length, 1);
  watchers.relay.onEntry({ ...log.sent[0] }, RELAY.device.id);
  watchers.relay.onEntry({ ...log.sent[0], source: 'iphone' }, 'focus-iphone-1');
  assert.deepEqual(log.news, ['482913']);
  assert.deepEqual(hub.current()[0].sources, ['mac', 'iphone']);
});

test('codes that waited on the relay are listed but not announced', () => {
  const { hub, log, watchers } = setUp({ relay: RELAY });
  watchers.relay.onEntry({ code: '482913', source: 'android', from: 'GitHub', at: log.clock - 5 * 60 * 1000 }, 'x');
  assert.equal(hub.current().length, 1);
  assert.deepEqual(log.news, []);
});

test('ordinary messages go nowhere', () => {
  const { log, watchers } = setUp({ relay: RELAY, messages: true });
  watchers.messages.onMessage({ source: 'mac', sender: 'Mum', text: 'Dinner at 7?', at: log.clock });
  assert.deepEqual([log.sent, log.news], [[], []]);
});

test('status never carries secrets', async () => {
  const { hub } = setUp({ relay: RELAY, mailboxes: [{ address: 'old@example.com', host: 'h', password: 'secret-old' }] });
  await hub.addMailbox({ address: 'you@example.com', password: 'secret-mail' });
  assert.equal(hub.status().relayMailboxes.length, 1);
  assert.equal(/secret/i.test(JSON.stringify(hub.status())), false);
  assert.equal(hub.status().relay.host, 'codes.example.com');
});

const ids = (hub) => hub.status().devices.map(({ id }) => id);

test('an Android phone counts as added once it has connected', async () => {
  const { hub, log } = setUp({ relay: RELAY });
  const { id } = await hub.pair('android', 'Priya');
  assert.equal(await hub.checkPairing(id), 'waiting');
  assert.equal(hub.status().devices[1].invited, true);
  log.devices[1].seen = true;
  await hub.cancelPairing(id);
  assert.deepEqual(log.removed, []);
  assert.deepEqual(log.saved.invites, []);
  assert.equal(hub.status().devices[1].name, 'Priya');
});

test('an unused phone code is revoked when it expires or its window closes', async () => {
  const { hub, log } = setUp({ relay: RELAY });
  const first = await hub.pair('android');
  log.clock += 6 * 60 * 1000;
  assert.equal(await hub.checkPairing(first.id), 'expired');
  assert.deepEqual(ids(hub), ['focus-mac-1']);
  const second = await hub.pair('android');
  await hub.cancelPairing(second.id);
  assert.deepEqual(log.removed, [first.id, second.id]);
});

test("another person's invite outlives its window and connects when their Mac replaces it", async () => {
  const { hub, log } = setUp({ relay: RELAY });
  const { id } = await hub.pair('mac', 'Priya');
  await hub.cancelPairing(id);
  assert.equal(await hub.checkPairing(id), 'waiting');
  log.devices = [device('mac'), device('mac', { id: 'focus-mac-2', name: 'Priya' })];
  assert.equal(await hub.checkPairing(id), 'connected');
  assert.deepEqual(log.saved.invites, []);
});

test('an iPhone stays valid after its window closes and connects with its first text', async () => {
  const { hub, log } = setUp({ relay: RELAY });
  const { id } = await hub.pair('iphone');
  assert.equal(await hub.checkPairing(id), 'waiting');
  await hub.cancelPairing(id);
  assert.deepEqual(log.removed, []);
  log.devices[1].seen = true;
  assert.equal(await hub.checkPairing(id), 'connected');
});

test('a device stays listed while the relay cannot be told to remove it', async () => {
  const removeDevice = async () => Promise.reject(new Error('offline'));
  const { hub, log } = setUp({ relay: RELAY }, { relay: { removeDevice } });
  log.devices.push(device('android'));
  await hub.refresh();
  assert.equal((await hub.removeDevice('focus-android-1')).ok, false);
  assert.equal(ids(hub).length, 2);
});

test('a device can be renamed, and an old relay that cannot says so', async () => {
  const { hub, log } = setUp({ relay: RELAY });
  log.devices.push(device('android'));
  await hub.refresh();
  assert.deepEqual(await hub.renameDevice({ id: 'focus-android-1', name: 'Pixel 9' }), { ok: true });
  assert.equal(hub.status().devices[1].name, 'Pixel 9');
  assert.equal((await hub.renameDevice({ id: 'gone', name: 'x' })).ok, false);
  const renameDevice = async () => Promise.reject(Object.assign(new Error('unknown_endpoint'), { status: 404 }));
  const old = setUp({ relay: RELAY }, { relay: { renameDevice } }).hub;
  await old.refresh();
  assert.match((await old.renameDevice({ id: 'focus-mac-1', name: 'x' })).error, /updates itself/);
});

test('disconnecting takes only this Mac off the relay', async () => {
  const { hub, log } = setUp({ relay: RELAY });
  log.devices.push(device('android'));
  await hub.refresh();
  await hub.disconnect();
  assert.deepEqual(log.removed, ['focus-mac-1']);
  assert.equal(hub.status().relay, null);
});

test('disconnecting revokes invites nobody used, and keeps phones that connected', async () => {
  const { hub, log } = setUp({ relay: RELAY });
  await hub.pair('mac', 'Priya');
  await hub.pair('android');
  log.devices.find(({ kind }) => kind === 'android').seen = true;
  await hub.disconnect();
  assert.deepEqual(log.removed, ['focus-invite-1', 'focus-mac-1']);
  assert.deepEqual(log.saved.invites, []);
});

test('disconnecting while the relay is unreachable takes this Mac and its invites off later', async () => {
  const offline = { on: true };
  const removed = [];
  const { hub, log } = setUp(
    { relay: RELAY, leaving: [] },
    {
      relay: {
        removeDevice: async ({ token }, id, options) => {
          if (offline.on) throw new Error('offline');
          removed.push([token, id, options?.itself ?? false]);
        },
      },
    },
  );
  await hub.pair('mac', 'Priya');
  await hub.disconnect();
  assert.equal(hub.status().relay, null);
  assert.equal(log.saved.leaving.length, 1);
  assert.equal(JSON.stringify(hub.status()).includes('secret'), false);
  offline.on = false;
  await hub.sweep();
  assert.deepEqual(removed, [['secret-token', 'focus-invite-1', false], ['secret-token', 'focus-mac-1', true]]);
  assert.deepEqual(log.saved.leaving, []);
});

test('connecting to a new relay does not wait for an old one that hangs', { timeout: 2000 }, async () => {
  const old = { url: 'https://old.example.com', token: 'old', invites: [], self: 'focus-mac-0', until: Infinity };
  const { hub, log } = setUp({ relay: null, leaving: [old] }, { relay: { removeDevice: () => new Promise(() => {}) } });
  assert.deepEqual(await hub.join('invite'), { ok: true });
  assert.deepEqual(log.saved.leaving, [old]);
});

test('an invite whose removal was cut off is tried again', async () => {
  const { hub, log } = setUp({ relay: RELAY });
  const { id } = await hub.pair('android');
  log.devices = [device('mac'), device('android', { seen: true, halfRemoved: true })];
  log.clock += 6 * 60 * 1000;
  await hub.sweep();
  assert.deepEqual(log.removed, [id]);
  assert.deepEqual(log.saved.invites, []);
});

test('a used invite says so', async () => {
  const join = async () => Promise.reject(Object.assign(new Error('invalid_token'), { status: 401 }));
  const { hub } = setUp({}, { relay: { join } });
  assert.match((await hub.join('x')).error, /already used/);
});

test('connect explains what went wrong', async () => {
  const { hub } = setUp({}, { relay: { connect: async () => Promise.reject(new Error('already-set-up')) } });
  assert.match((await hub.connect({ url: 'http://codes.example.com', setupKey: 'k' })).error, /https/);
  assert.match((await hub.connect({ url: 'codes.example.com' })).error, /setup key/);
  const result = await hub.connect({ url: 'codes.example.com', setupKey: 'k' });
  assert.equal(result.alreadySetUp, true);
});

test('a mailbox with a wrong password is not saved', async () => {
  const { hub, log } = setUp({}, { mail: { check: async () => 'Refused.' } });
  assert.deepEqual(await hub.addMailbox({ address: 'you@example.com', password: 'x' }), { ok: false, error: 'Refused.' });
  assert.equal(log.saved, null);
});

const LOCAL_BOX = { address: 'you@example.com', host: 'imap.example.com', password: 'x' };

test('without a relay this Mac reads the mailbox itself', async () => {
  const { hub, log, watchers } = setUp();
  assert.deepEqual(await hub.addMailbox(LOCAL_BOX), { ok: true });
  assert.ok(watchers.mail);
  assert.equal(log.saved.mailboxes.length, 1);
});

test('moving a mailbox to the relay forgets it here, and it can be removed there', async () => {
  const { hub, log, watchers } = setUp({ relay: RELAY, mailboxes: [LOCAL_BOX] });
  assert.ok(watchers.mail);
  assert.deepEqual(await hub.moveMailbox(LOCAL_BOX.address), { ok: true });
  assert.equal(watchers.mail, null);
  assert.deepEqual(log.saved.mailboxes, []);
  assert.deepEqual(hub.status().relayMailboxes, [{ id: 'box-1', address: LOCAL_BOX.address, status: 'on' }]);
  await hub.removeRelayMailbox('box-1');
  assert.deepEqual(hub.status().relayMailboxes, []);
});

test('a relay that cannot read email yet leaves the mailbox here and still lists devices', async () => {
  const old = async () => Promise.reject(Object.assign(new Error('unknown_endpoint'), { status: 404 }));
  const { hub, watchers } = setUp({ relay: RELAY, mailboxes: [LOCAL_BOX] }, { relay: { addMailbox: old, listMailboxes: old } });
  assert.match((await hub.moveMailbox(LOCAL_BOX.address)).error, /updates itself/);
  assert.ok(watchers.mail);
  assert.equal(hub.status().mailboxes.length, 1);
  await hub.refresh();
  assert.deepEqual(ids(hub), ['focus-mac-1']);
});

test("the mail server's refusal is shown as the relay passes it on", async () => {
  const addMailbox = async () => Promise.reject(Object.assign(new Error('mailbox_refused'), { status: 422, detail: 'Wrong password.' }));
  const { hub } = setUp({ relay: RELAY }, { relay: { addMailbox } });
  assert.deepEqual(await hub.addMailbox(LOCAL_BOX), { ok: false, error: 'Wrong password.' });
});

test('a mail server name the relay cannot use is explained', async () => {
  const addMailbox = async () => Promise.reject(Object.assign(new Error('invalid_mailbox'), { status: 400 }));
  const { hub } = setUp({ relay: RELAY }, { relay: { addMailbox } });
  assert.match((await hub.addMailbox({ ...LOCAL_BOX, host: 'https://imap.example.com' })).error, /mail server name/);
});

test('a test code shows without a relay too', async () => {
  const { hub, log } = setUp();
  assert.deepEqual(await hub.sendTest('123456'), { ok: true });
  assert.deepEqual(log.news, ['123456']);
});

test('options are limited to the known ones', () => {
  const { hub } = setUp();
  assert.equal(hub.status().autoCopy, false);
  hub.setOption('autoCopy', true);
  hub.setOption('relay', true);
  assert.equal(hub.status().autoCopy, true);
  assert.equal(hub.status().relay, null);
});
