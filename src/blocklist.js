const SCRIPTABLE_BROWSERS = [
  'Safari',
  'Safari Technology Preview',
  'Google Chrome',
  'Google Chrome Canary',
  'Brave Browser',
  'Microsoft Edge',
  'Arc',
  'Vivaldi',
  'Chromium',
];

const SESSION_MS = 25 * 60 * 1000;
const ENTERTAINMENT_ID = 'entertainment';
const MAX_MODES = 8;
const MODE_NAME_MAX = 24;
// The same lengths as SESSION_PRESET_MINUTES on Android.
const SESSION_CHOICES_MIN = [15, 25, 45, 60, 90];

const PROTECTED_APPS = ['focus', 'electron', 'finder', 'dock', 'loginwindow', 'systemuiserver', 'system settings'];

const DOMAIN = /^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$/;

const normalizeSite = (input) => {
  const host = String(input)
    .trim()
    .toLowerCase()
    .replace(/^[a-z][a-z0-9+.-]*:\/\//, '')
    .split(/[/?#:]/)[0]
    .replace(/^(\*\.|www\.)/, '');
  return DOMAIN.test(host) ? host : null;
};

const normalizeApp = (input) =>
  String(input)
    .trim()
    .split('/')
    .filter(Boolean)
    .pop()
    ?.replace(/\.app$/i, '')
    .trim() ?? '';

const unique = (values, key = (value) => value) =>
  values.filter((value, index) => values.findIndex((other) => key(other) === key(value)) === index);

const nonEmpty = (list = []) => list.map((entry) => String(entry).trim()).filter(Boolean);

const parseBlocklist = ({ blockedSites, blockedApps }) => {
  const errors = [];
  const sites = nonEmpty(blockedSites).map((entry) => {
    const site = normalizeSite(entry);
    if (!site) errors.push(`"${entry}" is not a website address.`);
    return site;
  });
  const apps = nonEmpty(blockedApps).map(normalizeApp).filter(Boolean);
  apps
    .filter((name) => PROTECTED_APPS.includes(name.toLowerCase()))
    .forEach((name) => errors.push(`${name} can't be blocked.`));
  return {
    errors,
    blockedSites: unique(sites.filter(Boolean)),
    blockedApps: unique(apps, (name) => name.toLowerCase()),
  };
};

const APP_FOLDERS = ['/Applications', '/System/Applications', `${process.env.HOME}/Applications`];

// Names to suggest while adding an app; `list` returns a folder's file names.
const installedApps = (list) =>
  unique(APP_FOLDERS.flatMap(list).filter((file) => /\.app$/i.test(file)).map(normalizeApp), (name) => name.toLowerCase())
    .filter((name) => !PROTECTED_APPS.includes(name.toLowerCase()))
    .sort((a, b) => a.localeCompare(b));

const slug = (name) => name.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');

// Custom modes. 'allow': its sites and apps are held back until you start it, and only they open while it runs.
// 'block': they open normally and are blocked while it runs. Entertainment is the built-in allow mode.
const parseModes = (rawModes = []) => {
  const errors = [];
  const modes = [];
  if (rawModes.length > MAX_MODES) errors.push(`At most ${MAX_MODES} modes.`);
  for (const raw of rawModes.slice(0, MAX_MODES)) {
    const name = String(raw?.name ?? '').trim().replace(/\s+/g, ' ');
    const id = slug(name);
    if (!name || !id) {
      errors.push('Every mode needs a name.');
      continue;
    }
    if (!/^[\p{L}\p{N} _-]+$/u.test(name)) {
      errors.push(`${name}: use only letters, numbers, spaces, - and _ in a name.`);
      continue;
    }
    if (name.length > MODE_NAME_MAX) errors.push(`${name}: the name can have at most ${MODE_NAME_MAX} characters.`);
    if (id === ENTERTAINMENT_ID || id === 'sleep' || modes.some((mode) => mode.id === id)) {
      errors.push(`${name}: that name is already taken.`);
      continue;
    }
    const kind = raw.kind === 'block' ? 'block' : 'allow';
    const parsed = parseBlocklist({ blockedSites: raw.sites, blockedApps: raw.apps });
    parsed.errors.forEach((error) => errors.push(`${name}: ${error}`));
    modes.push({ id, name, kind, sites: parsed.blockedSites, apps: parsed.blockedApps });
  }
  return { errors, modes };
};

const entertainmentMode = (config) => ({
  id: ENTERTAINMENT_ID,
  name: 'Entertainment',
  kind: 'allow',
  sites: config.blockedSites,
  apps: config.blockedApps,
});

const allModes = (config) => [entertainmentMode(config), ...(config.modes ?? [])];

const findMode = (config, id) => allModes(config).find((mode) => mode.id === id) ?? null;

// Sites and apps of allow modes are blocked at all times; running one lifts them.
const heldBack = (config) => {
  const allow = allModes(config).filter((mode) => mode.kind === 'allow');
  return {
    sites: unique(allow.flatMap((mode) => mode.sites)),
    apps: unique(allow.flatMap((mode) => mode.apps), (name) => name.toLowerCase()),
  };
};

// The mode that offers a session when this site or app is hit.
const offeringMode = (config, type, name) =>
  allModes(config).find(
    (mode) =>
      mode.kind === 'allow' &&
      (type === 'site'
        ? mode.sites.some((site) => name === site || name.endsWith('.' + site))
        : mode.apps.some((app) => app.toLowerCase() === name.toLowerCase())),
  ) ?? null;

// What is blocked right now: everything held back, plus the running block mode's own sites and apps.
const enforcedBlocks = (config, running) => {
  const held = heldBack(config);
  const block = running?.kind === 'block' ? running : { sites: [], apps: [] };
  return {
    sites: unique([...held.sites, ...block.sites]),
    apps: unique([...held.apps, ...block.apps], (name) => name.toLowerCase()),
  };
};

// The sentence on a blocked page: how to get to the site.
const blockedHints = (config, running, sites) => {
  const hints = {};
  for (const site of sites) {
    if (running?.kind === 'block' && running.sites.includes(site)) hints[site] = `${running.name} blocks it until it ends.`;
    else if (running) hints[site] = `${running.name} is running. This opens again when it ends.`;
    else {
      const mode = offeringMode(config, 'site', site);
      hints[site] = `Start ${mode ? mode.name : 'a mode'} in the Focus window.`;
    }
  }
  return hints;
};

// Kept self-contained: it is also serialised into the browser automation script.
// Google sign-in hops through YouTube (accounts.youtube.com, youtube.com/signin) to set its cookies.
function isSignInUrl(url) {
  return /^https?:\/\/(?:[^@/?#]*@)?(?:accounts\.[^/?#]*|[^/?#]+\/signin(?:[/?#]|$))/i.test(url || '');
}

// Kept self-contained (apart from isSignInUrl): it is also serialised into the browser automation script.
function blockedSite(url, sites) {
  const match = /^https?:\/\/(?:[^@/?#]*@)?([^/:?#]+)/i.exec(url || '');
  if (!match || isSignInUrl(url)) return null;
  const host = match[1].toLowerCase().replace(/\.$/, '');
  return sites.find((site) => host === site || host.endsWith('.' + site)) ?? null;
}

const PAGE_STYLE = [
  'html,body{height:100%;margin:0}',
  ':root{color-scheme:light dark}',
  // The plain colours are for browsers without light-dark().
  'body{display:flex;align-items:center;justify-content:center;background:#0b0f19;color:#e5e7eb;',
  'background:light-dark(#f4f5fa,#0b0f19);color:light-dark(#111827,#e5e7eb);',
  'font:16px -apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif;text-align:center;padding:0 24px}',
  'h1{font-size:26px;font-weight:600;margin:0 0 8px}',
  'p{color:#9ca3af;color:light-dark(#5f6675,#9ca3af);margin:0 0 8px}a{color:#a5b4fc;color:light-dark(#4f46e5,#a5b4fc)}',
].join('');

// Kept self-contained: it is also serialised into the browser automation script.
// Sites are validated domains, so only the URL needs escaping.
function blockedPageUrl(site, url, style, hint) {
  const escape = (text) => String(text).replace(/[&"<>]/g, (char) => '&#' + char.charCodeAt(0) + ';');
  const href = escape(url);
  return (
    'data:text/html;charset=utf-8,' +
    encodeURIComponent(
      `<!doctype html><title>Blocked: ${site}</title><style>${style}</style>` +
        `<main><h1>${site} is blocked</h1>` +
        `<p>${escape(hint)} Then <a href="${href}">go back to ${site}</a>.</p></main>`,
    )
  );
}

// Kept self-contained: it is also serialised into the browser automation script.
// The original URL rides along in a comment so the tab can be restored once the session ends.
function sessionPageUrl(title, text, style, url) {
  return (
    'data:text/html;charset=utf-8,' +
    encodeURIComponent(
      `<!doctype html><!--focus-return:${encodeURIComponent(url)}--><title>${title}</title><style>${style}</style>` +
        `<main><h1>${title}</h1><p>${text}</p>` +
        `<p>This page comes back when it ends.</p></main>`,
    )
  );
}

// Kept self-contained: it is also serialised into the browser automation script.
function sessionReturnUrl(url) {
  if (!/^data:text\/html/i.test(url || '')) return null;
  try {
    const match = /<!--focus-return:([^>]*)-->/.exec(decodeURIComponent(url.slice(url.indexOf(',') + 1)));
    return match ? decodeURIComponent(match[1]) : null;
  } catch (e) {
    return null;
  }
}

const isSessionActive = (now, sessionUntil) => sessionUntil > now;

const sameDay = (a, b) => new Date(a).toDateString() === new Date(b).toDateString();

const logSession = (log, start, end) => [...log.filter((entry) => sameDay(entry.start, start)), { start, end }];

const endSessionLog = (log, now) =>
  log.map((entry, i) => (i === log.length - 1 ? { ...entry, end: Math.min(entry.end, now) } : entry));

const sessionStats = (log, now) => {
  const today = log.filter((entry) => sameDay(entry.start, now));
  const usedMs = today.reduce((sum, entry) => sum + Math.max(0, Math.min(entry.end, now) - entry.start), 0);
  return { sessions: today.length, minutes: Math.round(usedMs / 60000) };
};

const runningApps = (psOutput) =>
  psOutput
    .split('\n')
    .map((line) => /^\s*(\d+)\s+(.*\/([^/]+)\.app\/Contents\/MacOS\/[^/]+)$/.exec(line))
    .filter(Boolean)
    .map(([, pid, path, name]) => ({ pid: Number(pid), path, name }));

const blockedProcesses = (processes, apps) => {
  const names = apps.map((name) => name.toLowerCase());
  return processes.filter((proc) => names.includes(proc.name.toLowerCase()));
};

const runningBrowsers = (processes) =>
  SCRIPTABLE_BROWSERS.filter((browser) => processes.some((proc) => proc.name === browser));

const appBundlePath = (procPath) => procPath.replace(/(\.app)\/Contents\/MacOS\/[^/]+$/, '$1');

const sessionAllowedApps = (blockedApps) => [...blockedApps, ...SCRIPTABLE_BROWSERS, 'Focus', 'Electron'];

// A block mode runs without a session page: its sites and apps are simply blocked while it lasts.
const sessionRules = (mode, durationMs = SESSION_MS) =>
  mode.kind === 'block'
    ? { durationMs, sites: mode.sites, apps: mode.apps, page: null }
    : {
        durationMs,
        sites: mode.sites,
        apps: sessionAllowedApps(mode.apps),
        page: {
          title: `${mode.name} is running`,
          text: `Only its sites and apps are open until it ends.`,
        },
      };

// Without a session page, blocked tabs go to the blocked page, tabs left on a session page go back to their URL, and
// the script returns the sites it hit. With one, it does the reverse: every web page outside `sites` goes to the
// session page.
const enforceTabsScript = (browser, sites, sessionPage = null, hints = {}) => `(() => {
  const isSignInUrl = ${isSignInUrl.toString()};
  const blockedSite = ${blockedSite.toString()};
  const blockedPageUrl = ${blockedPageUrl.toString()};
  const sessionPageUrl = ${sessionPageUrl.toString()};
  const sessionReturnUrl = ${sessionReturnUrl.toString()};
  const sites = ${JSON.stringify(sites)};
  const hints = ${JSON.stringify(hints)};
  const style = ${JSON.stringify(PAGE_STYLE)};
  const sessionPage = ${JSON.stringify(sessionPage)};
  const windows = Application(${JSON.stringify(browser)}).windows;
  const hits = [];
  for (let w = 0; w < windows.length; w++) {
    let urls;
    try { urls = windows[w].tabs.url(); } catch (e) { continue; }
    urls.forEach((url, t) => {
      const target = sessionPage ? url : sessionReturnUrl(url) || url;
      const site = blockedSite(target, sites);
      const page = sessionPage
        ? (!site && /^https?:/i.test(url || '') && !isSignInUrl(url) ? sessionPageUrl(sessionPage.title, sessionPage.text, style, url) : null)
        : site ? blockedPageUrl(site, target, style, hints[site] || '') : target !== url && target;
      if (!page) return;
      windows[w].tabs[t].url = page;
      if (site) hits.push(site);
    });
  }
  return JSON.stringify(hits);
})()`;

// NSRunningApplication.hide needs no Accessibility permission, unlike System Events.
const hideAppsScript = (allowedApps) => `(() => {
  ObjC.import('AppKit');
  const allowed = ${JSON.stringify(allowedApps.map((name) => name.toLowerCase()))};
  const apps = $.NSWorkspace.sharedWorkspace.runningApplications;
  const hidden = [];
  for (let i = 0; i < apps.count; i++) {
    const app = apps.objectAtIndex(i);
    if (Number(app.activationPolicy) !== 0 || app.hidden) continue;
    const bundle = ObjC.unwrap(app.bundleURL.lastPathComponent) || '';
    const name = bundle.replace(/\.app$/i, '');
    if (!name || allowed.includes(name.toLowerCase())) continue;
    app.hide;
    hidden.push(name);
  }
  return JSON.stringify(hidden);
})()`;

const unhideAppsScript = (names) => `(() => {
  ObjC.import('AppKit');
  const names = ${JSON.stringify(names.map((name) => name.toLowerCase()))};
  const apps = $.NSWorkspace.sharedWorkspace.runningApplications;
  for (let i = 0; i < apps.count; i++) {
    const app = apps.objectAtIndex(i);
    const name = (ObjC.unwrap(app.bundleURL.lastPathComponent) || '').replace(/\\.app$/i, '');
    if (app.hidden && names.includes(name.toLowerCase())) app.unhide;
  }
})()`;

const parseScriptList = (stdout) => {
  try {
    const list = JSON.parse(stdout);
    return Array.isArray(list) ? list : [];
  } catch {
    return [];
  }
};

module.exports = {
  installedApps,
  SCRIPTABLE_BROWSERS,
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
  ENTERTAINMENT_ID,
  MAX_MODES,
  SESSION_CHOICES_MIN,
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
};
