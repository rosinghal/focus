const SOFT_AFTER_MS = 60 * 60 * 1000;
const FORCE_AFTER_MS = 2 * 60 * 60 * 1000;
// Counted from when the lock appears (launch, wake or relock), so a Mac turned on at night can still be unlocked, and
// apps always get a normal quit before a forced one.
const SETTLE_MS = 5 * 60 * 1000;
const RETRY_MS = 30 * 1000;

const FOCUS_BUNDLE_ID = 'com.focus.app';

const softAt = ({ periodStart, lockedSince }) => Math.max(periodStart + SOFT_AFTER_MS, lockedSince + SETTLE_MS);

const forceAt = ({ periodStart, lockedSince, softSince }) =>
  Math.max(periodStart + FORCE_AFTER_MS, (softSince || softAt({ periodStart, lockedSince })) + SETTLE_MS);

const shutdownStep = ({ now, periodStart, lockedSince, softSince }) => {
  if (periodStart === null || !lockedSince || now < softAt({ periodStart, lockedSince })) return null;
  return softSince && now >= forceAt({ periodStart, lockedSince, softSince }) ? 'force' : 'soft';
};

// Times shown on the lock screen; null when sleep hours end first.
const shutdownTimes = ({ periodStart, periodEnd, lockedSince, softSince }) => {
  if (periodStart === null || !lockedSince) return null;
  const soft = softAt({ periodStart, lockedSince });
  const force = forceAt({ periodStart, lockedSince, softSince });
  if (soft >= periodEnd) return null;
  return { soft, force: force < periodEnd ? force : null };
};

// Asks every open app to quit (or kills it) and returns the names it found. Focus must go last: once it quits, an app
// that refuses would cancel the shutdown and leave the Mac on and unlocked. Forcing also covers third-party menu-bar apps.
const quitAppsScript = (force, focusPid) => `(() => {
  ObjC.import('AppKit');
  const force = ${Boolean(force)};
  const apps = $.NSWorkspace.sharedWorkspace.runningApplications;
  const found = [];
  for (let i = 0; i < apps.count; i++) {
    const app = apps.objectAtIndex(i);
    const id = ObjC.unwrap(app.bundleIdentifier) || '';
    const policy = Number(app.activationPolicy);
    if (Number(app.processIdentifier) === ${Number(focusPid)} || id.startsWith('${FOCUS_BUNDLE_ID}') || id === 'com.apple.finder') continue;
    if (policy !== 0 && !(force && policy === 1 && id && !id.startsWith('com.apple.'))) continue;
    if (force) app.forceTerminate;
    else app.terminate;
    found.push(ObjC.unwrap(app.localizedName) || id);
  }
  if (force) delay(2);
  return JSON.stringify(found);
})()`;

// Needs the same Automation permission as shutting down, so it can be asked for during the day. An app's name would not
// do: macOS can answer that without contacting the app.
const PERMISSION_SCRIPT = "Application('System Events').processes.length";
const SHUTDOWN_SCRIPT = "Application('System Events').shutDown()";

module.exports = {
  SOFT_AFTER_MS,
  FORCE_AFTER_MS,
  SETTLE_MS,
  RETRY_MS,
  shutdownStep,
  shutdownTimes,
  quitAppsScript,
  PERMISSION_SCRIPT,
  SHUTDOWN_SCRIPT,
};
