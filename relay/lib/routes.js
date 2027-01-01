'use strict';

const crypto = require('node:crypto');

const { verifyDeviceRequest, verifyShortcutToken, verifyReaderToken } = require('./auth');
const { sendJson, sendError, readBody, parseJsonBody, clientIp, limitKey } = require('./http');
const { extractOtp } = require('./otp-extract');
const { sealToBase64 } = require('./seal');

const BASE = '/api/v1';

/**
 * Everything under /api/v1.
 *
 * The shape to keep in mind while reading: this process brokers ciphertext it
 * cannot open. `ciphertext` is a libsodium sealed box addressed to the reader
 * key, and no route anywhere in this file inspects or transforms it.
 *
 * One exception is /ingest/text, for iPhones, which cannot seal inside a
 * Shortcut. There the relay sees the SMS for the length of one request, seals
 * it to the reader key itself, and keeps only the sealed box. The other is the
 * mailboxes it watches (mailboxes.js).
 */
function createRouter({ store, config, limiter, mailboxes }) {
  function ip(req) {
    return clientIp(req, config.trustProxy);
  }

  function rateLimit(res, key, limit, windowSeconds) {
    const result = limiter.check(key, limit, windowSeconds);
    res.setHeader('X-RateLimit-Remaining', String(result.remaining));
    if (!result.allowed) {
      res.setHeader('Retry-After', String(result.resetIn));
      sendError(res, 429, 'rate_limited', `retry in ${result.resetIn}s`);
      return false;
    }
    return true;
  }

  function requireReader(req, res, scope = 'read') {
    const auth = verifyReaderToken({ store, req, config, requiredScope: scope });
    if (!auth.ok) {
      // Before the audit: guessing must not push real entries out of it.
      if (!rateLimit(res, `auth:${limitKey(ip(req))}`, config.rateLimits.anonPerMinute, 60)) return null;
      store.audit({
        event: 'auth_fail',
        surface: 'reader',
        scope,
        reason: auth.error,
        ip: ip(req),
        path: req.url.split('?')[0],
      });
      sendError(res, auth.status, auth.error, auth.detail);
      return null;
    }
    if (!rateLimit(res, `read:${auth.token.id}`, config.rateLimits.readPerHour, 3600)) return null;
    return auth.token;
  }

  // ------------------------------------------------------------------ ingest

  async function postIngest(req, res) {
    let body;
    try {
      body = await readBody(req, config.maxBodyBytes);
    } catch (err) {
      sendError(res, err.status || 400, err.message || 'bad_request');
      return;
    }

    // By IP before the HMAC work, so an unauthenticated flood can't spin the CPU.
    // The device's own limit counts only signed requests, further down; otherwise
    // anyone who knows its id could use it up.
    const claimedDevice = String(req.headers['x-device-id'] || 'unknown').slice(0, 64);
    if (!rateLimit(res, `anon:${limitKey(ip(req))}`, config.rateLimits.anonPerMinute, 60)) return;

    const auth = verifyDeviceRequest({ store, req, body, config });
    if (!auth.ok) {
      store.audit({
        event: 'auth_fail',
        surface: 'ingest',
        device_id: claimedDevice,
        reason: auth.error,
        detail: auth.detail,
        ip: ip(req),
      });
      sendError(res, auth.status, auth.error, auth.detail);
      return;
    }
    if (!rateLimit(res, `ingest:${auth.device.id}`, config.rateLimits.ingestPerHour, 3600)) return;

    let payload;
    try {
      payload = parseJsonBody(body);
    } catch (err) {
      sendError(res, err.status || 400, err.message);
      return;
    }

    const ciphertext = payload.ciphertext;
    if (typeof ciphertext !== 'string' || ciphertext.length === 0) {
      sendError(res, 400, 'missing_ciphertext');
      return;
    }
    // Base64 only. We never decode it -- this just stops junk being stored.
    if (!/^[A-Za-z0-9+/]+={0,2}$/.test(ciphertext) || ciphertext.length > 8192) {
      sendError(res, 400, 'malformed_ciphertext');
      return;
    }

    const ttl = Math.min(
      Math.max(Number.parseInt(payload.ttl_seconds, 10) || config.otpTtlSeconds, 30),
      3600,
    );

    const record = store.addOtp({ ciphertext, deviceId: auth.device.id, ttlSeconds: ttl });
    store.touchDevice(auth.device.id);
    store.audit({
      event: 'ingest',
      otp_id: record.id,
      device_id: auth.device.id,
      ip: ip(req),
      bytes: ciphertext.length,
      ttl_seconds: ttl,
    });

    sendJson(res, 201, {
      id: record.id,
      created_at: record.created_at,
      expires_at: record.expires_at,
    });
  }

  /**
   * An iOS Shortcuts automation posts { message, sender } here when an SMS
   * arrives. The relay finds the code, seals the same payload the Android app
   * would have built, and forgets the plaintext. Nothing about the message is
   * logged or audited beyond the device and the outcome.
   */
  async function postIngestText(req, res) {
    let body;
    try {
      body = await readBody(req, config.maxBodyBytes);
    } catch (err) {
      sendError(res, err.status || 400, err.message || 'bad_request');
      return;
    }

    if (!rateLimit(res, `anon:${limitKey(ip(req))}`, config.rateLimits.anonPerMinute, 60)) return;

    const auth = verifyShortcutToken({ store, req });
    if (!auth.ok) {
      store.audit({ event: 'auth_fail', surface: 'ingest_text', reason: auth.error, ip: ip(req) });
      sendError(res, auth.status, auth.error);
      return;
    }
    if (!rateLimit(res, `ingest:${auth.device.id}`, config.rateLimits.ingestPerHour, 3600)) return;

    let payload;
    try {
      payload = parseJsonBody(body);
    } catch (err) {
      sendError(res, err.status || 400, err.message);
      return;
    }

    const message = typeof payload.message === 'string' ? payload.message : '';
    if (!message.trim() || message.length > 4000) {
      sendError(res, 400, 'missing_message', 'send the SMS text as "message"');
      return;
    }
    // Shortcuts may hand over a contact rather than a string; keep it short text.
    const sender = String(payload.sender ?? '').trim().slice(0, 100);

    const bundle = store.getKeybundle();
    if (!bundle) {
      sendError(res, 503, 'not_provisioned');
      return;
    }

    store.touchDevice(auth.device.id);

    const extracted = extractOtp(message);
    if (!extracted) {
      // A 200, not an error: the automation fired on a message that merely
      // mentions an OTP ("never share your OTP"), which is expected.
      store.audit({ event: 'ingest_skipped', device_id: auth.device.id, reason: 'no_code', ip: ip(req) });
      sendJson(res, 200, { forwarded: false, reason: 'no_code' });
      return;
    }

    const plaintext = JSON.stringify({
      code: extracted.code,
      sender,
      message,
      received_at: Math.floor(Date.now() / 1000),
    });
    const ciphertext = sealToBase64(Buffer.from(plaintext, 'utf8'), bundle.public_key);

    const record = store.addOtp({ ciphertext, deviceId: auth.device.id, ttlSeconds: config.otpTtlSeconds });
    store.audit({
      event: 'ingest',
      via: 'shortcut',
      otp_id: record.id,
      device_id: auth.device.id,
      ip: ip(req),
      bytes: ciphertext.length,
      ttl_seconds: config.otpTtlSeconds,
    });

    sendJson(res, 201, { forwarded: true, id: record.id, expires_at: record.expires_at });
  }

  // ------------------------------------------------------------------- reads

  function shape(record) {
    return {
      id: record.id,
      seq: record.seq,
      ciphertext: record.ciphertext,
      device_id: record.device_id,
      created_at: record.created_at,
      expires_at: record.expires_at,
    };
  }

  function getOtps(req, res, url) {
    const token = requireReader(req, res);
    if (!token) return;

    const since = Number.parseInt(url.searchParams.get('since'), 10) || 0;
    const limit = Math.min(Math.max(Number.parseInt(url.searchParams.get('limit'), 10) || 20, 1), 100);
    const records = store.listOtps({ since, limit });

    store.audit({
      event: 'read_list',
      token_id: token.id,
      token_label: token.label,
      ip: ip(req),
      count: records.length,
      otp_ids: records.map((r) => r.id),
    });

    sendJson(res, 200, {
      otps: records.map(shape),
      latest_seq: store.currentSeq(),
      server_time: Math.floor(Date.now() / 1000),
    });
  }

  function getLatest(req, res, url) {
    const token = requireReader(req, res);
    if (!token) return;

    const record = store.latestOtp();
    const burn = url.searchParams.get('burn') === '1';

    store.audit({
      event: 'read_latest',
      token_id: token.id,
      token_label: token.label,
      ip: ip(req),
      otp_id: record ? record.id : null,
      burned: Boolean(record && burn),
    });

    if (!record) {
      sendJson(res, 404, { error: 'no_otp_available', server_time: Math.floor(Date.now() / 1000) });
      return;
    }

    // Burn-after-read: for an agent that has consumed the code, deleting it
    // immediately shrinks the window in which it is worth stealing.
    if (burn) store.deleteOtp(record.id);

    sendJson(res, 200, { otp: shape(record), server_time: Math.floor(Date.now() / 1000) });
  }

  /**
   * Long-poll. An agent driving a login calls this before triggering "send code",
   * then blocks here until the SMS lands -- no polling loop, no missed window.
   *
   * The cursor is `after_seq`, not a timestamp. Omitting it baselines on the
   * current sequence, which is what makes the default behaviour "return the
   * next code to arrive" rather than "return whatever is already sitting there".
   * The response always carries the cursor to use next, so a caller that needs
   * to wait longer than one poll can chain without a gap.
   */
  async function getWait(req, res, url) {
    const token = requireReader(req, res);
    if (!token) return;

    const rawAfter = url.searchParams.get('after_seq');
    const parsedAfter = Number.parseInt(rawAfter, 10);
    const afterSeq = Number.isFinite(parsedAfter) ? parsedAfter : store.currentSeq();

    const timeout = Math.min(
      Math.max(Number.parseInt(url.searchParams.get('timeout'), 10) || 50, 1),
      config.maxWaitSeconds,
    );

    let aborted = false;
    req.on('close', () => { aborted = true; });

    const record = await store.waitForOtp({ afterSeq, timeoutMs: timeout * 1000 });
    if (aborted) return;
    // The token may have been revoked while this request was waiting.
    if (token.revoked) {
      sendError(res, 401, 'invalid_token');
      return;
    }

    store.audit({
      event: 'read_wait',
      token_id: token.id,
      token_label: token.label,
      ip: ip(req),
      otp_id: record ? record.id : null,
      waited_up_to: timeout,
    });

    if (record && url.searchParams.get('burn') === '1') store.deleteOtp(record.id);

    sendJson(res, 200, {
      otp: record ? shape(record) : null,
      // Where to resume from: past this record, or unchanged if nothing arrived.
      after_seq: record ? record.seq : afterSeq,
      server_time: Math.floor(Date.now() / 1000),
    });
  }

  function deleteOtp(req, res, id) {
    const token = requireReader(req, res);
    if (!token) return;

    const removed = store.deleteOtp(id);
    store.audit({ event: 'delete_otp', token_id: token.id, token_label: token.label, ip: ip(req), otp_id: id, removed });
    sendJson(res, removed ? 200 : 404, removed ? { deleted: id } : { error: 'not_found' });
  }

  // --------------------------------------------------------------- keybundle

  /**
   * The bundle holds the reader public key plus the reader private key wrapped
   * under an Argon2id-derived key. The pod stores it but cannot open it: the
   * passphrase never leaves the client. Requiring a reader token to fetch it
   * means an anonymous visitor cannot pull the blob down for offline guessing.
   */
  function getKeybundle(req, res) {
    const token = requireReader(req, res);
    if (!token) return;

    const bundle = store.getKeybundle();
    if (!bundle) {
      sendJson(res, 404, { error: 'not_provisioned' });
      return;
    }
    store.audit({ event: 'read_keybundle', token_id: token.id, token_label: token.label, ip: ip(req) });
    sendJson(res, 200, bundle);
  }

  async function putKeybundle(req, res) {
    const token = requireReader(req, res, 'admin');
    if (!token) return;

    let payload;
    try {
      payload = parseJsonBody(await readBody(req, config.maxBodyBytes));
    } catch (err) {
      sendError(res, err.status || 400, err.message);
      return;
    }

    const { public_key: publicKey, wrapped_private_key: wrapped } = payload;
    if (typeof publicKey !== 'string' || !publicKey) {
      sendError(res, 400, 'missing_public_key');
      return;
    }
    // The relay seals iPhone texts to this key, so a bad one would fail them all.
    if (!/^[A-Za-z0-9+/]{43}=$/.test(publicKey)) {
      sendError(res, 400, 'malformed_public_key');
      return;
    }
    if (!wrapped || typeof wrapped !== 'object') {
      sendError(res, 400, 'missing_wrapped_private_key');
      return;
    }
    for (const field of ['salt', 'nonce', 'ciphertext', 'opslimit', 'memlimit', 'alg']) {
      if (wrapped[field] === undefined) {
        sendError(res, 400, 'incomplete_wrapped_private_key', `missing ${field}`);
        return;
      }
    }

    // Starting over hands the relay to whoever did it, who must not get codes from other people's mailboxes.
    const previous = store.getKeybundle();
    if (previous && previous.public_key !== publicKey) mailboxes.removeAll();

    const bundle = store.setKeybundle({
      public_key: publicKey,
      wrapped_private_key: wrapped,
      created_at: Math.floor(Date.now() / 1000),
    });

    store.audit({ event: 'keybundle_set', token_id: token.id, ip: ip(req), public_key: publicKey });
    sendJson(res, 200, bundle);
  }

  // ------------------------------------------------------------------- admin

  function getAudit(req, res, url) {
    const token = requireReader(req, res, 'admin');
    if (!token) return;
    const limit = Math.min(Math.max(Number.parseInt(url.searchParams.get('limit'), 10) || 100, 1), 1000);
    sendJson(res, 200, { entries: store.readAudit(limit) });
  }

  function getTokens(req, res) {
    const token = requireReader(req, res, 'admin');
    if (!token) return;
    sendJson(res, 200, { tokens: store.listTokens() });
  }

  async function postTokens(req, res) {
    const actor = requireReader(req, res, 'admin');
    if (!actor) return;

    let payload;
    try {
      payload = parseJsonBody(await readBody(req, config.maxBodyBytes));
    } catch (err) {
      sendError(res, err.status || 400, err.message);
      return;
    }

    const label = String(payload.label || '').trim().slice(0, 80);
    if (!label) {
      sendError(res, 400, 'missing_label');
      return;
    }

    const requested = Array.isArray(payload.scopes) ? payload.scopes : ['read'];
    const scopes = requested.filter((s) => s === 'read' || s === 'admin');
    if (scopes.length === 0) {
      sendError(res, 400, 'invalid_scopes');
      return;
    }

    const { record, secret } = store.addToken({ label, scopes });
    store.audit({ event: 'token_create', actor: actor.id, ip: ip(req), token_id: record.id, label, scopes });

    // `secret` appears in this response and nowhere else, ever.
    sendJson(res, 201, { token: secret, id: record.id, label, scopes });
  }

  function deleteToken(req, res, id) {
    const actor = requireReader(req, res, 'admin');
    if (!actor) return;
    const revoked = store.revokeToken(id);
    store.audit({ event: 'token_revoke', actor: actor.id, ip: ip(req), token_id: id, revoked });
    sendJson(res, revoked ? 200 : 404, revoked ? { revoked: id } : { error: 'not_found' });
  }

  function getDevices(req, res) {
    const token = requireReader(req, res, 'admin');
    if (!token) return;
    // Strip the secrets -- listing devices must not hand out ingest ability.
    sendJson(res, 200, {
      devices: store.listDevices().map(({ secret, secret_hash: secretHash, ...rest }) => rest),
    });
  }

  async function postDevices(req, res) {
    const actor = requireReader(req, res, 'admin');
    if (!actor) return;

    let payload;
    try {
      payload = parseJsonBody(await readBody(req, config.maxBodyBytes));
    } catch (err) {
      sendError(res, err.status || 400, err.message);
      return;
    }

    const id = String(payload.id || '').trim().slice(0, 64);
    if (!/^[a-zA-Z0-9._-]+$/.test(id)) {
      sendError(res, 400, 'invalid_device_id', 'use [a-zA-Z0-9._-]');
      return;
    }

    const kind = payload.kind === 'shortcut' ? 'shortcut' : 'app';
    // A shortcut secret travels in a header as "<id>:<secret>", so base64url.
    const secret = crypto.randomBytes(32).toString(kind === 'shortcut' ? 'base64url' : 'base64');
    const record = store.addDevice({ id, label: payload.label, secret, kind });
    store.audit({ event: 'device_create', actor: actor.id, ip: ip(req), device_id: id, kind });

    sendJson(res, 201, { id: record.id, label: record.label, kind, secret });
  }

  async function patchDevice(req, res, id) {
    const actor = requireReader(req, res, 'admin');
    if (!actor) return;

    let payload;
    try {
      payload = parseJsonBody(await readBody(req, config.maxBodyBytes));
    } catch (err) {
      sendError(res, err.status || 400, err.message);
      return;
    }

    const label = typeof payload.label === 'string' ? payload.label.trim().slice(0, 80) : '';
    if (!label) {
      sendError(res, 400, 'missing_label');
      return;
    }
    const renamed = store.renameDevice(id, label);
    store.audit({ event: 'device_rename', actor: actor.id, ip: ip(req), device_id: id, renamed });
    sendJson(res, renamed ? 200 : 404, renamed ? { id, label } : { error: 'not_found' });
  }

  function deleteDevice(req, res, id) {
    const actor = requireReader(req, res, 'admin');
    if (!actor) return;
    const revoked = store.revokeDevice(id);
    store.audit({ event: 'device_revoke', actor: actor.id, ip: ip(req), device_id: id, revoked });
    sendJson(res, revoked ? 200 : 404, revoked ? { revoked: id } : { error: 'not_found' });
  }

  // Any reader may see which mailboxes are read, as it gets their codes anyway. Changing them takes an admin.
  function getMailboxes(req, res) {
    const token = requireReader(req, res);
    if (!token) return;
    sendJson(res, 200, { mailboxes: mailboxes.list() });
  }

  async function postMailboxes(req, res) {
    const actor = requireReader(req, res, 'admin');
    if (!actor) return;

    let payload;
    try {
      payload = parseJsonBody(await readBody(req, config.maxBodyBytes));
    } catch (err) {
      sendError(res, err.status || 400, err.message);
      return;
    }

    const { address, host, password } = payload;
    const valid = typeof address === 'string' && /^[^\s@]+@[^\s@]+$/.test(address) && address.length <= 254
      && typeof host === 'string' && /^[a-z0-9.-]{1,253}$/i.test(host)
      && typeof password === 'string' && password.length > 0 && password.length <= 1024;
    if (!valid) {
      sendError(res, 400, 'invalid_mailbox');
      return;
    }
    if (!store.getKeybundle()) {
      sendError(res, 503, 'not_provisioned');
      return;
    }
    const isFull = () => {
      if (!mailboxes.isFull(address)) return false;
      sendError(res, 409, 'too_many_mailboxes');
      return true;
    };
    if (isFull()) return;

    const refused = await mailboxes.check({ address, host, password });
    if (refused) {
      sendError(res, 422, 'mailbox_refused', refused);
      return;
    }
    // Things may have changed during the check: the actor removed, or another mailbox added.
    if (actor.revoked) {
      sendError(res, 401, 'invalid_token');
      return;
    }
    if (isFull()) return;

    const { id } = mailboxes.add({ address, host, password });
    store.audit({ event: 'mailbox_add', actor: actor.id, ip: ip(req), mailbox_id: id });
    sendJson(res, 201, { id, address });
  }

  function deleteMailbox(req, res, id) {
    const actor = requireReader(req, res, 'admin');
    if (!actor) return;
    const removed = mailboxes.remove(id);
    store.audit({ event: 'mailbox_remove', actor: actor.id, ip: ip(req), mailbox_id: id, removed });
    sendJson(res, removed ? 200 : 404, removed ? { removed: id } : { error: 'not_found' });
  }

  // ------------------------------------------------------------------ router

  /** @returns {boolean} true if the request was handled here. */
  async function handle(req, res, url) {
    const p = url.pathname;
    if (!p.startsWith(BASE)) return false;

    const route = p.slice(BASE.length) || '/';
    const method = req.method.toUpperCase();

    if (route === '/ingest' && method === 'POST') { await postIngest(req, res); return true; }
    if (route === '/ingest/text' && method === 'POST') { await postIngestText(req, res); return true; }
    if (route === '/otps' && method === 'GET') { getOtps(req, res, url); return true; }
    if (route === '/otps/latest' && method === 'GET') { getLatest(req, res, url); return true; }
    if (route === '/otps/wait' && method === 'GET') { await getWait(req, res, url); return true; }

    const otpMatch = /^\/otps\/([A-Za-z0-9-]{1,64})$/.exec(route);
    if (otpMatch && method === 'DELETE') { deleteOtp(req, res, otpMatch[1]); return true; }

    if (route === '/keybundle' && method === 'GET') { getKeybundle(req, res); return true; }
    if (route === '/keybundle' && method === 'PUT') { await putKeybundle(req, res); return true; }

    if (route === '/audit' && method === 'GET') { getAudit(req, res, url); return true; }

    if (route === '/tokens' && method === 'GET') { getTokens(req, res); return true; }
    if (route === '/tokens' && method === 'POST') { await postTokens(req, res); return true; }
    const tokenMatch = /^\/tokens\/([A-Za-z0-9-]{1,64})$/.exec(route);
    if (tokenMatch && method === 'DELETE') { deleteToken(req, res, tokenMatch[1]); return true; }

    if (route === '/devices' && method === 'GET') { getDevices(req, res); return true; }
    if (route === '/devices' && method === 'POST') { await postDevices(req, res); return true; }
    const deviceMatch = /^\/devices\/([A-Za-z0-9._-]{1,64})$/.exec(route);
    if (deviceMatch && method === 'PATCH') { await patchDevice(req, res, deviceMatch[1]); return true; }
    if (deviceMatch && method === 'DELETE') { deleteDevice(req, res, deviceMatch[1]); return true; }

    if (route === '/mailboxes' && method === 'GET') { getMailboxes(req, res); return true; }
    if (route === '/mailboxes' && method === 'POST') { await postMailboxes(req, res); return true; }
    const mailboxMatch = /^\/mailboxes\/([a-f0-9-]{36})$/.exec(route);
    if (mailboxMatch && method === 'DELETE') { deleteMailbox(req, res, mailboxMatch[1]); return true; }

    sendError(res, 404, 'unknown_endpoint');
    return true;
  }

  return { handle, BASE };
}

module.exports = { createRouter, BASE };
