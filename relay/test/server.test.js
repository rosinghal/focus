'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const { build } = require('../lib/config');
const { Store } = require('../lib/store');
const { clientIp } = require('../lib/http');

// --------------------------------------------------------------------- harness

function tempDir() {
  return fs.mkdtempSync(path.join(os.tmpdir(), 'otp-share-test-'));
}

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
