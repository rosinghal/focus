'use strict';

const crypto = require('node:crypto');

/**
 * Encrypts mailbox passwords with a key kept outside the data folder, so a copy of that folder doesn't open a mailbox.
 * Someone who controls the running relay can still read them.
 */
const keyOf = (secret) => crypto.createHash('sha256').update(secret).digest();

// Ties a password to its mailbox: with an edited server name it won't open, so it can't be sent somewhere else.
const contextOf = ({ address, host }) => Buffer.from(JSON.stringify([address, host]));

const sealPassword = (secret, { password, ...mailbox }) => {
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv('aes-256-gcm', keyOf(secret), iv).setAAD(contextOf(mailbox));
  const sealed = Buffer.concat([cipher.update(password, 'utf8'), cipher.final()]);
  return [iv, cipher.getAuthTag(), sealed].map((part) => part.toString('base64')).join('.');
};

/** The password, or null when the key is missing or not the one it was sealed with. */
const openPassword = (secret, { sealed_password: text, ...mailbox }) => {
  try {
    const [iv, tag, sealed] = text.split('.').map((part) => Buffer.from(part, 'base64'));
    const decipher = crypto.createDecipheriv('aes-256-gcm', keyOf(secret), iv, { authTagLength: 16 });
    decipher.setAAD(contextOf(mailbox)).setAuthTag(tag);
    return Buffer.concat([decipher.update(sealed), decipher.final()]).toString('utf8');
  } catch {
    return null;
  }
};

module.exports = { sealPassword, openPassword };
