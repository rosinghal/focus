const { createHash, createHmac, randomBytes, randomInt } = require('node:crypto');
const codes = require('./codes');

const API = '/api/v1';
const REQUEST_TIMEOUT_MS = 20 * 1000;
const WAIT_SECONDS = 50;
const RETRY_MS = [3000, 10 * 1000, 30 * 1000, 60 * 1000];
const KEY_WRAP = { opslimit: 4, memlimit: 64 * 1024 * 1024 };
// No I, L, O or U, so nothing is ambiguous when read off a screen.
const PASSPHRASE_LETTERS = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';

let sodiumReady = null;

const loadSodium = () => {
  sodiumReady ??= (async () => {
    const sodium = require('libsodium-wrappers-sumo');
    await sodium.ready;
    return sodium;
  })();
  return sodiumReady;
};

const toBase64 = (bytes) => Buffer.from(bytes).toString('base64');
const fromBase64 = (text) => new Uint8Array(Buffer.from(String(text), 'base64'));

const seal = async (publicKey, data) => {
  const sodium = await loadSodium();
  return toBase64(sodium.crypto_box_seal(sodium.from_string(JSON.stringify(data)), fromBase64(publicKey)));
};

const open = async ({ publicKey, privateKey }, ciphertext) => {
  const sodium = await loadSodium();
  return JSON.parse(sodium.to_string(sodium.crypto_box_seal_open(fromBase64(ciphertext), fromBase64(publicKey), fromBase64(privateKey))));
};

const newKeys = async () => {
  const sodium = await loadSodium();
  const { publicKey, privateKey } = sodium.crypto_box_keypair();
  return { publicKey: toBase64(publicKey), privateKey: toBase64(privateKey) };
};

const publicKeyOf = async (privateKey) => {
  const sodium = await loadSodium();
  return toBase64(sodium.crypto_scalarmult_base(fromBase64(privateKey)));
};

const newPassphrase = () =>
  Array.from({ length: 16 }, () => PASSPHRASE_LETTERS[randomInt(PASSPHRASE_LETTERS.length)])
    .join('')
    .match(/.{4}/g)
    .join('-');

const wrapKey = (sodium, passphrase, { salt, opslimit, memlimit, alg }) =>
  sodium.crypto_pwhash(
    sodium.crypto_secretbox_KEYBYTES,
    String(passphrase).toUpperCase().replace(/[^0-9A-Z]/g, ''),
    fromBase64(salt),
    opslimit,
    memlimit,
    alg,
  );

const wrapPrivateKey = async (privateKey, passphrase) => {
  const sodium = await loadSodium();
  const nonce = sodium.randombytes_buf(sodium.crypto_secretbox_NONCEBYTES);
  const params = {
    salt: toBase64(sodium.randombytes_buf(sodium.crypto_pwhash_SALTBYTES)),
    ...KEY_WRAP,
    alg: sodium.crypto_pwhash_ALG_ARGON2ID13,
  };
  const ciphertext = sodium.crypto_secretbox_easy(fromBase64(privateKey), nonce, wrapKey(sodium, passphrase, params));
  return { ...params, nonce: toBase64(nonce), ciphertext: toBase64(ciphertext) };
};

const unwrapPrivateKey = async (wrapped, passphrase) => {
  const sodium = await loadSodium();
  const key = wrapKey(sodium, passphrase, wrapped);
  return toBase64(sodium.crypto_secretbox_open_easy(fromBase64(wrapped.ciphertext), fromBase64(wrapped.nonce), key));
};

// Codes and keys may only travel over HTTPS; plain HTTP is for a relay on this machine.
const parseUrl = (input) => {
  const text = String(input ?? '').trim();
  try {
    const url = new URL(/^https?:\/\//i.test(text) ? text : `https://${text}`);
    const local = ['localhost', '127.0.0.1'].includes(url.hostname);
    if (url.username || (!local && !url.hostname.includes('.'))) return null;
    return url.protocol === 'https:' || local ? url.origin + url.pathname.replace(/\/+$/, '') : null;
  } catch {
    return null;
  }
};

const relayError = (status, reason, detail) => Object.assign(new Error(reason), { status, detail });

const request = async (url, method, route, { token, headers, body, signal, timeoutMs = REQUEST_TIMEOUT_MS } = {}) => {
  const timeout = AbortSignal.timeout(timeoutMs);
  const response = await fetch(`${url}${API}${route}`, {
    method,
    headers: {
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(body ? { 'Content-Type': 'application/json' } : {}),
      ...headers,
    },
    body,
    redirect: 'error',
    signal: signal ? AbortSignal.any([signal, timeout]) : timeout,
  });
  const data = await response.json().catch(() => null);
  if (!response.ok) throw relayError(response.status, data?.error ?? 'relay-error', data?.detail);
  if (!data || typeof data !== 'object') throw relayError(0, 'not-a-relay');
  return data;
};

const signature = (secret, { path, timestamp, nonce, body }) =>
  createHmac('sha256', secret)
    .update(['v1', 'POST', path, String(timestamp), nonce, createHash('sha256').update(body).digest('hex')].join('\n'))
    .digest('hex');

const send = async ({ url, publicKey, device }, entry) => {
  const body = JSON.stringify({ ciphertext: await seal(publicKey, codes.toPayload(entry)) });
  const timestamp = Math.floor(Date.now() / 1000);
  const nonce = randomBytes(16).toString('hex');
  return request(url, 'POST', '/ingest', {
    body,
    headers: {
      'X-Device-Id': device.id,
      'X-Timestamp': String(timestamp),
      'X-Nonce': nonce,
      'X-Signature': signature(device.secret, { path: `${API}/ingest`, timestamp, nonce, body }),
    },
  });
};

const shortId = () => randomBytes(3).toString('hex');

const admin = ({ url, token }, method, route, data) =>
  request(url, method, route, { token, body: data && JSON.stringify(data) });

const KINDS = { mac: 'Mac', android: 'Android', iphone: 'iPhone' };
const MAX_NAME = 40;

const cleanName = (name) => String(name ?? '').replace(/\s+/g, ' ').trim().slice(0, MAX_NAME);

// The relay keeps one label per device, so it carries both the kind and whose it is.
const deviceLabel = (kind, name) => `Focus ${KINDS[kind]}${name ? `: ${name}` : ''}`;

const parseLabel = (label) => {
  const [, title, name = ''] = String(label).match(/^Focus (Mac|Android|iPhone)(?:: (.*))?$/) ?? [];
  const kind = Object.keys(KINDS).find((key) => KINDS[key] === title);
  return kind ? { kind, name } : { kind: 'other', name: String(label) };
};

const addDevice = (relay, kind, name = '') =>
  admin(relay, 'POST', '/devices', {
    id: `focus-${kind}-${shortId()}`,
    label: deviceLabel(kind, cleanName(name)),
    ...(kind === 'iphone' ? { kind: 'shortcut' } : {}),
  });

// Labelled with the device's id, so any Mac on the relay can revoke both together.
const tokenLabel = (deviceId) => `Focus ${deviceId}`;
const addToken = (relay, deviceId, scopes) => admin(relay, 'POST', '/tokens', { label: tokenLabel(deviceId), scopes });

const enrolMac = async (relay, name) => {
  const { id, secret } = await addDevice(relay, 'mac', name);
  const { token } = await addToken(relay, id, ['read', 'admin']);
  return { token, device: { id, secret } };
};

const setUpKeys = async (setup, { passphrase, replace }) => {
  const bundle = await admin(setup, 'GET', '/keybundle').catch((error) => {
    if (error.status === 404) return null;
    throw error;
  });
  if (bundle && !replace) {
    if (!passphrase) throw relayError(0, 'already-set-up');
    const privateKey = await unwrapPrivateKey(bundle.wrapped_private_key, passphrase).catch(() => {
      throw relayError(0, 'wrong-passphrase');
    });
    // A tampered relay could offer its own public key here and read every code sealed with it.
    if ((await publicKeyOf(privateKey)) !== bundle.public_key) throw relayError(0, 'wrong-key');
    return { publicKey: bundle.public_key, privateKey, passphrase };
  }
  const keys = await newKeys();
  const created = newPassphrase();
  await admin(setup, 'PUT', '/keybundle', {
    public_key: keys.publicKey,
    wrapped_private_key: await wrapPrivateKey(keys.privateKey, created),
  });
  return { ...keys, passphrase: created };
};

// The setup key only mints this Mac's own token, so it can be removed from the relay afterwards.
const connect = async ({ url, setupKey, passphrase, replace = false }) => {
  const setup = { url, token: setupKey };
  const keys = await setUpKeys(setup, { passphrase, replace });
  return { url, ...keys, ...(await enrolMac(setup)) };
};

const invite = async (relay, kind, name) => {
  const device = await addDevice(relay, kind, name);
  const { token } = await addToken(relay, device.id, kind === 'mac' ? ['read', 'admin'] : ['read']);
  const text = Buffer.from(
    JSON.stringify({
      v: 1,
      kind,
      url: relay.url,
      device_id: device.id,
      device_secret: device.secret,
      token,
      public_key: relay.publicKey,
      private_key: relay.privateKey,
      ...(kind === 'mac' ? { name: cleanName(name), passphrase: relay.passphrase } : {}),
    }),
  ).toString('base64url');
  return { id: device.id, text };
};

const parseInvite = (text) => {
  try {
    const data = JSON.parse(Buffer.from(String(text).trim(), 'base64url').toString());
    const fields = [data.device_id, data.token, data.public_key, data.private_key, data.passphrase];
    const url = parseUrl(data.url);
    if (data.v !== 1 || data.kind !== 'mac' || !url || !fields.every((field) => typeof field === 'string')) return null;
    return { ...data, url };
  } catch {
    return null;
  }
};

// Swaps the invite for this Mac's own keys and revokes it, so an invite left in a chat opens nothing.
const join = async (text) => {
  const data = parseInvite(text);
  if (!data) throw relayError(0, 'bad-invite');
  const invited = { url: data.url, token: data.token };
  const relay = {
    url: data.url,
    publicKey: data.public_key,
    privateKey: data.private_key,
    passphrase: data.passphrase,
    ...(await enrolMac(invited, data.name)),
  };
  // The invite's token goes last, so a join that is cut off can be tried again.
  await removeDevice(relay, data.device_id, { itself: true });
  return relay;
};

const pairIphone = async (relay, name) => {
  const device = await addDevice(relay, 'iphone', name);
  return { id: device.id, address: `${relay.url}${API}/ingest/text`, key: `Bearer ${device.id}:${device.secret}` };
};

// The device keeps its keys; only what it is called changes.
const renameDevice = (relay, { id, kind }, name) =>
  admin(relay, 'PATCH', `/devices/${id}`, { label: KINDS[kind] ? deviceLabel(kind, cleanName(name)) : cleanName(name) });

const listTokens = async (relay) => (await admin(relay, 'GET', '/tokens')).tokens.filter((token) => !token.revoked);

const ignoreMissing = (error) => {
  if (error.status !== 404) throw error;
};

// Another device loses its token first: if that is cut off, it is still listed and can be removed again.
// A Mac removing itself needs its own token until the end.
const removeDevice = async (relay, id, { itself = id === relay.device?.id } = {}) => {
  const tokens = (await listTokens(relay)).filter(({ label }) => label === tokenLabel(id));
  const revoke = async () => {
    for (const token of tokens) await admin(relay, 'DELETE', `/tokens/${token.id}`).catch(ignoreMissing);
  };
  if (!itself) await revoke();
  await admin(relay, 'DELETE', `/devices/${id}`).catch(ignoreMissing);
  if (itself) await revoke();
};

// Devices whose removal was cut off while their token still works. Listed, so they can be removed again.
const halfRemoved = (tokens, listed) => {
  const ids = tokens.map(({ label }) => String(label).match(/^Focus (focus-(?:mac|android|iphone)-[0-9a-f]+)$/)?.[1]);
  return [...new Set(ids)]
    .filter((id) => id && !listed.has(id))
    .map((id) => ({ id, kind: id.split('-')[1], name: '', lastAt: 0, seen: true, halfRemoved: true }));
};

const listDevices = async (relay) => {
  const [{ devices }, tokens] = await Promise.all([admin(relay, 'GET', '/devices'), listTokens(relay)]);
  const active = devices.filter((device) => !device.revoked);
  const listed = active.map((device) => ({
    id: device.id,
    ...parseLabel(device.label),
    lastAt: (device.last_seen_at ?? 0) * 1000,
    seen: Boolean(device.last_seen_at || tokens.find(({ label }) => label === tokenLabel(device.id))?.last_used_at),
  }));
  return [...listed, ...halfRemoved(tokens, new Set(active.map(({ id }) => id)))];
};

const listMailboxes = async (relay) => (await admin(relay, 'GET', '/mailboxes')).mailboxes;

const addMailbox = (relay, { address, host, password }) => admin(relay, 'POST', '/mailboxes', { address, host, password });

const removeMailbox = (relay, id) => admin(relay, 'DELETE', `/mailboxes/${id}`).catch(ignoreMissing);

const pause = (ms, signal) =>
  new Promise((resolve) => {
    const timer = setTimeout(resolve, ms);
    signal.addEventListener('abort', () => (clearTimeout(timer), resolve()), { once: true });
  });

// One request stays open until the relay has something newer than the last code seen.
const listen = (relay, { onEntry, onStatus }) => {
  const controller = new AbortController();
  const { signal } = controller;
  let seen = -1;
  let failures = 0;

  const fetchNew = async () => {
    const { otps, latest_seq: latest } = await request(relay.url, 'GET', '/otps?limit=50', { token: relay.token, signal });
    for (const { seq, ciphertext, device_id: deviceId } of [...otps].reverse()) {
      if (seq <= seen) continue;
      // Anything sealed to another key, such as before the relay was reset, is skipped.
      const payload = await open(relay, ciphertext).catch(() => null);
      const entry = codes.fromPayload(payload, Date.now());
      if (entry && !signal.aborted) onEntry(entry, deviceId);
    }
    seen = latest;
  };

  const loop = async () => {
    while (!signal.aborted) {
      try {
        await fetchNew();
        if (signal.aborted) return;
        failures = 0;
        onStatus('connected');
        await request(relay.url, 'GET', `/otps/wait?timeout=${WAIT_SECONDS}&after_seq=${seen}`, {
          token: relay.token,
          signal,
          timeoutMs: (WAIT_SECONDS + 15) * 1000,
        });
      } catch (error) {
        if (signal.aborted) return;
        onStatus([401, 403].includes(error.status) ? 'rejected' : 'offline');
        await pause(RETRY_MS[Math.min(failures, RETRY_MS.length - 1)], signal);
        failures += 1;
      }
    }
  };
  loop();
  return { stop: () => controller.abort() };
};

module.exports = {
  parseUrl,
  signature,
  seal,
  open,
  newKeys,
  newPassphrase,
  wrapPrivateKey,
  unwrapPrivateKey,
  connect,
  send,
  invite,
  join,
  pairIphone,
  removeDevice,
  renameDevice,
  listDevices,
  listMailboxes,
  addMailbox,
  removeMailbox,
  listen,
};
