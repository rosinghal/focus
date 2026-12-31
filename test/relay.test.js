const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const { randomUUID } = require('node:crypto');
const { once } = require('node:events');
const relay = require('../src/relay');

const SETUP_KEY = 'setup-key';

// A small stand-in for the otp-share relay that follows its API document.
const startRelay = async (t) => {
  const db = { tokens: [{ token: SETUP_KEY }], devices: [], otps: [], keybundle: null, waiters: [], seq: 0 };
  const server = http.createServer(async (req, res) => {
    const reply = (status, data) => res.writeHead(status, { 'Content-Type': 'application/json' }).end(JSON.stringify(data));
    const raw = (await req.toArray()).join('');
    const body = raw ? JSON.parse(raw) : null;
    const { pathname, searchParams } = new URL(req.url, 'http://relay');
    const route = `${req.method} ${pathname.replace('/api/v1', '')}`;
    if (route === 'POST /ingest') {
      const device = db.devices.find(({ id }) => id === req.headers['x-device-id']);
      const expected =
        device &&
        relay.signature(device.secret, {
          path: pathname,
          timestamp: req.headers['x-timestamp'],
          nonce: req.headers['x-nonce'],
          body: raw,
        });
      if (!device || expected !== req.headers['x-signature']) return reply(401, { error: 'unauthorized' });
      device.last_seen_at = 5;
      db.otps.push({ seq: ++db.seq, ciphertext: body.ciphertext, device_id: device.id });
      db.waiters.splice(0).forEach((wake) => wake());
      return reply(201, { id: 'x' });
    }
    const token = db.tokens.find((entry) => req.headers.authorization === `Bearer ${entry.token}`);
    if (!token) return reply(401, { error: 'invalid_token' });
    token.last_used_at = 7;
    if (route === 'GET /keybundle') return db.keybundle ? reply(200, db.keybundle) : reply(404, { error: 'not_provisioned' });
    if (route === 'PUT /keybundle') return reply(200, (db.keybundle = body));
    if (route === 'POST /tokens') {
      const created = { id: randomUUID(), token: `otps_${randomUUID()}`, ...body };
      db.tokens.push(created);
      return reply(201, created);
    }
    if (route === 'POST /devices') {
      const created = { ...body, secret: randomUUID().replaceAll('-', '') };
      db.devices.push(created);
      return reply(201, created);
    }
    if (route === 'GET /tokens') return reply(200, { tokens: db.tokens });
    if (route === 'GET /devices') return reply(200, { devices: db.devices });
    if (req.method === 'DELETE') {
      if (db.refuse?.(pathname)) return reply(503, { error: 'unavailable' });
      const [, list, id] = pathname.replace('/api/v1', '').split('/');
      db[list] = db[list].filter((entry) => entry.id !== id);
      return reply(200, { revoked: id });
    }
    if (route === 'GET /otps') return reply(200, { otps: [...db.otps].reverse(), latest_seq: db.seq });
    if (route === 'GET /otps/wait') {
      if (db.seq <= Number(searchParams.get('after_seq'))) await new Promise((resolve) => db.waiters.push(resolve));
      return reply(200, { otp: null, after_seq: db.seq });
    }
    return reply(404, { error: 'unknown_endpoint' });
  });
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  t.after(() => server.closeAllConnections() ?? server.close());
  return { db, url: `http://127.0.0.1:${server.address().port}` };
};

const waitFor = async (check) => {
  for (let i = 0; i < 200; i += 1) {
    if (check()) return;
    await new Promise((resolve) => setTimeout(resolve, 10));
  }
  assert.fail('timed out');
};

test('parseUrl wants HTTPS except on this machine', () => {
  assert.equal(relay.parseUrl('codes.example.com/'), 'https://codes.example.com');
  assert.equal(relay.parseUrl(' https://example.com/otp/ '), 'https://example.com/otp');
  assert.equal(relay.parseUrl('http://127.0.0.1:3000'), 'http://127.0.0.1:3000');
  for (const bad of ['http://codes.example.com', 'http://localhost.example.com', 'https://a:b@example.com', 'codes', '', null]) {
    assert.equal(relay.parseUrl(bad), null, String(bad));
  }
});

test('signature matches a value worked out independently', () => {
  // printf 'v1\nPOST\n/api/v1/ingest\n1786086775\n00112233445566778899aabbccddeeff\n<sha256 of {}>' | openssl dgst -sha256 -hmac test-secret
  assert.equal(
    relay.signature('test-secret', {
      path: '/api/v1/ingest',
      timestamp: 1786086775,
      nonce: '00112233445566778899aabbccddeeff',
      body: '{}',
    }),
    '6cad8ead4b402c5434feb2e26bcf3e0ceb9fd74371790e5514f87026a5e51dda',
  );
});

test('a sealed code opens only with its own key', async () => {
  const keys = await relay.newKeys();
  const sealed = await relay.seal(keys.publicKey, { code: '482913' });
  assert.equal(sealed.includes('482913'), false);
  assert.deepEqual(await relay.open(keys, sealed), { code: '482913' });
  const other = await relay.newKeys();
  await assert.rejects(relay.open(other, sealed));
});

test('the wrapped private key needs the passphrase, however it is typed', async () => {
  const { privateKey } = await relay.newKeys();
  const passphrase = relay.newPassphrase();
  assert.match(passphrase, /^([0-9A-HJKMNP-TV-Z]{4}-){3}[0-9A-HJKMNP-TV-Z]{4}$/);
  const wrapped = await relay.wrapPrivateKey(privateKey, passphrase);
  assert.equal(await relay.unwrapPrivateKey(wrapped, passphrase.toLowerCase().replaceAll('-', ' ')), privateKey);
  await assert.rejects(relay.unwrapPrivateKey(wrapped, 'WRONG'));
});

test('codes travel from the phone to the Mac, and one arriving later wakes it', async (t) => {
  const { db, url } = await startRelay(t);
  const mac = await relay.connect({ url, setupKey: SETUP_KEY });
  assert.notEqual(mac.token, SETUP_KEY);
  const { id, text } = await relay.invite(mac, 'android', 'Priya');
  const phone = JSON.parse(Buffer.from(text, 'base64url'));
  const at = Math.floor(Date.now() / 1000) * 1000;
  const entry = { code: '482913', source: 'android', from: 'GitHub', at };
  const sender = { url, publicKey: phone.public_key, device: { id: phone.device_id, secret: phone.device_secret } };

  const received = [];
  const statuses = [];
  const listener = relay.listen(mac, {
    onEntry: (code, deviceId) => received.push([code, deviceId]),
    onStatus: (status) => statuses.push(status),
  });
  t.after(listener.stop);
  await waitFor(() => db.waiters.length);
  await relay.send(sender, entry);
  await waitFor(() => received.length === 1);
  assert.deepEqual(received, [[entry, id]]);
  await waitFor(() => db.waiters.length);
  await Promise.all([relay.send(sender, { ...entry, code: '1111' }), relay.send(sender, { ...entry, code: '2222' })]);
  await waitFor(() => received.length === 3);
  assert.equal(statuses[0], 'connected');
  assert.deepEqual((await relay.listDevices(mac))[1], { id, kind: 'android', name: 'Priya', lastAt: 5000, seen: true });
});

test('removing a phone cuts off both its keys', async (t) => {
  const { db, url } = await startRelay(t);
  const mac = await relay.connect({ url, setupKey: SETUP_KEY });
  const { id } = await relay.invite(mac, 'android');
  assert.equal(db.devices.length, 2);
  await relay.removeDevice(mac, id);
  assert.equal(db.devices.length, 1);
  assert.equal(db.tokens.length, 2);
});

test('a device that kept its token is still listed and can be removed again', async (t) => {
  const { db, url } = await startRelay(t);
  const mac = await relay.connect({ url, setupKey: SETUP_KEY });
  const { id } = await relay.invite(mac, 'mac');
  db.devices = db.devices.filter((device) => device.id !== id);
  assert.deepEqual((await relay.listDevices(mac)).map((device) => [device.id, device.halfRemoved ?? false]), [[mac.device.id, false], [id, true]]);
  await relay.removeDevice(mac, id);
  assert.equal(db.tokens.length, 2);
});

test('an iPhone gets an address and a key for Shortcuts', async (t) => {
  const { url } = await startRelay(t);
  const mac = await relay.connect({ url, setupKey: SETUP_KEY });
  const { id, address, key } = await relay.pairIphone(mac);
  assert.equal(address, `${url}/api/v1/ingest/text`);
  assert.match(key, new RegExp(`^Bearer ${id}:\\w+$`));
});

test("another person's Mac joins with an invite that then stops working", async (t) => {
  const { url } = await startRelay(t);
  const mac = await relay.connect({ url, setupKey: SETUP_KEY });
  const { text } = await relay.invite(mac, 'mac', '  Priya ');
  const theirs = await relay.join(` ${text}\n`);
  assert.equal(theirs.privateKey, mac.privateKey);
  assert.equal(theirs.passphrase, mac.passphrase);
  const listed = await relay.listDevices(mac);
  assert.deepEqual(listed.map(({ id, kind, name }) => [id, kind, name]), [
    [mac.device.id, 'mac', ''],
    [theirs.device.id, 'mac', 'Priya'],
  ]);
  await assert.rejects(relay.join(text), ({ status }) => status === 401);
  await relay.removeDevice(theirs, theirs.device.id);
  await assert.rejects(relay.listDevices(theirs), ({ status }) => status === 401);
});

test('a join that is cut off while the invite is taken back can be tried again', async (t) => {
  const { db, url } = await startRelay(t);
  const mac = await relay.connect({ url, setupKey: SETUP_KEY });
  const { id, text } = await relay.invite(mac, 'mac');
  for (const list of ['tokens', 'devices']) {
    db.refuse = (path) => path.includes(`/${list}/`);
    await assert.rejects(relay.join(text), ({ status }) => status === 503);
  }
  db.refuse = null;
  await relay.join(text);
  assert.equal((await relay.listDevices(mac)).some((device) => device.id === id), false);
  await assert.rejects(relay.join(text), ({ status }) => status === 401);
});

test("a phone's code is not a Mac invite", async (t) => {
  const { url } = await startRelay(t);
  const mac = await relay.connect({ url, setupKey: SETUP_KEY });
  await assert.rejects(relay.join((await relay.invite(mac, 'android')).text), /bad-invite/);
  await assert.rejects(relay.join('hello'), /bad-invite/);
});

test('a relay that swaps in its own public key is refused', async (t) => {
  const { db, url } = await startRelay(t);
  const { passphrase } = await relay.connect({ url, setupKey: SETUP_KEY });
  const devices = db.devices.length;
  db.keybundle.public_key = (await relay.newKeys()).publicKey;
  await assert.rejects(relay.connect({ url, setupKey: SETUP_KEY, passphrase }), /wrong-key/);
  assert.equal(db.devices.length, devices);
});

test('a relay that is already set up asks for its passphrase', async (t) => {
  const { url } = await startRelay(t);
  const first = await relay.connect({ url, setupKey: SETUP_KEY });
  await assert.rejects(relay.connect({ url, setupKey: SETUP_KEY }), /already-set-up/);
  await assert.rejects(relay.connect({ url, setupKey: SETUP_KEY, passphrase: 'WRONG' }), /wrong-passphrase/);
  const again = await relay.connect({ url, setupKey: SETUP_KEY, passphrase: first.passphrase });
  assert.equal(again.privateKey, first.privateKey);
  const fresh = await relay.connect({ url, setupKey: SETUP_KEY, replace: true });
  assert.notEqual(fresh.privateKey, first.privateKey);
});

test('a wrong setup key is refused', async (t) => {
  const { url } = await startRelay(t);
  await assert.rejects(relay.connect({ url, setupKey: 'nope' }), (error) => error.status === 401);
});

test('listen says when the relay turns this Mac away', async (t) => {
  const { url } = await startRelay(t);
  const statuses = [];
  const listener = relay.listen({ url, token: 'revoked' }, { onEntry: () => {}, onStatus: (status) => statuses.push(status) });
  t.after(listener.stop);
  await waitFor(() => statuses.length);
  assert.deepEqual(statuses, ['rejected']);
});
