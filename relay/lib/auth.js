'use strict';

const crypto = require('node:crypto');

const SIGNATURE_VERSION = 'v1';

/**
 * Canonical string the phone and the pod both sign.
 *
 * Binding method, path, timestamp, nonce and a hash of the body means a
 * captured signature cannot be replayed against a different route or with a
 * swapped payload. The device secret only ever authorises *writing* an OTP --
 * it grants no ability to read one, because the pod holds no decryption key.
 */
function canonicalString({ method, path: reqPath, timestamp, nonce, body }) {
  const bodyHash = crypto.createHash('sha256').update(body || Buffer.alloc(0)).digest('hex');
  return [SIGNATURE_VERSION, method.toUpperCase(), reqPath, String(timestamp), nonce, bodyHash].join('\n');
}

function sign({ secret, method, path: reqPath, timestamp, nonce, body }) {
  const canonical = canonicalString({ method, path: reqPath, timestamp, nonce, body });
  return crypto.createHmac('sha256', secret).update(canonical).digest('hex');
}

function safeEqualHex(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string') return false;
  if (a.length !== b.length) return false;
  let bufA;
  let bufB;
  try {
    bufA = Buffer.from(a, 'hex');
    bufB = Buffer.from(b, 'hex');
  } catch {
    return false;
  }
  if (bufA.length !== bufB.length || bufA.length === 0) return false;
  return crypto.timingSafeEqual(bufA, bufB);
}

/**
 * Verify an ingest request from a registered device.
 * Returns { ok: true, device } or { ok: false, status, error }.
 */
function verifyDeviceRequest({ store, req, body, config }) {
  const deviceId = req.headers['x-device-id'];
  const timestamp = req.headers['x-timestamp'];
  const nonce = req.headers['x-nonce'];
  const signature = req.headers['x-signature'];

  if (!deviceId || !timestamp || !nonce || !signature) {
    return { ok: false, status: 401, error: 'missing_auth_headers' };
  }

  if (typeof nonce !== 'string' || nonce.length < 16 || nonce.length > 128) {
    return { ok: false, status: 401, error: 'bad_nonce' };
  }

  const ts = Number.parseInt(timestamp, 10);
  if (!Number.isFinite(ts)) {
    return { ok: false, status: 401, error: 'bad_timestamp' };
  }

  const skew = Math.abs(Math.floor(Date.now() / 1000) - ts);
  if (skew > config.maxClockSkewSeconds) {
    return { ok: false, status: 401, error: 'clock_skew', detail: `${skew}s` };
  }

  const device = store.getDevice(deviceId);
  // A shortcut device has no HMAC secret to verify against, only a hash.
  if (!device || device.kind === 'shortcut') {
    // Same shape as a bad signature: don't let an attacker enumerate device ids.
    return { ok: false, status: 401, error: 'unauthorized' };
  }

  const expected = sign({
    secret: device.secret,
    method: req.method,
    path: req.url.split('?')[0],
    timestamp: ts,
    nonce,
    body,
  });

  if (!safeEqualHex(expected, signature)) {
    return { ok: false, status: 401, error: 'unauthorized' };
  }

  // Signature is valid -- now make sure it isn't a rerun of an earlier one.
  // Checked last so a replay probe costs an attacker a valid signature first.
  if (!store.consumeNonce(nonce, config.maxClockSkewSeconds * 2)) {
    return { ok: false, status: 409, error: 'replayed_nonce' };
  }

  return { ok: true, device };
}

/**
 * Verify an iPhone Shortcut's bearer token, "<device id>:<secret>".
 * Returns { ok: true, device } or { ok: false, status, error }.
 */
function verifyShortcutToken({ store, req }) {
  const header = req.headers.authorization || '';
  const match = /^Bearer\s+([A-Za-z0-9._-]{1,64}):([A-Za-z0-9_-]{16,128})$/i.exec(header.trim());
  if (!match) {
    return { ok: false, status: 401, error: 'missing_bearer_token' };
  }

  const device = store.getDevice(match[1]);
  const presented = crypto.createHash('sha256').update(match[2]).digest('hex');
  // Same answer for an unknown device, an app device and a wrong secret, so
  // the response does not reveal which device ids exist.
  if (!device || device.kind !== 'shortcut' || !safeEqualHex(presented, device.secret_hash)) {
    return { ok: false, status: 401, error: 'unauthorized' };
  }
  return { ok: true, device };
}

/**
 * Verify a reader's bearer token and check it carries the required scope.
 * Scopes: 'read' (fetch OTPs), 'admin' (manage tokens/devices, read audit).
 */
function verifyReaderToken({ store, req, config, requiredScope = 'read' }) {
  const header = req.headers.authorization || '';
  const match = /^Bearer\s+(.+)$/i.exec(header.trim());
  if (!match) {
    return { ok: false, status: 401, error: 'missing_bearer_token' };
  }
  const presented = match[1].trim();

  // The bootstrap token exists only to mint the first real token. It is
  // compared in constant time and carries admin scope.
  if (config.bootstrapAdminToken) {
    const a = Buffer.from(presented);
    const b = Buffer.from(config.bootstrapAdminToken);
    if (a.length === b.length && crypto.timingSafeEqual(a, b)) {
      return { ok: true, token: { id: 'bootstrap', label: 'bootstrap-admin', scopes: ['read', 'admin'] } };
    }
  }

  const token = store.findToken(presented);
  if (!token) {
    return { ok: false, status: 401, error: 'invalid_token' };
  }
  if (!token.scopes.includes(requiredScope)) {
    return { ok: false, status: 403, error: 'insufficient_scope', detail: `needs ${requiredScope}` };
  }

  store.touchToken(token.id);
  return { ok: true, token };
}

module.exports = {
  SIGNATURE_VERSION,
  canonicalString,
  sign,
  safeEqualHex,
  verifyDeviceRequest,
  verifyShortcutToken,
  verifyReaderToken,
};
