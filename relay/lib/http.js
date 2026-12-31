'use strict';

const fs = require('node:fs');
const path = require('node:path');
const { isIPv6 } = require('node:net');

const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.ico': 'image/x-icon',
  '.woff2': 'font/woff2',
  '.webmanifest': 'application/manifest+json',
};

/**
 * The page decrypts OTPs in the browser, so it must never be able to reach a
 * third-party origin. This policy allows nothing but same-origin assets:
 * no CDN, no inline script, no outbound connection anywhere else.
 */
const CSP = [
  "default-src 'none'",
  "script-src 'self' 'wasm-unsafe-eval'",
  "style-src 'self'",
  "img-src 'self' data:",
  "connect-src 'self'",
  "font-src 'self'",
  "base-uri 'none'",
  "form-action 'none'",
  "frame-ancestors 'none'",
].join('; ');

function securityHeaders(res, req) {
  res.setHeader('Content-Security-Policy', CSP);
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('X-Frame-Options', 'DENY');
  res.setHeader('Referrer-Policy', 'no-referrer');
  res.setHeader('Cross-Origin-Opener-Policy', 'same-origin');
  res.setHeader('Cross-Origin-Resource-Policy', 'same-origin');
  res.setHeader('Permissions-Policy', 'geolocation=(), microphone=(), camera=(), interest-cohort=()');
  // Only assert HSTS on a connection that actually arrived over TLS. nginx
  // terminates TLS on the pod and forwards the original scheme; sending this
  // header over plain HTTP is both spec-invalid and actively harmful -- it pins
  // a browser to HTTPS for a host serving none, which bricks local testing.
  const proto = req && (req.headers['x-forwarded-proto'] || '');
  if (String(proto).split(',')[0].trim() === 'https') {
    res.setHeader('Strict-Transport-Security', 'max-age=31536000; includeSubDomains');
  }
  // Secrets in flight -- keep them out of every cache.
  res.setHeader('Cache-Control', 'no-store, no-cache, must-revalidate, private');
}

function sendJson(res, status, payload) {
  const body = JSON.stringify(payload);
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': Buffer.byteLength(body),
  });
  res.end(body);
}

function sendError(res, status, error, detail) {
  sendJson(res, status, detail ? { error, detail } : { error });
}

/**
 * Read a request body with a hard cap, destroying the socket if the cap is
 * exceeded so an oversized upload can't tie up memory.
 */
function readBody(req, maxBytes) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    let settled = false;

    req.on('data', (chunk) => {
      if (settled) return;
      size += chunk.length;
      if (size > maxBytes) {
        settled = true;
        const err = new Error('payload_too_large');
        err.status = 413;
        req.destroy();
        reject(err);
        return;
      }
      chunks.push(chunk);
    });

    req.on('end', () => {
      if (settled) return;
      settled = true;
      resolve(Buffer.concat(chunks));
    });

    req.on('error', (err) => {
      if (settled) return;
      settled = true;
      reject(err);
    });
  });
}

function parseJsonBody(buf) {
  if (!buf || buf.length === 0) return {};
  try {
    const parsed = JSON.parse(buf.toString('utf8'));
    if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) {
      const err = new Error('body_must_be_object');
      err.status = 400;
      throw err;
    }
    return parsed;
  } catch (err) {
    if (err.status) throw err;
    const wrapped = new Error('invalid_json');
    wrapped.status = 400;
    throw wrapped;
  }
}

/**
 * The address to count limits by. One IPv6 connection usually has a whole /64
 * to pick addresses from, so those count as one.
 */
function limitKey(ip) {
  const address = ip.split('%')[0];
  if (!isIPv6(address)) return ip;
  const mapped = /^::ffff:(\d+\.\d+\.\d+\.\d+)$/i.exec(address);
  if (mapped) return mapped[1];
  const [head, tail] = address.split('::');
  const left = head ? head.split(':') : [];
  const right = tail ? tail.split(':') : [];
  // A dotted IPv4 ending stands for two groups.
  const width = left.length + right.length + (address.includes('.') ? 1 : 0);
  const groups = tail === undefined ? left : [...left, ...Array(8 - width).fill('0'), ...right];
  return `${groups.slice(0, 4).map((group) => parseInt(group, 16).toString(16)).join(':')}::/64`;
}

function clientIp(req, trustProxy) {
  if (trustProxy) {
    const forwarded = req.headers['x-forwarded-for'];
    if (forwarded) {
      // Right-most entry is the one our own proxy added. Anything before it came
      // from the client, who could change it to dodge the per-IP limits.
      return String(forwarded).split(',').at(-1).trim();
    }
    const real = req.headers['x-real-ip'];
    if (real) return String(real).trim();
  }
  return req.socket.remoteAddress || 'unknown';
}

/**
 * Serve a file from `root`, refusing anything that escapes it.
 * Path traversal is blocked by resolving and re-checking the prefix.
 */
function serveStatic(root, urlPath, res) {
  let decoded;
  try {
    decoded = decodeURIComponent(urlPath.split('?')[0]);
  } catch {
    sendError(res, 400, 'bad_path');
    return true;
  }
  const relative = decoded === '/' ? 'index.html' : decoded.replace(/^\/+/, '');
  const resolved = path.resolve(root, relative);

  if (resolved !== root && !resolved.startsWith(root + path.sep)) {
    sendError(res, 403, 'forbidden');
    return true;
  }

  let stat;
  try {
    stat = fs.statSync(resolved);
  } catch {
    return false;
  }
  if (!stat.isFile()) return false;

  const type = MIME[path.extname(resolved).toLowerCase()] || 'application/octet-stream';
  // The sodium bundle is large, immutable and carries no secrets -- let it cache.
  const cache = resolved.includes(`${path.sep}vendor${path.sep}`)
    ? 'public, max-age=604800, immutable'
    : 'no-store, no-cache, must-revalidate, private';

  res.writeHead(200, {
    'Content-Type': type,
    'Content-Length': stat.size,
    'Cache-Control': cache,
  });
  fs.createReadStream(resolved).pipe(res);
  return true;
}

module.exports = {
  CSP,
  MIME,
  securityHeaders,
  sendJson,
  sendError,
  readBody,
  parseJsonBody,
  clientIp,
  limitKey,
  serveStatic,
};
