const test = require('node:test');
const assert = require('node:assert/strict');
const { latestVersion } = require('../src/whatsapp');

test('latestVersion returns the fetched version', async () => {
  assert.deepEqual(await latestVersion(async () => ({ version: [2, 3000, 1] })), [2, 3000, 1]);
});

test('latestVersion is undefined when the fetch fails', async () => {
  assert.equal(await latestVersion(async () => { throw new Error('offline'); }), undefined);
});

test('latestVersion is undefined for a malformed version', async () => {
  assert.equal(await latestVersion(async () => ({ version: 'x' })), undefined);
  assert.equal(await latestVersion(async () => ({})), undefined);
});
