const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const source = fs.readFileSync(path.join(__dirname, '../src/renderer/format.js'), 'utf8');
const { duration, durationMs, clock, countdown, plural } = vm.runInNewContext(`${source};({ duration, durationMs, clock, countdown, plural })`);

test('lengths and times have one format', () => {
  assert.deepEqual([0, 25, 60, 65, 186].map(duration), ['0 min', '25 min', '1 h 00 min', '1 h 05 min', '3 h 06 min']);
  assert.equal(durationMs(25 * 60000 + 20000), '25 min');
  assert.equal(clock(new Date(2026, 0, 1, 8, 5).getTime()), '08:05');
  assert.deepEqual([0, 61000, 3661000].map(countdown), ['0:00', '1:01', '1:01:01']);
  assert.deepEqual([plural(1, 'night'), plural(0, 'night')], ['1 night', '0 nights']);
});
