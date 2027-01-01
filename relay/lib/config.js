'use strict';

const fs = require('node:fs');
const path = require('node:path');

/**
 * InstaPods writes `instapods env set` values into the app's `.env.local`, and
 * the systemd unit does not source it. We parse it ourselves rather than take
 * on a dotenv dependency -- this server ships with an empty dependency tree on
 * purpose.
 *
 * Both `.env` and `.env.local` are read, with `.env.local` winning, because
 * that is where the InstaPods CLI actually writes. Reading only `.env` looks
 * fine locally and then silently ignores every variable set on the pod.
 *
 * Real environment variables beat both, so `instapods exec` and systemd
 * overrides behave the way you'd expect.
 */
function loadDotEnv(file) {
  let raw;
  try {
    raw = fs.readFileSync(file, 'utf8');
  } catch (err) {
    if (err.code === 'ENOENT') return {};
    throw err;
  }

  const out = {};
  for (const line of raw.split('\n')) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith('#')) continue;

    const eq = trimmed.indexOf('=');
    if (eq === -1) continue;

    const key = trimmed.slice(0, eq).trim();
    if (!key) continue;

    let value = trimmed.slice(eq + 1).trim();
    // Strip one layer of matching quotes, the way dotenv does.
    if (value.length >= 2 && (value[0] === '"' || value[0] === "'") && value[value.length - 1] === value[0]) {
      value = value.slice(1, -1);
    }
    out[key] = value;
  }
  return out;
}

function intOf(value, fallback) {
  const n = Number.parseInt(value, 10);
  return Number.isFinite(n) ? n : fallback;
}

function build(appDir = path.resolve(__dirname, '..')) {
  const env = {
    ...loadDotEnv(path.join(appDir, '.env')),
    ...loadDotEnv(path.join(appDir, '.env.local')),
    ...process.env,
  };

  return {
    appDir,
    // The pod's nginx proxies to 3000. Bind 0.0.0.0 or the pod URL 502s.
    port: intOf(env.PORT, 3000),
    host: env.HOST || '0.0.0.0',

    // Inside appDir by default. Set DATA_DIR to a folder outside it wherever an
    // update replaces the app's files.
    dataDir: env.DATA_DIR || path.join(appDir, 'data'),
    publicDir: path.join(appDir, 'public'),

    // Bootstrap admin token. Set via `instapods env set`; used to mint the real
    // per-reader tokens, then ideally unset.
    bootstrapAdminToken: env.BOOTSTRAP_ADMIN_TOKEN || '',

    // Encrypts mailbox passwords. Keep it out of dataDir, or it protects nothing.
    mailboxKey: env.MAILBOX_KEY || '',

    // How long a stored OTP survives before it is hard-deleted.
    otpTtlSeconds: intOf(env.OTP_TTL_SECONDS, 600),
    // Ingest signatures outside this clock skew are rejected (replay defence).
    maxClockSkewSeconds: intOf(env.MAX_CLOCK_SKEW_SECONDS, 120),
    // Upper bound on a single sealed payload; a sealed OTP is ~200 bytes.
    maxBodyBytes: intOf(env.MAX_BODY_BYTES, 16 * 1024),
    // Longest a /wait long-poll may hold a connection open. Kept under the
    // pod's 60s nginx proxy_read_timeout so the proxy never cuts a wait short;
    // clients that need to wait longer chain several polls instead.
    maxWaitSeconds: intOf(env.MAX_WAIT_SECONDS, 55),

    rateLimits: {
      ingestPerHour: intOf(env.RATE_INGEST_PER_HOUR, 120),
      readPerHour: intOf(env.RATE_READ_PER_HOUR, 1200),
      anonPerMinute: intOf(env.RATE_ANON_PER_MINUTE, 30),
    },

    // Pod terminates TLS at nginx, so trust its forwarded client IP.
    trustProxy: env.TRUST_PROXY !== 'false',
    logLevel: env.LOG_LEVEL || 'info',
  };
}

module.exports = { build, loadDotEnv };
