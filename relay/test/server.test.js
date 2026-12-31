'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const { createApp } = require('../index');
const { build } = require('../lib/config');
const { sign } = require('../lib/auth');
const { Store } = require('../lib/store');
const { clientIp, limitKey } = require('../lib/http');

// --------------------------------------------------------------------- harness

function tempDir() {
  return fs.mkdtempSync(path.join(os.tmpdir(), 'otp-share-test-'));
}

async function startApp(overrides = {}) {
  const config = {
    ...build(),
    dataDir: tempDir(),
    logLevel: 'silent',
    bootstrapAdminToken: 'boot_admin_token_for_tests',
    ...overrides,
  };
  const app = createApp(config);
  await new Promise((resolve) => app.server.listen(0, '127.0.0.1', resolve));
  app.base = `http://127.0.0.1:${app.server.address().port}`;
  return app;
}

async function stopApp(app) {
  await app.close();
  fs.rmSync(app.config.dataDir, { recursive: true, force: true });
}

/** Issue a device-signed ingest request the way the Android client does. */
function signedIngest(app, { deviceId, secret, ciphertext, tsOffset = 0, nonce, mutateBody }) {
  const bodyObj = { ciphertext };
  let body = Buffer.from(JSON.stringify(bodyObj));
  const timestamp = Math.floor(Date.now() / 1000) + tsOffset;
  const useNonce = nonce || crypto.randomBytes(16).toString('hex');

  const signature = sign({
    secret,
    method: 'POST',
    path: '/api/v1/ingest',
    timestamp,
    nonce: useNonce,
    body,
  });

  // Tamper after signing, to prove the body hash is actually bound in.
  if (mutateBody) body = Buffer.from(JSON.stringify(mutateBody));

  return fetch(`${app.base}/api/v1/ingest`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'X-Device-Id': deviceId,
      'X-Timestamp': String(timestamp),
      'X-Nonce': useNonce,
      'X-Signature': signature,
    },
    body,
  });
}

function admin(app) {
  return { Authorization: `Bearer ${app.config.bootstrapAdminToken}` };
}

async function makeDevice(app, id = 'pixel-test') {
  const res = await fetch(`${app.base}/api/v1/devices`, {
    method: 'POST',
    headers: { ...admin(app), 'Content-Type': 'application/json' },
    body: JSON.stringify({ id, label: 'Test Pixel' }),
  });
  assert.equal(res.status, 201);
  return res.json();
}

async function makeToken(app, scopes = ['read']) {
  const res = await fetch(`${app.base}/api/v1/tokens`, {
    method: 'POST',
    headers: { ...admin(app), 'Content-Type': 'application/json' },
    body: JSON.stringify({ label: `test-${scopes.join('-')}`, scopes }),
  });
  assert.equal(res.status, 201);
  return res.json();
}

const CIPHERTEXT = Buffer.from('pretend sealed box bytes').toString('base64');

// ----------------------------------------------------------------------- store

test('store: expired OTPs are swept and never listed', () => {
  const dir = tempDir();
  const store = new Store(dir);

  store.addOtp({ ciphertext: 'aaa', deviceId: 'd1', ttlSeconds: 600 });
  const stale = store.addOtp({ ciphertext: 'bbb', deviceId: 'd1', ttlSeconds: 600 });
  // Force one record into the past.
  stale.expires_at = Math.floor(Date.now() / 1000) - 1;

  assert.equal(store.listOtps().length, 1, 'expired record must not be listed');
  assert.equal(store.sweep(), 1, 'sweep removes exactly the expired record');
  assert.equal(store.otps.data.length, 1, 'expired record is hard-deleted from disk state');

  store.closeSync();
  fs.rmSync(dir, { recursive: true, force: true });
});

test('store: tokens are persisted only as hashes', () => {
  const dir = tempDir();
  const store = new Store(dir);
  const { record, secret } = store.addToken({ label: 'reader', scopes: ['read'] });

  store.tokens.saveNow();
  const onDisk = fs.readFileSync(path.join(dir, 'tokens.json'), 'utf8');
  assert.ok(!onDisk.includes(secret), 'plaintext token must never touch disk');
  assert.ok(onDisk.includes(record.hash), 'hash is what gets stored');
  assert.equal(store.findToken(secret).id, record.id, 'lookup by plaintext still works');
  assert.equal(store.findToken('otps_wrong'), null);

  // Listing tokens must not hand back the hash either.
  assert.ok(store.listTokens().every((t) => t.hash === undefined));

  fs.rmSync(dir, { recursive: true, force: true });
});

test('store: a corrupt state file stops every start rather than being silently reset', () => {
  const dir = tempDir();
  fs.writeFileSync(path.join(dir, 'tokens.json'), '{ this is not json');
  assert.throws(() => new Store(dir), /Corrupt store/);
  assert.throws(() => new Store(dir), /Corrupt store/, 'a restart must not come up empty');
  assert.equal(fs.readFileSync(path.join(dir, 'tokens.json'), 'utf8'), '{ this is not json');
  fs.rmSync(dir, { recursive: true, force: true });
});

test('store: a nonce can only be consumed once', () => {
  const dir = tempDir();
  const store = new Store(dir);
  assert.equal(store.consumeNonce('abc', 300), true);
  assert.equal(store.consumeNonce('abc', 300), false, 'replay must be rejected');
  fs.rmSync(dir, { recursive: true, force: true });
});

test('store: codes that arrive between two polls are handed out one by one', async () => {
  const dir = tempDir();
  const store = new Store(dir);
  for (const ciphertext of ['aaa', 'bbb']) store.addOtp({ ciphertext, deviceId: 'd1', ttlSeconds: 600 });

  const first = await store.waitForOtp({ afterSeq: 0, timeoutMs: 1 });
  const second = await store.waitForOtp({ afterSeq: first.seq, timeoutMs: 1 });
  assert.deepEqual([first.ciphertext, second.ciphertext], ['aaa', 'bbb']);
  store.closeSync();
  fs.rmSync(dir, { recursive: true, force: true });
});

// ----------------------------------------------------------------------- config

test('config: reads .env.local, which is where the InstaPods CLI writes', (t) => {
  // Regression: reading only .env made every `instapods env set` silently
  // ineffective on the pod -- DATA_DIR ignored, bootstrap token absent, so
  // provisioning failed with 401 against a pod that looked healthy.
  const appDir = tempDir();
  const envPath = path.join(appDir, '.env');
  const localPath = path.join(appDir, '.env.local');
  t.after(() => fs.rmSync(appDir, { recursive: true, force: true }));

  fs.writeFileSync(envPath, 'OTP_TTL_SECONDS=111\nRATE_READ_PER_HOUR=222\n');
  fs.writeFileSync(localPath, 'OTP_TTL_SECONDS=333\n');

  // process.env would otherwise mask what we are asserting about the files.
  const saved = { ...process.env };
  delete process.env.OTP_TTL_SECONDS;
  delete process.env.RATE_READ_PER_HOUR;

  try {
    const config = build(appDir);
    assert.equal(config.otpTtlSeconds, 333, '.env.local must win over .env');
    assert.equal(config.rateLimits.readPerHour, 222, '.env is still read for keys .env.local omits');
  } finally {
    process.env = saved;
  }
});

test('config: a real environment variable beats both files', (t) => {
  const appDir = tempDir();
  const localPath = path.join(appDir, '.env.local');
  t.after(() => {
    fs.rmSync(appDir, { recursive: true, force: true });
    delete process.env.OTP_TTL_SECONDS;
  });

  fs.writeFileSync(localPath, 'OTP_TTL_SECONDS=333\n');
  process.env.OTP_TTL_SECONDS = '444';
  assert.equal(build(appDir).otpTtlSeconds, 444);
});

// ------------------------------------------------------------------ client ip

test('http: the client address is the one our proxy added, not one the client sent', () => {
  const req = { headers: { 'x-forwarded-for': '1.2.3.4, 203.0.113.7' }, socket: { remoteAddress: '127.0.0.1' } };
  assert.equal(clientIp(req, true), '203.0.113.7');
  assert.equal(clientIp(req, false), '127.0.0.1');
});

test('http: one IPv6 network counts as one address for the limits', () => {
  const key = '2001:db8:1:2::/64';
  for (const ip of ['2001:db8:1:2::1', '2001:db8:1:2:aaaa:bbbb:cccc:dddd', '2001:0db8:0001:0002::ffff', '2001:db8:1:2::1.2.3.4']) {
    assert.equal(limitKey(ip), key);
  }
  assert.notEqual(limitKey('2001:db8:1:3::1'), key);
  assert.equal(limitKey('::1'), '0:0:0:0::/64');
  assert.equal(limitKey('203.0.113.7'), '203.0.113.7');
  assert.equal(limitKey('::ffff:203.0.113.7'), '203.0.113.7');
  assert.equal(limitKey('unknown'), 'unknown');
});

// ------------------------------------------------------------------ ingest auth

test('ingest: a correctly signed payload is stored', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));

  const device = await makeDevice(app);
  const res = await signedIngest(app, {
    deviceId: device.id,
    secret: device.secret,
    ciphertext: CIPHERTEXT,
  });

  assert.equal(res.status, 201);
  const body = await res.json();
  assert.ok(body.id);
  assert.ok(body.expires_at > body.created_at);
});

test('ingest: rejects a bad signature, an unknown device, and a tampered body', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));
  const device = await makeDevice(app);

  const wrongSecret = await signedIngest(app, {
    deviceId: device.id,
    secret: Buffer.from('not-the-real-secret').toString('base64'),
    ciphertext: CIPHERTEXT,
  });
  assert.equal(wrongSecret.status, 401);

  const unknownDevice = await signedIngest(app, {
    deviceId: 'never-registered',
    secret: device.secret,
    ciphertext: CIPHERTEXT,
  });
  assert.equal(unknownDevice.status, 401);
  assert.equal((await unknownDevice.json()).error, 'unauthorized',
    'unknown device and bad signature must be indistinguishable');

  // Signature computed over the honest body, then the body swapped underneath.
  const tampered = await signedIngest(app, {
    deviceId: device.id,
    secret: device.secret,
    ciphertext: CIPHERTEXT,
    mutateBody: { ciphertext: Buffer.from('attacker chosen').toString('base64') },
  });
  assert.equal(tampered.status, 401, 'body hash must be bound into the signature');
});

test('ingest: rejects stale timestamps and replayed nonces', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));
  const device = await makeDevice(app);

  const stale = await signedIngest(app, {
    deviceId: device.id,
    secret: device.secret,
    ciphertext: CIPHERTEXT,
    tsOffset: -3600,
  });
  assert.equal(stale.status, 401);
  assert.equal((await stale.json()).error, 'clock_skew');

  const nonce = crypto.randomBytes(16).toString('hex');
  const first = await signedIngest(app, { deviceId: device.id, secret: device.secret, ciphertext: CIPHERTEXT, nonce });
  assert.equal(first.status, 201);

  // Byte-identical replay of a request that was valid a moment ago.
  const replay = await signedIngest(app, { deviceId: device.id, secret: device.secret, ciphertext: CIPHERTEXT, nonce });
  assert.equal(replay.status, 409);
  assert.equal((await replay.json()).error, 'replayed_nonce');
});

test('ingest: a revoked device can no longer post', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));
  const device = await makeDevice(app);

  const revoke = await fetch(`${app.base}/api/v1/devices/${device.id}`, { method: 'DELETE', headers: admin(app) });
  assert.equal(revoke.status, 200);

  const res = await signedIngest(app, { deviceId: device.id, secret: device.secret, ciphertext: CIPHERTEXT });
  assert.equal(res.status, 401, 'revocation must take effect immediately');
});

test('ingest: malformed and oversized ciphertext is refused', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));
  const device = await makeDevice(app);

  const notBase64 = await signedIngest(app, {
    deviceId: device.id, secret: device.secret, ciphertext: 'not base64!!! @@@',
  });
  assert.equal(notBase64.status, 400);

  const huge = await signedIngest(app, {
    deviceId: device.id, secret: device.secret, ciphertext: 'A'.repeat(9000),
  });
  assert.equal(huge.status, 400);
});

// ------------------------------------------------------------------ reader auth

test('reads: require a token, and honour scopes', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));

  const anonymous = await fetch(`${app.base}/api/v1/otps`);
  assert.equal(anonymous.status, 401);

  const bogus = await fetch(`${app.base}/api/v1/otps`, { headers: { Authorization: 'Bearer otps_nope' } });
  assert.equal(bogus.status, 401);

  const reader = await makeToken(app, ['read']);
  const ok = await fetch(`${app.base}/api/v1/otps`, { headers: { Authorization: `Bearer ${reader.token}` } });
  assert.equal(ok.status, 200);

  // A read-scoped token must not reach admin surfaces.
  const escalate = await fetch(`${app.base}/api/v1/tokens`, { headers: { Authorization: `Bearer ${reader.token}` } });
  assert.equal(escalate.status, 403);
  assert.equal((await escalate.json()).error, 'insufficient_scope');
});

test('reads: a revoked token stops working', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));

  const reader = await makeToken(app, ['read']);
  const revoke = await fetch(`${app.base}/api/v1/tokens/${reader.id}`, { method: 'DELETE', headers: admin(app) });
  assert.equal(revoke.status, 200);

  const res = await fetch(`${app.base}/api/v1/otps`, { headers: { Authorization: `Bearer ${reader.token}` } });
  assert.equal(res.status, 401);
});

test('reads: latest returns the newest record and can burn it', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));

  const device = await makeDevice(app);
  const reader = await makeToken(app, ['read']);
  const auth = { Authorization: `Bearer ${reader.token}` };

  const empty = await fetch(`${app.base}/api/v1/otps/latest`, { headers: auth });
  assert.equal(empty.status, 404);

  await signedIngest(app, { deviceId: device.id, secret: device.secret, ciphertext: CIPHERTEXT });

  const got = await fetch(`${app.base}/api/v1/otps/latest?burn=1`, { headers: auth });
  assert.equal(got.status, 200);
  assert.equal((await got.json()).otp.ciphertext, CIPHERTEXT);

  const afterBurn = await fetch(`${app.base}/api/v1/otps/latest`, { headers: auth });
  assert.equal(afterBurn.status, 404, 'burn=1 must delete the record');
});

test('reads: the relay stores ciphertext verbatim and adds no plaintext metadata', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));

  const device = await makeDevice(app);
  const reader = await makeToken(app, ['read']);
  await signedIngest(app, { deviceId: device.id, secret: device.secret, ciphertext: CIPHERTEXT });

  const res = await fetch(`${app.base}/api/v1/otps`, { headers: { Authorization: `Bearer ${reader.token}` } });
  const { otps } = await res.json();
  assert.equal(otps[0].ciphertext, CIPHERTEXT, 'ciphertext round-trips untouched');
  assert.deepEqual(
    Object.keys(otps[0]).sort(),
    ['ciphertext', 'created_at', 'device_id', 'expires_at', 'id', 'seq'],
    'no sender/code fields may leak alongside the ciphertext',
  );

  // And nothing resembling a plaintext code is on disk. Writes are debounced,
  // so force the flush rather than racing it.
  app.store.otps.saveNow();
  const onDisk = fs.readFileSync(path.join(app.config.dataDir, 'otps.json'), 'utf8');
  assert.ok(!onDisk.includes('483920'));
});

// ------------------------------------------------------------------- long poll

test('wait: blocks until an OTP arrives, then returns it', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));

  const device = await makeDevice(app);
  const reader = await makeToken(app, ['read']);

  const started = Date.now();
  const waiting = fetch(`${app.base}/api/v1/otps/wait?timeout=10`, {
    headers: { Authorization: `Bearer ${reader.token}` },
  });

  // Land an OTP a beat later, simulating the SMS arriving mid-wait.
  setTimeout(() => {
    signedIngest(app, { deviceId: device.id, secret: device.secret, ciphertext: CIPHERTEXT });
  }, 150);

  const res = await waiting;
  const elapsed = Date.now() - started;

  assert.equal(res.status, 200);
  assert.equal((await res.json()).otp.ciphertext, CIPHERTEXT);
  assert.ok(elapsed < 5000, `should return as soon as the OTP lands, took ${elapsed}ms`);
});

test('wait: returns a null otp and a resumable cursor on timeout', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));

  const reader = await makeToken(app, ['read']);
  const res = await fetch(`${app.base}/api/v1/otps/wait?timeout=1`, {
    headers: { Authorization: `Bearer ${reader.token}` },
  });
  assert.equal(res.status, 200);

  const body = await res.json();
  assert.equal(body.otp, null);
  assert.equal(typeof body.after_seq, 'number', 'caller needs a cursor to chain the next poll');
});

test('wait: ignores an OTP that was already sitting on the relay', async (t) => {
  // Regression: with a second-granularity cursor, a wait started in the same
  // second as an existing OTP returned that stale code immediately. An agent
  // would then submit the previous login's code instead of the new one.
  const app = await startApp();
  t.after(() => stopApp(app));

  const device = await makeDevice(app);
  const reader = await makeToken(app, ['read']);
  const auth = { Authorization: `Bearer ${reader.token}` };

  await signedIngest(app, { deviceId: device.id, secret: device.secret, ciphertext: CIPHERTEXT });

  // Same second as the ingest above, with no cursor supplied.
  const res = await fetch(`${app.base}/api/v1/otps/wait?timeout=1`, { headers: auth });
  const body = await res.json();
  assert.equal(body.otp, null, 'wait must not hand back a pre-existing code');

  // A genuinely new code still resolves the very next wait.
  const fresh = Buffer.from('second sealed payload').toString('base64');
  const waiting = fetch(`${app.base}/api/v1/otps/wait?timeout=10`, { headers: auth });
  setTimeout(() => {
    signedIngest(app, { deviceId: device.id, secret: device.secret, ciphertext: fresh });
  }, 100);

  const arrived = await (await waiting).json();
  assert.equal(arrived.otp.ciphertext, fresh);
});

test('wait: an explicit cursor replays everything after it', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));

  const device = await makeDevice(app);
  const reader = await makeToken(app, ['read']);
  const auth = { Authorization: `Bearer ${reader.token}` };

  await signedIngest(app, { deviceId: device.id, secret: device.secret, ciphertext: CIPHERTEXT });

  // after_seq=0 means "from the beginning", so the stored code comes straight back.
  const res = await fetch(`${app.base}/api/v1/otps/wait?timeout=1&after_seq=0`, { headers: auth });
  const body = await res.json();
  assert.equal(body.otp.ciphertext, CIPHERTEXT);
  assert.equal(body.after_seq, body.otp.seq, 'cursor advances past the record just returned');
});

test('wait: a token revoked while waiting gets nothing', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));

  const device = await makeDevice(app);
  const reader = await makeToken(app, ['read']);
  const waiting = fetch(`${app.base}/api/v1/otps/wait?timeout=5`, { headers: { Authorization: `Bearer ${reader.token}` } });
  while (!app.store.waiters.size) await new Promise((resolve) => setTimeout(resolve, 5));

  await fetch(`${app.base}/api/v1/tokens/${reader.id}`, { method: 'DELETE', headers: admin(app) });
  await signedIngest(app, { deviceId: device.id, secret: device.secret, ciphertext: CIPHERTEXT });
  const res = await waiting;
  assert.equal(res.status, 401);
  assert.equal((await res.json()).otp, undefined);
});

test('ordering: codes arriving in the same second stay unambiguous', async (t) => {
  // created_at has one-second resolution, so ordering by it is undefined for a
  // burst. The sequence number is what makes "latest" mean the newest code.
  const app = await startApp();
  t.after(() => stopApp(app));

  const device = await makeDevice(app);
  const reader = await makeToken(app, ['read']);
  const auth = { Authorization: `Bearer ${reader.token}` };

  const payloads = ['first', 'second', 'third'].map((s) => Buffer.from(s).toString('base64'));
  for (const ciphertext of payloads) {
    await signedIngest(app, { deviceId: device.id, secret: device.secret, ciphertext });
  }

  const { otps } = await (await fetch(`${app.base}/api/v1/otps`, { headers: auth })).json();
  assert.deepEqual(otps.map((o) => o.ciphertext), [...payloads].reverse(), 'newest first, by sequence');
  assert.ok(otps[0].seq > otps[1].seq && otps[1].seq > otps[2].seq);

  const latest = await (await fetch(`${app.base}/api/v1/otps/latest`, { headers: auth })).json();
  assert.equal(latest.otp.ciphertext, payloads[2], 'latest is the last one ingested');
});

test('ordering: the sequence keeps climbing after expired records are swept', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));

  const device = await makeDevice(app);
  await signedIngest(app, { deviceId: device.id, secret: device.secret, ciphertext: CIPHERTEXT });
  const seqBefore = app.store.currentSeq();

  app.store.otps.data.forEach((o) => { o.expires_at = Math.floor(Date.now() / 1000) - 1; });
  app.store.sweep();
  assert.equal(app.store.listOtps().length, 0);

  const next = app.store.addOtp({ ciphertext: 'x', deviceId: device.id, ttlSeconds: 60 });
  assert.ok(next.seq > seqBefore, 'a swept store must not reissue sequence numbers');
});

test('wait: timeout is clamped below the nginx proxy read timeout', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));
  assert.ok(app.config.maxWaitSeconds < 60, 'a wait longer than 60s would be cut by the pod proxy');
});

// ------------------------------------------------------------------- keybundle

test('keybundle: readable only with a token, writable only by admin', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));

  const reader = await makeToken(app, ['read']);
  const readerAuth = { Authorization: `Bearer ${reader.token}` };

  // Anonymous fetch would let anyone grab the wrapped key for offline guessing.
  assert.equal((await fetch(`${app.base}/api/v1/keybundle`)).status, 401);
  assert.equal((await fetch(`${app.base}/api/v1/keybundle`, { headers: readerAuth })).status, 404);

  const bundle = {
    public_key: 'PwNSdheNVlr/wX+vZhGjJEFonVjOAgBZFpgwQo7oeTA=',
    wrapped_private_key: {
      salt: 'c2FsdA==', nonce: 'bm9uY2U=', ciphertext: 'Y3Q=',
      opslimit: 4, memlimit: 67108864, alg: 2,
    },
  };

  const asReader = await fetch(`${app.base}/api/v1/keybundle`, {
    method: 'PUT', headers: { ...readerAuth, 'Content-Type': 'application/json' }, body: JSON.stringify(bundle),
  });
  assert.equal(asReader.status, 403, 'read scope must not be able to replace the reader key');

  const asAdmin = await fetch(`${app.base}/api/v1/keybundle`, {
    method: 'PUT', headers: { ...admin(app), 'Content-Type': 'application/json' }, body: JSON.stringify(bundle),
  });
  assert.equal(asAdmin.status, 200);

  const fetched = await (await fetch(`${app.base}/api/v1/keybundle`, { headers: readerAuth })).json();
  assert.equal(fetched.public_key, bundle.public_key);

  const incomplete = await fetch(`${app.base}/api/v1/keybundle`, {
    method: 'PUT',
    headers: { ...admin(app), 'Content-Type': 'application/json' },
    body: JSON.stringify({ public_key: bundle.public_key, wrapped_private_key: { salt: 'a' } }),
  });
  assert.equal(incomplete.status, 400);
  assert.equal((await incomplete.json()).error, 'incomplete_wrapped_private_key');

  const badKey = await fetch(`${app.base}/api/v1/keybundle`, {
    method: 'PUT',
    headers: { ...admin(app), 'Content-Type': 'application/json' },
    body: JSON.stringify({ ...bundle, public_key: 'x' }),
  });
  assert.equal(badKey.status, 400);
  assert.equal((await badKey.json()).error, 'malformed_public_key');
});

// ----------------------------------------------------------------------- audit

test('audit: every read is recorded with the token that made it', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));

  const device = await makeDevice(app);
  const reader = await makeToken(app, ['read']);
  await signedIngest(app, { deviceId: device.id, secret: device.secret, ciphertext: CIPHERTEXT });
  await fetch(`${app.base}/api/v1/otps/latest`, { headers: { Authorization: `Bearer ${reader.token}` } });

  const res = await fetch(`${app.base}/api/v1/audit`, { headers: admin(app) });
  assert.equal(res.status, 200);
  const { entries } = await res.json();

  const read = entries.find((e) => e.event === 'read_latest');
  assert.ok(read, 'the read must appear in the audit log');
  assert.equal(read.token_id, reader.id);
  assert.ok(entries.some((e) => e.event === 'ingest'));

  // The log is for accountability -- it must not become a second copy of secrets.
  const raw = fs.readFileSync(path.join(app.config.dataDir, 'audit.jsonl'), 'utf8');
  assert.ok(!raw.includes(CIPHERTEXT), 'ciphertext must not be duplicated into the audit log');
  assert.ok(!raw.includes(reader.token), 'reader token must not be logged');
});

test('audit: failed authentication is recorded', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));

  await fetch(`${app.base}/api/v1/otps`, { headers: { Authorization: 'Bearer otps_bogus' } });
  const { entries } = await (await fetch(`${app.base}/api/v1/audit`, { headers: admin(app) })).json();
  assert.ok(entries.some((e) => e.event === 'auth_fail' && e.reason === 'invalid_token'));
});

// ------------------------------------------------------------------ rate limit

test('rate limit: ingest is capped per device', async (t) => {
  const app = await startApp({ rateLimits: { ingestPerHour: 3, readPerHour: 1000, anonPerMinute: 1000 } });
  t.after(() => stopApp(app));
  const device = await makeDevice(app);

  const statuses = [];
  for (let i = 0; i < 5; i += 1) {
    const res = await signedIngest(app, { deviceId: device.id, secret: device.secret, ciphertext: CIPHERTEXT });
    statuses.push(res.status);
  }

  assert.deepEqual(statuses.slice(0, 3), [201, 201, 201]);
  assert.deepEqual(statuses.slice(3), [429, 429], 'a stolen device secret cannot flood the relay');
});

test('rate limit: unsigned requests do not use up a device\'s limit', async (t) => {
  const app = await startApp({ rateLimits: { ingestPerHour: 2, readPerHour: 1000, anonPerMinute: 1000 } });
  t.after(() => stopApp(app));
  const device = await makeDevice(app);

  for (let i = 0; i < 5; i += 1) {
    const res = await fetch(`${app.base}/api/v1/ingest`, { method: 'POST', headers: { 'X-Device-Id': device.id }, body: '{}' });
    assert.equal(res.status, 401);
  }
  const signed = await signedIngest(app, { deviceId: device.id, secret: device.secret, ciphertext: CIPHERTEXT });
  assert.equal(signed.status, 201);
});

test('audit: the log keeps the newest entries and stays within its size', (t) => {
  const dir = tempDir();
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const names = ['audit.jsonl', 'audit.old.jsonl'];
  const size = () => names.reduce((sum, name) => sum + (fs.statSync(path.join(dir, name), { throwIfNoEntry: false })?.size ?? 0), 0);

  let store = new Store(dir, { auditMaxBytes: 1000 });
  for (let i = 0; i < 100; i += 1) {
    // A restart must not forget how big the file already is.
    if (i === 50) store = new Store(dir, { auditMaxBytes: 1000 });
    store.audit({ event: 'n', i });
    assert.ok(size() <= 2000);
  }
  const kept = store.readAudit().map(({ i }) => i);
  assert.ok(kept.length > 15);
  assert.deepEqual(kept, kept.map((_, index) => 99 - index));
});

test('rate limit: failed logins are capped per address and stop filling the audit log', async (t) => {
  const app = await startApp({ rateLimits: { ingestPerHour: 1000, readPerHour: 1000, anonPerMinute: 3 } });
  t.after(() => stopApp(app));
  const reader = await makeToken(app, ['read']);

  const statuses = [];
  for (let i = 0; i < 5; i += 1) {
    statuses.push((await fetch(`${app.base}/api/v1/otps`, { headers: { Authorization: 'Bearer otps_bogus' } })).status);
  }
  assert.deepEqual(statuses, [401, 401, 401, 429, 429]);
  assert.equal(app.store.readAudit().filter((entry) => entry.event === 'auth_fail').length, 3);

  const valid = await fetch(`${app.base}/api/v1/otps`, { headers: { Authorization: `Bearer ${reader.token}` } });
  assert.equal(valid.status, 200, 'a real reader at the same address is not locked out');
});

test('rate limit: changing address inside one IPv6 network does not reset the limit', async (t) => {
  const app = await startApp({ rateLimits: { ingestPerHour: 1000, readPerHour: 1000, anonPerMinute: 2 } });
  t.after(() => stopApp(app));
  const attempt = async (route, method, last) =>
    (await fetch(`${app.base}/api/v1${route}`, { method, headers: { 'X-Forwarded-For': `2001:db8:1:2::${last}` } })).status;

  for (const [route, method] of [['/otps', 'GET'], ['/ingest', 'POST']]) {
    assert.deepEqual([await attempt(route, method, 1), await attempt(route, method, 2), await attempt(route, method, 3)], [401, 401, 429]);
  }
});

test('rate limit: reader token brute force is throttled', async (t) => {
  const app = await startApp({ rateLimits: { ingestPerHour: 1000, readPerHour: 2, anonPerMinute: 1000 } });
  t.after(() => stopApp(app));

  const reader = await makeToken(app, ['read']);
  const auth = { Authorization: `Bearer ${reader.token}` };

  assert.equal((await fetch(`${app.base}/api/v1/otps`, { headers: auth })).status, 200);
  assert.equal((await fetch(`${app.base}/api/v1/otps`, { headers: auth })).status, 200);
  assert.equal((await fetch(`${app.base}/api/v1/otps`, { headers: auth })).status, 429);
});

// -------------------------------------------------------------------- hardening

test('hardening: static serving refuses path traversal', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));

  for (const attack of ['/../lib/store.js', '/%2e%2e/lib/config.js', '/../../etc/passwd']) {
    const res = await fetch(`${app.base}${attack}`);
    const body = await res.text();
    assert.ok(!body.includes('module.exports'), `${attack} must not serve source`);
    assert.ok(!body.includes('root:'), `${attack} must not escape the public root`);
  }
});

test('hardening: a malformed path is a client error', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));
  assert.equal((await fetch(`${app.base}/%`)).status, 400);
});

test('hardening: security headers are set and responses are uncacheable', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));

  const res = await fetch(`${app.base}/healthz`);
  assert.match(res.headers.get('content-security-policy'), /default-src 'none'/);
  assert.match(res.headers.get('content-security-policy'), /connect-src 'self'/);
  assert.equal(res.headers.get('x-content-type-options'), 'nosniff');
  assert.equal(res.headers.get('x-frame-options'), 'DENY');
  assert.equal(res.headers.get('referrer-policy'), 'no-referrer');
  assert.match(res.headers.get('cache-control'), /no-store/);

  // HSTS must not be asserted over plain HTTP: it would pin a browser to HTTPS
  // for a host that serves none.
  assert.equal(res.headers.get('strict-transport-security'), null);

  const viaTls = await fetch(`${app.base}/healthz`, { headers: { 'X-Forwarded-Proto': 'https' } });
  assert.match(viaTls.headers.get('strict-transport-security'), /max-age=31536000/,
    'HSTS is set once nginx reports the request arrived over TLS');
});

test('hardening: an oversized body is rejected before it is parsed', async (t) => {
  const app = await startApp({ maxBodyBytes: 512 });
  t.after(() => stopApp(app));

  const res = await fetch(`${app.base}/api/v1/ingest`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Device-Id': 'x', 'X-Timestamp': '1', 'X-Nonce': 'n'.repeat(16), 'X-Signature': 'ab' },
    body: JSON.stringify({ ciphertext: 'A'.repeat(4096) }),
  }).catch((err) => ({ status: 413, err }));

  assert.ok(res.status === 413 || res.status === 400, `expected rejection, got ${res.status}`);
});

test('hardening: device listing never exposes the ingest secret', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));
  await makeDevice(app);

  const res = await fetch(`${app.base}/api/v1/devices`, { headers: admin(app) });
  const { devices } = await res.json();
  assert.ok(devices.length > 0);
  assert.ok(devices.every((d) => d.secret === undefined), 'admin listing must not leak device secrets');
});

test('healthz: reports provisioning state without authentication', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));

  const res = await fetch(`${app.base}/healthz`);
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.ok, true);
  assert.equal(body.provisioned, false);
  assert.equal(body.pending_otps, undefined, 'must not reveal when a code arrives');
});

test('router: unknown API endpoints 404 rather than falling through to static', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));

  const res = await fetch(`${app.base}/api/v1/nope`);
  assert.equal(res.status, 404);
  assert.equal((await res.json()).error, 'unknown_endpoint');
});

// -------------------------------------------------------------------- shortcut

/** libsodium from the CLI's install, to open what the relay seals. */
function loadSodium() {
  try {
    return require('../../node_modules/libsodium-wrappers-sumo');
  } catch {
    return null;
  }
}

async function makeShortcutDevice(app, id = 'iphone-test') {
  const res = await fetch(`${app.base}/api/v1/devices`, {
    method: 'POST',
    headers: { ...admin(app), 'Content-Type': 'application/json' },
    body: JSON.stringify({ id, label: 'Test iPhone', kind: 'shortcut' }),
  });
  assert.equal(res.status, 201);
  const device = await res.json();
  assert.equal(device.kind, 'shortcut');
  return { ...device, token: `${device.id}:${device.secret}` };
}

async function provision(app, publicKey) {
  const res = await fetch(`${app.base}/api/v1/keybundle`, {
    method: 'PUT',
    headers: { ...admin(app), 'Content-Type': 'application/json' },
    body: JSON.stringify({
      public_key: publicKey,
      wrapped_private_key: { salt: 'c2FsdA==', nonce: 'bm9uY2U=', ciphertext: 'Y3Q=', opslimit: 4, memlimit: 67108864, alg: 2 },
    }),
  });
  assert.equal(res.status, 200);
}

function textIngest(app, token, body) {
  return fetch(`${app.base}/api/v1/ingest/text`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
}

test('shortcut: an SMS is sealed to the reader key and opens like an Android one', async (t) => {
  const sodium = loadSodium();
  if (!sodium) { t.skip('cli dependencies not installed'); return; }
  await sodium.ready;

  const app = await startApp();
  t.after(() => stopApp(app));

  const keys = sodium.crypto_box_keypair();
  await provision(app, Buffer.from(keys.publicKey).toString('base64'));
  const phone = await makeShortcutDevice(app);
  const reader = await makeToken(app, ['read']);

  const message = 'Your SBI OTP for online purchase is 837261. Valid 5 mins.';
  const res = await textIngest(app, phone.token, { message, sender: 'AX-SBIINB-S' });
  assert.equal(res.status, 201);
  assert.equal((await res.json()).forwarded, true);

  const { otps } = await (await fetch(`${app.base}/api/v1/otps`, {
    headers: { Authorization: `Bearer ${reader.token}` },
  })).json();
  assert.equal(otps.length, 1);
  assert.equal(otps[0].device_id, 'iphone-test');

  const opened = sodium.crypto_box_seal_open(
    Buffer.from(otps[0].ciphertext, 'base64'), keys.publicKey, keys.privateKey,
  );
  const payload = JSON.parse(Buffer.from(opened).toString('utf8'));
  assert.equal(payload.code, '837261');
  assert.equal(payload.sender, 'AX-SBIINB-S');
  assert.equal(payload.message, message);
  assert.ok(Math.abs(payload.received_at - Date.now() / 1000) < 5);

  // The relay keeps only the sealed box: the code appears nowhere on disk.
  for (const file of fs.readdirSync(app.config.dataDir)) {
    const content = fs.readFileSync(path.join(app.config.dataDir, file), 'utf8');
    assert.ok(!content.includes('837261'), `${file} contains the plaintext code`);
  }
});

test('shortcut: a message without a code is acknowledged but not stored', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));
  await provision(app, 'PwNSdheNVlr/wX+vZhGjJEFonVjOAgBZFpgwQo7oeTA=');
  const phone = await makeShortcutDevice(app);

  const res = await textIngest(app, phone.token, {
    message: 'Never share your OTP, CVV or PIN with anyone. - SBI', sender: 'AX-SBIINB-S',
  });
  assert.equal(res.status, 200);
  assert.deepEqual(await res.json(), { forwarded: false, reason: 'no_code' });
  assert.equal(app.store.listOtps({ since: 0, limit: 10 }).length, 0);

  const empty = await textIngest(app, phone.token, { sender: 'x' });
  assert.equal(empty.status, 400);
});

test('shortcut: tokens are checked, and app and shortcut devices cannot swap routes', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));
  await provision(app, 'PwNSdheNVlr/wX+vZhGjJEFonVjOAgBZFpgwQo7oeTA=');
  const phone = await makeShortcutDevice(app);
  const android = await makeDevice(app);
  const body = { message: 'Your OTP is 558211', sender: 'X' };

  assert.equal((await textIngest(app, `${phone.id}:${'A'.repeat(43)}`, body)).status, 401, 'wrong secret');
  assert.equal((await textIngest(app, `nobody:${phone.secret}`, body)).status, 401, 'unknown device');
  assert.equal((await fetch(`${app.base}/api/v1/ingest/text`, { method: 'POST', body: '{}' })).status, 401);

  // An Android secret must not unlock the plaintext route...
  const androidSecret = android.secret.replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  assert.equal((await textIngest(app, `${android.id}:${androidSecret}`, body)).status, 401);
  // ...and a shortcut device cannot sign HMAC requests (it has no secret on file).
  const signed = await signedIngest(app, { deviceId: phone.id, secret: phone.secret, ciphertext: 'QUJD' });
  assert.equal(signed.status, 401);

  // Revocation stops the shortcut too.
  await fetch(`${app.base}/api/v1/devices/${phone.id}`, { method: 'DELETE', headers: admin(app) });
  assert.equal((await textIngest(app, phone.token, body)).status, 401);
});

test('shortcut: refuses to accept codes before the relay is provisioned', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));
  const phone = await makeShortcutDevice(app);

  const res = await textIngest(app, phone.token, { message: 'Your OTP is 558211' });
  assert.equal(res.status, 503);
});

test('shortcut: the token is stored only as a hash and never listed', async (t) => {
  const app = await startApp();
  t.after(() => stopApp(app));
  const phone = await makeShortcutDevice(app);

  const onDisk = fs.readdirSync(app.config.dataDir)
    .map((f) => fs.readFileSync(path.join(app.config.dataDir, f), 'utf8')).join('\n');
  assert.ok(!onDisk.includes(phone.secret), 'shortcut secret written to disk in the clear');

  const { devices } = await (await fetch(`${app.base}/api/v1/devices`, { headers: admin(app) })).json();
  const listed = devices.find((d) => d.id === phone.id);
  assert.equal(listed.kind, 'shortcut');
  assert.equal(listed.secret_hash, undefined);
});
