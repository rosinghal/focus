const test = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const { shutdownStep, shutdownTimes, quitAppsScript } = require('../src/shutdown');

const MIN = 60 * 1000;
const start = new Date(2026, 11, 24, 20, 0).getTime();
const at = (minutes) => start + minutes * MIN;
const step = (now, lockedSince = 0, softSince = null) =>
  shutdownStep({
    now: at(now),
    periodStart: start,
    lockedSince: at(lockedSince),
    softSince: softSince === null ? 0 : at(softSince),
  });

test('shuts down normally from 1 hour and by force from 2 hours after sleep hours start', () => {
  assert.equal(step(59), null);
  assert.equal(step(60), 'soft');
  assert.equal(step(119, 0, 60), 'soft');
  assert.equal(step(120, 0, 60), 'force');
});

test('never shuts down while unlocked or outside sleep hours', () => {
  assert.equal(shutdownStep({ now: at(180), periodStart: start, lockedSince: 0, softSince: 0 }), null);
  assert.equal(shutdownStep({ now: at(180), periodStart: null, lockedSince: at(0), softSince: 0 }), null);
});

test('a Mac turned on, woken or relocked late gets 5 minutes, then a normal shutdown before a forced one', () => {
  assert.equal(step(304, 300), null);
  assert.equal(step(305, 300), 'soft');
  assert.equal(step(309, 300, 305), 'soft');
  assert.equal(step(310, 300, 305), 'force');
});

test('the lock screen shows only shutdowns that happen before sleep hours end', () => {
  const times = (lockedSince, end) =>
    shutdownTimes({ periodStart: start, periodEnd: at(end), lockedSince: at(lockedSince), softSince: 0 });
  assert.deepEqual(times(0, 720), { soft: at(60), force: at(120) });
  assert.deepEqual(times(300, 720), { soft: at(305), force: at(310) });
  assert.deepEqual(times(0, 90), { soft: at(60), force: null });
  assert.equal(times(0, 60), null);
  assert.equal(shutdownTimes({ periodStart: start, periodEnd: at(720), lockedSince: 0, softSince: 0 }), null);
});

const runQuit = (force) => {
  const calls = [];
  const fake = (localizedName, bundleIdentifier, activationPolicy, processIdentifier = 1) => ({
    localizedName,
    bundleIdentifier,
    activationPolicy,
    processIdentifier,
    get terminate() {
      return calls.push(`quit ${localizedName}`);
    },
    get forceTerminate() {
      return calls.push(`kill ${localizedName}`);
    },
  });
  const list = [
    fake('TextEdit', 'com.apple.TextEdit', 0),
    fake('Finder', 'com.apple.finder', 0),
    fake('Focus', 'com.focus.app', 1, 42),
    fake('Focus Helper', 'com.focus.app.helper', 1),
    fake('Dock', 'com.apple.dock', 1),
    fake('Dropbox', 'com.getdropbox.dropbox', 1),
    fake('Agent', 'com.example.agent', 2),
  ];
  const found = vm.runInNewContext(quitAppsScript(force, 42), {
    ObjC: { import: () => {}, unwrap: (value) => value },
    $: { NSWorkspace: { sharedWorkspace: { runningApplications: { count: list.length, objectAtIndex: (i) => list[i] } } } },
    delay: () => {},
  });
  return { calls, found: JSON.parse(found) };
};

test('a normal shutdown asks open apps to quit, never Focus or Finder', () => {
  assert.deepEqual(runQuit(false), { calls: ['quit TextEdit'], found: ['TextEdit'] });
});

test('a forced shutdown kills open apps and third-party menu-bar apps', () => {
  assert.deepEqual(runQuit(true).calls, ['kill TextEdit', 'kill Dropbox']);
});
