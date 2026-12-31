'use strict';

/**
 * Runs the Focus relay and keeps it up to date. One file with no dependencies: put it in a folder on any server with
 * Node 20 or newer and run it. It downloads the relay from Focus's releases, so it needs no login to the server.
 * Everything it writes goes next to it, or in RELAY_HOME when that is set.
 */

const fs = require('node:fs');
const path = require('node:path');
const { createHash } = require('node:crypto');
const { spawn } = require('node:child_process');

const RELEASES_URL = 'https://api.github.com/repos/rosinghal/focus/releases?per_page=30';
const DEFAULTS = { checkMs: 6 * 60 * 60 * 1000, retryMs: 60 * 1000, healthMs: 30 * 1000, restartMs: 2000, stopMs: 8000 };
const REQUEST_TIMEOUT_MS = 60 * 1000;

const pause = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

const parseVersion = (text) => {
  const match = /^v?(\d+)\.(\d+)\.(\d+)$/.exec(String(text ?? ''));
  return match ? match.slice(1).map(Number) : null;
};

const compareVersions = (a, b) => {
  const [x, y] = [parseVersion(a), parseVersion(b)];
  const i = x.findIndex((part, index) => part !== y[index]);
  return i === -1 ? 0 : x[i] - y[i];
};

// GitHub computes the digest when the build is uploaded, so a build without one is never installed.
const newestBuild = (releases) =>
  (Array.isArray(releases) ? releases : [])
    .filter((release) => !release.draft && parseVersion(release.tag_name))
    .map((release) => {
      const version = release.tag_name.replace(/^v/, '');
      const asset = (release.assets ?? []).find(({ name }) => name === `focus-relay-${version}.json`);
      return { version, url: asset?.browser_download_url, digest: asset?.digest };
    })
    .filter(({ url, digest }) => url && /^sha256:[0-9a-f]{64}$/.test(digest ?? ''))
    .sort((a, b) => compareVersions(b.version, a.version))[0] ?? null;

const parseBuild = (bytes, digest) => {
  if (`sha256:${createHash('sha256').update(bytes).digest('hex')}` !== digest) throw new Error('download does not match its checksum');
  const { files } = JSON.parse(bytes.toString('utf8'));
  const names = Object.keys(files ?? {});
  const safe = (name) => /^[\w-][\w.-]*(\/[\w-][\w.-]*)*$/.test(name);
  if (!names.includes('index.js') || !names.every(safe)) throw new Error('not a relay build');
  return files;
};

// Hosting panels often write settings to a file next to the app, and the relay itself runs from a folder that changes.
const readEnv = (file) => {
  if (!fs.existsSync(file)) return {};
  const pairs = fs
    .readFileSync(file, 'utf8')
    .split('\n')
    .map((line) => /^\s*(?:export\s+)?([A-Za-z_]\w*)\s*=\s*(.*?)\s*$/.exec(line))
    .filter(Boolean)
    .map(([, key, value]) => [key, value.replace(/^(["'])(.*)\1$/, '$2')]);
  return Object.fromEntries(pairs);
};

const writeJson = (file, data) => {
  fs.writeFileSync(`${file}.tmp`, JSON.stringify(data, null, 2));
  fs.renameSync(`${file}.tmp`, file);
};

const createLauncher = ({ home, env = process.env, releasesUrl = RELEASES_URL, log = console.log, ...timings }) => {
  const { checkMs, retryMs, healthMs, restartMs, stopMs } = { ...DEFAULTS, ...timings };
  const versionsDir = path.join(home, 'versions');
  const stateFile = path.join(home, 'relay.json');
  const folder = (version) => path.join(versionsDir, version);
  const settings = {
    DATA_DIR: path.join(home, 'data'),
    ...readEnv(path.join(home, '.env')),
    ...readEnv(path.join(home, '.env.local')),
    ...env,
  };
  const host = !settings.HOST || settings.HOST === '0.0.0.0' ? '127.0.0.1' : settings.HOST;
  const healthUrl = `http://${host.includes(':') ? `[${host}]` : host}:${settings.PORT || 3000}/healthz`;

  let state = fs.existsSync(stateFile) ? JSON.parse(fs.readFileSync(stateFile, 'utf8')) : {};
  let child = null;
  let stopping = false;
  let timer = null;

  const save = (changes) => {
    state = { ...state, ...changes };
    writeJson(stateFile, state);
  };

  const start = (version) => {
    const started = spawn(process.execPath, ['index.js'], { cwd: folder(version), env: settings, stdio: 'inherit' });
    started.closed = new Promise((resolve) => started.once('close', resolve));
    child = started;
    started.closed.then(async () => {
      if (child !== started || stopping) return;
      log(`Relay ${version} stopped, starting it again`);
      await pause(restartMs);
      if (child === started && !stopping) start(version);
    });
    return started;
  };

  const stopChild = async () => {
    const running = child;
    child = null;
    if (!running) return;
    running.kill('SIGTERM');
    const force = setTimeout(() => running.kill('SIGKILL'), stopMs);
    await running.closed;
    clearTimeout(force);
  };

  const isHealthy = async (started) => {
    const deadline = Date.now() + healthMs;
    // Checked against this process too, so another program answering on the port doesn't count.
    while (Date.now() < deadline && started.exitCode === null && started.signalCode === null) {
      const ok = await fetch(healthUrl, { signal: AbortSignal.timeout(2000) })
        .then(async (response) => response.ok && (await response.json()).ok === true)
        .catch(() => false);
      if (ok) return started.exitCode === null && started.signalCode === null;
      await pause(250);
    }
    return false;
  };

  const install = async ({ version, url, digest }) => {
    const response = await fetch(url, { signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS) });
    if (!response.ok) throw new Error(`download failed (${response.status})`);
    const files = parseBuild(Buffer.from(await response.arrayBuffer()), digest);
    const partial = `${folder(version)}.partial`;
    fs.rmSync(partial, { recursive: true, force: true });
    for (const [name, content] of Object.entries(files)) {
      fs.mkdirSync(path.dirname(path.join(partial, name)), { recursive: true });
      fs.writeFileSync(path.join(partial, name), Buffer.from(content, 'base64'));
    }
    fs.rmSync(folder(version), { recursive: true, force: true });
    fs.renameSync(partial, folder(version));
  };

  const removeOthers = (keep) => {
    for (const name of fs.readdirSync(versionsDir)) {
      if (!keep.includes(name)) fs.rmSync(path.join(versionsDir, name), { recursive: true, force: true });
    }
  };

  const switchTo = async ({ version, digest }) => {
    const previous = state.version;
    await stopChild();
    if (stopping) return;
    if (await isHealthy(start(version))) {
      save({ version, digest });
      removeOthers([version, previous]);
      log(`Relay ${version} is running`);
      return;
    }
    if (stopping) return;
    await stopChild();
    if (previous) {
      save({ failed: digest });
      start(previous);
    }
    log(`Relay ${version} did not start properly, ${previous ? `back on ${previous}` : 'trying again shortly'}`);
  };

  const update = async () => {
    const response = await fetch(releasesUrl, {
      headers: { Accept: 'application/vnd.github+json', 'User-Agent': 'focus-relay' },
      signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
    });
    if (!response.ok) throw new Error(`GitHub answered ${response.status}`);
    const build = newestBuild(await response.json());
    // Every Focus release carries the relay, so an unchanged one is recognised by its digest and not restarted.
    if (!build || stopping || [state.digest, state.failed].includes(build.digest)) return;
    if (state.version && compareVersions(build.version, state.version) <= 0) return;
    await install(build);
    await switchTo(build);
  };

  const check = async () => {
    await update().catch((error) => log(`Could not update the relay: ${error.message}`));
    if (!stopping) timer = setTimeout(check, state.version ? checkMs : retryMs);
  };

  return {
    run: () => {
      fs.mkdirSync(versionsDir, { recursive: true });
      if (state.version && fs.existsSync(folder(state.version))) start(state.version);
      else state = {};
      return check();
    },
    update,
    stop: async () => {
      stopping = true;
      clearTimeout(timer);
      await stopChild();
    },
    version: () => state.version,
  };
};

if (require.main === module) {
  const launcher = createLauncher({ home: process.env.RELAY_HOME || __dirname });
  const quit = () => launcher.stop().then(() => process.exit(0));
  process.on('SIGTERM', quit);
  process.on('SIGINT', quit);
  launcher.run();
}

module.exports = { createLauncher, newestBuild, parseBuild, readEnv };
