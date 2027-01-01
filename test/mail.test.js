const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const { parseAddress, hostFor, cleanPassword, toMessage, check, watch } = require('../src/mail');
const { toEntry } = require('../src/codes');

test('parseAddress trims and refuses anything else', () => {
  assert.equal(parseAddress(' You@Example.com '), 'you@example.com');
  assert.equal(parseAddress('you@example'), null);
  assert.equal(parseAddress(undefined), null);
});

test('hostFor knows common providers and Google Workspace domains', async () => {
  const none = async () => [];
  assert.equal(await hostFor('you@gmail.com', none), 'imap.gmail.com');
  assert.equal(await hostFor('you@example.com', async () => [{ exchange: 'aspmx.l.google.com' }]), 'imap.gmail.com');
  assert.equal(await hostFor('you@example.com', none), 'imap.example.com');
  assert.equal(await hostFor('you@example.com', async () => Promise.reject(new Error('offline'))), 'imap.example.com');
});

test('cleanPassword drops the spaces Google shows in app passwords', () => {
  assert.equal(cleanPassword('imap.gmail.com', 'abcd efgh ijkl mnop'), 'abcdefghijklmnop');
  assert.equal(cleanPassword('imap.example.com', 'a b'), 'a b');
});

test('a code is found in an HTML-only email', async () => {
  const source = [
    'From: GitHub <noreply@github.com>',
    'Subject: [GitHub] Please verify your device',
    'Content-Type: text/html; charset=utf-8',
    '',
    '<style>.x{color:#123456}</style><p>Verification code:</p><h1>482913</h1><p>&copy; 2026 GitHub, San Francisco, CA 94107</p>',
  ].join('\r\n');
  assert.deepEqual(toEntry({ ...(await toMessage(Buffer.from(source))), at: 5 }), {
    code: '482913',
    source: 'email',
    from: 'GitHub',
    at: 5,
  });
});

test('check gives up on a mail server that never answers', async () => {
  let closed = false;
  const silent = () =>
    Object.assign(new EventEmitter(), { connect: () => new Promise(() => {}), close: () => (closed = true) });
  assert.match(await check({ host: 'imap.example.com' }, { createClient: silent, timeoutMs: 5 }), /Could not reach/);
  assert.equal(closed, true);
});

test('reconnect does not wait for the next retry when the mailbox is offline', async (t) => {
  let attempts = 0;
  const offline = () => {
    attempts += 1;
    return Object.assign(new EventEmitter(), { connect: () => Promise.reject(new Error('offline')), close: () => {} });
  };
  const mailbox = watch({}, { onMessage: () => {}, onStatus: () => {} }, offline);
  t.after(mailbox.stop);
  await new Promise(setImmediate);
  assert.equal(attempts, 1);
  mailbox.reconnect();
  assert.equal(attempts, 2);
});
