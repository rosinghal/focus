'use strict';

const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');

/**
 * A tiny file-backed store.
 *
 * There is deliberately no database here. The working set is a handful of
 * records with a ten-minute lifetime, and every OTP body is opaque ciphertext.
 * The exception is mailboxes.json: its passwords are encrypted only when MAILBOX_KEY is set.
 * A JSON file that is held in memory and flushed atomically is both sufficient
 * and auditable -- and it keeps the dependency tree empty, which matters more
 * for a box that brokers second factors than shaving a millisecond off a read.
 *
 * Writes go to a temp file and are renamed into place, so a crash mid-flush
 * leaves the previous good file rather than a truncated one.
 */
class JsonFile {
  constructor(file, fallback) {
    this.file = file;
    this.fallback = fallback;
    this.data = this._read();
    this._flushTimer = null;
  }

  _read() {
    try {
      const raw = fs.readFileSync(this.file, 'utf8');
      return JSON.parse(raw);
    } catch (err) {
      if (err.code === 'ENOENT') return structuredClone(this.fallback);
      // A corrupt file must not be silently replaced with an empty one: that
      // would throw away reader tokens. Leave it in place, so every start fails
      // until someone repairs it.
      if (err instanceof SyntaxError) {
        throw new Error(`Corrupt store ${this.file}. Refusing to start until it is repaired or removed.`);
      }
      throw err;
    }
  }

  flush() {
    const tmp = `${this.file}.tmp.${process.pid}`;
    fs.writeFileSync(tmp, JSON.stringify(this.data, null, 2), { mode: 0o600 });
    fs.renameSync(tmp, this.file);
  }

  /** Coalesce bursts of writes into one flush on the next tick. */
  save() {
    if (this._flushTimer) return;
    this._flushTimer = setTimeout(() => {
      this._flushTimer = null;
      try {
        this.flush();
      } catch (err) {
        console.error(`[store] flush failed for ${this.file}:`, err.message);
      }
    }, 25);
    this._flushTimer.unref?.();
  }

  /** Flush synchronously -- used on shutdown so nothing in flight is lost. */
  saveNow() {
    if (this._flushTimer) {
      clearTimeout(this._flushTimer);
      this._flushTimer = null;
    }
    this.flush();
  }
}

// The audit log is kept in two files of at most this size, so it can't fill the disk.
const AUDIT_MAX_BYTES = 5 * 1024 * 1024;

class Store {
  constructor(dataDir, { auditMaxBytes = AUDIT_MAX_BYTES } = {}) {
    this.dataDir = dataDir;
    this.auditMaxBytes = auditMaxBytes;
    fs.mkdirSync(dataDir, { recursive: true, mode: 0o700 });
    // Tighten an existing directory too -- device secrets live here.
    try {
      fs.chmodSync(dataDir, 0o700);
    } catch { /* best effort on exotic filesystems */ }

    this.devices = new JsonFile(path.join(dataDir, 'devices.json'), []);
    this.tokens = new JsonFile(path.join(dataDir, 'tokens.json'), []);
    this.keybundle = new JsonFile(path.join(dataDir, 'keybundle.json'), null);
    this.otps = new JsonFile(path.join(dataDir, 'otps.json'), []);
    this.mailboxes = new JsonFile(path.join(dataDir, 'mailboxes.json'), []);

    // Monotonic sequence, persisted separately so it keeps climbing even as
    // expired OTPs are deleted. Wall-clock seconds are too coarse to order or
    // to say "only codes newer than this call" -- two OTPs in the same second
    // would be indistinguishable, and a waiter would match one already stored.
    this.meta = new JsonFile(path.join(dataDir, 'meta.json'), { next_seq: 1 });

    this.auditPath = path.join(dataDir, 'audit.jsonl');
    this.oldAuditPath = path.join(dataDir, 'audit.old.jsonl');
    this.auditBytes = fs.statSync(this.auditPath, { throwIfNoEntry: false })?.size ?? 0;

    // Replay defence for ingest: nonces seen recently. Memory-only by design --
    // a restart widens the replay window to the clock-skew bound at worst.
    this.seenNonces = new Map();

    // Long-poll waiters, resolved the moment a new OTP lands.
    this.waiters = new Set();
  }

  // ---------------------------------------------------------------- devices

  listDevices() {
    return this.devices.data;
  }

  getDevice(id) {
    return this.devices.data.find((d) => d.id === id && !d.revoked) || null;
  }

  /**
   * `kind` is 'app' (Android: signs each request with an HMAC, so the secret
   * must be kept) or 'shortcut' (iPhone: presents a bearer token, so only its
   * hash is kept, as for reader tokens).
   */
  addDevice({ id, label, secret, kind = 'app' }) {
    const existing = this.devices.data.findIndex((d) => d.id === id);
    const shortcut = kind === 'shortcut';
    const record = {
      id,
      label: label || id,
      kind,
      secret: shortcut ? null : secret,
      secret_hash: shortcut ? crypto.createHash('sha256').update(secret).digest('hex') : null,
      created_at: Math.floor(Date.now() / 1000),
      last_seen_at: null,
      revoked: false,
    };
    if (existing >= 0) this.devices.data[existing] = record;
    else this.devices.data.push(record);
    this.devices.save();
    return record;
  }

  renameDevice(id, label) {
    const device = this.getDevice(id);
    if (!device) return false;
    device.label = label;
    this.devices.save();
    return true;
  }

  revokeDevice(id) {
    const device = this.devices.data.find((d) => d.id === id);
    if (!device) return false;
    device.revoked = true;
    this.devices.save();
    return true;
  }

  touchDevice(id) {
    const device = this.devices.data.find((d) => d.id === id);
    if (!device) return;
    device.last_seen_at = Math.floor(Date.now() / 1000);
    this.devices.save();
  }

  // ----------------------------------------------------------------- tokens

  /**
   * Tokens are stored only as SHA-256 hashes. Someone who reads tokens.json
   * off a compromised pod still cannot authenticate as a reader.
   */
  addToken({ label, scopes }) {
    const secret = `otps_${crypto.randomBytes(32).toString('base64url')}`;
    const record = {
      id: crypto.randomUUID(),
      label,
      hash: crypto.createHash('sha256').update(secret).digest('hex'),
      scopes,
      created_at: Math.floor(Date.now() / 1000),
      last_used_at: null,
      revoked: false,
    };
    this.tokens.data.push(record);
    this.tokens.save();
    // The plaintext is returned exactly once and never persisted.
    return { record, secret };
  }

  findToken(secret) {
    const hash = crypto.createHash('sha256').update(secret).digest('hex');
    const hashBuf = Buffer.from(hash, 'hex');
    for (const token of this.tokens.data) {
      if (token.revoked) continue;
      const candidate = Buffer.from(token.hash, 'hex');
      if (candidate.length === hashBuf.length && crypto.timingSafeEqual(candidate, hashBuf)) {
        return token;
      }
    }
    return null;
  }

  touchToken(id) {
    const token = this.tokens.data.find((t) => t.id === id);
    if (!token) return;
    token.last_used_at = Math.floor(Date.now() / 1000);
    this.tokens.save();
  }

  revokeToken(id) {
    const token = this.tokens.data.find((t) => t.id === id);
    if (!token) return false;
    token.revoked = true;
    this.tokens.save();
    return true;
  }

  listTokens() {
    // Never leak the hash: it is offline-guessable for a weak token.
    return this.tokens.data.map(({ hash, ...rest }) => rest);
  }

  // -------------------------------------------------------------- mailboxes

  listMailboxes() {
    return this.mailboxes.data;
  }

  addMailbox(mailbox) {
    const record = { id: crypto.randomUUID(), ...mailbox, created_at: Math.floor(Date.now() / 1000) };
    this.mailboxes.data.push(record);
    this.mailboxes.saveNow();
    return record;
  }

  setMailboxes(mailboxes) {
    this.mailboxes.data = mailboxes;
    this.mailboxes.saveNow();
  }

  removeMailbox(id) {
    const index = this.mailboxes.data.findIndex((box) => box.id === id);
    if (index === -1) return false;
    this.mailboxes.data.splice(index, 1);
    this.mailboxes.saveNow();
    return true;
  }

  // -------------------------------------------------------------- keybundle

  getKeybundle() {
    return this.keybundle.data;
  }

  setKeybundle(bundle) {
    this.keybundle.data = bundle;
    this.keybundle.saveNow();
    return bundle;
  }

  // ------------------------------------------------------------------- otps

  addOtp({ ciphertext, deviceId, ttlSeconds }) {
    const now = Math.floor(Date.now() / 1000);
    const seq = this.meta.data.next_seq;
    this.meta.data.next_seq += 1;
    this.meta.save();

    const record = {
      id: crypto.randomUUID(),
      seq,
      ciphertext,
      device_id: deviceId,
      created_at: now,
      expires_at: now + ttlSeconds,
    };
    this.otps.data.push(record);
    this.otps.save();
    this._notifyWaiters(record);
    return record;
  }

  /** Highest sequence number ever issued -- the cursor a waiter baselines on. */
  currentSeq() {
    return this.meta.data.next_seq - 1;
  }

  listOtps({ since = 0, afterSeq = null, limit = 50 } = {}) {
    const now = Math.floor(Date.now() / 1000);
    return this.otps.data
      .filter((o) => o.expires_at > now
        && o.created_at >= since
        && (afterSeq === null || o.seq > afterSeq))
      .sort((a, b) => b.seq - a.seq)
      .slice(0, limit);
  }

  latestOtp() {
    return this.listOtps({ limit: 1 })[0] || null;
  }

  deleteOtp(id) {
    const index = this.otps.data.findIndex((o) => o.id === id);
    if (index === -1) return false;
    this.otps.data.splice(index, 1);
    this.otps.save();
    return true;
  }

  /** Hard-delete anything past its TTL. Returns how many rows went away. */
  sweep() {
    const now = Math.floor(Date.now() / 1000);
    const before = this.otps.data.length;
    this.otps.data = this.otps.data.filter((o) => o.expires_at > now);
    const removed = before - this.otps.data.length;
    if (removed > 0) this.otps.save();

    for (const [nonce, expiry] of this.seenNonces) {
      if (expiry <= now) this.seenNonces.delete(nonce);
    }
    return removed;
  }

  // ---------------------------------------------------------------- waiters

  _notifyWaiters(record) {
    for (const waiter of [...this.waiters]) {
      this.waiters.delete(waiter);
      waiter(record);
    }
  }

  /**
   * Resolve as soon as an OTP with a sequence above `afterSeq` arrives, or on
   * timeout. This is what lets an agent sit and wait through a login flow
   * instead of hammering the endpoint -- and the sequence cursor is what makes
   * "only codes that arrive from now on" exact rather than approximately right.
   */
  waitForOtp({ afterSeq = 0, timeoutMs }) {
    // Oldest first: the caller resumes from the record it gets, so handing out
    // the newest would skip any others that arrived between two polls.
    const existing = this.listOtps({ afterSeq, limit: Infinity }).at(-1);
    if (existing) return Promise.resolve(existing);

    return new Promise((resolve) => {
      const timer = setTimeout(() => {
        this.waiters.delete(onOtp);
        resolve(null);
      }, timeoutMs);
      timer.unref?.();

      const onOtp = (record) => {
        clearTimeout(timer);
        resolve(record);
      };
      this.waiters.add(onOtp);
    });
  }

  // ------------------------------------------------------------------ nonce

  /** True if this nonce is fresh; records it. False means a replay. */
  consumeNonce(nonce, ttlSeconds) {
    if (this.seenNonces.has(nonce)) return false;
    this.seenNonces.set(nonce, Math.floor(Date.now() / 1000) + ttlSeconds);
    return true;
  }

  // ------------------------------------------------------------------ audit

  /**
   * Append-only audit trail. Records who read what and when, but never the
   * ciphertext -- the log is for accountability, not a second copy of secrets.
   */
  audit(entry) {
    const line = `${JSON.stringify({ ts: new Date().toISOString(), ...entry })}\n`;
    try {
      if (this.auditBytes > 0 && this.auditBytes + Buffer.byteLength(line) > this.auditMaxBytes) {
        fs.renameSync(this.auditPath, this.oldAuditPath);
        this.auditBytes = 0;
      }
      fs.appendFileSync(this.auditPath, line, { mode: 0o600 });
      this.auditBytes += Buffer.byteLength(line);
    } catch (err) {
      console.error('[audit] write failed:', err.message);
    }
  }

  readAudit(limit = 200) {
    const read = (file) => {
      try {
        return fs.readFileSync(file, 'utf8');
      } catch (err) {
        if (err.code === 'ENOENT') return '';
        throw err;
      }
    };
    const raw = read(this.oldAuditPath) + read(this.auditPath);
    return raw
      .split('\n')
      .filter(Boolean)
      .slice(-limit)
      .map((line) => {
        try {
          return JSON.parse(line);
        } catch {
          return { ts: null, event: 'unparseable', raw: line };
        }
      })
      .reverse();
  }

  closeSync() {
    for (const file of [this.devices, this.tokens, this.keybundle, this.otps, this.mailboxes, this.meta]) {
      try {
        file.saveNow();
      } catch (err) {
        console.error('[store] shutdown flush failed:', err.message);
      }
    }
  }
}

module.exports = { Store, JsonFile };
