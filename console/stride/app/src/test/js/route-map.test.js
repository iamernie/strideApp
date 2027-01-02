/* Fork (ernie/stride), EV14: where the dot goes on the route map
   (stride-route.js), the same cases as RouteShapeTest.kt. Plain Node, no packages:

     node --test console/stride/app/src/test/js/route-map.test.js

   stride-route.js is loaded as the WebView loads it, into a context with no
   `document`; nothing runs until a panel is asked for. Gradle does not run
   this file. */
'use strict';

const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const FILE = path.join(__dirname, '../../main/assets/ui/stride-route.js');
const ctx = {};
ctx.window = ctx;
vm.createContext(ctx);
vm.runInContext(fs.readFileSync(FILE, 'utf8'), ctx, { filename: FILE });
const R = ctx.STRIDE_ROUTE;

// Three points 100 m apart going north, then 50 m going east. 250 m long.
const shape = [[43.0, -79.0, 0], [43.1, -79.0, 100], [43.2, -79.0, 200], [43.2, -78.9, 250]];
const len = 250;
const near = (a, b) => assert.ok(Math.abs(a - b) < 1e-9, a + ' is not ' + b);

test('between two points it is the straight line between them', () => {
  const p = R.positionAt(shape, len, false, false, 125);
  near(p[0], 43.125); near(p[1], -79.0);
  const q = R.positionAt(shape, len, false, false, 230);
  near(q[0], 43.2); near(q[1], -78.94);
});

test('there and back, length plus x is where length minus x was', () => {
  for (const x of [10, 60, 125, 249]) {
    const out = R.positionAt(shape, len, false, true, len - x);
    const home = R.positionAt(shape, len, false, true, len + x);
    near(out[0], home[0]); near(out[1], home[1]);
  }
});

test('a loop starts its lap again, and is never turned round', () => {
  near(R.along(len, true, false, len + 125), 125);
  near(R.along(len, true, true, len + 10), 10);
});

test('beyond the end the dot waits at the end, or at home', () => {
  const end = R.positionAt(shape, len, false, false, len + 40);
  near(end[0], 43.2); near(end[1], -78.9);
  const home = R.positionAt(shape, len, false, true, 2 * len + 40);
  near(home[0], 43.0); near(home[1], -79.0);
  near(R.along(len, false, false, -5), 0);
});

test('heights are read between points', () => {
  near(R.heightAt([[0, 100], [100, 110]], 25), 102.5);
  assert.ok(Number.isNaN(R.heightAt([], 10)));
});
