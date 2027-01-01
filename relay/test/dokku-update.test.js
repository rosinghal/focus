'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');

const WANTED = 'a'.repeat(64);
const OLD = { version: '1.0.0', digest: `sha256:${'b'.repeat(64)}` };

const run = (t, { state = OLD, afterRestart = state, command = WANTED }) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'focus-dokku-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const file = (name) => path.join(dir, name);
  fs.writeFileSync(file('relay.json'), JSON.stringify(state, null, 2));
  fs.writeFileSync(file('next.json'), JSON.stringify(afterRestart, null, 2));
  fs.writeFileSync(file('dokku'), `#!/bin/sh\necho "\${SSH_ORIGINAL_COMMAND:-$*}" >> "${file('calls')}"\ncp "${file('next.json')}" "${file('relay.json')}"\n`, { mode: 0o755 });
  const { status } = spawnSync('sh', [path.join(__dirname, '..', 'dokku-update.sh'), 'otp-codes'], {
    env: { PATH: `${dir}:${process.env.PATH}`, SSH_ORIGINAL_COMMAND: command, RELAY_STATE: file('relay.json'), RELAY_TRIES: afterRestart === state ? '0' : '1' },
  });
  const calls = fs.existsSync(file('calls')) ? fs.readFileSync(file('calls'), 'utf8').trim().split('\n') : [];
  return { status, calls };
};

test('a new build restarts the relay once', (t) => {
  const afterRestart = { version: '1.1.0', digest: `sha256:${WANTED}` };
  assert.deepEqual(run(t, { afterRestart }), { status: 0, calls: ['ps:restart otp-codes'] });
});

test('a build that already runs restarts nothing', (t) => {
  assert.deepEqual(run(t, { state: { version: '1.1.0', digest: `sha256:${WANTED}` } }), { status: 0, calls: [] });
});

test('a build that fails to start or never arrives is reported', (t) => {
  assert.deepEqual(run(t, { afterRestart: { ...OLD, failed: `sha256:${WANTED}` } }), { status: 1, calls: ['ps:restart otp-codes'] });
  assert.equal(run(t, {}).status, 1);
});

test('the key runs nothing but an update', (t) => {
  for (const command of ['', 'reboot', `${WANTED}; reboot`, `${WANTED}\nreboot`, '.'.repeat(64)]) {
    assert.deepEqual(run(t, { command }), { status: 2, calls: [] });
  }
});
