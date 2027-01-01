const dns = require('node:dns/promises');

const RETRY_MS = [5000, 30 * 1000, 2 * 60 * 1000, 5 * 60 * 1000];
const IDLE_MS = 5 * 60 * 1000;
// Shorter than the Mac waits for the relay, which runs the same check.
const CHECK_MS = 15 * 1000;
const MAX_MESSAGE_BYTES = 512 * 1024;
const GMAIL = 'imap.gmail.com';
const KNOWN_HOSTS = {
  'gmail.com': GMAIL,
  'googlemail.com': GMAIL,
  'icloud.com': 'imap.mail.me.com',
  'me.com': 'imap.mail.me.com',
  'yahoo.com': 'imap.mail.yahoo.com',
  'fastmail.com': 'imap.fastmail.com',
};

const parseAddress = (input) => {
  const address = String(input ?? '').trim().toLowerCase();
  return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(address) ? address : null;
};

// Work domains on Google Workspace use Gmail's server, which only their mail records tell.
const hostFor = async (address, resolveMx = dns.resolveMx) => {
  const domain = address.split('@')[1];
  if (KNOWN_HOSTS[domain]) return KNOWN_HOSTS[domain];
  const records = await resolveMx(domain).catch(() => []);
  return records.some(({ exchange }) => /\.google(?:mail)?\.com$/i.test(exchange)) ? GMAIL : `imap.${domain}`;
};

// App passwords are shown with spaces that aren't part of them.
const cleanPassword = (host, password) => (host === GMAIL ? String(password).replace(/\s/g, '') : String(password));

const newClient = ({ host, address, password }) => {
  const { ImapFlow } = require('imapflow');
  return new ImapFlow({ host, port: 993, secure: true, auth: { user: address, pass: password }, logger: false, maxIdleTime: IDLE_MS });
};

const checkErrors = (error, host) =>
  error.authenticationFailed
    ? host === GMAIL
      ? 'Google refused that. Use an app password, not your normal password.'
      : 'The mail server refused that email or password.'
    : `Could not reach ${host}. Check the server name and your connection.`;

const check = async (account, { createClient = newClient, timeoutMs = CHECK_MS } = {}) => {
  const client = createClient(account);
  client.on('error', () => {});
  let timer = null;
  const tooSlow = new Promise((_resolve, reject) => {
    timer = setTimeout(() => reject(new Error('timeout')), timeoutMs);
  });
  try {
    await Promise.race([client.connect(), tooSlow]);
    client.logout().catch(() => client.close());
    return null;
  } catch (error) {
    client.close();
    return checkErrors(error, account.host);
  } finally {
    clearTimeout(timer);
  }
};

const toMessage = async (source) => {
  const { simpleParser } = require('mailparser');
  const mail = await simpleParser(source, { skipImageLinks: true, skipTextToHtml: true });
  const from = mail.from?.value?.[0];
  return {
    source: 'email',
    sender: from ? `${from.name || ''} <${from.address}>` : '',
    text: `${mail.subject ?? ''}\n${mail.text ?? ''}`,
  };
};

// Keeps one connection open per account and reads each new inbox message as it lands, without marking it read.
const watch = (account, { onMessage, onStatus }, createClient = newClient) => {
  let stopped = false;
  let failures = 0;
  let client = null;
  let timer = null;
  let nextUid = 0;

  const readNew = async () => {
    const mails = await client.fetchAll(
      `${nextUid}:*`,
      { uid: true, internalDate: true, source: { maxLength: MAX_MESSAGE_BYTES } },
      { uid: true },
    );
    for (const { uid, source, internalDate } of mails) {
      // "n:*" always returns the newest message, even when it is older than n.
      if (uid < nextUid) continue;
      nextUid = uid + 1;
      const message = await toMessage(source).catch(() => null);
      if (message && !stopped) onMessage({ ...message, at: new Date(internalDate).getTime() || Date.now() });
    }
  };

  const retry = () => {
    if (stopped || timer) return;
    timer = setTimeout(() => {
      timer = null;
      start();
    }, RETRY_MS[Math.min(failures, RETRY_MS.length - 1)]);
    failures += 1;
  };

  const start = async () => {
    const current = createClient(account);
    client = current;
    let reading = Promise.resolve();
    const read = async () => {
      reading = reading.then(readNew).catch(() => current.close());
      await reading;
      // Left alone, the client listens for new mail only after 15 quiet seconds.
      if (current.usable) current.idle().catch(() => {});
    };
    current.on('error', () => {});
    current.on('close', () => {
      if (stopped || client !== current) return;
      client = null;
      onStatus('offline');
      retry();
    });
    try {
      await current.connect();
      const inbox = await current.mailboxOpen('INBOX', { readOnly: true });
      nextUid ||= inbox.uidNext;
      failures = 0;
      onStatus('on');
      current.on('exists', read);
      await read();
    } catch (error) {
      if (stopped || client !== current) return;
      client = null;
      current.close();
      onStatus(error.authenticationFailed ? 'rejected' : 'offline');
      retry();
    }
  };

  start();
  return {
    reconnect: () => {
      failures = 0;
      if (!timer) return client?.close();
      clearTimeout(timer);
      timer = null;
      start();
    },
    stop: () => {
      stopped = true;
      clearTimeout(timer);
      client?.close();
    },
  };
};

module.exports = { parseAddress, hostFor, cleanPassword, check, toMessage, watch };
