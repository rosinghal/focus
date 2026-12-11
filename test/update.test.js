const test = require('node:test');
const assert = require('node:assert/strict');
const { parseVersion, isNewer, newestUpdate } = require('../src/update');

const release = (tag, assets = [], extra = {}) => ({
  tag_name: tag,
  html_url: `https://example.test/${tag}`,
  assets: assets.map((name) => ({ name, browser_download_url: `https://example.test/${tag}/${name}` })),
  ...extra,
});

test('versions compare numerically', () => {
  assert.deepEqual(parseVersion('v1.58.0'), [1, 58, 0]);
  assert.equal(parseVersion('1.2'), null);
  assert.equal(isNewer('1.10.0', '1.9.9'), true);
  assert.equal(isNewer('1.58.0', '1.58.0'), false);
  assert.equal(isNewer('1.57.9', '1.58.0'), false);
  assert.equal(isNewer('junk', '1.0.0'), false);
});

test('the newest release with a DMG for this chip is the update', () => {
  const releases = [
    release('v1.60.1'),
    release('v1.60.0', ['Focus-1.60.0-arm64.dmg', 'Focus-1.60.0-x64.dmg']),
    release('v1.59.0', ['Focus-1.59.0-arm64.dmg']),
    release('v1.61.0', ['Focus-1.61.0-arm64.dmg'], { draft: true }),
  ];
  const update = newestUpdate('1.58.0', releases, 'arm64');
  assert.equal(update.version, '1.60.0');
  assert.equal(update.url, 'https://example.test/v1.60.0/Focus-1.60.0-arm64.dmg');
  assert.equal(newestUpdate('1.58.0', releases, 'x64').version, '1.60.0');
  assert.equal(newestUpdate('1.60.0', releases, 'arm64'), null);
  assert.equal(newestUpdate('1.58.0', 'oops', 'arm64'), null);
});
