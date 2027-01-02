/* ===========================================================================
   STRIDE · THE ROUTE MAP  (Fork (ernie/stride), EV14)
   ---------------------------------------------------------------------------
   Owner: "I just really like the map for routes", and: "I want that map in
   the middle of the screen using the theme. Not a big full screen image on
   its own."

   So this draws one panel, in whatever box a page gives it: the route's
   header, a map of the road with the route in orange, a dot where you are,
   and the route's own heights as a strip along the bottom. stride-core.js
   section 6i decides when it shows and feeds it; each page's CSS gives the
   box its place and its colours. Nothing here knows which theme it is in.

   Two views. OVERVIEW is the whole route, fitted with room round it, for
   the start screen and until the walk is under way. FOLLOW is zoom 15 on the
   dot, and the map only moves when the dot nears its edge, so it glides
   along in steps instead of jittering at five frames a second.

   WHERE THE DOT GOES. The page is told metres along the walk (plan.elapsed,
   the same number that moves the hills). The shape is the GPX one way, with
   metres along it, so the walk's metres become the shape's by one rule of
   three: one way, as they are; there and back, out to the end and then the
   same road home (at length + x the dot is where it was at length - x); a
   loop, round again (metres modulo the lap). Then a halving search for the
   two points either side and a straight line between them. RouteShape.kt has
   the same rule with tests; change both or neither.

   Leaflet 1.9.4 is vendored under vendor/leaflet, unmodified, and loaded the
   first time a map is wanted, so the pages that never show one never pay for
   it. Every way of moving the map by hand is off: it is a picture that keeps
   up with you, not something to drag on a treadmill. The tiles' licence line
   is drawn as a small fixed label, as the tile policy asks.

   The tiles come from Stride.tileBase(), which on the console is a file path
   the app answers from its own cache or the tile server (Tiles.kt).

   The contract, for the page's CSS (made here, inside the page's #routeMap):
     #rmHead (.rm-head)    the header: #rmName (.rm-name) on the left,
                           #rmFigs (.rm-figs) on the right
     #rmMap (.rm-map)      the map
     #rmStrip (.rm-strip)  a canvas: the heights; its CSS height is honoured
     #rmAttr (.rm-attr)    "© OpenStreetMap contributors"
     #rmSays (.rm-says)    a line over the map when there is no map to show
   and these custom properties on #routeMap, read when the strip is drawn:
     --rm-line  the route on the map (default orange)
     --rm-ink   the strip's line and labels
     --rm-fill  the ground under the strip's line
     --rm-done  the ground already walked
     --rm-font  the labels' font

   Chromium 83 on the console: var, function, no arrow functions, no
   template strings.
   =========================================================================== */
(function (global) {
'use strict';

var FOLLOW_ZOOM = 15;
/* The dot may wander this share of the map's width or height from the
   middle before the map catches up with it. */
var EDGE = 0.3;
var ATTRIBUTION = '© OpenStreetMap contributors';

var leafletState = 'none';   // none | loading | ready | failed
var leafletWaiting = [];

/** Leaflet, once, from the vendored copy. `done(ok)`. */
function withLeaflet(done) {
  if (global.L && global.L.map) { leafletState = 'ready'; done(true); return; }
  if (leafletState === 'failed') { done(false); return; }
  leafletWaiting.push(done);
  if (leafletState === 'loading') return;
  leafletState = 'loading';
  var css = document.createElement('link');
  css.rel = 'stylesheet';
  css.href = 'vendor/leaflet/leaflet.css';
  document.head.appendChild(css);
  var js = document.createElement('script');
  js.src = 'vendor/leaflet/leaflet.js';
  js.onload = function () { settle(!!(global.L && global.L.map)); };
  js.onerror = function () { settle(false); };
  document.head.appendChild(js);
}

function settle(ok) {
  leafletState = ok ? 'ready' : 'failed';
  var w = leafletWaiting;
  leafletWaiting = [];
  for (var i = 0; i < w.length; i++) w[i](ok);
}

/* ---- the rule of three, and the point it lands on ------------------------ */

/** Metres along the one-way shape for `d` metres walked. See the header. */
function along(length, loop, back, d) {
  if (!(length > 0) || !(d > 0)) return 0;
  if (loop) return d % length;
  if (!back) return Math.min(d, length);
  if (d <= length) return d;
  return Math.max(0, 2 * length - d);
}

/** The index of the last point at or before `m` metres; shape rows are [lat, lon, m]. */
function below(rows, m, col) {
  var lo = 0, hi = rows.length - 1;
  if (m <= rows[0][col]) return 0;
  if (m >= rows[hi][col]) return hi;
  while (hi - lo > 1) {
    var mid = (lo + hi) >> 1;
    if (rows[mid][col] <= m) lo = mid; else hi = mid;
  }
  return lo;
}

/** [lat, lon] at `m` metres along the shape. */
function pointAt(shape, m) {
  if (!shape || !shape.length) return null;
  var i = below(shape, m, 2), a = shape[i], b = shape[Math.min(i + 1, shape.length - 1)];
  var f = b[2] > a[2] ? Math.max(0, Math.min(1, (m - a[2]) / (b[2] - a[2]))) : 0;
  return [a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f];
}

/** Height at `m` metres along; elevation rows are [m, ele]. NaN without heights. */
function heightAt(ele, m) {
  if (!ele || !ele.length) return NaN;
  var i = below(ele, m, 0), a = ele[i], b = ele[Math.min(i + 1, ele.length - 1)];
  var f = b[0] > a[0] ? Math.max(0, Math.min(1, (m - a[0]) / (b[0] - a[0]))) : 0;
  return a[1] + (b[1] - a[1]) * f;
}

/** `positionAt` as RouteShape.kt has it: the [lat, lon] for `d` metres walked. */
function positionAt(shape, length, loop, back, d) {
  return pointAt(shape, along(length, loop, back, d));
}

/* ---- the panel ----------------------------------------------------------- */

function cssVar(el, name, fallback) {
  var v = '';
  try { v = getComputedStyle(el).getPropertyValue(name); } catch (e) {}
  v = (v || '').trim();
  return v || fallback;
}

/**
 * The panel, built inside `box` (the page's #routeMap). Returns the handle
 * section 6i drives:
 *   route(r)      r = {id, name, shape, elevation, loop, distance_m, back}
 *   view(v)       'overview' or 'follow'
 *   at(d)         d metres into the walk; moves the dot
 *   figures(t)    the header's right-hand line
 *   shown()       call after the box becomes visible, so the map knows its size
 */
function panel(box) {
  box.innerHTML =
    '<div id="rmHead" class="rm-head"><div id="rmName" class="rm-name"></div><div id="rmFigs" class="rm-figs"></div></div>' +
    '<div id="rmMap" class="rm-map"></div>' +
    '<div id="rmSays" class="rm-says"></div>' +
    '<canvas id="rmStrip" class="rm-strip"></canvas>' +
    '<div id="rmAttr" class="rm-attr">' + ATTRIBUTION + '</div>';
  var mapEl = box.querySelector('#rmMap'), strip = box.querySelector('#rmStrip'), says = box.querySelector('#rmSays');
  var p = {
    r: null, mode: 'overview', d: 0, map: null, line: null, start: null, dot: null,
    wantFit: true, lastStripKey: ''
  };

  function say(t) { says.textContent = t || ''; says.style.display = t ? 'block' : 'none'; }

  function length() {
    if (!p.r) return 0;
    return p.r.distance_m * (p.r.back && !p.r.loop ? 2 : 1);
  }

  function build() {
    if (p.map || !p.r) return;
    withLeaflet(function (ok) {
      if (!ok) { say('The map could not be loaded. The strip below still follows you.'); return; }
      if (p.map) return;
      var L = global.L;
      p.map = L.map(mapEl, {
        zoomControl: false, attributionControl: false,
        dragging: false, touchZoom: false, doubleClickZoom: false, scrollWheelZoom: false,
        boxZoom: false, keyboard: false, tap: false, inertia: false,
        zoomAnimation: false, markerZoomAnimation: false, fadeAnimation: true
      });
      var base = '';
      try { base = global.Stride.tileBase(); } catch (e) {}
      if (base) {
        L.tileLayer(base + '{z}/{x}/{y}.png', { minZoom: 1, maxZoom: 19, keepBuffer: 2, updateWhenIdle: true }).addTo(p.map);
      }
      draw();
    });
  }

  /* The route, the start and the dot. Redrawn whenever the route changes. */
  function draw() {
    if (!p.map || !p.r) return;
    var L = global.L;
    if (p.line) { p.map.removeLayer(p.line); p.map.removeLayer(p.start); p.map.removeLayer(p.dot); }
    var pts = [];
    for (var i = 0; i < p.r.shape.length; i++) pts.push([p.r.shape[i][0], p.r.shape[i][1]]);
    p.line = L.polyline(pts, { color: cssVar(box, '--rm-line', '#f07b1d'), weight: 6, opacity: 0.95,
                               lineJoin: 'round', interactive: false }).addTo(p.map);
    p.start = L.circleMarker(pts[0], { radius: 7, color: '#ffffff', weight: 3, fillColor: '#1d1d1d',
                                       fillOpacity: 1, interactive: false }).addTo(p.map);
    p.dot = L.circleMarker(pts[0], { radius: 9, color: '#ffffff', weight: 4, fillColor: '#e0262b',
                                     fillOpacity: 1, interactive: false }).addTo(p.map);
    p.wantFit = true;
    place();
  }

  /* Dot, then the view it asks for. */
  function place() {
    if (!p.r) return;
    var here = positionAt(p.r.shape, p.r.distance_m, p.r.loop, p.r.back, p.d);
    if (p.map && p.dot && here) {
      p.dot.setLatLng(here);
      var size = p.map.getSize();
      if (!size.x || !size.y) return;   // not on screen yet; shown() comes back here
      if (p.mode === 'overview') {
        if (p.wantFit) p.map.fitBounds(p.line.getBounds(), { padding: [24, 24], animate: false });
      } else if (p.wantFit || p.map.getZoom() !== FOLLOW_ZOOM) {
        p.map.setView(here, FOLLOW_ZOOM, { animate: false });
      } else {
        var c = p.map.latLngToContainerPoint(here);
        if (Math.abs(c.x - size.x / 2) > size.x * EDGE || Math.abs(c.y - size.y / 2) > size.y * EDGE) {
          p.map.panTo(here, { animate: true, duration: 0.8 });
        }
      }
      p.wantFit = false;
    }
    stripDraw();
  }

  /* ---- the strip: the route's own heights, with the same dot ------------- */
  function stripDraw() {
    var w = strip.offsetWidth, h = strip.offsetHeight;
    if (!w || !h || !p.r) return;
    var total = length(), d = Math.max(0, Math.min(total, p.d));
    var key = w + 'x' + h + ':' + p.r.id + ':' + Math.round(d);
    if (key === p.lastStripKey) return;
    p.lastStripKey = key;
    if (strip.width !== w) strip.width = w;
    if (strip.height !== h) strip.height = h;
    var g = strip.getContext('2d');
    g.clearRect(0, 0, w, h);
    var ink = cssVar(box, '--rm-ink', '#333'), fill = cssVar(box, '--rm-fill', 'rgba(0,0,0,.12)'),
        done = cssVar(box, '--rm-done', 'rgba(240,123,29,.45)'), font = cssVar(box, '--rm-font', '13px sans-serif');
    var padL = 10, padR = 10, top = 8, foot = 20, gh = h - top - foot, gw = w - padL - padR;
    if (gh < 8 || gw < 20) return;

    // Heights across the walk: the one-way profile, turned round for the way home.
    var ele = p.r.elevation || [], n = Math.max(2, Math.min(gw, 400)), ys = [], lo = Infinity, hi = -Infinity, i;
    for (i = 0; i <= n; i++) {
      var v = heightAt(ele, along(p.r.distance_m, p.r.loop, p.r.back, total * i / n));
      ys.push(v);
      if (v < lo) lo = v;
      if (v > hi) hi = v;
    }
    var flat = !(hi >= lo);
    // Never a flat route blown up into a mountain: at least ten metres of axis.
    if (flat) { lo = 0; hi = 10; } else if (hi - lo < 10) { var mid = (hi + lo) / 2; lo = mid - 5; hi = mid + 5; }
    function X(t) { return padL + gw * t; }
    function Y(v) { return flat || isNaN(v) ? top + gh * 0.7 : top + gh - (v - lo) / (hi - lo) * gh; }

    function ground(upTo) {
      g.beginPath();
      g.moveTo(X(0), top + gh);
      for (var k = 0; k <= n && k / n <= upTo; k++) g.lineTo(X(k / n), Y(ys[k]));
      var e = Math.min(1, upTo);
      g.lineTo(X(e), Y(ys[Math.min(n, Math.round(e * n))]));
      g.lineTo(X(e), top + gh);
      g.closePath();
    }
    g.fillStyle = fill; ground(1); g.fill();
    var t = total > 0 ? d / total : 0;
    if (t > 0) { g.fillStyle = done; ground(t); g.fill(); }
    g.beginPath();
    for (i = 0; i <= n; i++) { if (i) g.lineTo(X(i / n), Y(ys[i])); else g.moveTo(X(0), Y(ys[0])); }
    g.strokeStyle = ink; g.lineWidth = 2; g.lineJoin = 'round'; g.stroke();

    // The dot, the same red with the same white ring as the map's.
    var dx = X(t), dy = Y(heightAt(ele, along(p.r.distance_m, p.r.loop, p.r.back, d)));
    g.beginPath(); g.arc(dx, dy, 8, 0, Math.PI * 2);
    g.fillStyle = '#ffffff'; g.fill();
    g.beginPath(); g.arc(dx, dy, 5, 0, Math.PI * 2);
    g.fillStyle = '#e0262b'; g.fill();

    var S = global.STRIDE, unit = S && S.mi && S.mi() ? 'mi' : 'km';
    g.font = font; g.fillStyle = ink; g.textBaseline = 'bottom';
    g.textAlign = 'left'; g.fillText('0 ' + unit, padL, h - 2);
    g.textAlign = 'right'; g.fillText(S && S.kmText ? S.kmText(total / 1000) : (total / 1000).toFixed(1) + ' km', w - padR, h - 2);
  }

  return {
    el: box,
    route: function (r) {
      if (p.r && r && p.r.id === r.id && p.r.back === r.back) return;
      p.r = r;
      p.lastStripKey = '';
      box.querySelector('#rmName').textContent = r ? r.name || '' : '';
      say('');
      if (p.map) draw(); else build();
    },
    view: function (v) {
      v = v === 'follow' ? 'follow' : 'overview';
      if (v !== p.mode) { p.mode = v; p.wantFit = true; place(); }
    },
    at: function (d) {
      d = d > 0 ? d : 0;
      if (d === p.d) return;
      p.d = d;
      place();
    },
    figures: function (t) {
      var f = box.querySelector('#rmFigs');
      if (f.textContent !== t) f.textContent = t;
    },
    /** A line over the map while there is none to show ('' clears it). */
    says: function (t) { say(t); },
    shown: function () {
      p.lastStripKey = '';
      p.wantFit = true;
      if (p.map) {
        p.map.invalidateSize(false);
        // The box has only just become visible: lay it out, then ask once more.
        setTimeout(function () { if (p.map) { p.map.invalidateSize(false); place(); } }, 80);
      }
      place();
    },
    length: length
  };
}

global.STRIDE_ROUTE = {
  panel: panel,
  along: along,
  positionAt: positionAt,
  heightAt: heightAt,
  FOLLOW_ZOOM: FOLLOW_ZOOM,
  ATTRIBUTION: ATTRIBUTION
};

})(this);
