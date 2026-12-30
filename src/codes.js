const SOURCES = ['iphone', 'android', 'mac', 'email'];
const CODE_TTL_MS = 10 * 60 * 1000;
const MERGE_WINDOW_MS = 5 * 60 * 1000;
const MAX_KEYWORD_DISTANCE = 80;

const KEYWORD =
  /\b(?:otp|one[- ]?time|passcode|pass ?code|verification|verify|verifying|security code|login code|log[- ]?in|sign[- ]?in|2fa|two[- ]factor|authenticat\w*|code|pin)\b/gi;
const CANDIDATE = /(?<![\w.,/:+*₹$€£-])(?:[A-Z]{1,3}-)?(\d{3}[ -]\d{3}|\d{4,8}|(?=[A-Z0-9]*\d)(?=[A-Z0-9]*[A-Z])[A-Z0-9]{5,8})(?![\w*]|[-/:]\d|[.,]\d)/g;
// Numbers that sit next to codes in bank and delivery messages: amounts, card or account endings, order references.
const NOT_A_CODE_BEFORE =
  /(?:\b(?:rs|inr|usd|eur|gbp|ending(?: (?:in|with))?|a\/c|acct|account(?: no)?|card(?: no)?|order(?: no)?|ref(?:erence)?(?: no)?|call|dial|since)\b[ .:#]*|[₹$€£#]\s*)$/i;
// The last line of a text made for autofill: "@example.com #123456" (the WebOTP format).
const AUTOFILL = /(?:^|\n)@([a-z0-9.-]+\.[a-z]{2,})\s+#([A-Za-z0-9]{4,10})\b/i;

// Sign-in emails sit among newsletters, so an email must name the kind of code; a text only has to mention one.
const STRONG =
  /\b(?:otp|passcode|one[- ]time (?:pass|code|pin)\w*|(?:verification|security|log[- ]?in|sign[- ]?in|confirmation|authentication|access|authorization|single[- ]use|2fa|two[- ]factor) (?:pass)?code|code is|your (?:[\w.-]+ ){0,3}code|enter (?:this|the|following) code)\b/gi;
const PROMO = /% off|\b(?:coupon|promo|discount|voucher|cashback|referral|redeem|sale ends|free delivery|checkout)\b/i;
// Focus's own unlock codes must never come back to the person who is locked out.
const OWN_CODE = /^\s*Focus: someone wants\b/;

const isYear = (code) => /^(?:19|20)\d\d$/.test(code);

const spansOf = (pattern, text) => [...text.matchAll(pattern)].map((match) => [match.index, match.index + match[0].length]);

const distance = ([start, end], from, to) => (from >= end ? from - end : Math.max(0, start - to));

const detectCode = (text, { email = false } = {}) => {
  if (OWN_CODE.test(text)) return null;
  const autofill = AUTOFILL.exec(text);
  if (autofill) return autofill[2];
  const strong = spansOf(STRONG, text);
  if (!strong.length && (email || PROMO.test(text))) return null;
  const keywords = email ? strong : spansOf(KEYWORD, text);
  if (!keywords.length) return null;
  const candidates = [...text.matchAll(CANDIDATE)]
    .filter((match) => !NOT_A_CODE_BEFORE.test(text.slice(0, match.index)))
    .map((match) => ({
      code: match[1].replace(/[ -]/g, ''),
      near: Math.min(...keywords.map((span) => distance(span, match.index, match.index + match[0].length))),
    }))
    .filter(({ near }) => near <= MAX_KEYWORD_DISTANCE)
    .map((candidate) => ({ ...candidate, near: candidate.near + (isYear(candidate.code) ? MAX_KEYWORD_DISTANCE : 0) }));
  return candidates.sort((a, b) => a.near - b.near)[0]?.code ?? null;
};

const senderName = (sender) => {
  const email = /^\s*"?([^"<]*?)"?\s*<?[^\s<@]+@([^\s>]+)>?\s*$/.exec(sender);
  if (email) return email[1] || email[2];
  // Indian SMS headers carry the operator and message type around the name: "VM-HDFCBK-S".
  return sender.trim().replace(/^[A-Z]{2}-/, '').replace(/-[A-Z]$/, '');
};

const isNumber = (name) => /^\+?[\d\s()-]+$/.test(name);

const serviceName = (sender, text = '') => AUTOFILL.exec(text)?.[1].toLowerCase() ?? senderName(sender);

const toEntry = ({ source, sender = '', text, at }) => {
  const code = SOURCES.includes(source) ? detectCode(text, { email: source === 'email' }) : null;
  return code && { code, source, from: serviceName(sender, text), at };
};

// What travels, encrypted, through the relay. The message itself never leaves the device that got it.
const toPayload = ({ code, source, from, at }) => ({ code, sender: from, source, received_at: Math.floor(at / 1000) });

// iPhone texts are packed by the relay itself, so they name no source and carry the whole message.
const fromPayload = (payload, nowMs) => {
  const code = typeof payload?.code === 'string' ? payload.code.replace(/[ -]/g, '') : '';
  const text = typeof payload?.message === 'string' ? payload.message : '';
  if (!/^[A-Za-z0-9]{3,12}$/.test(code) || OWN_CODE.test(text)) return null;
  const received = Number(payload.received_at) * 1000;
  return {
    code,
    source: SOURCES.includes(payload.source) ? payload.source : 'iphone',
    from: serviceName(String(payload.sender ?? '').slice(0, 100), text),
    at: received > 0 ? Math.min(received, nowMs) : nowMs,
  };
};

const betterName = (current, next) => (!current || (isNumber(current) && next && !isNumber(next)) ? next : current);

// Every device stores what it received and merges when showing, so two devices writing at once can't lose a code.
const mergeEntries = (entries, nowMs) => {
  const merged = [];
  for (const entry of [...entries].sort((a, b) => a.at - b.at)) {
    const code = entry.code.toUpperCase();
    const same = merged.find((other) => other.code === code && entry.at - other.lastAt <= MERGE_WINDOW_MS);
    if (same) {
      same.lastAt = entry.at;
      same.from = betterName(same.from, entry.from);
      if (!same.sources.includes(entry.source)) same.sources.push(entry.source);
    } else {
      merged.push({ code, from: entry.from, sources: [entry.source], at: entry.at, lastAt: entry.at, replaces: null, replaced: false });
    }
  }
  // A code sent again makes the earlier one useless, so only the newest from a sender is offered.
  merged.forEach((code, index) => {
    const older = merged.slice(0, index).findLast((other) => code.from && other.from === code.from && !other.replaced);
    if (!older || code.at - older.at > MERGE_WINDOW_MS) return;
    older.replaced = true;
    code.replaces = older.code;
  });
  return merged.filter(({ lastAt }) => nowMs - lastAt < CODE_TTL_MS).sort((a, b) => b.lastAt - a.lastAt);
};

const pruneEntries = (entries, nowMs) => entries.filter(({ at }) => nowMs - at < CODE_TTL_MS + MERGE_WINDOW_MS);

const sameEntry = (a, b) => a.code === b.code && a.source === b.source && Math.abs(a.at - b.at) < 2000;

const addEntry = (entries, entry, nowMs) => [
  ...pruneEntries(entries, nowMs),
  ...(entries.some((other) => sameEntry(other, entry)) ? [] : [entry]),
];

const formatCode = (code) => {
  if (!/^\d+$/.test(code) || code.length < 6) return code;
  const half = Math.ceil(code.length / 2);
  return `${code.slice(0, half)} ${code.slice(half)}`;
};

const HIDDEN = '••• •••';
const NAMES = { iphone: 'iPhone', android: 'Android phone', mac: 'Mac', email: 'Email' };

const joinNames = (names) =>
  names.length < 2 ? names.join('') : `${names.slice(0, -1).join(', ')} and ${names[names.length - 1]}`;

const ageText = (at, nowMs) => {
  const minutes = Math.floor(Math.max(0, nowMs - at) / 60000);
  return minutes ? `${minutes} min ago` : 'just now';
};

const cardView = (code, { nowMs, hidden = false }) => ({
  title: code.from ? `${code.from} code` : 'Code',
  code: hidden ? HIDDEN : formatCode(code.code),
  hidden,
  detail: [
    `From ${joinNames(code.sources.map((source) => NAMES[source]))}`,
    hidden ? "hidden while you're in a meeting" : code.replaces ? `replaces ${formatCode(code.replaces)}` : ageText(code.lastAt, nowMs),
  ].join(' · '),
});

const menuLabel = (code, { nowMs, hidden = false }) =>
  `${hidden ? HIDDEN : formatCode(code.code)}   ${[code.from, code.sources.map((source) => NAMES[source]).join(', '), ageText(code.lastAt, nowMs)]
    .filter(Boolean)
    .join(' · ')}`;

module.exports = {
  SOURCES,
  CODE_TTL_MS,
  MERGE_WINDOW_MS,
  detectCode,
  senderName,
  toEntry,
  toPayload,
  fromPayload,
  mergeEntries,
  addEntry,
  formatCode,
  cardView,
  menuLabel,
};
