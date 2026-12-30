const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { attributedText, toMessage, watch } = require('../src/messages');

const archived = (text) => {
  const words = Buffer.from(text);
  const length =
    words.length < 0x80 ? Buffer.from([words.length]) : Buffer.from([0x81, words.length & 0xff, words.length >> 8]);
  return Buffer.concat([
    Buffer.from('\x04\x0bstreamtyped\x81\xe8\x03NSAttributedString\x00NSObject\x00NSString\x01\x94\x84\x01+', 'latin1'),
    length,
    words,
    Buffer.from('\x86\x84\x02iI', 'latin1'),
  ]);
};

test('attributedText reads short and long archived texts', () => {
  assert.equal(attributedText(archived('Your OTP is 482913 ✓')), 'Your OTP is 482913 ✓');
  const long = `Your OTP is 482913. ${'Do not share it. '.repeat(20)}`;
  assert.equal(attributedText(archived(long)), long);
  assert.equal(attributedText(Buffer.from('nothing')), '');
  assert.equal(attributedText(null), '');
});

test('toMessage converts the Messages clock', () => {
  assert.deepEqual(toMessage({ text: 'Hi', ms: 1000, sender: null }), {
    source: 'mac',
    sender: '',
    text: 'Hi',
    at: Date.UTC(2001, 0, 1, 0, 0, 1),
  });
});

test('watch reports only texts received after it starts', async (t) => {
  let DatabaseSync;
  try {
    ({ DatabaseSync } = require('node:sqlite'));
  } catch {
    return t.skip('this Node has no SQLite; Electron does');
  }
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'focus-messages-'));
  t.after(() => fs.rmSync(dir, { recursive: true }));
  const file = path.join(dir, 'chat.db');
  const db = new DatabaseSync(file);
  db.exec(`CREATE TABLE message (text TEXT, attributedBody BLOB, date INTEGER, is_from_me INTEGER, handle_id INTEGER);
    CREATE TABLE handle (id TEXT);
    INSERT INTO handle VALUES ('AX-GITHUB');`);
  const add = db.prepare('INSERT INTO message VALUES (?, ?, ?, ?, 1)');
  // A real date has more digits than a JavaScript number can hold exactly.
  const date = 820_000_000_123_456_789n;
  add.run('Old OTP 111111', null, date, 0);
  const got = [];
  const statuses = [];
  const watcher = watch({ file, pollMs: 10, onMessage: (message) => got.push(message), onStatus: (status) => statuses.push(status) });
  t.after(watcher.stop);
  add.run('My own 222222', null, date, 1);
  add.run(null, archived('Your OTP is 482913'), date, 0);
  while (!got.length) await new Promise((resolve) => setTimeout(resolve, 10));
  assert.deepEqual(got.map(({ text, sender }) => [text, sender]), [['Your OTP is 482913', 'AX-GITHUB']]);
  assert.equal(statuses[0], 'on');
});

test('watch says when it has no access', (t) => {
  const statuses = [];
  const watcher = watch({ file: '/nonexistent/chat.db', onMessage: () => {}, onStatus: (status) => statuses.push(status) });
  t.after(watcher.stop);
  assert.deepEqual(statuses, ['no-access']);
});
