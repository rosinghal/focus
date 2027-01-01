'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const sodium = require('../../node_modules/libsodium-wrappers-sumo');

const { createApp } = require('../index');
const { build } = require('../lib/config');
const { OUTPUT, fingerprint } = require('../bundle-mail');
const vendored = require('../lib/vendor/mail');

const ACCOUNT = { address: 'you@example.com', host: 'imap.example.com', password: 'mail-secret' };

const fakeMail = (check = async () => null) => {
  const open = new Map();
  return {
    ...vendored,
    check,
    open,
    watch: (account, handlers) => {
      open.set(account.address, handlers);
      return { stop: () => open.get(account.address) === handlers && open.delete(account.address) };
    },
  };
};

const startRelay = async (mail, dataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'focus-mailboxes-')), mailboxKey = '') => {
  await sodium.ready;
  const app = createApp({ ...build(), dataDir, mailboxKey, logLevel: 'silent', bootstrapAdminToken: 'setup-key' }, { mail });
  await new Promise((resolve) => app.server.listen(0, '127.0.0.1', resolve));
  const call = async (method, route, body, token = 'setup-key') => {
    const response = await fetch(`http://127.0.0.1:${app.server.address().port}/api/v1${route}`, {
      method,
      headers: { Authorization: `Bearer ${token}` },
      body: body && JSON.stringify(body),
    });
    return { status: response.status, data: await response.json() };
  };
  const setKeys = async () => {
    const keys = sodium.crypto_box_keypair();
    const wrapped = { salt: 's', nonce: 'n', ciphertext: 'c', opslimit: 1, memlimit: 1, alg: 1 };
    await call('PUT', '/keybundle', { public_key: Buffer.from(keys.publicKey).toString('base64'), wrapped_private_key: wrapped });
    return keys;
  };
  return { app, call, setKeys, dataDir };
};

const setUp = async (t, mail = fakeMail()) => {
  const relay = await startRelay(mail);
  t.after(async () => {
    await relay.app.close();
    fs.rmSync(relay.dataDir, { recursive: true, force: true });
  });
  return { ...relay, mail };
};

const email = (text, at = Date.now()) => ({ source: 'email', sender: 'GitHub <noreply@github.com>', text, at });

test('the bundled mail code matches the Mac app (if not, run: npm run bundle:mail)', () => {
  assert.ok(fs.readFileSync(OUTPUT, 'utf8').split('\n')[0].endsWith(fingerprint()));
});

test('a code in an email is sealed for the readers, without the email', async (t) => {
  const { call, setKeys, mail } = await setUp(t);
  const keys = await setKeys();
  assert.equal((await call('POST', '/mailboxes', ACCOUNT)).status, 201);
  const { onMessage } = mail.open.get(ACCOUNT.address);
  onMessage(email('Your verification code is 482913'));
  onMessage(email('Your verification code is 111222', Date.now() - 11 * 60 * 1000));
  onMessage(email('Lunch on 12 March 2026?'));
  onMessage(email('Focus: someone wants to unlock. Your verification code is 333444'));
  const { otps } = (await call('GET', '/otps')).data;
  assert.equal(otps.length, 1);
  const opened = sodium.crypto_box_seal_open(Buffer.from(otps[0].ciphertext, 'base64'), keys.publicKey, keys.privateKey);
  const { received_at: receivedAt, ...payload } = JSON.parse(Buffer.from(opened).toString());
  assert.deepEqual(payload, { code: '482913', sender: 'GitHub', source: 'email' });
  assert.ok(Math.abs(receivedAt - Date.now() / 1000) < 5);
});

test('passwords are never listed or logged, and readers see mailboxes but only admins change them', async (t) => {
  const { call, setKeys, mail } = await setUp(t);
  await setKeys();
  await call('POST', '/mailboxes', ACCOUNT);
  mail.open.get(ACCOUNT.address).onStatus('on');
  const listed = (await call('GET', '/mailboxes')).data.mailboxes;
  assert.deepEqual(listed, [{ id: listed[0].id, address: ACCOUNT.address, status: 'on' }]);
  assert.doesNotMatch(JSON.stringify((await call('GET', '/audit')).data), /mail-secret|you@example/);
  const { token } = (await call('POST', '/tokens', { label: 'phone', scopes: ['read'] })).data;
  assert.deepEqual((await call('GET', '/mailboxes', null, token)).data.mailboxes, listed);
  assert.equal((await call('GET', '/mailboxes', null, 'unknown')).status, 401);
  for (const [method, route, body] of [['POST', '/mailboxes', ACCOUNT], ['DELETE', `/mailboxes/${listed[0].id}`]]) {
    assert.equal((await call(method, route, body, token)).status, 403);
  }
});

test('a mailbox is kept over a restart, replaced by address and gone once removed', async (t) => {
  const first = await startRelay(fakeMail());
  await first.setKeys();
  await first.call('POST', '/mailboxes', ACCOUNT);
  await first.call('POST', '/mailboxes', { ...ACCOUNT, password: 'new' });
  await first.app.close();
  const file = path.join(first.dataDir, 'mailboxes.json');
  assert.equal(fs.statSync(file).mode & 0o777, 0o600);
  assert.deepEqual(JSON.parse(fs.readFileSync(file, 'utf8')).map(({ password }) => password), ['new']);

  const mail = fakeMail();
  const { app, call, dataDir } = await startRelay(mail, first.dataDir);
  t.after(async () => {
    await app.close();
    fs.rmSync(dataDir, { recursive: true, force: true });
  });
  assert.equal(mail.open.size, 1);
  const [{ id }] = (await call('GET', '/mailboxes')).data.mailboxes;
  assert.equal((await call('DELETE', `/mailboxes/${id}`)).status, 200);
  assert.equal(mail.open.size, 0);
  assert.deepEqual(JSON.parse(fs.readFileSync(file, 'utf8')), []);
});

test('a refused mailbox is not kept, and the reason is passed on', async (t) => {
  const { call, setKeys } = await setUp(t, fakeMail(async () => 'Wrong password.'));
  await setKeys();
  assert.deepEqual(await call('POST', '/mailboxes', ACCOUNT), {
    status: 422,
    data: { error: 'mailbox_refused', detail: 'Wrong password.' },
  });
  assert.equal((await call('POST', '/mailboxes', { ...ACCOUNT, host: 'bad host/' })).status, 400);
  assert.deepEqual((await call('GET', '/mailboxes')).data.mailboxes, []);
});

test('starting the relay over forgets its mailboxes', async (t) => {
  const { call, setKeys, mail } = await setUp(t);
  await setKeys();
  await call('POST', '/mailboxes', ACCOUNT);
  await setKeys();
  assert.equal(mail.open.size, 0);
  assert.deepEqual((await call('GET', '/mailboxes')).data.mailboxes, []);
});

test('with a key, passwords are encrypted on disk, old ones too, and open only with that key and server', async (t) => {
  const dataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'focus-mailboxes-'));
  const file = path.join(dataDir, 'mailboxes.json');
  t.after(() => fs.rmSync(dataDir, { recursive: true, force: true }));
  const passwordsWith = async (key, work) => {
    const seen = [];
    const mail = fakeMail();
    const watch = mail.watch;
    mail.watch = (account, handlers) => (seen.push(account.password), watch(account, handlers));
    const relay = await startRelay(mail, dataDir, key);
    await work?.(relay);
    const { mailboxes } = (await relay.call('GET', '/mailboxes')).data;
    await relay.app.close();
    return { seen, statuses: mailboxes.map(({ status }) => status) };
  };
  const saved = () => fs.readFileSync(file, 'utf8');

  await passwordsWith('', async ({ setKeys, call }) => {
    await setKeys();
    await call('POST', '/mailboxes', ACCOUNT);
  });
  assert.match(saved(), /mail-secret/);
  assert.deepEqual((await passwordsWith('key')).seen, ['mail-secret']);
  assert.doesNotMatch(saved(), /mail-secret/);

  await passwordsWith('key', ({ call }) => call('POST', '/mailboxes', { ...ACCOUNT, address: 'two@example.com', password: 'other-secret' }));
  assert.doesNotMatch(saved(), /other-secret/);
  assert.deepEqual((await passwordsWith('key')).seen, ['mail-secret', 'other-secret']);

  for (const key of ['', 'wrong']) assert.deepEqual(await passwordsWith(key), { seen: [], statuses: ['rejected', 'rejected'] });
  fs.writeFileSync(file, saved().replaceAll('imap.example.com', 'imap.evil.example'));
  assert.deepEqual((await passwordsWith('key')).seen, []);
});

test('the Mac app renames a device without changing its keys', async (t) => {
  const { app } = await setUp(t);
  const client = require('../../src/relay');
  const mac = await client.connect({ url: `http://127.0.0.1:${app.server.address().port}`, setupKey: 'setup-key' });
  const phone = await client.invite(mac, 'android', 'Priya');
  const nameOf = async (id) => (await client.listDevices(mac)).find((device) => device.id === id)?.name;
  await client.renameDevice(mac, { id: phone.id, kind: 'android' }, '  Pixel   9 ');
  assert.equal(await nameOf(phone.id), 'Pixel 9');
  await client.renameDevice(mac, { id: phone.id, kind: 'android' }, '');
  assert.equal(await nameOf(phone.id), '');
  await client.renameDevice(mac, { id: mac.device.id, kind: 'mac' }, 'Desk');
  await client.send(mac, { code: '482913', source: 'mac', from: 'Test', at: Date.now() });
  assert.equal(await nameOf(mac.device.id), 'Desk');
  const reader = { ...mac, token: JSON.parse(Buffer.from(phone.text, 'base64url')).token };
  await assert.rejects(client.renameDevice(reader, { id: mac.device.id, kind: 'mac' }, 'x'), { status: 403 });
  await client.removeDevice(mac, phone.id);
  await assert.rejects(client.renameDevice(mac, { id: phone.id, kind: 'android' }, 'x'), { message: 'not_found' });
});
