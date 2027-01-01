/* Fork (ernie/stride), EV8: STRIDE.quickPresets, the SPEED / INCLINE quick pick
   (stride-core.js §6e). Plain Node, no packages:

     node --test console/stride/app/src/test/js/quick-presets.test.js

   stride-core.js is loaded as the WebView loads it, into a context whose
   `window` is the context itself and which has no `document`, so none of the
   page wiring runs. Gradle does not run this file. */
'use strict';

const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const CORE = path.join(__dirname, '../../main/assets/ui/stride-core.js');
const ctx = {};
ctx.window = ctx;
vm.createContext(ctx);
vm.runInContext(fs.readFileSync(CORE, 'utf8'), ctx, { filename: CORE });
const presets = ctx.STRIDE.quickPresets;

const KM_PER_MI = 1.609344;
const BOARDS = [
  { minKph: 0, maxKph: 19, minGrade: -3, maxGrade: 12 },    // the core's defaults
  { minKph: 0.8, maxKph: 19.3, minGrade: -3, maxGrade: 15 },
  { minKph: 1.6, maxKph: 16, minGrade: 0, maxGrade: 10 },
  { minKph: 0.5, maxKph: 22, minGrade: -6, maxGrade: 40 }
];

function checkSpeed(lim, miles) {
  const list = Array.from(presets('speed', lim, miles));
  const k = miles ? 1 / KM_PER_MI : 1;
  assert.strictEqual(list.length, 8, JSON.stringify(list));
  list.forEach(function (v, i) {
    assert.ok(Number.isInteger(v), 'whole: ' + v);
    assert.ok(v >= lim.minKph * k - 1e-9, v + ' under the board minimum');
    assert.ok(v <= lim.maxKph * k + 1e-9, v + ' over the board maximum');
    if (i) assert.ok(v > list[i - 1], 'rising: ' + JSON.stringify(list));
  });
  return list;
}

test('speed presets: eight whole km/h within the board', function () {
  BOARDS.forEach(function (lim) { checkSpeed(lim, false); });
});

test('speed presets: eight whole mph within the board', function () {
  BOARDS.forEach(function (lim) { checkSpeed(lim, true); });
});

test('speed presets on the default board', function () {
  assert.deepStrictEqual(checkSpeed(BOARDS[0], false), [2, 3, 4, 6, 9, 12, 15, 19]);
  assert.deepStrictEqual(checkSpeed(BOARDS[0], true), [1, 2, 3, 4, 5, 7, 9, 11]);
});

test('a speed range with fewer than eight whole numbers shows them all', function () {
  assert.deepStrictEqual(Array.from(presets('speed', { minKph: 2, maxKph: 6 }, false)), [2, 3, 4, 5, 6]);
});

test('incline presets stay whole percent on the default board, 0 included', function () {
  assert.deepStrictEqual(Array.from(presets('incline', BOARDS[0], false)), [-3, 0, 2, 4, 6, 8, 10, 12]);
});
