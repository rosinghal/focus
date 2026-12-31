'use strict';

const crypto = require('node:crypto');

/**
 * libsodium's crypto_box_seal, in plain JavaScript.
 *
 * Exists for exactly one caller: the Shortcuts endpoint, where an iPhone hands
 * the relay plaintext because iOS gives no way to run libsodium inside a
 * Shortcut. The relay seals it to the reader key straight away, so what is
 * stored is the same sealed box the Android app would have produced, and every
 * reader opens it unchanged.
 *
 * Node ships X25519 but not XSalsa20, Poly1305 or 24-byte BLAKE2b, and this
 * server keeps an empty dependency tree, so those three live here. Each is a
 * direct transcription of its spec, and test/seal.test.js checks the output
 * opens under the real libsodium.
 *
 * Layout, as libsodium defines it:
 *   ephemeral_pk(32) || poly1305_tag(16) || xsalsa20(message)
 *   nonce = BLAKE2b-192(ephemeral_pk || recipient_pk)
 */

const PUBLIC_KEY_BYTES = 32;

// ------------------------------------------------------------------- salsa20

const SIGMA = [0x61707865, 0x3320646e, 0x79622d32, 0x6b206574]; // "expand 32-byte k"

function rotl(x, n) {
  return (x << n) | (x >>> (32 - n));
}

function readU32(bytes, offset) {
  return (bytes[offset] | (bytes[offset + 1] << 8) | (bytes[offset + 2] << 16) | (bytes[offset + 3] << 24)) >>> 0;
}

/** The 4x4 state laid out the way Salsa20 and HSalsa20 both start. */
function initialState(key, input16) {
  const s = new Uint32Array(16);
  s[0] = SIGMA[0];
  s[5] = SIGMA[1];
  s[10] = SIGMA[2];
  s[15] = SIGMA[3];
  for (let i = 0; i < 4; i++) {
    s[1 + i] = readU32(key, i * 4);
    s[11 + i] = readU32(key, 16 + i * 4);
    s[6 + i] = readU32(input16, i * 4);
  }
  return s;
}

/** 20 rounds: ten double rounds of column round then row round. */
function doubleRounds(x) {
  for (let i = 0; i < 20; i += 2) {
    x[4] ^= rotl((x[0] + x[12]) | 0, 7);
    x[8] ^= rotl((x[4] + x[0]) | 0, 9);
    x[12] ^= rotl((x[8] + x[4]) | 0, 13);
    x[0] ^= rotl((x[12] + x[8]) | 0, 18);
    x[9] ^= rotl((x[5] + x[1]) | 0, 7);
    x[13] ^= rotl((x[9] + x[5]) | 0, 9);
    x[1] ^= rotl((x[13] + x[9]) | 0, 13);
    x[5] ^= rotl((x[1] + x[13]) | 0, 18);
    x[14] ^= rotl((x[10] + x[6]) | 0, 7);
    x[2] ^= rotl((x[14] + x[10]) | 0, 9);
    x[6] ^= rotl((x[2] + x[14]) | 0, 13);
    x[10] ^= rotl((x[6] + x[2]) | 0, 18);
    x[3] ^= rotl((x[15] + x[11]) | 0, 7);
    x[7] ^= rotl((x[3] + x[15]) | 0, 9);
    x[11] ^= rotl((x[7] + x[3]) | 0, 13);
    x[15] ^= rotl((x[11] + x[7]) | 0, 18);

    x[1] ^= rotl((x[0] + x[3]) | 0, 7);
    x[2] ^= rotl((x[1] + x[0]) | 0, 9);
    x[3] ^= rotl((x[2] + x[1]) | 0, 13);
    x[0] ^= rotl((x[3] + x[2]) | 0, 18);
    x[6] ^= rotl((x[5] + x[4]) | 0, 7);
    x[7] ^= rotl((x[6] + x[5]) | 0, 9);
    x[4] ^= rotl((x[7] + x[6]) | 0, 13);
    x[5] ^= rotl((x[4] + x[7]) | 0, 18);
    x[11] ^= rotl((x[10] + x[9]) | 0, 7);
    x[8] ^= rotl((x[11] + x[10]) | 0, 9);
    x[9] ^= rotl((x[8] + x[11]) | 0, 13);
    x[10] ^= rotl((x[9] + x[8]) | 0, 18);
    x[12] ^= rotl((x[15] + x[14]) | 0, 7);
    x[13] ^= rotl((x[12] + x[15]) | 0, 9);
    x[14] ^= rotl((x[13] + x[12]) | 0, 13);
    x[15] ^= rotl((x[14] + x[13]) | 0, 18);
  }
}

/** HSalsa20: derives a subkey. No feed-forward; output is the diagonal and middle row. */
function hsalsa20(key, input16) {
  const x = initialState(key, input16);
  doubleRounds(x);
  const out = Buffer.alloc(32);
  [0, 5, 10, 15, 6, 7, 8, 9].forEach((word, i) => out.writeUInt32LE(x[word] >>> 0, i * 4));
  return out;
}

/** Salsa20 keystream of `length` bytes from a 32-byte key and 8-byte nonce. */
function salsa20Stream(key, nonce8, length) {
  const out = Buffer.alloc(length);
  const input = Buffer.alloc(16);
  nonce8.copy(input, 0);
  for (let block = 0, offset = 0; offset < length; block++, offset += 64) {
    input.writeUInt32LE(block >>> 0, 8);
    input.writeUInt32LE(Math.floor(block / 0x100000000), 12);
    const start = initialState(key, input);
    const x = Uint32Array.from(start);
    doubleRounds(x);
    for (let i = 0; i < 16 && offset + i * 4 < length; i++) {
      const word = Buffer.alloc(4);
      word.writeUInt32LE((x[i] + start[i]) >>> 0, 0);
      word.copy(out, offset + i * 4, 0, Math.min(4, length - offset - i * 4));
    }
  }
  return out;
}

// ------------------------------------------------------------------ poly1305

const P1305 = (1n << 130n) - 5n;

function leBigInt(bytes) {
  let n = 0n;
  for (let i = bytes.length - 1; i >= 0; i--) n = (n << 8n) | BigInt(bytes[i]);
  return n;
}

/** One-time authenticator. BigInt is plenty fast for a few hundred bytes. */
function poly1305(message, key32) {
  const r = leBigInt(key32.subarray(0, 16)) & 0x0ffffffc0ffffffc0ffffffc0fffffffn;
  const s = leBigInt(key32.subarray(16, 32));
  let acc = 0n;
  for (let i = 0; i < message.length; i += 16) {
    const chunk = message.subarray(i, i + 16);
    acc = ((acc + leBigInt(chunk) + (1n << BigInt(8 * chunk.length))) * r) % P1305;
  }
  let tag = (acc + s) & ((1n << 128n) - 1n);
  const out = Buffer.alloc(16);
  for (let i = 0; i < 16; i++) {
    out[i] = Number(tag & 0xffn);
    tag >>= 8n;
  }
  return out;
}

// ------------------------------------------------------------------- blake2b

const MASK64 = (1n << 64n) - 1n;

const BLAKE2B_IV = [
  0x6a09e667f3bcc908n, 0xbb67ae8584caa73bn, 0x3c6ef372fe94f82bn, 0xa54ff53a5f1d36f1n,
  0x510e527fade682d1n, 0x9b05688c2b3e6c1fn, 0x1f83d9abfb41bd6bn, 0x5be0cd19137e2179n,
];

const BLAKE2B_SIGMA = [
  [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15],
  [14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3],
  [11, 8, 12, 0, 5, 2, 15, 13, 10, 14, 3, 6, 7, 1, 9, 4],
  [7, 9, 3, 1, 13, 12, 11, 14, 2, 6, 5, 10, 4, 0, 15, 8],
  [9, 0, 5, 7, 2, 4, 10, 15, 14, 1, 11, 12, 6, 8, 3, 13],
  [2, 12, 6, 10, 0, 11, 8, 3, 4, 13, 7, 5, 15, 14, 1, 9],
  [12, 5, 1, 15, 14, 13, 4, 10, 0, 7, 6, 3, 9, 2, 8, 11],
  [13, 11, 7, 14, 12, 1, 3, 9, 5, 0, 15, 4, 8, 6, 2, 10],
  [6, 15, 14, 9, 11, 3, 0, 8, 12, 2, 13, 7, 1, 4, 10, 5],
  [10, 2, 8, 4, 7, 6, 1, 5, 15, 11, 9, 14, 3, 12, 13, 0],
];

function rotr64(x, n) {
  return ((x >> n) | (x << (64n - n))) & MASK64;
}

function blake2bCompress(h, block, bytesSoFar, last) {
  const m = [];
  for (let i = 0; i < 16; i++) m.push(leBigInt(block.subarray(i * 8, i * 8 + 8)));

  const v = [...h, ...BLAKE2B_IV];
  v[12] ^= BigInt(bytesSoFar) & MASK64;
  v[13] ^= BigInt(bytesSoFar) >> 64n;
  if (last) v[14] ^= MASK64;

  const g = (a, b, c, d, x, y) => {
    v[a] = (v[a] + v[b] + x) & MASK64;
    v[d] = rotr64(v[d] ^ v[a], 32n);
    v[c] = (v[c] + v[d]) & MASK64;
    v[b] = rotr64(v[b] ^ v[c], 24n);
    v[a] = (v[a] + v[b] + y) & MASK64;
    v[d] = rotr64(v[d] ^ v[a], 16n);
    v[c] = (v[c] + v[d]) & MASK64;
    v[b] = rotr64(v[b] ^ v[c], 63n);
  };

  for (let round = 0; round < 12; round++) {
    const s = BLAKE2B_SIGMA[round % 10];
    g(0, 4, 8, 12, m[s[0]], m[s[1]]);
    g(1, 5, 9, 13, m[s[2]], m[s[3]]);
    g(2, 6, 10, 14, m[s[4]], m[s[5]]);
    g(3, 7, 11, 15, m[s[6]], m[s[7]]);
    g(0, 5, 10, 15, m[s[8]], m[s[9]]);
    g(1, 6, 11, 12, m[s[10]], m[s[11]]);
    g(2, 7, 8, 13, m[s[12]], m[s[13]]);
    g(3, 4, 9, 14, m[s[14]], m[s[15]]);
  }

  for (let i = 0; i < 8; i++) h[i] ^= v[i] ^ v[i + 8];
}

/** Unkeyed BLAKE2b with an arbitrary digest length (1-64 bytes). */
function blake2b(input, outLength) {
  const h = [...BLAKE2B_IV];
  h[0] ^= 0x01010000n ^ BigInt(outLength);

  const blocks = Math.max(1, Math.ceil(input.length / 128));
  for (let i = 0; i < blocks; i++) {
    const block = Buffer.alloc(128);
    input.copy(block, 0, i * 128, Math.min(input.length, (i + 1) * 128));
    const last = i === blocks - 1;
    blake2bCompress(h, block, last ? input.length : (i + 1) * 128, last);
  }

  const out = Buffer.alloc(64);
  h.forEach((word, i) => out.writeBigUInt64LE(word, i * 8));
  return out.subarray(0, outLength);
}

// ------------------------------------------------------------------ box_seal

function x25519Public(raw) {
  return crypto.createPublicKey({
    key: { kty: 'OKP', crv: 'X25519', x: raw.toString('base64url') },
    format: 'jwk',
  });
}

/**
 * @param {Buffer} message plaintext
 * @param {string} recipientPublicKeyB64 the reader key, standard base64
 * @returns {string} the sealed box, standard base64
 */
function sealToBase64(message, recipientPublicKeyB64) {
  const recipient = Buffer.from(recipientPublicKeyB64, 'base64');
  if (recipient.length !== PUBLIC_KEY_BYTES) throw new Error('reader public key must be 32 bytes');

  const ephemeral = crypto.generateKeyPairSync('x25519');
  const ephemeralPublic = Buffer.from(ephemeral.publicKey.export({ format: 'jwk' }).x, 'base64url');

  // crypto_box_beforenm: HSalsa20 over the raw X25519 output.
  const shared = crypto.diffieHellman({ privateKey: ephemeral.privateKey, publicKey: x25519Public(recipient) });
  const boxKey = hsalsa20(shared, Buffer.alloc(16));

  const nonce = blake2b(Buffer.concat([ephemeralPublic, recipient]), 24);

  // crypto_secretbox (XSalsa20-Poly1305): the first 32 keystream bytes key
  // Poly1305, the rest encrypt the message.
  const subkey = hsalsa20(boxKey, nonce.subarray(0, 16));
  const stream = salsa20Stream(subkey, nonce.subarray(16, 24), 32 + message.length);
  const ciphertext = Buffer.alloc(message.length);
  for (let i = 0; i < message.length; i++) ciphertext[i] = message[i] ^ stream[32 + i];
  const tag = poly1305(ciphertext, stream.subarray(0, 32));

  return Buffer.concat([ephemeralPublic, tag, ciphertext]).toString('base64');
}

module.exports = { sealToBase64, blake2b, poly1305, hsalsa20 };
