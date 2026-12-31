'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');

const { sealToBase64, blake2b, poly1305 } = require('../lib/seal');

function loadSodium() {
  try {
    return require('../../node_modules/libsodium-wrappers-sumo');
  } catch {
    return null;
  }
}

test('blake2b: matches node at 64 bytes, across block boundaries', () => {
  for (const length of [0, 1, 64, 127, 128, 129, 300]) {
    const input = crypto.randomBytes(length);
    assert.deepEqual(blake2b(input, 64), crypto.createHash('blake2b512').update(input).digest(), `length ${length}`);
  }
});

test('poly1305: RFC 8439 section 2.5.2 test vector', () => {
  const key = Buffer.from('85d6be7857556d337f4452fe42d506a80103808afb0db2fd4abff6af4149f51b', 'hex');
  const tag = poly1305(Buffer.from('Cryptographic Forum Research Group'), key);
  assert.equal(tag.toString('hex'), 'a8061dc1305136c6c22b8baf0c0127a9');
});

test('seal: output opens under the real libsodium, at every length that matters', async (t) => {
  const sodium = loadSodium();
  if (!sodium) { t.skip('cli dependencies not installed'); return; }
  await sodium.ready;

  const keys = sodium.crypto_box_keypair();
  const publicKey = Buffer.from(keys.publicKey).toString('base64');

  for (const length of [0, 1, 15, 16, 17, 63, 64, 65, 200, 1000]) {
    const message = crypto.randomBytes(length);
    assert.equal(Buffer.from(blake2b(message, 24)).toString('hex'),
      Buffer.from(sodium.crypto_generichash(24, message)).toString('hex'), `blake2b-24 length ${length}`);

    const sealed = Buffer.from(sealToBase64(message, publicKey), 'base64');
    assert.equal(sealed.length, message.length + 48);
    const opened = Buffer.from(sodium.crypto_box_seal_open(sealed, keys.publicKey, keys.privateKey));
    assert.deepEqual(opened, message, `length ${length}`);
  }
});

test('seal: every box uses a fresh ephemeral key', () => {
  const recipient = 'PwNSdheNVlr/wX+vZhGjJEFonVjOAgBZFpgwQo7oeTA=';
  const a = sealToBase64(Buffer.from('same'), recipient);
  const b = sealToBase64(Buffer.from('same'), recipient);
  assert.notEqual(a, b);
  assert.throws(() => sealToBase64(Buffer.from('x'), 'c2hvcnQ='), /32 bytes/);
});
