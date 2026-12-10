const test = require('node:test');
const assert = require('node:assert/strict');
const {
  REMINDER_DELAY_MS,
  MEET_URL,
  NO_SCAN,
  parseScan,
  meetingKind,
  settleKind,
  MISSES_TO_END,
  isAway,
  awaySince,
  shouldRemind,
  suggestFullScreen,
  reminderKind,
  scanScript,
  fullScreenScript,
  focusMeetScript,
} = require('../src/meeting');

const proc = (name) => ({ pid: 1, path: `/Applications/${name}.app/Contents/MacOS/${name}`, name });
const scan = (front, frontUrl = null, meetBrowsers = [], frontFullScreen = null) => ({
  front,
  frontUrl,
  frontFullScreen,
  meetBrowsers,
});

test('MEET_URL matches meeting rooms only', () => {
  assert.equal(MEET_URL.test('https://meet.google.com/abc-defg-hij'), true);
  assert.equal(MEET_URL.test('https://meet.google.com/abc-defg-hij?authuser=1'), true);
  assert.equal(MEET_URL.test('https://meet.google.com/meet/sgk-nfth-two?authuser=me@example.com'), true);
  assert.equal(MEET_URL.test('https://meet.google.com/_meet/abc-defg-hij'), true);
  assert.equal(MEET_URL.test('https://meet.google.com/meet/'), false);
  assert.equal(MEET_URL.test('https://meet.google.com/'), false);
  assert.equal(MEET_URL.test('https://meet.google.com/landing'), false);
  assert.equal(MEET_URL.test('https://example.com/?u=https://meet.google.com/abc-defg-hij'), false);
});

test('parseScan falls back to an empty scan on bad output', () => {
  assert.deepEqual(parseScan('nope'), NO_SCAN);
  assert.deepEqual(parseScan('{"front":"Slack","meetBrowsers":"x"}'), scan('Slack'));
  assert.deepEqual(parseScan(JSON.stringify(scan('Safari', 'https://a.com', ['Safari']))), scan('Safari', 'https://a.com', ['Safari']));
  assert.equal(parseScan('{"frontFullScreen":false}').frontFullScreen, false);
  assert.equal(parseScan('{"frontFullScreen":"no"}').frontFullScreen, null);
});

test('meetingKind detects a Zoom meeting first, then a Meet tab', () => {
  assert.equal(meetingKind([proc('zoom.us'), proc('CptHost')], scan('Slack', null, ['Safari'])), 'zoom');
  assert.equal(meetingKind([proc('zoom.us')], scan('Slack', null, ['Safari'])), 'meet');
  assert.equal(meetingKind([proc('zoom.us')], NO_SCAN), null);
});

test('isAway for Zoom means any app but Zoom and Focus', () => {
  assert.equal(isAway('zoom', scan('zoom.us')), false);
  assert.equal(isAway('zoom', scan('Slack')), true);
  assert.equal(isAway('zoom', scan('Electron')), false);
  assert.equal(isAway('zoom', scan(null)), false);
  assert.equal(isAway(null, scan('Slack')), false);
});

test('isAway for Meet needs the front tab of a browser to be the meeting', () => {
  const room = 'https://meet.google.com/abc-defg-hij';
  assert.equal(isAway('meet', scan('Google Chrome', room, ['Google Chrome'])), false);
  assert.equal(isAway('meet', scan('Google Chrome', 'https://github.com', ['Google Chrome'])), true);
  assert.equal(isAway('meet', scan('Safari', room, ['Google Chrome'])), true);
  assert.equal(isAway('meet', scan('Slack', null, ['Google Chrome'])), true);
});

test('the reminder waits a minute away and pauses while presenting', () => {
  assert.equal(awaySince(0, { away: true, presenting: false }, 1000), 1000);
  assert.equal(awaySince(1000, { away: true, presenting: false }, 5000), 1000);
  assert.equal(awaySince(1000, { away: false, presenting: false }, 5000), 0);
  assert.equal(awaySince(1000, { away: true, presenting: true }, 5000), 0);
  assert.equal(shouldRemind(1000, 1000 + REMINDER_DELAY_MS - 1), false);
  assert.equal(shouldRemind(1000, 1000 + REMINDER_DELAY_MS), true);
  assert.equal(shouldRemind(0, 1e12), false);
});

test('full screen is suggested on the meeting, not while presenting, dismissed or already full screen', () => {
  const room = 'https://meet.google.com/abc-defg-hij';
  const meet = { kind: 'meet', presenting: false, fullScreenDismissed: false };
  const onRoom = (fullScreen) => scan('Google Chrome', room, ['Google Chrome'], fullScreen);
  assert.equal(suggestFullScreen(meet, onRoom(false)), true);
  assert.equal(suggestFullScreen(meet, onRoom(true)), false);
  assert.equal(suggestFullScreen(meet, onRoom(null)), false);
  assert.equal(suggestFullScreen({ ...meet, presenting: true }, onRoom(false)), false);
  assert.equal(suggestFullScreen({ ...meet, fullScreenDismissed: true }, onRoom(false)), false);
  assert.equal(suggestFullScreen(meet, scan('Google Chrome', 'https://github.com', ['Google Chrome'], false)), false);
  assert.equal(suggestFullScreen(meet, scan('Electron', null, ['Google Chrome'], false)), false);
  assert.equal(suggestFullScreen({ ...meet, kind: 'zoom' }, scan('zoom.us', null, [], false)), true);
  assert.equal(suggestFullScreen({ ...meet, kind: null }, onRoom(false)), false);
});

test('reminderKind puts the away reminder before the full-screen tip', () => {
  const room = scan('Google Chrome', 'https://meet.google.com/abc-defg-hij', ['Google Chrome'], false);
  const state = { kind: 'meet', presenting: false, fullScreenDismissed: false, awaySince: 0 };
  assert.equal(reminderKind(state, room, 5000), 'fullscreen');
  assert.equal(reminderKind({ ...state, awaySince: 1000 }, room, 2000), null);
  assert.equal(reminderKind({ ...state, awaySince: 1000 }, room, 1000 + REMINDER_DELAY_MS), 'away');
  assert.equal(reminderKind({ ...state, presenting: true }, room, 5000), null);
});

test('browser scripts embed the browsers and the Meet pattern', () => {
  for (const script of [scanScript(['Safari', 'Google Chrome']), focusMeetScript(['Safari'])]) {
    assert.match(script, /meet\\\.google\\\.com/);
    assert.match(script, /"Safari"/);
    assert.doesNotThrow(() => new Function(`return ${script}`));
  }
});

test('scanScript reads AXFullScreen only with Accessibility', () => {
  assert.match(scanScript([], { accessibility: true }), /if \(true\)/);
  assert.match(scanScript([]), /if \(false\)/);
});

test('fullScreenScript targets the app and prefers Zoom\'s meeting window', () => {
  const chrome = fullScreenScript('Google Chrome');
  assert.match(chrome, /processes\.byName\("Google Chrome"\)/);
  assert.match(chrome, /AXFullScreen/);
  assert.match(chrome, /\(false && /);
  assert.match(fullScreenScript('zoom.us'), /\(true && /);
  assert.doesNotThrow(() => new Function(`return ${chrome}`));
});

test('settleKind keeps a meeting through a few empty scans', () => {
  assert.deepEqual(settleKind(null, 'meet', 0), { kind: 'meet', misses: 0 });
  assert.deepEqual(settleKind('meet', 'meet', 2), { kind: 'meet', misses: 0 });
  assert.deepEqual(settleKind(null, null, 0), { kind: null, misses: 0 });
  let state = { kind: 'zoom', misses: 0 };
  for (let i = 1; i < MISSES_TO_END; i++) {
    state = settleKind(state.kind, null, state.misses);
    assert.equal(state.kind, 'zoom');
  }
  assert.deepEqual(settleKind(state.kind, null, state.misses), { kind: null, misses: 0 });
});
