'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const http = require('node:http');
const os = require('node:os');
const path = require('node:path');
const { createHash } = require('node:crypto');
const { spawn } = require('node:child_process');
const { createLauncher, newestBuild, parseBuild, readEnv } = require('../launcher');
const { pack } = require('../build');

const digestOf = (bytes) => `sha256:${createHash('sha256').update(bytes).digest('hex')}`;
const DIGEST = digestOf('x');

const release = (version, extra = {}, asset = {}) => ({
  tag_name: `v${version}`,
  assets: [{ name: `focus-relay-${version}.json`, browser_download_url: `https://example.test/${version}`, digest: DIGEST, ...asset }],
  ...extra,
});

const buildOf = (index) => JSON.stringify({ files: { 'index.js': Buffer.from(index).toString('base64') } });
const answering = (name) =>
  buildOf(`require('node:http').createServer((q, r) => r.end(JSON.stringify({ ok: true, name: '${name}' }))).listen(process.env.PORT, '127.0.0.1');`);

const listen = (server) => new Promise((resolve) => server.listen(0, '127.0.0.1', () => resolve(server.address().port)));
const freePort = async () => {
  const server = http.createServer();
  const port = await listen(server);
  await new Promise((resolve) => server.close(resolve));
  return port;
};

const setUp = async (t, timings = {}) => {
  const builds = {};
  const downloads = [];
  const github = http.createServer((req, res) => {
    const version = req.url.slice(1);
    if (builds[version]) return downloads.push(version), res.end(builds[version]);
    const url = `http://127.0.0.1:${github.address().port}`;
    return res.end(
      JSON.stringify(Object.entries(builds).map(([v, bytes]) => release(v, {}, { browser_download_url: `${url}/${v}`, digest: digestOf(bytes) }))),
    );
  });
  const releasesUrl = `http://127.0.0.1:${await listen(github)}/releases`;
  const home = fs.mkdtempSync(path.join(os.tmpdir(), 'relay-launcher-'));
  const port = await freePort();
  const make = () => {
    const launcher = createLauncher({
      home,
      releasesUrl,
      env: { PATH: process.env.PATH, PORT: String(port), HOST: '127.0.0.1', LOG_LEVEL: 'silent' },
      log: () => {},
      healthMs: 5000,
      restartMs: 50,
      ...timings,
    });
    t.after(() => launcher.stop());
    return launcher;
  };
  t.after(() => {
    github.close();
    fs.rmSync(home, { recursive: true, force: true });
  });
  const health = async () => (await fetch(`http://127.0.0.1:${port}/healthz`)).json();
  return { builds, downloads, home, make, health };
};

test('the newest published build with a checksum is chosen', () => {
  const releases = [
    release('1.9.0'),
    release('1.10.0'),
    release('1.11.0', { draft: true }),
    release('1.12.0', {}, { digest: null }),
    release('1.13.0', { assets: [] }),
    { tag_name: 'nightly', assets: [] },
  ];
  assert.equal(newestBuild(releases).version, '1.10.0');
  assert.equal(newestBuild({ message: 'rate limited' }), null);
});

test('a build that was altered or writes outside its folder is refused', () => {
  const bytes = Buffer.from(buildOf('1'));
  assert.deepEqual(Object.keys(parseBuild(bytes, digestOf(bytes))), ['index.js']);
  assert.throws(() => parseBuild(bytes, DIGEST), /checksum/);
  for (const name of ['../evil.js', '/etc/evil', 'lib/../../evil.js', 'lib//x']) {
    const bad = Buffer.from(JSON.stringify({ files: { 'index.js': '', [name]: '' } }));
    assert.throws(() => parseBuild(bad, digestOf(bad)), /not a relay build/, name);
  }
});

test('settings are read from an env file', (t) => {
  const file = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'relay-env-')), '.env');
  t.after(() => fs.rmSync(path.dirname(file), { recursive: true }));
  fs.writeFileSync(file, '# note\nPORT=4000\nexport DATA_DIR="/srv/my data"\nTOKEN=a=b==\n');
  assert.deepEqual(readEnv(file), { PORT: '4000', DATA_DIR: '/srv/my data', TOKEN: 'a=b==' });
  assert.deepEqual(readEnv(`${file}.missing`), {});
});

test('the real relay installs and keeps its data in the home folder', async (t) => {
  const { builds, home, make, health } = await setUp(t);
  builds['1.0.0'] = pack();
  const launcher = make();
  await launcher.run();
  assert.equal(launcher.version(), '1.0.0');
  assert.equal((await health()).provisioned, false);
  await launcher.stop();
  assert.ok(fs.existsSync(path.join(home, 'data', 'tokens.json')));
});

test('an update replaces the relay, and an unchanged build does not restart it', async (t) => {
  const { builds, downloads, home, make, health } = await setUp(t);
  builds['1.0.0'] = answering('one');
  const launcher = make();
  await launcher.run();
  assert.equal((await health()).name, 'one');

  builds['1.0.1'] = builds['1.0.0'];
  await launcher.update();
  assert.deepEqual(downloads, ['1.0.0']);

  builds['1.1.0'] = answering('two');
  await launcher.update();
  assert.equal((await health()).name, 'two');
  assert.deepEqual(fs.readdirSync(path.join(home, 'versions')).sort(), ['1.0.0', '1.1.0']);

  await launcher.stop();
  const again = make();
  await again.run();
  assert.equal(again.version(), '1.1.0');
  assert.equal(downloads.length, 2);
});

test('a broken update goes back to the previous relay and is not tried again', async (t) => {
  const { builds, downloads, make, health } = await setUp(t);
  builds['1.0.0'] = answering('one');
  const launcher = make();
  await launcher.run();
  builds['1.1.0'] = buildOf('process.exit(1)');
  await launcher.update();
  assert.equal(launcher.version(), '1.0.0');
  await launcher.update();
  assert.equal(downloads.filter((version) => version === '1.1.0').length, 1);
  for (let i = 0; i < 40 && !(await health().catch(() => null)); i += 1) await new Promise((resolve) => setTimeout(resolve, 50));
  assert.equal((await health()).name, 'one');

  builds['1.1.1'] = answering('fixed');
  await launcher.update();
  assert.equal((await health()).name, 'fixed');
});

test('a first install that cannot start is tried again', async (t) => {
  const { builds, home, make, health } = await setUp(t, { healthMs: 2000 });
  const blocker = path.join(home, 'blocked');
  fs.writeFileSync(blocker, '');
  const index = Buffer.from(JSON.parse(answering('one')).files['index.js'], 'base64');
  builds['1.0.0'] = buildOf(`if (require('node:fs').existsSync(${JSON.stringify(blocker)})) process.exit(1);\n${index}`);
  const launcher = make();
  await launcher.run();
  assert.equal(launcher.version(), undefined);

  fs.rmSync(blocker);
  await launcher.update();
  assert.equal((await health()).name, 'one');
});

test('run as a program, it keeps everything in RELAY_HOME', async (t) => {
  const { home } = await setUp(t);
  const version = path.join(home, 'versions', '1.0.0');
  fs.mkdirSync(version, { recursive: true });
  fs.writeFileSync(path.join(version, 'index.js'), "require('node:fs').writeFileSync(process.env.DATA_DIR + '.seen', '');");
  fs.writeFileSync(path.join(home, 'relay.json'), JSON.stringify({ version: '1.0.0' }));
  const running = spawn(process.execPath, [path.join(__dirname, '..', 'launcher.js')], { env: { ...process.env, RELAY_HOME: home }, stdio: 'ignore' });
  t.after(() => running.kill('SIGKILL'));
  for (let i = 0; i < 100 && !fs.existsSync(path.join(home, 'data.seen')); i += 1) await new Promise((resolve) => setTimeout(resolve, 50));
  assert.ok(fs.existsSync(path.join(home, 'data.seen')));
});
