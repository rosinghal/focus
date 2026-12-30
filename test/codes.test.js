const test = require('node:test');
const assert = require('node:assert/strict');
const {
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
} = require('../src/codes');

const MIN = 60 * 1000;

test('detectCode finds codes in common messages', () => {
  const cases = {
    'Your OTP is 482913. Do not share it with anyone.': '482913',
    '4821 is your verification code for Uber.': '4821',
    'G-739201 is your Google verification code.': '739201',
    'Your WhatsApp code: 123-456': '123456',
    'Slack confirmation code: 123 456': '123456',
    'Use login code K7F2Q9 to continue': 'K7F2Q9',
    'OTP for txn of Rs. 2500 on card ending 4417 is 902211. Valid for 10 minutes.': '902211',
    'INR 15,000.00 to be debited from A/c XX8812. OTP: 551203': '551203',
    'Copyright 2026 Acme. Your sign-in code is 77120456': '77120456',
    'Your code is 2026': '2026',
    'Your OTP for A/c No. XX8812 is 551203': '551203',
    'OTP for account number 88123456 is 902211': '902211',
    'Sign in to your Acme account\n482913 is your code': '482913',
    'OTPは123456です': '123456',
    'Enter this to log in.\n\n@github.com #839201': '839201',
  };
  for (const [text, code] of Object.entries(cases)) assert.equal(detectCode(text), code, text);
});

test('detectCode ignores messages without a code', () => {
  const texts = [
    'Your order 482913 has shipped',
    'Rs. 2500 paid from account 88123456. Not you? Call 18001234 to verify.',
    'Meeting at 10:30, call 98765 43210',
    'Verify your account by opening the link below',
    'Sign in on 12/11/2026 from a new device',
    'Use code SAVE20 at checkout for 20% off',
    'Focus: someone wants 15 more minutes on the computer during sleep hours. Unlock code: 482913 (valid 5 min).',
  ];
  for (const text of texts) assert.equal(detectCode(text), null, text);
});

test('senderName reads SMS headers and email senders', () => {
  assert.equal(senderName('VM-HDFCBK-S'), 'HDFCBK');
  assert.equal(senderName('GitHub <noreply@github.com>'), 'GitHub');
  assert.equal(senderName('noreply@github.com'), 'github.com');
  assert.equal(senderName('+14155550100'), '+14155550100');
});

test('toEntry keeps the code and sender, never the message text', () => {
  assert.deepEqual(toEntry({ source: 'iphone', sender: 'AX-SWIGGY', text: 'Your OTP is 482913', at: 5 }), {
    code: '482913',
    source: 'iphone',
    from: 'SWIGGY',
    at: 5,
  });
  assert.equal(toEntry({ source: 'iphone', text: 'Hello', at: 5 }), null);
  assert.equal(toEntry({ source: 'fax', text: 'Your OTP is 482913', at: 5 }), null);
});

test('mergeEntries joins the same code from several places', () => {
  const merged = mergeEntries(
    [
      { code: '482913', source: 'email', from: 'GitHub', at: 2 * MIN },
      { code: '482913', source: 'iphone', from: '', at: MIN },
      { code: '482913', source: 'iphone', from: '', at: MIN + 1 },
      { code: '111222', source: 'android', from: 'Uber', at: 3 * MIN },
    ],
    4 * MIN,
  );
  assert.deepEqual(merged, [
    { code: '111222', from: 'Uber', sources: ['android'], at: 3 * MIN, lastAt: 3 * MIN, replaces: null, replaced: false },
    { code: '482913', from: 'GitHub', sources: ['iphone', 'email'], at: MIN, lastAt: 2 * MIN, replaces: null, replaced: false },
  ]);
});

test('mergeEntries keeps the same code apart when it comes much later', () => {
  const entries = [0, MERGE_WINDOW_MS + 1].map((at) => ({ code: '1234', source: 'mac', from: 'A', at }));
  assert.equal(mergeEntries(entries, MERGE_WINDOW_MS + 1).length, 2);
});

test('mergeEntries drops expired codes', () => {
  const entries = [{ code: '1234', source: 'mac', from: 'A', at: 0 }];
  assert.equal(mergeEntries(entries, CODE_TTL_MS - 1).length, 1);
  assert.equal(mergeEntries(entries, CODE_TTL_MS).length, 0);
});

test('an email needs to say what kind of code it carries', () => {
  assert.equal(detectCode('Your GitHub launch code: 482913', { email: true }), '482913');
  assert.equal(detectCode('Please verify your device\nVerification code: 839201\n© 2026 GitHub', { email: true }), '839201');
  assert.equal(detectCode('Sign in to see issue 48291 and pin 7731', { email: true }), null);
  assert.equal(detectCode('New postal code rules for 94107. Log in to read more.', { email: true }), null);
});

test('a code sent again replaces the one before it', () => {
  const [newest, older] = mergeEntries(
    [
      { code: '482913', source: 'iphone', from: 'GitHub', at: MIN },
      { code: '730164', source: 'iphone', from: 'GitHub', at: 2 * MIN },
    ],
    3 * MIN,
  );
  assert.equal(newest.replaces, '482913');
  assert.equal(older.replaced, true);
  const unnamed = [MIN, 2 * MIN].map((at, i) => ({ code: `12345${i}`, source: 'iphone', from: '', at }));
  assert.ok(mergeEntries(unnamed, 3 * MIN).every(({ replaced }) => !replaced));
});

test('a name beats a phone number when merging', () => {
  const entries = [
    { code: '1234', source: 'iphone', from: '+14155550100', at: 0 },
    { code: '1234', source: 'email', from: 'Uber', at: 1000 },
  ];
  assert.equal(mergeEntries(entries, 2000)[0].from, 'Uber');
});

test('payloads survive the round trip without the message', () => {
  const entry = { code: '482913', source: 'email', from: 'GitHub', at: 5000 };
  assert.deepEqual(fromPayload(toPayload(entry), 9000), entry);
  assert.equal('message' in toPayload(entry), false);
});

test('fromPayload reads what the relay packs for an iPhone', () => {
  const now = 100_000;
  const message = 'Your code is 482913\n@github.com #482913';
  assert.deepEqual(fromPayload({ code: '482913', sender: '+1 415 555 0100', message, received_at: 90 }, now), {
    code: '482913',
    source: 'iphone',
    from: 'github.com',
    at: 90_000,
  });
  assert.equal(fromPayload({ code: '482913', received_at: 999 }, now).at, now);
  assert.equal(fromPayload({ code: '<b>', received_at: 90 }, now), null);
  assert.equal(fromPayload({ code: '482913', message: 'Focus: someone wants 15 more minutes', received_at: 90 }, now), null);
  assert.equal(fromPayload(null, now), null);
});

test('addEntry ignores a code that comes back from the relay', () => {
  const entry = { code: '482913', source: 'mac', from: 'GitHub', at: 5400 };
  const entries = addEntry([], entry, 6000);
  assert.equal(addEntry(entries, { ...entry, at: 5000 }, 6000).length, 1);
  assert.equal(addEntry(entries, { ...entry, source: 'iphone' }, 6000).length, 2);
});

test('codes are shown in groups and hidden in a meeting', () => {
  assert.equal(formatCode('482913'), '482 913');
  assert.equal(formatCode('12345678'), '1234 5678');
  assert.equal(formatCode('4821'), '4821');
  assert.equal(formatCode('K7F2Q9'), 'K7F2Q9');
  const [code] = mergeEntries([{ code: '482913', source: 'iphone', from: 'GitHub', at: 0 }, { code: '482913', source: 'email', from: 'GitHub', at: 0 }], 0);
  assert.deepEqual(cardView(code, { nowMs: 0 }), {
    title: 'GitHub code',
    code: '482 913',
    hidden: false,
    detail: 'From iPhone and Email · just now',
  });
  assert.equal(JSON.stringify(cardView(code, { nowMs: 0, hidden: true })).includes('482'), false);
  assert.equal(menuLabel(code, { nowMs: 2 * MIN }), '482 913   GitHub · iPhone, Email · 2 min ago');
  assert.equal(menuLabel(code, { nowMs: 0, hidden: true }).includes('482'), false);
});
