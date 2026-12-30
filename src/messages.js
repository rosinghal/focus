const os = require('node:os');
const path = require('node:path');

const POLL_MS = 3000;
const APPLE_EPOCH_MS = Date.UTC(2001, 0, 1);
const DATABASE = path.join(os.homedir(), 'Library/Messages/chat.db');
const LAST_ROW = 'SELECT MAX(ROWID) AS id FROM message';
const NEW_ROWS = `SELECT message.ROWID AS id, message.text, message.attributedBody, CAST(message.date / 1000000 AS INTEGER) AS ms, handle.id AS sender
  FROM message LEFT JOIN handle ON handle.ROWID = message.handle_id
  WHERE message.ROWID > ? AND message.is_from_me = 0 ORDER BY message.ROWID LIMIT 50`;

// Newer macOS leaves `text` empty and keeps the words in an archived NSAttributedString: "NSString", a "+", a length, the text.
const attributedText = (body) => {
  if (!body) return '';
  const bytes = Buffer.from(body);
  const start = bytes.indexOf('NSString');
  const plus = start < 0 ? -1 : bytes.indexOf(0x2b, start + 8);
  if (plus < 0 || plus + 2 > bytes.length) return '';
  const mark = bytes[plus + 1];
  const size = { 0x81: 2, 0x82: 4 }[mark] ?? 0;
  if (plus + 2 + size > bytes.length) return '';
  const length = size ? bytes.readUIntLE(plus + 2, size) : mark;
  return bytes.toString('utf8', plus + 2 + size, plus + 2 + size + length);
};

const toMessage = ({ text, attributedBody, ms, sender }) => ({
  source: 'mac',
  sender: sender ?? '',
  text: text || attributedText(attributedBody),
  at: APPLE_EPOCH_MS + Number(ms),
});

// Reads new texts from the Messages database. macOS allows it only with Full Disk Access.
const watch = ({ onMessage, onStatus, file = DATABASE, pollMs = POLL_MS }) => {
  let database = null;
  let lastRow = null;

  const close = () => {
    database?.close();
    database = null;
  };

  const poll = () => {
    try {
      const { DatabaseSync } = require('node:sqlite');
      database ??= new DatabaseSync(file, { readOnly: true });
      lastRow ??= database.prepare(LAST_ROW).get().id ?? 0;
      for (const row of database.prepare(NEW_ROWS).all(lastRow)) {
        lastRow = row.id;
        onMessage(toMessage(row));
      }
      onStatus('on');
    } catch {
      close();
      onStatus('no-access');
    }
  };

  poll();
  const timer = setInterval(poll, pollMs);
  return {
    stop: () => {
      clearInterval(timer);
      close();
    },
  };
};

module.exports = { attributedText, toMessage, watch };
