'use strict';

const { sealToBase64 } = require('./seal');
const { sealPassword, openPassword } = require('./password-box');

// Everyone on the relay shares this limit.
const MAX_MAILBOXES = 20;

/**
 * Reads the mailboxes people asked the relay to watch. A new email is searched for a code in memory; only the code and
 * the sender's name are sealed and stored, as if a device had sent them.
 */
function createMailboxes({ store, config, limiter, log, mail = require('./vendor/mail') }) {
  const watched = new Map();
  const { mailboxKey } = config;

  const protect = ({ password, ...mailbox }) =>
    mailboxKey && password !== undefined
      ? { ...mailbox, sealed_password: sealPassword(mailboxKey, { ...mailbox, password }) }
      : { ...mailbox, password };

  const passwordOf = (mailbox) => mailbox.password ?? openPassword(mailboxKey, mailbox);

  function receive(id, message) {
    const entry = mail.toEntry(message);
    if (!entry || Date.now() - entry.at > config.otpTtlSeconds * 1000) return;
    // Looked up for every code: starting over replaces the key while the mailbox stays open.
    const bundle = store.getKeybundle();
    if (!bundle) return;
    if (!limiter.check(`ingest:mailbox:${id}`, config.rateLimits.ingestPerHour, 3600).allowed) return;
    const ciphertext = sealToBase64(Buffer.from(JSON.stringify(mail.toPayload(entry))), bundle.public_key);
    const record = store.addOtp({ ciphertext, deviceId: `mailbox-${id}`, ttlSeconds: config.otpTtlSeconds });
    store.audit({ event: 'ingest', via: 'email', otp_id: record.id, mailbox_id: id, bytes: ciphertext.length });
  }

  function watch(mailbox) {
    const { id, address, host } = mailbox;
    const box = { status: 'connecting', watcher: null };
    watched.set(id, box);
    const password = passwordOf(mailbox);
    if (password === null) {
      // Shown in Focus as a password that stopped working, which adding the mailbox again fixes.
      box.status = 'rejected';
      log('error', 'mailbox_password_locked', { mailbox_id: id });
      return;
    }
    box.watcher = mail.watch({ address, host, password }, {
      onMessage: (message) => {
        try {
          receive(id, message);
        } catch (err) {
          log('error', 'mailbox_message_failed', { mailbox_id: id, err: err.message });
        }
      },
      onStatus: (status) => {
        if (status === box.status) return;
        box.status = status;
        log('info', 'mailbox_status', { mailbox_id: id, status });
      },
    });
  }

  function unwatch(id) {
    watched.get(id)?.watcher?.stop();
    watched.delete(id);
  }

  function remove(id) {
    unwatch(id);
    return store.removeMailbox(id);
  }

  return {
    start: () => {
      const saved = store.listMailboxes();
      if (mailboxKey && saved.some(({ password }) => password !== undefined)) {
        store.setMailboxes(saved.map((box) => (box.password === undefined ? box : protect(box))));
      }
      store.listMailboxes().forEach(watch);
    },
    stop: () => [...watched.keys()].forEach(unwatch),
    isFull: (address) => {
      const saved = store.listMailboxes();
      return saved.length >= MAX_MAILBOXES && !saved.some((box) => box.address === address);
    },
    check: mail.check,
    add: (account) => {
      store.listMailboxes().filter((box) => box.address === account.address).forEach((box) => remove(box.id));
      const record = store.addMailbox(protect(account));
      watch(record);
      return record;
    },
    remove,
    removeAll: () => store.listMailboxes().map(({ id }) => id).forEach(remove),
    // The password never leaves the relay again.
    list: () => store.listMailboxes().map(({ id, address }) => ({ id, address, status: watched.get(id)?.status ?? 'offline' })),
  };
}

module.exports = { createMailboxes, MAX_MAILBOXES };
