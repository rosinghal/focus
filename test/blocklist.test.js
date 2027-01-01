const test = require('node:test');
const assert = require('node:assert/strict');
const {
  normalizeSite,
  normalizeApp,
  parseBlocklist,
  isSignInUrl,
  blockedSite,
  blockedPageUrl,
  PAGE_STYLE,
  sessionPageUrl,
  sessionReturnUrl,
  SESSION_MS,
  installedApps,
  ENTERTAINMENT_ID,
  parseModes,
  allModes,
  findMode,
  heldBack,
  offeringMode,
  enforcedBlocks,
  blockedHints,
  isSessionActive,
  logSession,
  endSessionLog,
  sessionStats,
  runningApps,
  blockedProcesses,
  runningBrowsers,
  appBundlePath,
  sessionAllowedApps,
  sessionRules,
  enforceTabsScript,
  hideAppsScript,
  unhideAppsScript,
  parseScriptList,
} = require('../src/blocklist');

const CONFIG = {
  blockedSites: ['youtube.com'],
  blockedApps: ['Discord'],
  modes: [
    { id: 'work', name: 'Work', kind: 'block', sites: ['x.com'], apps: ['Slack'] },
    { id: 'kids', name: 'Kids', kind: 'allow', sites: ['stick.cafe'], apps: [] },
  ],
};

test('normalizeSite keeps only the domain', () => {
  assert.equal(normalizeSite('https://www.YouTube.com/watch?v=1'), 'youtube.com');
  assert.equal(normalizeSite(' reddit.com:443/r/all '), 'reddit.com');
  assert.equal(normalizeSite('*.instagram.com'), 'instagram.com');
  assert.equal(normalizeSite('m.facebook.com'), 'm.facebook.com');
  assert.equal(normalizeSite('not a site'), null);
  assert.equal(normalizeSite('localhost'), null);
});

test('normalizeApp accepts names, bundles and paths', () => {
  assert.equal(normalizeApp('Discord'), 'Discord');
  assert.equal(normalizeApp('Steam.app'), 'Steam');
  assert.equal(normalizeApp('/Applications/Google Chrome.app/'), 'Google Chrome');
});

test('parseBlocklist normalises, dedupes and reports bad entries', () => {
  const ok = parseBlocklist({
    blockedSites: ['youtube.com', 'https://youtube.com/x', '', 'x.com'],
    blockedApps: ['Discord', 'discord.app', 'Steam'],
  });
  assert.deepEqual(ok, { errors: [], blockedSites: ['youtube.com', 'x.com'], blockedApps: ['Discord', 'Steam'] });

  const bad = parseBlocklist({ blockedSites: ['nope'], blockedApps: ['Focus', 'Finder.app'] });
  assert.deepEqual(bad.errors, ['"nope" is not a website address.', "Focus can't be blocked.", "Finder can't be blocked."]);
});

test('parseBlocklist treats missing lists as empty', () => {
  assert.deepEqual(parseBlocklist({}), { errors: [], blockedSites: [], blockedApps: [] });
});

test('blockedSite returns the matching domain for the domain and its subdomains only', () => {
  const sites = ['youtube.com', 'x.com'];
  assert.equal(blockedSite('https://youtube.com/', sites), 'youtube.com');
  assert.equal(blockedSite('https://m.youtube.com/watch', sites), 'youtube.com');
  assert.equal(blockedSite('http://YOUTUBE.com.:80/', sites), 'youtube.com');
  assert.equal(blockedSite('https://x.com/home', sites), 'x.com');
  assert.equal(blockedSite('https://notyoutube.com/', sites), null);
  assert.equal(blockedSite('https://example.com/?q=youtube.com', sites), null);
  assert.equal(blockedSite('https://youtube.com@evil.com/', sites), null);
  assert.equal(blockedSite('about:blank', sites), null);
  assert.equal(blockedSite(null, sites), null);
});

test('blockedSite lets sign-in hops through blocked sites', () => {
  const sites = ['youtube.com'];
  assert.equal(blockedSite('https://accounts.youtube.com/accounts/SetSID?ssdc=1', sites), null);
  assert.equal(blockedSite('https://www.youtube.com/signin?action_handle_signin=true&next=%2F', sites), null);
  assert.equal(blockedSite('https://youtube.com/signin', sites), null);
  assert.equal(blockedSite('https://youtube.com/signinfoo', sites), 'youtube.com');
  assert.equal(blockedSite('https://youtube.com/watch?v=signin', sites), 'youtube.com');
  assert.equal(blockedSite('https://m.youtube.com/', sites), 'youtube.com');
  assert.equal(isSignInUrl('https://evil.com/?r=accounts.youtube.com'), false);
});

test('blockedPageUrl is a data page naming the site, linking back, and never blocked itself', () => {
  const url = blockedPageUrl('youtube.com', 'https://youtube.com/watch?v=1&t="2"', PAGE_STYLE, HINT);
  const html = decodeURIComponent(url);
  assert.match(url, /^data:text\/html/);
  assert.match(html, /youtube\.com is blocked/);
  assert.match(html, /Start Entertainment in the Focus window/);
  assert.match(html, /href="https:\/\/youtube\.com\/watch\?v=1&#38;t=&#34;2&#34;"/);
  assert.equal(blockedSite(url, ['youtube.com']), null);
});

test('sessions last 25 minutes and report whole minutes left', () => {
  assert.equal(SESSION_MS, 25 * 60 * 1000);
  assert.equal(isSessionActive(1000, 2000), true);
  assert.equal(isSessionActive(2000, 2000), false);
  assert.equal(isSessionActive(1000, 0), false);
});

const ps = [
  '  574 /Applications/Discord.app/Contents/MacOS/Discord',
  '  575 /Applications/Discord.app/Contents/Frameworks/Discord Helper.app/Contents/MacOS/Discord Helper',
  '  600 /Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
  '  700 /Applications/Safari.app/Contents/MacOS/Safari',
  '  800 /usr/sbin/cfprefsd',
].join('\n');

test('runningApps lists app bundles from ps output', () => {
  assert.deepEqual(runningApps(ps).map(({ pid, name }) => [pid, name]), [
    [574, 'Discord'],
    [575, 'Discord Helper'],
    [600, 'Google Chrome'],
    [700, 'Safari'],
  ]);
});

test('blockedProcesses matches app names case-insensitively', () => {
  assert.deepEqual(blockedProcesses(runningApps(ps), ['discord']).map((proc) => proc.pid), [574]);
  assert.deepEqual(blockedProcesses(runningApps(ps), []), []);
});

test('runningBrowsers finds scriptable browsers', () => {
  assert.deepEqual(runningBrowsers(runningApps(ps)), ['Safari', 'Google Chrome']);
});

const fakeBrowser = (windowUrls) => {
  const windows = windowUrls.map((urls) => {
    const tabs = urls.map((url) => ({ url }));
    return Object.assign(tabs, { url: () => tabs.map((tab) => tab.url) });
  });
  return { windows: windows.map((tabs) => ({ tabs })), urls: () => windows.map((tabs) => tabs.url()) };
};

test('appBundlePath trims the executable path to the .app bundle', () => {
  assert.equal(appBundlePath('/Applications/Discord.app/Contents/MacOS/Discord'), '/Applications/Discord.app');
});

test('sessionAllowedApps keeps blocked apps, browsers and Focus', () => {
  const allowed = sessionAllowedApps(['Discord']);
  assert.ok(['Discord', 'Safari', 'Google Chrome', 'Focus'].every((name) => allowed.includes(name)));
  assert.ok(!allowed.includes('Terminal'));
});

test('parseScriptList reads a JSON list and ignores anything else', () => {
  assert.deepEqual(parseScriptList('["youtube.com"]\n'), ['youtube.com']);
  assert.deepEqual(parseScriptList('3'), []);
  assert.deepEqual(parseScriptList(''), []);
});

const HINT = 'Start Entertainment in the Focus window.';

const runTabsScript = (windowUrls, sites, sessionPage, hints = Object.fromEntries(sites.map((site) => [site, HINT]))) => {
  const browser = fakeBrowser(windowUrls);
  let opened;
  const Application = (name) => ((opened = name), { windows: browser.windows });
  const script = enforceTabsScript('Google Chrome', sites, sessionPage, hints);
  const hits = JSON.parse(new Function('Application', `return ${script}`)(Application));
  return { opened, hits, urls: browser.urls() };
};

test('enforceTabsScript replaces blocked tabs with the blocked page in every window', () => {
  const { opened, hits, urls } = runTabsScript(
    [
      ['https://youtube.com/a', 'https://example.com/', 'https://m.youtube.com/b'],
      ['https://x.com/', 'https://youtube.com/c'],
    ],
    ['youtube.com'],
  );
  const page = (url) => blockedPageUrl('youtube.com', url, PAGE_STYLE, HINT);
  assert.equal(opened, 'Google Chrome');
  assert.deepEqual(hits, ['youtube.com', 'youtube.com', 'youtube.com']);
  assert.deepEqual(urls, [
    [page('https://youtube.com/a'), 'https://example.com/', page('https://m.youtube.com/b')],
    ['https://x.com/', page('https://youtube.com/c')],
  ]);
});

test('enforceTabsScript in a session keeps allowed sites and replaces other web pages', () => {
  const { page } = sessionRules(findMode(CONFIG, ENTERTAINMENT_ID));
  const { hits, urls } = runTabsScript(
    [['https://youtube.com/a', 'https://example.com/', 'chrome://newtab/'], ['https://x.com/', 'https://accounts.google.com/']],
    ['youtube.com'],
    page,
  );
  const away = (url) => sessionPageUrl(page.title, page.text, PAGE_STYLE, url);
  assert.deepEqual(hits, []);
  assert.deepEqual(urls, [
    ['https://youtube.com/a', away('https://example.com/'), 'chrome://newtab/'],
    [away('https://x.com/'), 'https://accounts.google.com/'],
  ]);
});

test('sessionReturnUrl recovers the original URL from a session page only', () => {
  const url = 'https://example.com/a?b=1&c="-->"#d';
  assert.equal(sessionReturnUrl(sessionPageUrl('Work mode', 'Only work.', PAGE_STYLE, url)), url);
  assert.equal(sessionReturnUrl(blockedPageUrl('x.com', 'https://x.com/', PAGE_STYLE, HINT)), null);
  assert.equal(sessionReturnUrl('https://example.com/'), null);
  assert.equal(sessionReturnUrl('data:text/html,%E0%A4%A'), null);
});

test('enforceTabsScript after a session restores tabs, blocking any that are now blocked', () => {
  const { page } = sessionRules(findMode(CONFIG, ENTERTAINMENT_ID));
  const away = (url) => sessionPageUrl(page.title, page.text, PAGE_STYLE, url);
  const { hits, urls } = runTabsScript(
    [[away('https://example.com/a'), away('https://x.com/'), 'https://github.com/']],
    ['x.com'],
  );
  assert.deepEqual(hits, ['x.com']);
  assert.deepEqual(urls, [
    ['https://example.com/a', blockedPageUrl('x.com', 'https://x.com/', PAGE_STYLE, HINT), 'https://github.com/'],
  ]);
});

test('a session lasts 25 minutes; allow modes list their sites and apps, block modes carry no session page', () => {
  const session = sessionRules(findMode(CONFIG, ENTERTAINMENT_ID));
  assert.equal(session.durationMs, SESSION_MS);
  assert.deepEqual(session.sites, ['youtube.com']);
  assert.ok(session.apps.includes('Discord') && session.apps.includes('Safari'));
  assert.equal(session.page.title, 'Entertainment is running');
  const block = sessionRules(findMode(CONFIG, 'work'), 50 * 60 * 1000);
  assert.deepEqual(block, { durationMs: 50 * 60 * 1000, sites: ['x.com'], apps: ['Slack'], page: null });
});

test('parseModes validates names, kinds, sites and apps', () => {
  const { errors, modes } = parseModes([
    { name: '  Deep   Work ', kind: 'block', sites: ['https://x.com/a'], apps: ['Slack.app'] },
    { name: 'Kids', sites: ['stick.cafe'] },
  ]);
  assert.deepEqual(errors, []);
  assert.deepEqual(modes, [
    { id: 'deep-work', name: 'Deep Work', kind: 'block', sites: ['x.com'], apps: ['Slack'] },
    { id: 'kids', name: 'Kids', kind: 'allow', sites: ['stick.cafe'], apps: [] },
  ]);
  const bad = parseModes([{ name: '' }, { name: 'Entertainment' }, { name: 'Sleep' }, { name: '<b>' }, { name: 'A', sites: ['nope'] }, { name: 'a' }]);
  assert.equal(bad.errors.length, 6);
  assert.equal(parseModes(Array.from({ length: 9 }, (_, i) => ({ name: `Mode ${i}` }))).errors[0], 'At most 8 modes.');
});

test('allow modes are held back at all times; a running block mode adds its own sites and apps', () => {
  assert.deepEqual(allModes(CONFIG).map((mode) => mode.id), ['entertainment', 'work', 'kids']);
  assert.deepEqual(heldBack(CONFIG), { sites: ['youtube.com', 'stick.cafe'], apps: ['Discord'] });
  assert.deepEqual(enforcedBlocks(CONFIG, null), heldBack(CONFIG));
  assert.deepEqual(enforcedBlocks(CONFIG, findMode(CONFIG, 'work')), {
    sites: ['youtube.com', 'stick.cafe', 'x.com'],
    apps: ['Discord', 'Slack'],
  });
  assert.equal(offeringMode(CONFIG, 'site', 'm.youtube.com').id, 'entertainment');
  assert.equal(offeringMode(CONFIG, 'site', 'stick.cafe').id, 'kids');
  assert.equal(offeringMode(CONFIG, 'app', 'discord').id, 'entertainment');
  assert.equal(offeringMode(CONFIG, 'site', 'x.com'), null);
});

test('blockedHints say how to reach each blocked site', () => {
  const sites = ['youtube.com', 'stick.cafe', 'x.com'];
  const idle = blockedHints(CONFIG, null, sites);
  assert.equal(idle['youtube.com'], 'Start Entertainment in the Focus window.');
  assert.equal(idle['stick.cafe'], 'Start Kids in the Focus window.');
  const working = blockedHints(CONFIG, findMode(CONFIG, 'work'), sites);
  assert.equal(working['x.com'], 'Work blocks it until it ends.');
  assert.equal(working['youtube.com'], 'Work is running. This opens again when it ends.');
});

test('hideAppsScript hides visible regular apps that are not allowed', () => {
  const app = (bundle, { policy = 0, hidden = false } = {}) => ({
    bundle,
    activationPolicy: policy,
    hidden,
    bundleURL: { lastPathComponent: bundle },
    get hide() {
      this.hidden = true;
      return true;
    },
  });
  const apps = [
    app('Terminal.app'),
    app('Discord.app'),
    app('Safari.app'),
    app('Notes.app', { hidden: true }),
    app('Spotlight.app', { policy: 2 }),
  ];
  const $ = { NSWorkspace: { sharedWorkspace: { runningApplications: { count: apps.length, objectAtIndex: (i) => apps[i] } } } };
  const ObjC = { import: () => {}, unwrap: (value) => value };
  const script = hideAppsScript(sessionAllowedApps(['discord']));
  const hidden = JSON.parse(new Function('$', 'ObjC', `return ${script}`)($, ObjC));
  assert.deepEqual(hidden, ['Terminal']);
  assert.deepEqual(apps.filter((a) => a.hidden).map((a) => a.bundle), ['Terminal.app', 'Notes.app']);
});

test('unhideAppsScript unhides only the named apps that are still hidden', () => {
  const app = (bundle, hidden) => ({
    bundle,
    hidden,
    bundleURL: { lastPathComponent: bundle },
    get unhide() {
      this.hidden = false;
      return true;
    },
  });
  const apps = [app('Terminal.app', true), app('Notes.app', true), app('Mail.app', false)];
  const $ = { NSWorkspace: { sharedWorkspace: { runningApplications: { count: apps.length, objectAtIndex: (i) => apps[i] } } } };
  const ObjC = { import: () => {}, unwrap: (value) => value };
  new Function('$', 'ObjC', `return ${unhideAppsScript(['terminal', 'Mail'])}`)($, ObjC);
  assert.deepEqual(apps.map((a) => a.hidden), [false, true, false]);
});


test('session log keeps today, trims early ends and sums minutes used', () => {
  const at = (day, hour, minute = 0) => new Date(2026, 9, day, hour, minute).getTime();
  const yesterday = logSession([], at(24, 21), at(24, 21, 25));
  const log = logSession(yesterday, at(25, 10), at(25, 10, 25));
  assert.deepEqual(log, [{ start: at(25, 10), end: at(25, 10, 25) }]);

  const ended = endSessionLog(log, at(25, 10, 10));
  assert.deepEqual(ended, [{ start: at(25, 10), end: at(25, 10, 10) }]);
  assert.deepEqual(endSessionLog(log, at(25, 11)), log);

  const withActive = logSession(ended, at(25, 12), at(25, 12, 25));
  assert.deepEqual(sessionStats(withActive, at(25, 12, 5)), { sessions: 2, minutes: 15 });
  assert.deepEqual(sessionStats(withActive, at(26, 9)), { sessions: 0, minutes: 0 });
  assert.deepEqual(sessionStats([], at(25, 9)), { sessions: 0, minutes: 0 });
});

test('installedApps suggests app names once, without the ones that cannot be blocked', () => {
  const list = (folder) => (folder === '/Applications' ? ['Steam.app', 'Discord.app', 'Focus.app', 'notes.txt'] : ['steam.app', 'Mail.app']);
  assert.deepEqual(installedApps(list), ['Discord', 'Mail', 'Steam']);
});
