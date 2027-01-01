'use strict';

/**
 * otp-share relay.
 *
 * Receives sealed OTP payloads from a registered phone and hands them to
 * authorised readers. It holds no decryption key, so stored codes are only
 * ciphertext to it. It does see what it has to seal itself: iPhone texts, and the
 * email of mailboxes it was asked to watch, whose passwords it keeps. Someone who
 * takes over this process can read those mailboxes.
 *
 * Runs on an InstaPods nodejs pod, which executes `node index.js` from
 * /home/instapod/app behind an nginx TLS terminator, so we bind 0.0.0.0:3000.
 */

const http = require('node:http');

const { build } = require('./lib/config');
const { Store } = require('./lib/store');
const { RateLimiter } = require('./lib/ratelimit');
const { createRouter } = require('./lib/routes');
const { createMailboxes } = require('./lib/mailboxes');
const { securityHeaders, sendJson, sendError, serveStatic } = require('./lib/http');

function createApp(config, { mail } = {}) {
  const store = new Store(config.dataDir);
  const limiter = new RateLimiter();
  const startedAt = Date.now();

  function log(level, message, extra) {
    if (config.logLevel === 'silent') return;
    if (config.logLevel === 'error' && level !== 'error') return;
    const line = { ts: new Date().toISOString(), level, message, ...extra };
    console[level === 'error' ? 'error' : 'log'](JSON.stringify(line));
  }

  const mailboxes = createMailboxes({ store, config, limiter, log, mail });
  const router = createRouter({ store, config, limiter, mailboxes });

  const server = http.createServer(async (req, res) => {
    securityHeaders(res, req);

    let url;
    try {
      url = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
    } catch {
      sendError(res, 400, 'bad_request_target');
      return;
    }

    try {
      if (url.pathname === '/healthz') {
        sendJson(res, 200, {
          ok: true,
          provisioned: Boolean(store.getKeybundle()),
          uptime_seconds: Math.floor((Date.now() - startedAt) / 1000),
        });
        return;
      }

      if (await router.handle(req, res, url)) return;

      if (req.method === 'GET' || req.method === 'HEAD') {
        if (serveStatic(config.publicDir, url.pathname, res)) return;
        // Unknown path: fall through to the app shell so deep links still work.
        if (serveStatic(config.publicDir, '/index.html', res)) return;
      }

      sendError(res, 404, 'not_found');
    } catch (err) {
      // Never leak a stack trace to a client of a secrets broker.
      log('error', 'unhandled_request_error', { path: url.pathname, err: err.message, stack: err.stack });
      if (!res.headersSent) sendError(res, 500, 'internal_error');
      else res.end();
    }
  });

  // nginx in front uses a 60s proxy read timeout; keep ours just above it so the
  // upstream is never the thing that severs a long-poll mid-flight.
  server.keepAliveTimeout = 65_000;
  server.headersTimeout = 70_000;
  // Covers only receiving a request, so a long-poll isn't cut off, but one sent
  // a byte at a time can't hold a connection forever.
  server.requestTimeout = 75_000;

  const sweeper = setInterval(() => {
    const removed = store.sweep();
    limiter.sweep();
    if (removed > 0) log('info', 'swept_expired_otps', { removed });
  }, 15_000);
  sweeper.unref?.();

  // Doesn't wait for mail servers: a slow one must not make an update look broken.
  mailboxes.start();

  function close() {
    clearInterval(sweeper);
    mailboxes.stop();
    return new Promise((resolve) => {
      server.close(() => {
        store.closeSync();
        resolve();
      });
      server.closeAllConnections?.();
    });
  }

  return { server, store, limiter, config, log, close };
}

function main() {
  const config = build();
  const app = createApp(config);

  function shutdown(signal) {
    app.log('info', 'shutting_down', { signal });
    app.close().then(() => process.exit(0));
    // systemd will SIGKILL eventually; flush state well before then.
    setTimeout(() => {
      app.store.closeSync();
      process.exit(0);
    }, 5000).unref?.();
  }

  process.on('SIGTERM', () => shutdown('SIGTERM'));
  process.on('SIGINT', () => shutdown('SIGINT'));
  process.on('uncaughtException', (err) => {
    app.log('error', 'uncaught_exception', { err: err.message, stack: err.stack });
    app.store.closeSync();
    process.exit(1);
  });

  app.server.listen(config.port, config.host, () => {
    app.log('info', 'listening', {
      host: config.host,
      port: config.port,
      data_dir: config.dataDir,
      provisioned: Boolean(app.store.getKeybundle()),
      bootstrap_admin_enabled: Boolean(config.bootstrapAdminToken),
      otp_ttl_seconds: config.otpTtlSeconds,
    });
    if (!app.store.getKeybundle()) {
      app.log('info', 'awaiting_provisioning', { hint: 'run: node cli/otp-share.js provision' });
    }
  });

  return app;
}

if (require.main === module) main();

module.exports = { createApp, main };
