'use strict';

/**
 * Decides whether an SMS is a one-time passcode, and pulls the code out.
 *
 * Used only by the Shortcuts endpoint: an iPhone automation posts the whole
 * message, and the relay has to find the code itself. It began as a port of
 * otp-share's OtpExtractor.kt, which isn't in this repo, and nothing keeps the
 * two in step. Focus's own detector for texts it reads itself is src/codes.js.
 *
 * The costs are asymmetric: a miss costs one manually-typed code, while a
 * false positive puts an unrelated private message on the reader. So a message
 * must *say* it carries an authentication code, and marketing is vetoed.
 */

const STRONG = [
  'otp', 'one-time password', 'one time password', 'onetime password',
  'one-time passcode', 'one time passcode', 'one-time code', 'one time code',
  'single-use code', 'passcode', 'verification code', 'security code',
  'authentication code', 'auth code', 'login code', 'log-in code',
  'sign-in code', 'signin code', 'confirmation code', 'access code',
  'activation code', 'do not share', "don't share", 'dont share',
  'never share', 'not share this', '2fa', 'mfa',
];

const WEAK = [
  'code is', 'code:', 'your code', 'pin is', 'pin:', 'otp:', 'token is',
  'verify', 'verification', 'authenticate', 'log in', 'login', 'sign in',
  'signin', ' code', 'confirm', 'valid for', 'expires in', 'valid till',
];

const PROMO = [
  'referral', 'refer a friend', 'coupon', 'promo', 'discount', 'cashback',
  'voucher', 'redeem', 'reward', '% off', 'checkout', 'shop now', 'sale',
  'offer ends', 'limited time', 'buy now', 'free delivery',
];

const NEGATIVE_PREVIOUS_WORDS = new Set([
  'rs', 'rs.', 'inr', 'usd', 'eur', 'gbp', 'amount', 'bal', 'balance',
  'avl', 'a/c', 'ac', 'acct', 'account', 'card', 'ref', 'ref.', 'txn',
  'invoice', 'order', 'booking', 'seat', 'pnr', 'ticket', 'loan', 'emi', 'call', 'dial',
  'policy', 'tracking', 'awb', 'id', 'no', 'no.', 'number', 'vehicle',
  'appointment', 'flight', 'train', 'bill', 'receipt', 'points',
]);

const NEGATIVE_PREVIOUS_PHRASES = ['ending with', 'ending in', 'ending', 'last 4 digits', 'last four digits',
  'pin code', 'zip code', 'postal code', 'country code', 'area code', 'a/c'];

const MASKED_NUMBER = /^X{2,}[0-9]+$/;

const MONTHS = ['jan', 'feb', 'mar', 'apr', 'may', 'jun', 'jul', 'aug', 'sep', 'sept', 'oct', 'nov', 'dec'];

const CURRENCY_SUFFIXES = ['$', '£', '€', '₹'];

const MIN_SCORE = 12;
const BEFORE_WINDOW = 32;
const AFTER_WINDOW = 26;

const has = (list, text) => list.some((phrase) => text.includes(phrase));
const isDigit = (ch) => ch !== undefined && ch >= '0' && ch <= '9';

/** Every match of `re` as { value, start, end }, with `end` inclusive as in Kotlin. */
function matches(re, body, group = 1) {
  return [...body.matchAll(re)].map((m) => ({
    m,
    value: m[group],
    start: m.index,
    end: m.index + m[0].length - 1,
  }));
}

function findCandidates(body) {
  const out = [];
  const claimed = [];

  // Grouped digits first ("123-456", "838 291"); the halves are then skipped.
  for (const { m, start, end } of matches(/(?<![0-9])([0-9]{3,4})[ -]([0-9]{3,4})(?![0-9])/g, body)) {
    out.push({ value: m[1] + m[2], start, end });
    claimed.push([start, end]);
  }

  // Letters excluded behind (flight "6E2134"); x-padding excluded ahead ("1600xxxxx").
  for (const c of matches(/(?<![0-9A-Za-z])([0-9]{4,8})(?![0-9xX*])/g, body)) {
    if (!claimed.some(([s, e]) => c.start >= s && c.end <= e)) out.push({ value: c.value, start: c.start, end: c.end });
  }

  // Alphanumeric codes must mix letters and digits; masked numbers never qualify.
  for (const c of matches(/(?<![A-Za-z0-9])([A-Z0-9]{4,8})(?![A-Za-z0-9])/g, body)) {
    if (MASKED_NUMBER.test(c.value)) continue;
    if (/[0-9]/.test(c.value) && /[A-Z]/.test(c.value) && !out.some((o) => o.value === c.value)) {
      out.push({ value: c.value, start: c.start, end: c.end });
    }
  }

  return out;
}

const AMOUNT = /(\b(rs|inr|usd|eur|gbp)\b\.?|[$£€₹])\s*[0-9][0-9,]*(\.[0-9]+)?/g;

// "5000 INR", but not the start of the next amount: "482913 USD 50.00".
const AMOUNT_UNIT = /^\s*(rupees|dollars|euros|pounds|rs(?!\.?[ \t]*[0-9])|(inr|usd|eur|gbp)(?![ \t]*[0-9]))\b/;

const MENTION = '(?:code|otp|passcode|one[- ]time password)';
const NUMBER = '[0-9]{3}[ -]?[0-9]';
// The sentence already gave its code: "482913 is your OTP", "OTP no: 482913", "OTP to log in: 482913".
const CODE_GIVEN = new RegExp(`${NUMBER}.*\\b${MENTION}\\b|\\b(?:is|${MENTION}(?: no| number)?)\\b\\W*${NUMBER}` +
  `|\\b${MENTION}\\b[^0-9]*(?::|\\s-)\\s*${NUMBER}`);
// "482913 is your OTP" says so itself, whatever comes before it: "Paid 5000 INR - 482913 is your OTP".
const CALLED_CODE = new RegExp(
  `^ *(?:is|as) +(?:(?:your|the|an?)\\b(?:[^0-9.,;:!?\\n ]| (?!-))*|[a-z]+ +)?\\b${MENTION}\\b`);
const CODE_MENTIONED = new RegExp(`\\b${MENTION}\\b`);

function score(candidate, lowerBody, messageHasStrong) {
  let total = 10;
  const { value } = candidate;

  total += { 6: 6, 4: 4, 8: 2, 5: 1, 7: 1 }[value.length] || 0;

  const before = lowerBody.slice(Math.max(candidate.start - BEFORE_WINDOW, 0), candidate.start);
  const afterStart = Math.min(candidate.end + 1, lowerBody.length);
  const after = lowerBody.slice(afterStart, Math.min(afterStart + AFTER_WINDOW, lowerBody.length));

  let vouched = false;
  if (has(STRONG, before)) { total += 12; vouched = true; } else if (has(WEAK, before)) { total += 6; vouched = true; }
  if (has(STRONG, after)) { total += 8; vouched = true; } else if (has(WEAK, after)) { total += 4; vouched = true; }
  if (messageHasStrong) { total += 6; vouched = true; }
  if (!vouched) return 0;

  const trimmedBefore = before.trimEnd();
  // The words that name the number, without a separator: "Order ID: 482913".
  const label = trimmedBefore.replace(/[\s:#-]+$/, '');
  // Once its sentence mentions a code, a separator introduces it: "code to log in to your account: 482913".
  // Not once the code itself was given: "482913 is your OTP, ref no: 998877".
  const sentence = lowerBody.slice(0, candidate.start).replace(AMOUNT, '').split(/[.!?]\s|\n/).pop();
  const codeMentioned = CODE_MENTIONED.test(sentence) && !CODE_GIVEN.test(sentence);
  const words = (codeMentioned ? trimmedBefore : label).split(/[ \t\n:;,([/]/);
  const previousWord = words[words.length - 1] || '';

  if (!CALLED_CODE.test(after)) {
    if (NEGATIVE_PREVIOUS_WORDS.has(previousWord)) total -= 20;
    if (NEGATIVE_PREVIOUS_PHRASES.some((p) => label.endsWith(p))) total -= 20;
    if (CURRENCY_SUFFIXES.some((s) => trimmedBefore.endsWith(s))) total -= 20;
  }
  if (AMOUNT_UNIT.test(after)) total -= 20;
  if (trimmedBefore.endsWith('x')) total -= 20;

  const decimalBefore = trimmedBefore.endsWith('.') && isDigit(trimmedBefore.at(-2));
  const decimalAfter = after.startsWith('.') && isDigit(after[1]);
  if (decimalBefore || decimalAfter) total -= 12;

  if (value.length === 4) {
    const asInt = Number.parseInt(value, 10);
    if (/^[0-9]+$/.test(value) && asInt >= 1900 && asInt <= 2100) {
      const endsDate = trimmedBefore.endsWith('-') || trimmedBefore.endsWith('/') ||
        trimmedBefore.endsWith(',') || MONTHS.some((m) => trimmedBefore.endsWith(m));
      total -= endsDate ? 20 : 8;
    }
    const timeBefore = trimmedBefore.endsWith(':') && isDigit(trimmedBefore.at(-2));
    const timeAfter = after.startsWith(':') && isDigit(after[1]);
    if (timeBefore || timeAfter) total -= 10;
  }

  if (value.length >= 8 && !has(STRONG, before) && !has(WEAK, before)) total -= 8;

  return total;
}

/** @returns {{ code: string, confidence: number } | null} */
function extractOtp(body) {
  if (typeof body !== 'string' || !body.trim()) return null;
  const lower = body.toLowerCase();

  const hasStrong = has(STRONG, lower);
  const hasWeak = has(WEAK, lower);
  if (!hasStrong && !hasWeak) return null;
  if (!hasStrong && has(PROMO, lower)) return null;

  let best = null;
  for (const candidate of findCandidates(body)) {
    const s = score(candidate, lower, hasStrong);
    // Strictly greater: on a tie the earlier candidate wins, as maxByOrNull does.
    if (s >= MIN_SCORE && (!best || s > best.confidence)) best = { code: candidate.value, confidence: s };
  }
  return best;
}

module.exports = { extractOtp };
