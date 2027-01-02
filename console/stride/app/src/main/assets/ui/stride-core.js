/* ===========================================================================
   STRIDE core — the part every UI shares.

   The console runs one HTML document at a time (see MainActivity: the chosen
   UI is loaded into the WebView by asset name). Each document owns its whole
   look — its own DOM, its own CSS, no shared stylesheet, because a shared
   stylesheet is how five deliberately different interfaces start leaking into
   each other. What they *do* share is everything that is not a look:

     * the 400 m track maths, which is fiddly and easy to get subtly wrong;
     * the state contract, so one Kotlin snapshot reads the same everywhere;
     * the setup flow (who / what / how / which), which is behaviour, not style;
     * touch handling, which took real tuning to feel right mid-stride.

   Loaded with a plain <script src="stride-core.js"> from a sibling file in
   assets/. That is local, not remote — the "no external resources" rule is
   about the network, and this ships inside the APK.

   Chromium 83 (2020). No optional catch binding beyond what shipped then, no
   `String.replaceAll`, no `Array.prototype.at`, no `:has()`, no `inset`.

   Modified in the fork ernie/stride (Apache-2.0 §4b): section 6d, the Apps
   panel, with its stub answers and its STRIDE export, each marked "Fork".
   Owner addition 2027-01-01: the panel lists only apps not hidden in
   Settings → Apps. Owner addition 2027-01-01: the profile screen's version
   line (#verLine), filled in the same DOMContentLoaded block. Owner addition
   2027-01-01: the Apps panel takes the theme's colours, radius and font.
   EV5: physicalStart(), the treadmill's START key on the profile screen
   starting Guest through the page's own flow. EV6: progressPct() and
   signPairs(), the icons and progress on the route sign (Clay, Vista).
   EV7: section 6e, quickPick(), the SPEED / INCLINE preset panel, plus one
   marked line in adapt() that lets it see the targets. EV8: whole-number
   speed presets, and a "now" line when no preset is the target. EV9:
   section 6f, training programs on Clay (the list, the start screen, the
   warning, the run strip), with marked lines in mi(), adapt(), flow(), the
   desktop stub and qpOpen() (the program's cap on the speed presets).
   EV10: progress in section 6f (where a walker left off, done marks, SKIP),
   and flow.setProgram() opening at the remembered session; the summary
   screen (each program's status and kept sessions, RESTART PROGRAM, DO THIS
   ONE AGAIN) and flow.openProgram().
   EV12: heart-rate control in section 6f: the heart chip and the heart
   messages in the run strip (progHeartChip, progHeartLine), read from the
   snapshot's hrZone, hrControl, hrSource and hrNote.
   EV13: section 6f on every theme (progHere() no longer asks which), and
   section 6g, progScreens(), the program screens for Original, Ember,
   Cluster, Daylight, Pacer and Vista by one id and class contract; the
   desktop stub's demo program shows on all of them.
   EV14: section 6h, the route library: BROWSE on the route picker (a third
   key in routeBar), the library screen with its filter, GET and ON CONSOLE,
   by the contract written there; a GPX loop is never turned round
   (flow.toggleLoop); and a pretend library in the desktop stub.
   Also EV14: section 6i, the route map in each theme's middle place (drawn
   by stride-route.js), fed from setPlan() and adapt(); PREVIEW in routeBar;
   LOOP on a GPX loop's card (loopMark); routeShape and tileBase in the stub.
   =========================================================================== */
(function (global) {
'use strict';

/* ===========================================================================
   1. THE 400 m TRACK
   ---------------------------------------------------------------------------
   A running track is a *stadium*, not an ellipse: two parallel straights
   closed by two exact semicircles. Position along it is closed form, so there
   is no reason to ask the browser — and two reasons not to. `getPointAtLength`
   is unreliable on this WebView and is outright broken on <rect>, and an
   ellipse approximation puts the head dot off the rail, visibly, on the bends.

   THE OBLIQUE TRAP, which is the whole reason this is one function and not
   four copies:

       Arc-length is not preserved under a non-uniform scale.

   Squash the oval first and then measure along it and the dot drifts off the
   rail — worst at the ends, where the squash bites hardest. So the ordering is
   fixed and not negotiable:

       1. walk the arc-length in TRUE track space, where the maths is clean;
       2. THEN apply the squash to the resulting point.

   The dot then stays welded to the rail, and its screen speed varies round the
   loop — quicker along the straights, slower round the ends. That is not a
   bug; that is what a foreshortened track looks like.

   The same trap catches the progress arc. `stroke-dasharray` measures the
   *drawn* path, which is the squashed one, so a dash fraction taken from true
   arc-length would not end underneath the dot. `dashFraction()` maps between
   the two through a table built once at construction.

   Geometry is a parameter, not a constant. The handoff's canonical track is
   two 248 px straights and r = 158 semicircles and that is the default, but a
   UI that draws the oval smaller passes its own numbers and gets arc-length
   along the stadium it actually drew.
   =========================================================================== */

/**
 * @param opts.straight  length of ONE straight, px (default 248)
 * @param opts.radius    semicircle radius, px (default 158)
 * @param opts.cx,cy     centre of the oval in screen coords
 * @param opts.squash    vertical scale; 1 is face-on, ~0.5 is a shallow oblique
 * @param opts.lapMetres real-world lap, m (default 400)
 * @param opts.samples   resolution of the true→screen length table
 */
function track(opts) {
  opts = opts || {};
  var straight  = opts.straight  == null ? 248 : opts.straight;
  var radius    = opts.radius    == null ? 158 : opts.radius;
  var cx        = opts.cx        == null ? 0   : opts.cx;
  var cy        = opts.cy        == null ? 0   : opts.cy;
  var squash    = opts.squash    == null ? 1   : opts.squash;
  var lapMetres = opts.lapMetres || 400;
  var samples   = opts.samples   || 720;

  var half      = straight / 2;
  var bend      = Math.PI * radius;          // one semicircle
  var perimeter = 2 * straight + 2 * bend;

  /* Distance zero is the left end of the top straight, running clockwise, so
     it lines up with where an SVG path written `M left,top H right A…` starts
     drawing. Keeping those two in step is what lets a dash and a dot describe
     the same position. */
  function trueAt(d) {
    d = d % perimeter;
    if (d < 0) d += perimeter;
    var th;
    if (d <= straight) {                                    // top straight, →
      return { x: -half + d, y: -radius, tx: 1, ty: 0 };
    }
    if (d <= straight + bend) {                             // right bend, ↓
      th = (d - straight) / radius;
      return { x: half + radius * Math.sin(th), y: -radius * Math.cos(th),
               tx: Math.cos(th), ty: Math.sin(th) };
    }
    if (d <= 2 * straight + bend) {                         // bottom straight, ←
      return { x: half - (d - straight - bend), y: radius, tx: -1, ty: 0 };
    }
    th = (d - 2 * straight - bend) / radius;                // left bend, ↑
    return { x: -half - radius * Math.sin(th), y: radius * Math.cos(th),
             tx: -Math.cos(th), ty: -Math.sin(th) };
  }

  /* True space → screen. The squash lands here and nowhere else. */
  function toScreen(p) {
    var tx = p.tx, ty = p.ty * squash;
    var tl = Math.sqrt(tx * tx + ty * ty) || 1;
    /* Outward normal is the tangent turned a quarter clockwise: on the top
       straight that is (0,-1), which points off the track, as it should. */
    var nx = ty / tl, ny = -tx / tl;
    return {
      x: cx + p.x,
      y: cy + p.y * squash,
      tx: tx / tl, ty: ty / tl,
      nx: nx, ny: ny,
      angle: Math.atan2(ty, tx) * 180 / Math.PI
    };
  }

  /* Cumulative *screen* length at each sample of true arc-length. Built once;
     720 samples of hypot is nothing, and it is the only honest way to convert
     a true-space distance into a dash offset on a squashed path. */
  var cum = new Array(samples + 1);
  cum[0] = 0;
  var prev = toScreen(trueAt(0));
  for (var i = 1; i <= samples; i++) {
    var pt = toScreen(trueAt(i / samples * perimeter));
    var dx = pt.x - prev.x, dy = pt.y - prev.y;
    cum[i] = cum[i - 1] + Math.sqrt(dx * dx + dy * dy);
    prev = pt;
  }
  var screenLength = cum[samples];

  function wrap(f) {
    f = f % 1;
    if (f < 0) f += 1;
    return f;
  }

  function r2(n) { return Math.round(n * 100) / 100; }

  return {
    straight: straight, radius: radius, squash: squash,
    cx: cx, cy: cy,
    perimeter: perimeter,
    screenLength: screenLength,
    lapMetres: lapMetres,

    /**
     * SVG `d` for the rail. `inset` pulls it inwards, which is how concentric
     * lanes are drawn: a stadium offset inwards keeps its straights and loses
     * radius, so the lanes stay parallel the whole way round.
     *
     * Under squash the semicircles become half-ellipses — still one path, still
     * a constant stroke width. True perspective (near straight wider than far)
     * would need a tapering stroke, which means filling a polygon instead of
     * stroking a path: a lot of work for a subtle gain. Not done.
     */
    pathD: function (inset) {
      var r = radius - (inset || 0), ry = r * squash;
      var l = r2(cx - half), rt = r2(cx + half);
      var t = r2(cy - ry), b = r2(cy + ry);
      r = r2(r); ry = r2(ry);
      return 'M ' + l + ' ' + t + ' H ' + rt +
             ' A ' + r + ' ' + ry + ' 0 0 1 ' + rt + ' ' + b +
             ' H ' + l +
             ' A ' + r + ' ' + ry + ' 0 0 1 ' + l + ' ' + t + ' Z';
    },

    /** Screen point + tangent + outward normal at a fraction of one lap. */
    atFraction: function (f) { return toScreen(trueAt(wrap(f) * perimeter)); },

    /** Same, from metres run. Laps beyond the first simply wrap. */
    at: function (metres) { return this.atFraction((metres || 0) / lapMetres); },

    /**
     * Dash length for a path carrying `pathLength="1000"`, such that the arc
     * ends exactly under `atFraction(f)`. See the oblique trap above.
     */
    dashFraction: function (f) {
      var x = wrap(f) * samples;
      var i = Math.floor(x);
      var s = i >= samples ? cum[samples]
                           : cum[i] + (cum[i + 1] - cum[i]) * (x - i);
      return 1000 * s / screenLength;
    },
    dash: function (metres) { return this.dashFraction((metres || 0) / lapMetres); },

    laps:        function (metres) { return Math.floor((metres || 0) / lapMetres); },
    lapFraction: function (metres) { return wrap((metres || 0) / lapMetres); }
  };
}


/**
 * The same 400 m track lying flat on the ground and seen by a camera, so the
 * near straight is longer and thicker than the far one. Works in units of the
 * bend radius: `half` is half a straight, `d` the camera's distance from the
 * middle, and a point X across and Z towards you lands at
 *
 *     x = cx + fx * X / (d - Z)        y = hy + fy / (d - Z)
 *
 * Nothing is stroked. A constant stroke is what makes a tilted ring look like
 * a flat one, so everything is a filled ribbon whose width is on the ground.
 * Starts at the far left and runs clockwise, like track().
 */
function groundTrack(o) {
  var half = o.half, bend = Math.PI, round = 4 * half + 2 * bend, lap = o.lapMetres || 400;
  function wrap(f) { f = f % 1; return f < 0 ? f + 1 : f; }
  function ground(f, out) {
    var s = wrap(f) * round, a, r = 1 + (out || 0);
    if (s <= 2 * half) return [-half + s, -r];
    if (s <= 2 * half + bend) { a = s - 2 * half; return [half + r * Math.sin(a), -r * Math.cos(a)]; }
    if (s <= 4 * half + bend) return [half - (s - 2 * half - bend), r];
    a = s - 4 * half - bend; return [-half - r * Math.sin(a), r * Math.cos(a)];
  }
  function at(f, out) {
    var g = ground(f, out), k = 1 / (o.d - g[1]);
    return { x: o.cx + o.fx * g[0] * k, y: o.hy + o.fy * k, scale: o.d * k };
  }
  function xy(p) { return p.x.toFixed(1) + ' ' + p.y.toFixed(1); }
  return {
    at: at,
    /** Filled ribbon from f0 to f1, `w` either side of the lane at `out`. */
    ribbon: function (f0, f1, w, out) {
      if (f1 - f0 < 0.0005) return 'M0 0';
      out = out || 0;
      var n = Math.max(3, Math.ceil((f1 - f0) * 110)), a = [], b = [];
      for (var i = 0; i <= n; i++) {
        var f = f0 + (f1 - f0) * i / n;
        if (f >= 1) f = 0.99999;
        a.push(xy(at(f, out + w))); b.unshift(xy(at(f, out - w)));
      }
      return 'M' + a.concat(b).join('L') + 'Z';
    },
    /** One closed lane line. */
    line: function (out) {
      var a = [];
      for (var i = 0; i < 120; i++) a.push(xy(at(i / 120, out)));
      return 'M' + a.join('L') + 'Z';
    },
    laps:        function (metres) { return Math.floor((metres || 0) / lap); },
    lapFraction: function (metres) { return wrap((metres || 0) / lap); }
  };
}

/* ===========================================================================
   1b. THE ELEVATION PROFILE
   ---------------------------------------------------------------------------
   The guided hero in three of the four directions is the same idea: the whole
   walk drawn end to end as ground, with the part already covered picked out
   bright and a marker showing where you are on it.

   THE LINE IS HEIGHT, never gradient. A climb goes up, a descent comes down,
   and a held 4% is a steady slope. Plotting the grade itself drew square steps
   that rose while you were still going downhill and sat flat on a real climb.

   It is still the deck, though, not an impression of it. What the deck does
   (see MainActivity.driveIncline) is hold, move, hold: at a segment boundary it
   steps [INCLINE_STEP] percent every [INCLINE_EVERY_MS], so flat to six and a
   half takes about twenty seconds. The slope bends over exactly that long, and
   the ground underneath is what those grades add up to.

   The same arc-length trap as the track applies, for the same reason: progress
   along the *time* axis is not progress along the drawn line, because a ramp
   covers more path per second than a flat. So `dashAt` walks the real polyline
   rather than assuming the two are proportional, and the bright line ends
   underneath the marker instead of somewhere near it.
   =========================================================================== */

/**
 * Seconds the deck takes per percent of grade change.
 *
 * MainActivity moves it one percent at a time, no oftener than every three
 * seconds. If either of those constants changes there, change this — a drawing
 * that claims to be the machine has to be kept honest by hand.
 */
var DECK_SEC_PER_PCT = 3;

/** Metres a second assumed for a template's shape, and vertices per ramp. */
var TEMPLATE_PACE = 1.5;
var RAMP_CUTS = 6;

/**
 * @param steps  plan steps as Kotlin sends them: {start, end, incline, label}
 * @param opts.width, opts.height   the drawing box, px
 * @param opts.headroom             px kept clear at the top for the marker
 * @param opts.startIncline         grade the deck is on at t=0; chooseGuided
 *                                  writes zero, so that is the default
 */
function profile(steps, opts) {
  opts = opts || {};
  var W = opts.width || 576;
  var H = opts.height || 200;
  var headroom = opts.headroom == null ? 24 : opts.headroom;

  steps = steps || [];
  if (!steps.length) {
    return { empty: true, d: '', fill: '', pins: [], total: 0, hi: 0, lo: 0,
             length: 0, yFor: function () { return H; },
             atSeconds: function () { return { x: 0, y: H }; },
             dashAt: function () { return 0; } };
  }

  var total = steps[steps.length - 1].end || 1;
  var i;

  /* ---- what the deck actually does ------------------------------------
     Hold, move, hold. At each segment boundary the deck starts stepping
     towards the new grade at DECK_SEC_PER_PCT per percent, and then it sits.

     Crucially it does not always get there. A segment can end before the deck
     has finished travelling — on a five-minute walk the segments are fifteen
     to thirty-five seconds and a jump to nine and a half percent needs nearly
     thirty, so the deck spends the whole walk chasing targets it never
     reaches. Drawing the plan's intent there would be drawing a hill nobody
     climbs. Each segment therefore starts from wherever the deck genuinely got
     to in the last one, and the line shows the shortfall.

     A short plan consequently looks much flatter than its template. That is
     not the drawing being timid; it is what a five-minute rolling-hills walk
     is. */
  var reach = [];
  var here = opts.startIncline == null ? 0 : opts.startIncline;
  var from = here;
  for (i = 0; i < steps.length; i++) {
    var seconds = steps[i].end - steps[i].start;
    var delta = steps[i].incline - here;
    var most = seconds / DECK_SEC_PER_PCT;         // percent it can travel
    var got = Math.abs(delta) <= most ? steps[i].incline
                                      : here + (delta > 0 ? most : -most);
    reach.push({ from: here, to: got,
                 ramp: Math.abs(got - here) * DECK_SEC_PER_PCT });
    here = got;
  }

  /* ---- the ground those grades add up to ------------------------------
     A route's steps are metres of real ground, so its heights are real metres.

     A template's steps are seconds, and how far a second goes depends on a pace
     nobody has picked yet. So it is integrated at a steady walk, for the shape
     alone, and `unit` is empty: a caller must not print those heights. The
     metres climbed on screen come off the odometer instead. */
  var byDistance = opts.byDistance != null ? !!opts.byDistance : planByDistance;
  var knots = [{ t: 0, v: 0 }];               // height at each vertex
  var crestAt = [];                           // and where each grade arrives
  var elev = 0;
  for (i = 0; i < steps.length; i++) {
    var r = reach[i], s0 = steps[i].start, len = steps[i].end - s0;
    var ramp = Math.min(r.ramp, len), rise = 0;
    if (byDistance) {
      var up = (r.to / 100) * len;
      crestAt.push({ t: s0 + ramp, v: elev + (len ? up * ramp / len : 0) });
      elev += up;
    } else {
      // The grade changes steadily through the ramp, so the ground curves.
      for (var k = 1; ramp > 0 && k <= RAMP_CUTS; k++) {
        var f = k / RAMP_CUTS;
        rise = (r.from + (r.to - r.from) * f / 2) / 100 * ramp * f * TEMPLATE_PACE;
        knots.push({ t: s0 + ramp * f, v: elev + rise });
      }
      crestAt.push({ t: s0 + ramp, v: elev + rise });
      elev += rise + (r.to / 100) * (len - ramp) * TEMPLATE_PACE;
    }
    if (byDistance || ramp < len) knots.push({ t: steps[i].end, v: elev });
  }
  var hi = 0, lo = 0;
  for (i = 0; i < knots.length; i++) {
    if (knots[i].v > hi) hi = knots[i].v;
    if (knots[i].v < lo) lo = knots[i].v;
  }
  // Never a zero-height axis, and never a flat plan blown up into a mountain.
  var least = byDistance ? 1 : total * TEMPLATE_PACE * 0.01;
  if (hi - lo < least) hi = lo + least;

  function yFor(v) {
    return H - ((v - lo) / (hi - lo)) * (H - headroom);
  }
  function xFor(t) { return Math.max(0, Math.min(1, t / total)) * W; }

  function vertex(t, v, label) {
    return { t: t, v: v, x: xFor(t), y: yFor(v), label: label };
  }

  var pts = knots.map(function (p) { return vertex(p.t, p.v); });
  var crests = crestAt.map(function (p, n) { return vertex(p.t, p.v, steps[n].label); });

  var d = 'M ' + pts.map(function (p) {
    return p.x.toFixed(1) + ' ' + p.y.toFixed(1);
  }).join(' L ');

  /* Cumulative drawn length, so a time can be turned into a dash offset. */
  var cum = [0];
  for (i = 1; i < pts.length; i++) {
    var dx = pts[i].x - pts[i - 1].x, dy = pts[i].y - pts[i - 1].y;
    cum.push(cum[i - 1] + Math.sqrt(dx * dx + dy * dy));
  }
  var length = cum[cum.length - 1] || 1;

  /** Where the marker goes at `t` seconds in. */
  function atSeconds(t) {
    t = Math.max(0, Math.min(total, t || 0));
    for (var j = 1; j < pts.length; j++) {
      if (t <= pts[j].t) {
        var span = pts[j].t - pts[j - 1].t || 1;
        var f = (t - pts[j - 1].t) / span;
        return { x: pts[j - 1].x + (pts[j].x - pts[j - 1].x) * f,
                 y: pts[j - 1].y + (pts[j].y - pts[j - 1].y) * f,
                 seg: j - 1, f: f };
      }
    }
    var e = pts[pts.length - 1];
    return { x: e.x, y: e.y, seg: pts.length - 2, f: 1 };
  }

  /** Dash length for a path carrying pathLength="1000". */
  function dashAt(t) {
    var p = atSeconds(t);
    var base = cum[p.seg];
    var segLen = cum[p.seg + 1] - cum[p.seg];
    return 1000 * (base + segLen * p.f) / length;
  }

  return {
    empty: false,
    total: total, hi: hi, lo: lo, width: W, height: H, length: length,
    /** The y axis is always height. 'm' for a route, whose metres are real;
     *  empty for a template, whose heights are a shape and must not be printed. */
    unit: byDistance ? 'm' : '',
    byDistance: byDistance,
    d: d,
    fill: d + ' L ' + W + ' ' + H.toFixed(1) + ' L 0 ' + H.toFixed(1) + ' Z',
    /**
     * One per segment, at the moment the deck finishes arriving at that
     * segment's grade — which is a real event you can feel, unlike a vertex
     * that only exists because the polyline needed a corner.
     */
    pins: crests,
    yFor: yFor, xFor: xFor,
    atSeconds: atSeconds,
    dashAt: dashAt
  };
}


/* ===========================================================================
   2. THE STATE CONTRACT
   ---------------------------------------------------------------------------
   Kotlin pushes one flat Snapshot at 5 Hz (Session.kt: Snapshot.toJson). The
   handoff assumes something richer and nested. Rather than churn the Kotlin —
   which is the part that is proven on hardware and has no business changing
   for a repaint — the flat frame is adapted here, once, into the documented
   shape. Every UI then reads the same object and none of them re-derive laps
   or climb five separate ways.

   Two things are derived rather than received:

   * `session.climb` — metres ascended. Kotlin does not track it; integrating
     Δdistance × grade on this side is accurate enough for a number displayed
     to the nearest metre, and costs nothing.
   * `control` — casual or guided, which is simply whether a plan was resolved.

   `phase` deliberately does NOT become 'fault' when the safety key is out.
   Pulling the key is an interrupt, not a route: it preempts whatever is on
   screen, and putting the key back returns to exactly where the user was with
   the session intact. A UI reads `safetyKey` and paints over the top.
   =========================================================================== */

var climbM = 0;
var lastDistance = 0;

/** New walk, or the odometer went backwards: start the climb count again. */
function resetDerived() { climbM = 0; lastDistance = 0; }

function adapt(raw) {
  raw = raw || {};
  qpSeen(raw);   // Fork (ernie/stride), EV7: see quickPick()
  rmSeen(raw);   // Fork (ernie/stride), EV14: the route map, section 6i
  var distance = raw.distance || 0;
  var incline  = raw.incline  || 0;
  var mode     = (raw.mode || 'welcome').toLowerCase();

  if (distance < lastDistance - 1 || mode === 'welcome') {
    resetDerived();
  } else if (distance > lastDistance) {
    /* Grade is a percentage, so rise = run × grade/100. At walking speeds the
       difference between that and the true sine is under half a percent, well
       inside the noise on a whole-metre odometer. */
    // Ascent only. Walking back down does not un-climb the hill.
    climbM += (distance - lastDistance) * Math.max(0, incline) / 100;
  }
  lastDistance = distance;

  var segments = raw.segments || 0;
  var laps = Math.floor(distance / 400);

  return {
    profile:  raw.who || '',
    control:  segments > 0 ? 'guided' : 'casual',

    /* welcome | warmup | active | paused | cooldown | summary.
       'active' rather than Kotlin's 'running' because the handoff says active
       and a run is a mode, not a phase — 'running' meant both. */
    phase:    mode === 'running' ? 'active' : mode,

    /* `speed` is the pace the console is holding — the setpoint. It is not the
       odometer estimate, and that is deliberate: see Snapshot.speed in
       Session.kt. Showing the estimate is what made the dial wander by a couple
       of tenths whenever the deck tilted, so a 0.1 press landed 0.2 away.

       `measured` is that estimate, kept for anyone who wants it, and `slipping`
       is the case it exists to catch — the belt genuinely not reaching what was
       asked for. Nothing has to draw either. */
    belt:     { speed: raw.speed || 0, incline: incline,
                measured: raw.beltKph || 0,
                slipping: !!raw.slipping },

    /* Guided owns incline only. `speed` here is a suggestion the user is free
       to ignore, and nothing may apply it to the belt. */
    targets:  { speed: raw.targetSpeed || 0,
                incline: raw.targetIncline || 0,
                suggest: raw.suggestPace || 0,
                inclineAuto: !!raw.inclineAuto },

    /* `elapsed` here is *plan* time — wrapped into the current lap when the
       route is a circuit, so a hero drawing one lap of ground can use it
       directly and never has to know about looping. `session.elapsed` is still
       the whole walk. */
    plan:     { name: raw.plan || '', steps: planSteps,
                loops: !!raw.planLoops,
                lap: raw.planLap || 1,
                elapsed: raw.planElapsed == null ? (raw.elapsed || 0) : raw.planElapsed },

    segment:  { index: raw.segment || 0, count: segments,
                name: raw.segmentLabel || '',
                secondsLeft: raw.segmentLeft || 0,
                leftIsDistance: !!raw.segmentLeftIsDistance,
                /* Preformatted, because a route measures the stretch you are on
                   in metres and a template measures it in seconds, and five UIs
                   each writing that conditional is five places to get it wrong.
                   The first route walked rendered a 275 m opening stretch as
                   "4:35 left" — the number was the distance, read as a clock. */
                leftLabel: raw.segmentLeftIsDistance
                  ? (raw.segmentLeft >= 1000
                       ? (raw.segmentLeft / 1000).toFixed(2) + ' km'
                       : Math.round(raw.segmentLeft || 0) + ' m')
                  : mmss(raw.segmentLeft || 0),
                nextName: raw.nextLabel || '',
                nextIncline: raw.nextIncline || 0 },

    /* The coach's closing line, asked for before the walk ends so it is here
       when the summary appears rather than arriving after it. */
    summaryLine: raw.summaryLine || '',

    session:  { elapsed: raw.elapsed || 0,
                distance: distance,
                calories: raw.calories || 0,
                climb: climbM,
                laps: laps,
                lapFraction: (distance % 400) / 400,
                pulse: raw.pulse || 0,
                avgSpeed: raw.avgSpeed || 0, maxSpeed: raw.maxSpeed || 0,
                avgIncline: raw.avgIncline || 0, maxIncline: raw.maxIncline || 0,
                avgPulse: raw.avgPulse || 0, maxPulse: raw.maxPulse || 0,

                /* The walker's own maximum, 0 when they have not given an age.
                   Zero is the ordinary case and the whole UI has to cope with
                   it: no age means no zones, and a console that drew five bars
                   off 220-minus-a-guess would be inventing physiology. */
                hrMax: raw.hrMax || 0,

                /* Seconds per zone, index 0-5, where 0 is below zone 1. Empty
                   when there is no maximum to divide by. */
                zones: raw.zoneSecs || [],

                /* Filled once, when the belt stops. See History.kt. */
                achievements: raw.achievements || [] },

    safetyKey: raw.dmk ? 'out' : 'in',
    fan:       raw.fan || 0,

    /* How the control board is behaving. 'ok', or one of two kinds of trouble
       that deserve different words:

         'locked' — it wants VerifySecurity and the console is authenticating.
                    Recoverable, usually within a second, and nothing the person
                    needs to do.
         'quiet'  — it is refusing frames for some other reason. The numbers on
                    screen are the last good ones, not current.

       Both used to be invisible. On 2026-08-07 a locked board produced a
       console that could navigate but not act, with nothing on screen to say
       so, and the morning went into guessing at hardware. A UI that shows this
       turns that into a sentence anyone can read. */
    board:     raw.boardLocked ? 'locked' : (raw.boardOk === false ? 'quiet' : 'ok'),

    /* Seconds left in a timed phase, and which ramp is in flight ("warmup",
       "resuming", "stopping" or ""). */
    phaseLeft: raw.phaseLeft || 0,
    phaseTotal: raw.phaseTotal || 120,
    ramping:   raw.ramping || '',

    /* Fork (ernie/stride), EV9: the training program, or null. Kotlin sends
       these fields only while a program runs, so every other walk reads null. */
    program:   raw.program ? progOf(raw) : null,

    raw: raw
  };
}

/**
 * The five heart-rate zones, as shares of maximum.
 *
 * The textbook split. `name` is what gets drawn; the percentages stay off the
 * screen because they are the crude part — 220-minus-age is ±10-12 bpm between
 * two people of the same age, so the boundary is softer than a printed "80%"
 * makes it look. The colours run cool to hot and are the same five in every
 * theme, so a glance at the summary means the same thing whichever UI is on.
 */
var ZONES = [
  { key: 'z0', name: 'Resting',   from: 0.00, colour: '#3a4348' },
  { key: 'z1', name: 'Very light',from: 0.50, colour: '#5aa9c8' },
  { key: 'z2', name: 'Light',     from: 0.60, colour: '#5fc08a' },
  { key: 'z3', name: 'Moderate',  from: 0.70, colour: '#e0c264' },
  { key: 'z4', name: 'Hard',      from: 0.80, colour: '#e08a4a' },
  { key: 'z5', name: 'Maximum',   from: 0.90, colour: '#d75d5d' }
];

/**
 * Turn the raw per-zone seconds into rows worth drawing.
 *
 * Zone 0 is dropped: "you spent four minutes below half your maximum" is the
 * warm-up and the cool-down, and listing it pushes the zones that mean
 * something down the screen. Zones with no time in them are dropped too — an
 * empty bar is a row that says nothing.
 *
 * `share` is against the *drawn* total rather than the session, so the bars
 * fill the width they are given and a walk that was half warm-up does not
 * render four stubs.
 *
 * Returns [] when there is nothing to show, which is the signal to fall back to
 * average and peak — see any theme's renderSummary.
 */
function zoneRows(zones) {
  if (!zones || zones.length < 2) return [];
  var rows = [], total = 0, i;
  for (i = 1; i < zones.length && i < ZONES.length; i++) {
    var secs = zones[i] || 0;
    if (secs <= 0) continue;
    total += secs;
    rows.push({ zone: i, name: ZONES[i].name, colour: ZONES[i].colour, secs: secs });
  }
  if (!total) return [];
  for (i = 0; i < rows.length; i++) rows[i].share = rows[i].secs / total;
  return rows;
}

/**
 * The effort strip on the summary: average and peak heart rate, then one bar
 * split by time in each zone with the times underneath.
 *
 * Drawn here so that every theme shows it for every kind of workout. Cluster
 * and Vista draw their own panel. The theme places [el] and colours `.effd`.
 *
 * Returns what to say when there is no heart rate to draw, or ''.
 */
function effort(el, avg, peak, zones) {
  var html = '', rows = zoneRows(zones), i;
  if (avg > 0) {
    html = '<div style="font-size:19px;line-height:24px"><b>' + Math.round(avg) +
      '</b> <span class="effd">bpm avg</span> &nbsp; <b>' + Math.round(peak) +
      '</b> <span class="effd">peak</span></div>';
    if (rows.length) {
      html += '<div style="display:flex;height:14px;margin:8px 0;border-radius:7px;overflow:hidden">';
      for (i = 0; i < rows.length; i++) {
        html += '<div style="width:' + (rows[i].share * 100).toFixed(2) + '%;background:' + rows[i].colour + '"></div>';
      }
      html += '</div><div style="display:flex;justify-content:space-between">';
      for (i = 0; i < rows.length; i++) {
        var secs = Math.round(rows[i].secs);
        html += '<div style="font-size:17px;line-height:22px;white-space:nowrap;text-align:left">' +
          '<span style="display:inline-block;width:11px;height:11px;border-radius:6px;margin-right:7px;background:' +
          rows[i].colour + '"></span><span class="effd">' + rows[i].name + '</span><br><b style="margin-left:18px">' +
          Math.floor(secs / 60) + ':' + ('0' + secs % 60).slice(-2) + '</b></div>';
      }
      html += '</div>';
    } else {
      html += '<div class="effd" style="font-size:17px;margin-top:8px">Add your age in Settings to see time in each zone.</div>';
    }
  }
  if (el.effortHtml !== html) { el.effortHtml = html; el.innerHTML = html; }
  el.style.display = html ? 'block' : 'none';
  return html ? '' : 'No heart rate recorded for this workout.';
}

/**
 * A CSS animation-duration that makes something beat at the shown rate.
 *
 * The point of the animation is that it agrees with the number beside it, so it
 * is driven by the number rather than being a fixed pulse that happens to look
 * heart-ish. Clamped either side: below about 30 bpm the strap is wrong rather
 * than the heart being slow, and above 220 the animation is a flicker.
 *
 * Returns '' when there is no reading, which stops the animation entirely
 * rather than leaving it beating at whatever the last value was — a heart that
 * carries on after the strap comes off is the one thing this must not do.
 */
function beatStyle(bpm) {
  if (!bpm || bpm < 30 || bpm > 220) return '';
  return (60 / bpm).toFixed(3) + 's';
}

/**
 * How many hills a plan actually contains.
 *
 * Not the number of segments with a positive gradient, which is what the
 * summary counted until 2026-08-07 and which produced "That's 24 hills" for a
 * 3 km route with three climbs in it. A route is a resampled GPS track cut into
 * 25 m steps and quantised to 1% rungs, so one hill arrives as a dozen
 * consecutive rising segments. Counting them is counting the sampling grid, and
 * a number that big and that wrong is worse than no number: it reads as an
 * achievement and it is an artefact.
 *
 * A hill is a *run* of climbing — the transitions from not-going-up to
 * going-up. The 0.5% floor keeps the profile's own rounding between two grid
 * steps from registering as terrain, which is the same reasoning the coach uses
 * before it will speak about a gradient change.
 */
function hillCount(steps) {
  var hills = 0, climbing = false;
  steps = steps || [];
  for (var i = 0; i < steps.length; i++) {
    var up = steps[i].incline > 0.5;
    if (up && !climbing) hills++;
    climbing = up;
  }
  return hills;
}

/* The path ahead, sent once per walk by window.plan(), not per frame. */
var planSteps = [];
/* Whether those steps are metres of ground or seconds of plan. Remembered
   here rather than passed by each UI, so all five get an elevation profile for
   a route without five separate edits — and so a UI that forgets to ask still
   gets the right drawing. */
var planByDistance = false;
function setPlan(p) {
  planSteps = (p && p.steps) || [];
  planByDistance = !!(p && p.byDistance);
  rmPlan(p);   // Fork (ernie/stride), EV14: the route map, section 6i
  return planSteps;
}

/**
 * Which of the eleven screens the live side is showing.
 *
 * Only the live screens — 01-04 are the setup flow, which the page owns before
 * Kotlin knows a walk exists, and 07/10 are overlays rather than screens.
 * Returns 'welcome' when the setup flow should be driving.
 */
function screenFor(state) {
  switch (state.phase) {
    case 'warmup':   return 'warmup';                     // 08
    case 'cooldown': return 'cooldown';
    case 'paused':   return 'paused';                     // 09
    case 'summary':  return 'summary';                    // 11
    case 'active':   return state.control === 'guided'
                            ? 'live-guided'               // 06
                            : 'live-casual';              // 05
    default:         return 'welcome';                    // 01-04
  }
}

/* ===========================================================================
   3. THE SETUP FLOW — who / what / how / which
   ---------------------------------------------------------------------------
   Screens 01-04. Entirely client side: nothing reaches Kotlin and the belt
   cannot move until the last step commits, because on this machine choosing a
   workout *is* starting it.
   =========================================================================== */

/**
 * Who the setup flow offers, read from Settings on every call.
 *
 * This was a literal of four names — one household, in the file that all five
 * interfaces share, so fixing `original.html` alone fixed one screen out of
 * five and left Ember, Cluster, Daylight and Pacer still offering strangers.
 *
 * It matters more than it looks now that coaching and recording are per person:
 * a name offered here that Settings does not have is a walker who silently gets
 * neither. The picker and the store have to be one list.
 */
function profiles() {
  var names = people().map(function (p) { return p.name; });

  /* Guest sits alongside the household rather than instead of it: somebody
     else's turn on the belt is common, and it should not mean picking a name
     that is not yours. It is never coached and never published, because a
     guest has not agreed to anything — Settings.coachedFor / publishFor return
     false for any name that is not in the people list, so "Guest" needs no
     special case in Kotlin.

     With nobody set up at all, Guest is the only option and the treadmill
     still works, which beats refusing to start until a form is filled in. */
  if (!names.length) return ['Guest'];
  if (allowGuest()) names.push('Guest');
  return names;
}

/**
 * Walk lengths. 5 is a bench test — every segment in about thirty seconds.
 *
 * **0 means open**: no end, and the route becomes a circuit that comes round
 * again rather than running out. Kotlin resolves it at OPEN_LOOP_MIN and
 * reports which lap you are on; nothing but STOP finishes the walk.
 */
var DURATIONS = [5, 15, 20, 30, 45, 0];
function durationLabel(m) { return m > 0 ? String(m) : 'OPEN'; }

/* The four templates, mirroring Plan.kt. `points` are the real segment
   inclines from that file, so a sparkline on the picker is the walk you are
   about to get rather than a decorative squiggle. */
var SHAPES = [
  { id: 'steady',  name: 'Steady',        blurb: 'One long hill, honestly earned',
    points: [0, 2, 3.5, 5, 3, 1.5, 0] },
  { id: 'rolling', name: 'Rolling hills', blurb: 'Uneven ground, no two the same',
    points: [0, 4, -1, 6.5, 1, 9.5, 2, 5.5, -1.5, 3, 0] },
  { id: 'pyramid', name: 'Pyramid',       blurb: 'Up in steps, down in steps',
    points: [0, 2.5, 5, 7.5, 10, 11.5, 7, 4, 1.5, 0] },
  { id: 'climb',   name: 'The long climb', blurb: 'One ascent, with a sting near the top',
    points: [0, 3, 5.5, 4.5, 7.5, 11, 6, 2.5, 0] }
];

/**
 * @param onStep  called with (stepId, flow) whenever the step changes, so the
 *                UI can show the right card. Steps: profile | control | plan.
 *
 * There is no walk-or-run step, and deliberately no walk-or-run *anything*.
 * It cost a tap on every session to set a noun, and it sold itself on a speed
 * ceiling — "up to 6.5 km/h" against "6.5 and up" — that nothing enforced:
 * speed has always clamped to the board's own MIN_KPH/MAX_KPH whichever card
 * was tapped. Deriving the noun from pace instead was considered and dropped,
 * because 7-8 km/h is honestly ambiguous — the same person walks and jogs at
 * that speed — and a console that guessed would be captioning a number it
 * cannot know. It is a workout. See Snapshot.workout in Session.kt.
 */
function flow(onStep) {
  var f = {
    step: 'profile',
    profile: defaultWalker() || profiles()[0],
    control: 'guided',   // the accented, recommended card on screen 03
    minutes: 30,
    shape: 'rolling',
    /** A recorded route's id, or null for one of the four templates. */
    route: null,
    /** Walk the chosen route out and then home again — see loopMark(). Belongs
     *  to this walk, not to the route, so it is never stored anywhere. */
    loop: false,

    go: function (step) {
      f.step = step;
      if (onStep) onStep(step, f);
      return f;
    },

    reset: function () { return f.go('profile'); },

    setProfile: function (name) {
      f.profile = name;
      global.Stride.setWalker(name);
      return f.go('control');
    },

    /* Three choices, not two: casual, one of the four shapes, or a route you
       have walked. Routes are a peer of "free" and "shaped", not a variant of
       one — and putting them on the screen before keeps the plan step to four
       entries, which is all it has room for above the BACK button. */
    setControl: function (c) {
      f.control = c;
      if (c === 'casual') return f.commit();
      if (c === 'programs') return f.go('programs');   // Fork (ernie/stride), EV9: see section 6f
      // Either picker is entered clean, so a route chosen and backed out of
      // cannot arm the belt when a shape is picked afterwards.
      f.route = null;
      f.loop = false;
      return f.go('plan');
    },

    /** True while the plan step is choosing a route rather than a shape. */
    pickingRoute: function () { return f.control === 'routes'; },

    /* Moving to a different route drops the loop rather than carrying it over.
       Looping is a decision about a particular walk — "this one is only half an
       hour one way" — and inheriting it silently is how somebody sets off on
       twice the walk they chose. */
    setRoute: function (id) {
      if (id !== f.route) f.loop = false;
      f.route = id;
      return f;
    },

    /** Tapping the loop mark picks that route as well as looping it, the way
     *  repeat on a music player applies to the thing you are playing. */
    toggleLoop: function (id) {
      /* Fork (ernie/stride), EV14: a GPX loop already ends where it began, so
         the mark only picks it; Kotlin would not turn it round either. */
      var r = f.routes().filter(function (x) { return x.id === id; })[0];
      f.loop = r && r.loop ? false : id === f.route ? !f.loop : true;
      f.route = id;
      return f;
    },

    /** Is this route the chosen one, and looped? */
    looped: function (id) { return f.loop && f.route === id; },

    /** The routes on show, up to eight. Forgets a chosen one that has since been removed. */
    routePage: function () {
      var all = f.routes();
      if (f.route && !all.some(function (r) { return r.id === f.route; })) f.clearRoute();
      return routePage(all);
    },
    clearRoute: function () { f.route = null; f.loop = false; },
    /** Worth offering: there are routes, or this console can go and fetch one. */
    canRoute: function () { return canFetch() || f.routes().length > 0; },

    /** The routes cached on this console, or [] when there are none. */
    routes: function () {
      try { return JSON.parse(global.Stride.routes() || '[]'); }
      catch (e) { return []; }
    },

    setMinutes: function (m) { f.minutes = m; return f; },
    setShape:   function (s) { f.shape = s;   return f; },

    /** The one call that arms the belt. */
    commit: function () {
      if (f.control === 'casual') { global.Stride.choose(); return f; }
      if (f.control === 'routes') {
        // Nothing to arm the belt with if no route was picked.
        if (f.route) global.Stride.chooseRoute(f.route, f.loop);
        return f;
      }
      global.Stride.chooseGuided(f.shape, f.minutes);
      return f;
    },

    /* Fork (ernie/stride), EV9: the program picked on Clay's list, and the
       level, week and day chosen before BEGIN. Week and day are chosen by hand
       until progress is kept. */
    program: null,
    setProgram: function (p) {
      /* EV10: opens where this walker left off, on the first level they have
         a place in; a Guest, or somebody new to it, starts at week 1 day 1. */
      var level = (p.levels[0] || {}).id || '', pr = null;
      for (var i = 0; i < p.levels.length && !pr; i++) {
        pr = progProgress(p.id, p.levels[i].id);
        if (pr) level = p.levels[i].id;
      }
      f.program = { id: p.id, level: level, week: pr ? pr.week : 1, day: pr ? pr.day : 1 };
      return f.go('progstart');
    },

    /** EV10: straight to one session's start screen, from the summary's DO THIS ONE AGAIN. */
    openProgram: function (sel) {
      f.program = { id: sel.id, level: sel.level, week: sel.week, day: sel.day };
      return f.go('progstart');
    },

    back: function () {
      if (f.step === 'progsum') return f.go('programs');     // Fork (ernie/stride), EV10
      if (f.step === 'progstart') return f.go('programs');   // Fork (ernie/stride), EV9
      if (f.step === 'programs')  return f.go('control');    // Fork (ernie/stride), EV9
      if (f.step === 'plan')    return f.go('control');
      if (f.step === 'control') return f.go('profile');
      return f;
    }
  };
  lastFlow = f;   // Fork (ernie/stride), EV5: see physicalStart()
  return f;
}

/* Fork (ernie/stride), EV5: the treadmill's own START key on the "Who's up?"
   screen (owner 2027-01-01). Kotlin asks this only with no session and the
   screen awake (PhysicalStart.kt). It does exactly what a tap on the Guest tile
   and then the casual start does, through the page's own path: the theme's
   flow (setProfile → Stride.setWalker, setControl('casual') → commit →
   Stride.choose), or, in Original, which keeps its own picker, the hook that
   page registers (strideGuestStart). Guest is started only if the profile
   screen offers it: profiles() is the same list the tiles are drawn from, so
   allow_guest is respected the way the screen respects it. Answers 'guest',
   'noguest', 'notprofile' or 'nopage', which Kotlin logs. */
var lastFlow = null;

function physicalStart() {
  /* Settings or the Apps panel over the profile screen: not "on" it. */
  if (global.STRIDE_SETTINGS && global.STRIDE_SETTINGS.isOpen()) return 'notprofile';
  if (appsPanel && appsPanel.style.display !== 'none') return 'notprofile';
  if (profiles().indexOf('Guest') < 0) return 'noguest';
  if (lastFlow) {
    if (lastFlow.step !== 'profile') return 'notprofile';
    lastFlow.setProfile('Guest');
    lastFlow.setControl('casual');
    return 'guest';
  }
  if (typeof global.strideGuestStart === 'function') return global.strideGuestStart();
  return 'nopage';
}

/* ---- the route picker's two extra buttons ----------------------------------
   Every interface has BACK at the bottom left and BEGIN at the bottom right of
   the picker, and room for four big routes or two rows of four (`.many`). This puts "add or remove" between them,
   and "more" when there are over eight, as copies of that interface's own BACK
   button so they look like they belong. */
var PER_PAGE = 8, BIG = 4, bar = null, pageNo = 0;

function canFetch() {
  try { return typeof global.Stride.fetchRoute === 'function'; } catch (e) { return false; }
}
function routePage(all) {
  if (pageNo * PER_PAGE >= all.length) pageNo = 0;
  return all.slice(pageNo * PER_PAGE, (pageNo + 1) * PER_PAGE);
}
function manageRoutes() { global.STRIDE_SETTINGS.open('routes'); }
function routeCount() {
  try { return JSON.parse(global.Stride.routes() || '[]').length; } catch (e) { return 0; }
}

/** Call whenever the picker is shown, redrawn or left. `clear` forgets the chosen route. */
function routeBar(on, render, clear) {
  var back = document.getElementById('btnBack'), begin = document.getElementById('btnBegin');
  if (!bar) {
    if (!on) return;
    bar = { on: false };
    ['more', 'preview', 'browse', 'edit'].forEach(function (k) {   // Fork (ernie/stride), EV14: browse, preview
      var b = back.cloneNode(true);
      b.id = 'route-' + k;
      back.parentNode.insertBefore(b, back.nextSibling);
      bar[k] = b;
    });
    tap(bar.edit, manageRoutes);
    tap(bar.browse, openLibrary);   // Fork (ernie/stride), EV14: see section 6h
    tap(bar.preview, openPreview);  // Fork (ernie/stride), EV14: see section 6i
    tap(bar.more, function () { pageNo++; bar.clear(); bar.render(); });
    document.addEventListener('stride-settings-closed', function () {
      if (!bar.on) return;
      pageNo = 0;
      bar.clear();
      if (routeCount()) bar.render();
      else back.dispatchEvent(new Event('click', { bubbles: true }));
    });
  }
  bar.render = render;
  bar.clear = clear;
  var was = bar.on, n = on ? routeCount() : 0, two = n > PER_PAGE;
  bar.on = on;
  if (on && !was) pageNo = 0;
  var step = (document.getElementById('shapes') || document.getElementById('plans')).parentNode;
  step.classList.toggle('many', n > BIG);
  step.classList.toggle('few', !!on && n <= BIG);
  /* EV14: BROWSE sits between the other two when there is a library to ask,
     and PREVIEW after it when any route has a map, so the keys share the room
     between BACK and BEGIN up to four ways. */
  var shown = [bar.edit].concat(canBrowse() ? [bar.browse] : [], on && rmAnyShape() ? [bar.preview] : [],
                                two ? [bar.more] : []);
  var gap = 16, top = getComputedStyle(back).top, left = 0, wide = 0;
  if (on) {
    left = back.offsetLeft + back.offsetWidth + gap;
    wide = begin.offsetLeft - gap - left;
    wide = Math.min(320, (wide - gap * (shown.length - 1)) / shown.length);
  }
  [bar.edit, bar.browse, bar.preview, bar.more].forEach(function (b) {
    var i = shown.indexOf(b), show = on && i >= 0;
    b.classList.toggle('gone', !show);
    b.style.cssText = show ? 'display:' + getComputedStyle(back).display + ';position:absolute;right:auto;bottom:auto;margin:0;' +
      'min-width:0;max-width:none;padding-left:0;padding-right:0;text-align:center;white-space:nowrap;letter-spacing:.06em;' +
      'top:' + top + ';left:' + (left + i * (wide + gap)) + 'px;width:' + wide + 'px;height:' + back.offsetHeight + 'px' : 'display:none';
    (b.querySelector('.lab') || b).textContent = b === bar.more ? 'MORE ' + (pageNo + 1) + '/' + Math.ceil(n / PER_PAGE)
      : b === bar.browse ? 'BROWSE' : b === bar.preview ? 'PREVIEW' : canFetch() ? 'ADD OR REMOVE' : 'MY ROUTES';
  });
  rmKey();   // EV14: PREVIEW only while the chosen route has a map
  if (!on) { closeLibrary(true); closePreview(); }   // EV14: leaving the picker takes the library and the preview with it
  /* With nothing to pick, go straight to where routes come from: the library
     when there is one (EV14), Settings otherwise. */
  if (on && !was && !n) { if (canBrowse()) openLibrary(); else manageRoutes(); }
}

/* ===========================================================================
   3b. THE INTERFACES
   ---------------------------------------------------------------------------
   Every UI carries a settings screen that can reach the other four, so the
   list of what exists — and what each one looks like — is shared rather than
   copied five times.

   The sketches are 160×100 inline SVG, each drawn in its own palette. Inline
   because the console may boot offline and there is nowhere to fetch an image
   from; SVG rather than a screenshot because a thumbnail of a layout only has
   to say "big dials" or "one bright pill", and 300 bytes says that fine.
   =========================================================================== */

var UI_META = [
  /* The arcs below are drawn on the *same* stadium as the rail under them —
     top straight plus the right bend, which is exactly half the perimeter. An
     approximate arc reads as a mistake at this size, because the eye has the
     rail sitting right there to compare it against. */
  { id: 'original', name: 'Original', blurb: 'Oval track, big flanking numbers. The one it was built on.',
    sketch:
      '<rect width="160" height="100" fill="#0a1533"/>' +
      '<rect x="54" y="24" width="52" height="34" rx="17" fill="none" stroke="#16255a" stroke-width="1.5"/>' +
      '<path d="M71 24 H89 A17 17 0 0 1 89 58" fill="none" stroke="#39e0ff" stroke-width="2.5" stroke-linecap="round"/>' +
      '<circle cx="89" cy="58" r="2.5" fill="#eaf0ff"/>' +
      '<rect x="12" y="30" width="26" height="12" rx="2" fill="#eaf0ff" opacity=".85"/>' +
      '<rect x="122" y="30" width="26" height="12" rx="2" fill="#eaf0ff" opacity=".85"/>' +
      '<rect x="12" y="66" width="136" height="1" fill="#16255a"/>' +
      '<g fill="#16255a"><rect x="12" y="82" width="20" height="10" rx="5"/><rect x="36" y="82" width="20" height="10" rx="5"/>' +
      '<rect x="60" y="82" width="20" height="10" rx="5"/><rect x="84" y="82" width="20" height="10" rx="5"/>' +
      '<rect x="108" y="82" width="20" height="10" rx="5"/></g>' +
      '<rect x="132" y="82" width="16" height="10" rx="5" fill="#ff5c7a" opacity=".6"/>' },

  { id: 'ember', name: 'Ember', blurb: 'Warm near-black, hairlines, one amber light. Built for 6am.',
    sketch:
      '<rect width="160" height="100" fill="#0b0a09"/>' +
      '<rect x="54" y="22" width="52" height="36" rx="18" fill="none" stroke="#221f1c" stroke-width="1"/>' +
      '<path d="M62 22 H98 A18 18 0 0 1 106 40" fill="none" stroke="#e0a458" stroke-width="2" stroke-linecap="round"/>' +
      '<rect x="14" y="12" width="18" height="3" fill="#7c756b" opacity=".5"/>' +
      '<rect x="14" y="64" width="132" height="1" fill="#1c1917"/>' +
      '<g fill="#f4efe6" opacity=".7"><rect x="14" y="72" width="20" height="7"/><rect x="46" y="72" width="20" height="7"/>' +
      '<rect x="78" y="72" width="20" height="7"/><rect x="110" y="72" width="20" height="7"/></g>' +
      '<g fill="none" stroke="#2a2521"><rect x="14" y="86" width="26" height="9"/><rect x="44" y="86" width="20" height="9"/>' +
      '<rect x="68" y="86" width="20" height="9"/><rect x="92" y="86" width="20" height="9"/></g>' +
      '<rect x="120" y="86" width="26" height="9" fill="#e0553e"/>' },

  { id: 'cluster', name: 'Cluster', blurb: 'Machined dials and mono figures. An instrument cluster.',
    sketch:
      '<rect width="160" height="100" fill="#0d0f10"/>' +
      '<circle cx="46" cy="40" r="21" fill="none" stroke="#23282b" stroke-width="5"/>' +
      '<path d="M46 19 A21 21 0 0 1 63 51" fill="none" stroke="#6fd0e0" stroke-width="5" stroke-linecap="round"/>' +
      '<circle cx="114" cy="40" r="21" fill="none" stroke="#23282b" stroke-width="5"/>' +
      '<path d="M114 19 A21 21 0 0 1 130 30" fill="none" stroke="#e5b567" stroke-width="5" stroke-linecap="round"/>' +
      '<g fill="#141719"><rect x="12" y="74" width="32" height="16" rx="3"/><rect x="48" y="74" width="32" height="16" rx="3"/>' +
      '<rect x="84" y="74" width="32" height="16" rx="3"/></g>' +
      '<rect x="120" y="74" width="28" height="16" rx="3" fill="#d92d20"/>' },

  /* No oval on this one, because there isn't one: Daylight's casual hero is a
     lap count set enormous with a progress bar under it. A thumbnail showing a
     ring would be advertising the wrong interface. What it shows instead is
     what actually distinguishes it — paper, ink borders, editorial left-align,
     one big figure. */
  { id: 'daylight', name: 'Daylight', blurb: 'Warm paper and ink. The light one — bright rooms, older eyes.',
    sketch:
      '<rect width="160" height="100" fill="#eae6dc"/>' +
      '<rect x="11" y="12" width="138" height="2" fill="#1b1a17"/>' +
      '<text x="11" y="52" font-family="Helvetica,Arial,sans-serif" font-size="38" font-weight="700" fill="#1b1a17">2</text>' +
      '<rect x="11" y="60" width="88" height="7" fill="#dcd7c9"/>' +
      '<rect x="11" y="60" width="62" height="7" fill="#3d6b4a"/>' +
      '<rect x="112" y="22" width="37" height="18" rx="3" fill="#f6f3ea" stroke="#1b1a17" stroke-width="2"/>' +
      '<rect x="112" y="46" width="37" height="18" rx="3" fill="#f6f3ea" stroke="#1b1a17" stroke-width="2"/>' +
      '<g fill="#f6f3ea" stroke="#1b1a17" stroke-width="2"><rect x="11" y="78" width="30" height="14" rx="3"/>' +
      '<rect x="47" y="78" width="26" height="14" rx="3"/><rect x="79" y="78" width="26" height="14" rx="3"/></g>' +
      '<rect x="111" y="78" width="38" height="14" rx="3" fill="#c02b1d" stroke="#1b1a17" stroke-width="2"/>' },

  { id: 'pacer', name: 'Pacer', blurb: 'Violet and lime, chunky pills, plain-spoken. Hard to misread.',
    sketch:
      '<rect width="160" height="100" fill="#16121f"/>' +
      '<rect x="10" y="10" width="66" height="26" rx="13" fill="#211b2e"/>' +
      '<rect x="84" y="10" width="66" height="26" rx="13" fill="#211b2e"/>' +
      '<rect x="10" y="44" width="140" height="26" rx="13" fill="#1c1728"/>' +
      '<rect x="10" y="44" width="86" height="26" rx="13" fill="#c6f24e"/>' +
      '<g fill="#2b2340"><rect x="10" y="78" width="34" height="16" rx="8"/><rect x="48" y="78" width="30" height="16" rx="8"/>' +
      '<rect x="82" y="78" width="30" height="16" rx="8"/></g>' +
      '<rect x="116" y="78" width="34" height="16" rx="8" fill="#ff4d3d"/>' },

  { id: 'vista', name: 'Vista', blurb: 'A trail through the hills that lights up as you go. The sky keeps your time of day.',
    sketch:
      '<rect width="160" height="100" fill="#4a3f8f"/>' +
      '<rect y="26" width="160" height="20" fill="#e8788a"/><circle cx="58" cy="42" r="8" fill="#ffc46b"/>' +
      '<path d="M0 44 L30 38 L58 44 L92 34 L126 43 L160 38 V72 H0Z" fill="#4b5596"/>' +
      '<path d="M0 60 C40 52 70 44 104 42 S150 50 160 54 V72 H0Z" fill="#3c4a2c"/>' +
      '<path d="M66 72 C76 62 84 62 78 57 S92 50 98 48 S96 44 106 42" fill="none" stroke="#ffd08a" stroke-width="4" stroke-linecap="round"/>' +
      '<rect y="72" width="160" height="28" fill="#1c1a3d"/>' +
      '<g fill="#f1e0ca"><rect x="8" y="80" width="26" height="13" rx="4"/><rect x="38" y="80" width="20" height="13" rx="4"/>' +
      '<rect x="62" y="80" width="20" height="13" rx="4"/><rect x="86" y="80" width="26" height="13" rx="4"/></g>' +
      '<rect x="118" y="80" width="34" height="13" rx="4" fill="#dd3b45"/>' },

  { id: 'clay', name: 'Clay', blurb: 'Your workout, modelled in clay. The hills are your own, and a ball rolls every lap.',
    sketch:
      '<rect width="160" height="100" fill="#efebe0"/><circle cx="108" cy="46" r="11" fill="#e4605c"/>' +
      '<path d="M0 50 C24 38 44 40 70 52 S124 40 160 48 V100 H0Z" fill="#eba79b"/>' +
      '<path d="M0 64 C30 46 52 48 84 60 S136 50 160 46 V100 H0Z" fill="#74b3a5"/>' +
      '<path d="M-2 71 C30 53 52 55 84 67 S136 57 162 53" fill="none" stroke="#ece0cd" stroke-width="7"/>' +
      '<path d="M-2 71 C30 53 52 55 84 67" fill="none" stroke="#e4605c" stroke-width="7"/>' +
      '<path d="M60 100 C84 74 128 72 160 84 V100Z" fill="#2d6489"/>' +
      '<g fill="#1f5777"><rect x="12" y="12" width="28" height="14" rx="7"/><rect x="120" y="12" width="28" height="14" rx="7"/></g>' +
      '<g fill="#f7f3e9"><rect x="8" y="80" width="32" height="14" rx="5"/><rect x="44" y="80" width="32" height="14" rx="5"/>' +
      '<rect x="80" y="80" width="32" height="14" rx="5"/></g><rect x="116" y="80" width="36" height="14" rx="5" fill="#e4605c"/>' }
];

/** Ask the bridge what is actually in this build; fall back to all of them. */
function uiList() {
  try {
    return JSON.parse(global.Stride.availableUis());
  } catch (e) {
    return UI_META.map(function (u) { return u.id; });
  }
}

function currentUi() {
  try { return global.Stride.currentUi(); } catch (e) { return 'original'; }
}

/**
 * Everyone set up on this console, newest state every call.
 *
 * The welcome screen used to hold this as a literal — four names of one
 * household, in a file that ships to anybody. Worse than untidy: the coach is
 * now gated per person, so a name that exists on the picker but not in Settings
 * is a walker who silently gets no coaching and no history. The picker and the
 * store have to be the same list, and this is the only copy of it.
 *
 * Empty is a real answer, not a failure — a console nobody has set up yet.
 */
function people() {
  try {
    return JSON.parse(global.Stride.settingsJson()).people || [];
  } catch (e) {
    return [];
  }
}

function defaultWalker() {
  try {
    return JSON.parse(global.Stride.settingsJson()).default_walker || '';
  } catch (e) {
    return '';
  }
}

function allowGuest() {
  try {
    return JSON.parse(global.Stride.settingsJson()).allow_guest !== false;
  } catch (e) {
    return true;
  }
}

/* ===========================================================================
   4. TOUCH
   ---------------------------------------------------------------------------
   Fire on touchstart, not click: `click` waits for touch-end plus gesture
   disambiguation, which reads as an ignored press when you are mid-stride.
   Every tappable thing also wants `touch-action: manipulation` in CSS or the
   WebView spends ~300 ms deciding whether it was a double-tap.
   =========================================================================== */

/* Nothing counts as a press in the moment just after waking the screen — the
   tap that woke it was aimed at a dark panel, not at whatever is under it. */
var quietUntil = 0;
function suppress(ms) { quietUntil = Date.now() + (ms || 500); }
function justWoke() { return Date.now() < quietUntil; }

function tap(el, fn) {
  if (!el) return el;
  var handled = false;
  el.addEventListener('touchstart', function (e) {
    handled = true;
    el.classList.add('down');
    if (!justWoke()) fn(e);
    e.preventDefault();
  }, { passive: false });
  var up = function () { el.classList.remove('down'); };
  el.addEventListener('touchend', up);
  el.addEventListener('touchcancel', up);
  el.addEventListener('click', function (e) { if (!handled && !justWoke()) fn(e); });
  return el;
}

/* The two big buttons change job with the phase, the same way in every
   interface. Both `active` and `running` are accepted: they are the two names
   the pages use for a workout in progress.

   Red is COOL DOWN or STOP from the first step of any workout, warm-up
   included, as Settings says. Once cooling down it
   is always STOP, so there is never a moment with no way to stop the belt. */
function live(phase) { return phase === 'active' || phase === 'running'; }
function leadLabel(phase) {
  return phase === 'warmup' ? 'SKIP'
    : phase === 'paused' || phase === 'cooldown' ? 'RESUME' : 'PAUSE';
}
function pressLead(phase) {
  if (phase === 'warmup') global.Stride.skipWarmup();
  else if (phase === 'paused' || phase === 'cooldown') global.Stride.resume();
  else if (live(phase)) global.Stride.pause();
}
function redLabel(phase) {
  mi();
  return redCools && (live(phase) || phase === 'warmup') ? 'COOL DOWN' : 'STOP';
}
/** @return true if this press paused the workout, so the page should ask what next. */
function pressRed(phase) {
  if (redLabel(phase) === 'COOL DOWN') { global.Stride.coolDown(); return false; }
  if (!live(phase) && phase !== 'warmup' && phase !== 'cooldown' && phase !== 'paused') return false;
  global.Stride.pause();
  return true;
}

/* A gentle stop takes seconds, and the pause screen covers STOP while it does.
   So its END button is STOP NOW until the belt is at rest. */
var slowing = false;
function pausedEnd(labelEl, ramping, label) {
  slowing = ramping === 'stopping';
  labelEl.textContent = slowing ? 'STOP NOW' : label;
  return slowing;
}
/** @return true if this press ended the workout. */
function pressEnd() {
  if (slowing) { global.Stride.pause(); return false; }
  global.Stride.end();
  return true;
}

/* Fine on a tap, coarse on a hold, the way the physical buttons behave.
   A flat coarse repeat was 3.6 km/h per second and the target "just took off";
   a uniformly slow one made a deliberate run to 18 km/h tedious. So it
   accelerates — gentle for the first second, quicker the longer you hold. */
var HOLD_MS = 550, REPEAT_START_MS = 420, REPEAT_MIN_MS = 110, REPEAT_DECAY = 0.82;

function stepper(el, fn, fine, coarse) {
  if (!el) return el;
  var holdTimer = null, repeatTimer = null, handled = false;
  function begin() {
    if (justWoke()) return;
    fn(fine);
    var gap = REPEAT_START_MS;
    function again() {
      fn(coarse);
      gap = Math.max(REPEAT_MIN_MS, gap * REPEAT_DECAY);
      repeatTimer = setTimeout(again, gap);
    }
    holdTimer = setTimeout(again, HOLD_MS);
  }
  function end() {
    clearTimeout(holdTimer); clearTimeout(repeatTimer);
    holdTimer = repeatTimer = null;
    el.classList.remove('down');
  }
  el.addEventListener('touchstart', function (e) {
    handled = true; el.classList.add('down'); begin(); e.preventDefault();
  }, { passive: false });
  el.addEventListener('touchend', end);
  el.addEventListener('touchcancel', end);
  el.addEventListener('mousedown',  function () { if (!handled) begin(); });
  el.addEventListener('mouseup',    function () { if (!handled) end(); });
  el.addEventListener('mouseleave', function () { if (!handled) end(); });
  return el;
}

/**
 * Hold-to-continue, for the safety-key screen. A single tap must not clear an
 * alarm that means the belt cut out under someone.
 *
 * @param onProgress optional, called with 0..1 so the UI can fill something.
 */
function hold(el, ms, fn, onProgress) {
  if (!el) return el;
  var startedAt = 0, timer = null, raf = null;
  function tick() {
    var p = Math.min(1, (Date.now() - startedAt) / ms);
    if (onProgress) onProgress(p);
    if (p < 1) raf = setTimeout(tick, 50);
  }
  function begin(e) {
    if (justWoke()) return;
    startedAt = Date.now();
    el.classList.add('down');
    timer = setTimeout(function () { stop(); fn(); }, ms);
    tick();
    if (e && e.preventDefault) e.preventDefault();
  }
  function stop() {
    clearTimeout(timer); clearTimeout(raf);
    timer = raf = null;
    el.classList.remove('down');
    if (onProgress) onProgress(0);
  }
  el.addEventListener('touchstart', begin, { passive: false });
  el.addEventListener('touchend', stop);
  el.addEventListener('touchcancel', stop);
  el.addEventListener('mousedown', begin);
  el.addEventListener('mouseup', stop);
  el.addEventListener('mouseleave', stop);
  return el;
}

/* ===========================================================================
   5. FORMATTING
   =========================================================================== */

function mmss(s) {
  s = Math.max(0, Math.round(s || 0));
  var h = Math.floor(s / 3600), m = Math.floor(s % 3600 / 60), sec = s % 60;
  var mm = h ? (m < 10 ? '0' + m : '' + m) : '' + m;
  return (h ? h + ':' : '') + mm + ':' + (sec < 10 ? '0' + sec : sec);
}

/* 3201 -> "3,201". By hand rather than toLocaleString so it cannot depend on
   whatever ICU data this 2020-vintage WebView happens to ship with. */
function nf(n) {
  return String(Math.round(n || 0)).replace(/\B(?=(\d{3})+(?!\d))/g, ',');
}

/* Units. Settings → Display stores "km" or "mi"; the board is metric either
   way, so this only changes what is drawn. settingsJson() builds the whole
   settings document, so it is read through the bridge at most once a second
   rather than on every repaint. */
var MI_PER_KM = 0.621371;
var M_PER_MI = 1609.344;
var KM_PER_MI = 1.609344;
var unitsAt = 0, unitsMi = false, warmKph = 2, sleepMin = 5, redCools = true;
var boardLim = { minKph: 0, maxKph: 19, minGrade: -3, maxGrade: 12 };
var progCfgOn = true, progCfgEvery = true;   // Fork (ernie/stride), EV9: see section 6f
function mi() {
  var now = Date.now();
  if (now - unitsAt > 1000) {
    unitsAt = now;
    try {
      var cfg = JSON.parse(global.Stride.settingsJson());
      unitsMi = cfg.units === 'mi';
      warmKph = cfg.warmup_kph > 0 ? cfg.warmup_kph : 2;
      sleepMin = cfg.sleep_min > 0 ? cfg.sleep_min : 5;
      redCools = cfg.red_button !== 'stop';
      progCfgOn = cfg.programs_on !== false;               // Fork (ernie/stride), EV9
      progCfgEvery = cfg.program_banner_every !== false;   // Fork (ernie/stride), EV9
    }
    catch (e) { /* no bridge (a browser): stay metric, 2 km/h, 5 min sleep */ }
    try {
      var lim = JSON.parse(global.Stride.boardLimits());
      if (lim && lim.maxKph > 0) boardLim = lim;
    }
    catch (e) { /* browser stub: keep defaults */ }
  }
  return unitsMi;
}

/** Universal idle timeout before Stage 1 dim sleep, from Settings → Display. */
function sleepMs() {
  mi();
  return sleepMin * 60 * 1000;
}

/** Stage 2 sleep hides the dim clock text so pixels stay pure black behind backlight-off. */
function setDeepSleep(on) {
  var el = document.getElementById('sleep');
  if (!el) return;
  var kids = el.children;
  for (var i = 0; i < kids.length; i++) {
    if (!kids[i].classList || !kids[i].classList.contains('wakeask')) {
      kids[i].style.opacity = on ? '0' : '';
    }
  }
}

/** Reported board speed/grade range, with C1750 defaults until the board answers. */
function limits() { mi(); return boardLim; }

/** Convert a SPEED +/- step (0.1 or 0.5 in the active unit) to a km/h delta. */
function speedStep(d) { return mi() ? d * KM_PER_MI : d; }

/** Belt speed from km/h to whatever the screen is set to. */
function spd(kph, dp) {
  return ((kph || 0) * (mi() ? MI_PER_KM : 1)).toFixed(dp == null ? 1 : dp);
}
function spdUnit() { return mi() ? 'mph' : 'km/h'; }

/** The warm-up speed from Settings → Treadmill, as a phrase: "2 km/h",
 *  "1.5 mph". The trailing ".0" is dropped so a round number reads round. */
function warmupText() {
  var v = spd(warmKph);
  return String(+v) + ' ' + spdUnit();
}
function distUnit() { return mi() ? 'mi' : 'km'; }

/** Metres to miles, two decimals for the same reason as [km]. */
function miles(m, dp) { return ((m || 0) / M_PER_MI).toFixed(dp == null ? 2 : dp); }

/** A distance already in km, with its unit, for the route cards. */
function kmText(k) {
  return mi() ? (k * MI_PER_KM).toFixed(2) + ' mi' : k.toFixed(2) + ' km';
}

/** Metres to km, or to miles when the screen is set to them. Two decimals by
 *  default: at walking pace one decimal sits still for two minutes at a
 *  time, which reads as a frozen display. */
function km(m, dp) {
  return mi() ? miles(m, dp) : ((m || 0) / 1000).toFixed(dp == null ? 2 : dp);
}

/* Fork (ernie/stride), EV6: the route sign carries icons because the owner
   read its grade as progress. Two numbers, each behind a small inline SVG in
   currentColor (the page colours it with its accent): a slope for the grade,
   a flag for how far along the course the marker is. SVG, not emoji or font
   glyphs, so every theme's WebView draws the same shape. Sitting inline at
   the default vertical-align, each icon's foot rests on the text baseline. */
var SIGN_SLOPE = '<svg class="sg-i" width="16" height="14" viewBox="0 0 16 14" aria-hidden="true">' +
  '<path d="M1 13H15V2Z" fill="currentColor"/></svg>';
var SIGN_FLAG = '<svg class="sg-i" width="12" height="15" viewBox="0 0 12 15" aria-hidden="true">' +
  '<rect x="1" y="1" width="1.6" height="14" fill="currentColor"/>' +
  '<path d="M2.6 1.5H11L8.6 4.5L11 7.5H2.6Z" fill="currentColor"/></svg>';

/**
 * Whole percent of the course done, from the same fraction the path marker is
 * drawn at. 100 only once the course is done: a round-up to 100 with metres
 * still to walk would say "finished" early, so short of the end it stops at 99.
 */
function progressPct(done, total) {
  if (!(total > 0)) return 0;
  if (done >= total) return 100;
  return Math.min(99, Math.round(Math.max(0, done) / total * 100));
}

/** The sign's number line: slope + grade (left out when there is none, at the
 *  finish), then flag + progress. `grade` is printed as the pages always did. */
function signPairs(grade, pct) {
  var out = '';
  if (grade !== '' && grade != null) {
    out += '<span class="sg-p">' + SIGN_SLOPE + '<span class="sg-n">' + grade + '%</span></span>';
  }
  return out + '<span class="sg-p">' + SIGN_FLAG + '<span class="sg-n">' + pct + '%</span></span>';
}

/* Static unit labels in the markup carry data-u="speed" | "dist" | "distm"
   ("distm" is metres, or miles), or "speedU" / "distU" for the upper-case
   labels some screens use. Re-applied every second so a change made on
   the settings screen shows without a reload. */
function applyUnits() {
  var els = document.querySelectorAll('[data-u]');
  for (var i = 0; i < els.length; i++) {
    var k = els[i].getAttribute('data-u');
    var t = k === 'speed'  ? spdUnit()
          : k === 'speedU' ? spdUnit().toUpperCase()
          : k === 'dist'   ? distUnit()
          : k === 'distU'  ? distUnit().toUpperCase()
          : k === 'distm'  ? (mi() ? 'mi' : 'm')
          : k === 'warmup' ? warmupText() : null;
    if (t === null || els[i].textContent.trim() === t) continue;
    els[i].textContent = (/^\s/.test(els[i].textContent) ? ' ' : '') + t;
  }
}
if (typeof document !== 'undefined') {
  document.addEventListener('DOMContentLoaded', applyUnits);
  setInterval(applyUnits, 1000);
}

var FAN_NAMES = ['OFF', 'LOW', 'MEDIUM', 'HIGH', 'AUTO'];
function fanName(n) { return FAN_NAMES[n] || 'OFF'; }
/** The control row's own label: "OFF" or "2 OF 4". */
function fanLabel(n) { return n === 4 ? 'AUTO' : n ? n + ' OF 3' : 'OFF'; }

/* ===========================================================================
   6. THE BRIDGE
   ---------------------------------------------------------------------------
   `Stride` is the @JavascriptInterface object MainActivity injects. Stubbing
   it here means every UI opens standalone in a desktop browser without each
   one carrying its own copy of the stub.
   =========================================================================== */

var BRIDGE = ['choose', 'chooseGuided', 'chooseRoute', 'skipWarmup', 'skipCooldown', 'pause',
              'setSpeed',
              'resume', 'coolDown', 'end', 'home', 'speed', 'incline', 'fan', 'setFan',
              'setWalker', 'ackDmk', 'hushCoach', 'dim', 'setUi', 'wakeBoard', 'askForBoard'];

/** @return true if this page is running without the console behind it. */
function stub() {
  if (global.Stride && global.Stride.pause) return false;
  var s = {};
  BRIDGE.forEach(function (name) {
    s[name] = function () {
      var args = Array.prototype.slice.call(arguments);
      console.log('Stride.' + name, args);
    };
  });
  /* The two that return something. On a desktop every UI is "available", which
     is what you want when you are comparing them side by side in a browser. */
  /* The machine is awake on a desktop, unless you are here to look at the
     wake step — `?asleep=1` opens on a console whose board has gone to sleep,
     and the pretend board comes back a second and a half after WAKE, the way
     a real one does. `?asleep=dead` never comes back, which is the branch
     that is otherwise only reachable by unplugging a treadmill. */
  var pretendWake = /(^|[?&])asleep=/.test(global.location.search) ? 'asleep' : 'awake';
  var pretendDead = /(^|[?&])asleep=dead/.test(global.location.search);
  s.wakeState = function () { return pretendWake; };
  s.wakeBoard = function () {
    pretendWake = 'waking';
    if (pretendDead) return;
    global.setTimeout(function () { pretendWake = 'awake'; }, 1500);
  };

  /* `?board=permission` (or missing, starting, silent) opens on a console with
     no treadmill to start. ASK AGAIN gets it, a second later. */
  var pretendBoard = (/[?&]board=([a-z]+)/.exec(global.location.search) || [])[1] || 'ready';
  s.boardState = function () { return pretendBoard; };
  s.askForBoard = function () {
    pretendBoard = 'asking';
    global.setTimeout(function () { pretendBoard = 'ready'; }, 1000);
  };

  var pretendUi = 'original';
  s.currentUi = function () { return pretendUi; };
  s.availableUis = function () {
    return '["original","ember","cluster","daylight","pacer","vista","clay"]';
  };
  s.setUi = function (name) { pretendUi = name; console.log('Stride.setUi', name); };
  /* Fork (ernie/stride): the Apps panel opens empty on a desktop. */
  s.apps = function () { return '[]'; };
  s.launchApp = function () { return false; };
  s.setAppHidden = function (pkg, hidden) { console.log('Stride.setAppHidden', pkg, hidden); };
  /* Fork (ernie/stride): the desktop is an upstream build, so no -EV suffix. */
  s.about = function () { return JSON.stringify({ version: '1.0.3' }); };

  /* Two routes on the desktop, so the third control card and the route list can
     be designed and reviewed in a browser. Real ones come from the phone, and
     the shape matches RouteStore.swift exactly: segments are
     [startM, endM, incline] triples. */
  /* Fork (ernie/stride), EV14: a pretend route library, so BROWSE, the filter
     and GET can be reviewed in a browser. `?library=off` answers the way a
     console with no network does. What GET fetches joins the routes above. */
  var pretendLib = [
    { id: 'toronto-10k', name: 'Toronto Marathon 10K', area: 'Toronto, Canada',
      desc: 'The 2027 race course at Exhibition Place: one flat loop of 10.1 km.',
      distance_m: 10100, climb_m: 9, file: 'gpx/toronto-10k.gpx', bytes: 190000, points: 1010 },
    { id: 'high-park', name: 'High Park hills', area: 'Toronto, Canada', desc: 'Up from the pond and round the ravine.',
      distance_m: 4200, climb_m: 64, file: 'gpx/high-park.gpx', bytes: 84000, points: 420 },
    { id: 'seawall', name: 'Stanley Park seawall', area: 'Vancouver, Canada', desc: 'Flat, with the water the whole way.',
      distance_m: 9300, climb_m: 6, file: 'gpx/seawall.gpx', bytes: 160000, points: 930 }
  ], pretendGot = [];
  var libraryOff = /(^|[?&])library=off/.test(global.location.search);
  s.libraryRoutes = function () {
    global.setTimeout(function () {
      var have = pretendGot.map(function (r) { return r.library_id; });
      global.STRIDE.libraryListed(libraryOff ? { ok: false, error: 'no network' } : {
        ok: true, stale: false, license: 'CC BY 4.0',
        routes: pretendLib.map(function (e) {
          var o = JSON.parse(JSON.stringify(e));
          o.onConsole = have.indexOf(e.id) >= 0;
          return o;
        })
      });
    }, 400);
  };
  s.libraryFetch = function (id) {
    global.setTimeout(function () {
      var e = pretendLib.filter(function (x) { return x.id === id; })[0];
      if (!e) { global.STRIDE.libraryFetched({ ok: false, id: id, error: 'route not found' }); return; }
      var r = { id: 'gpx-' + id, name: e.name, library_id: id, area: e.area, source: 'gpx', loop: id === 'toronto-10k',
                distance_m: e.distance_m, climb_m: e.climb_m, segments: [[0, e.distance_m, 0]], hasShape: true };
      pretendGot = [r].concat(pretendGot.filter(function (x) { return x.id !== r.id; }));
      global.STRIDE.libraryFetched({ ok: true, id: id, route: r });
    }, 900);
  };
  s.removeRoute = function (id) { pretendGot = pretendGot.filter(function (x) { return x.id !== id; }); };

  /* EV14: the route map on a desktop. A fetched route gets a made-up track
     near where its name says (a loop round Exhibition Place for the 10K, a
     line with hills for the others), so PREVIEW can be reviewed in a
     browser. The tiles come straight from the tile server, the one host the
     console itself ever asks. */
  s.tileBase = function () { return 'https://tile.openstreetmap.org/'; };
  s.routeShape = function (id) {
    global.setTimeout(function () {
      var libId = String(id).replace(/^gpx-/, ''), got = pretendGot.some(function (x) { return x.id === id; });
      if (!got) { global.STRIDE.routeShaped({ ok: false, id: id }); return; }
      var loop = libId === 'toronto-10k', shape = [], ele = [], m = 0, prev = null, R = 6371000, rad = Math.PI / 180;
      for (var i = 0; i <= 400; i++) {
        var t = i / 400, a = t * 2 * Math.PI;
        var p = loop ? [43.6335 + 0.006 * Math.sin(a), -79.4180 + 0.02 * Math.cos(a) - 0.02]
                     : [43.6460 + 0.02 * t, -79.4630 + 0.004 * Math.sin(t * 6)];
        if (prev) {
          var dl = (p[0] - prev[0]) * rad, dn = (p[1] - prev[1]) * rad;
          var h = Math.sin(dl / 2) * Math.sin(dl / 2) + Math.cos(prev[0] * rad) * Math.cos(p[0] * rad) * Math.sin(dn / 2) * Math.sin(dn / 2);
          m += 2 * R * Math.asin(Math.sqrt(h));
        }
        prev = p;
        shape.push([p[0], p[1], m]);
        ele.push([m, loop ? 76 + 2 * Math.sin(t * 12) : 90 + 30 * Math.sin(t * 3.1)]);
      }
      global.STRIDE.routeShaped({ ok: true, id: id, shape: shape, elevation: ele, loop: loop, distance_m: m });
    }, 300);
  };

  s.routes = function () {
    return JSON.stringify(pretendGot.concat([
      { id: 'demo-river', name: 'Friday river loop', distance_m: 5060,
        climb_m: 18, difficulty: 1.0,
        segments: [[0,900,0],[900,1400,1],[1400,2100,2],[2100,2600,1],
                   [2600,3400,0],[3400,3900,-1],[3900,4500,0],[4500,5060,1]] },
      { id: 'demo-hill', name: 'Thursday the hill', distance_m: 3030,
        climb_m: 68, difficulty: 1.0,
        segments: [[0,200,6],[200,700,8],[700,1100,5],[1100,1600,2],
                   [1600,2100,-2],[2100,2500,-3],[2500,3030,0]] }
    ]));
  };
  /* Fork (ernie/stride), EV9: one program on the desktop, so the picker,
     start screen and banner can be reviewed in a browser, on every theme
     since EV13. Same shape as
     Stride.programs() and Stride.programSession() on the console. */
  s.programs = function () {
    return JSON.stringify([{ id: 'hills', name: 'Hill walk', version: 1, maxKph: 7, builtin: true,
      levels: [{ id: 'beginner', name: 'Beginner', maxKph: 6 }, { id: 'advanced', name: 'Advanced', maxKph: 7 }],
      weeks: [{ week: 1, days: [{ sec: 1800, m: 0, steps: 12 }, { sec: 1800, m: 0, steps: 12 }, { sec: 1800, m: 0, steps: 12 }] },
              { week: 2, days: [{ sec: 2100, m: 0, steps: 14 }, { sec: 2100, m: 0, steps: 14 }, { sec: 2100, m: 0, steps: 14 }] }] }]);
  };
  s.programSession = function () {
    var out = [{ kind: 'warmup', label: 'Warm-up', sec: 300, m: 0, kph: 4.8, grade: 0, hrLo: 0, hrHi: 0 }];
    for (var i = 0; i < 5; i++) out.push(
      { kind: 'work', label: 'Work', sec: 120, m: 0, kph: 5, grade: 3, hrLo: 0, hrHi: 0 },
      { kind: 'rest', label: 'Rest', sec: 120, m: 0, kph: 5, grade: 0, hrLo: 0, hrHi: 0 });
    out.push({ kind: 'cooldown', label: 'Cool-down', sec: 300, m: 0, kph: 4.8, grade: 0, hrLo: 0, hrHi: 0 });
    return JSON.stringify(out);
  };
  s.chooseProgram = function () { console.log('Stride.chooseProgram', [].slice.call(arguments)); return true; };
  /* EV10: day 1 done on the desktop, so the done marks and SKIP can be seen. */
  var pretendAt = { week: 1, day: 2, done: [[1, 1]], complete: false };
  s.programProgress = function () { return JSON.stringify(pretendAt); };
  s.skipProgramDay = function () {
    if (pretendAt.day < 3) pretendAt.day++;
    else if (pretendAt.week < 2) { pretendAt.week = 2; pretendAt.day = 1; }
    return JSON.stringify(pretendAt);
  };
  s.programSummary = function () {
    return JSON.stringify([{ id: 'hills', level: 'beginner', name: 'Hill walk', levelName: 'Beginner',
      week: pretendAt.week, day: pretendAt.day, done: pretendAt.done, complete: false, started: true,
      sessions: pretendAt.done.length, runs: 2, weeks: [[1, 3], [2, 3]],
      last: [{ week: 1, day: 1, started_epoch_ms: Date.now() - 86400000, sec: 1812, m: 2480, avg_kph: 4.9,
               max_grade: 3, kcal: 131, completed: true, ended_early: false, scale_avg: 96 },
             { week: 1, day: 1, started_epoch_ms: Date.now() - 3 * 86400000, sec: 420, m: 540, avg_kph: 4.6,
               max_grade: 3, kcal: 28, completed: false, ended_early: true, scale_avg: 100 }] }]);
  };
  s.resetProgram = function () { console.log('Stride.resetProgram', [].slice.call(arguments)); };
  s.restartSession = function (id, level, week, day) { pretendAt.week = week; pretendAt.day = day; return JSON.stringify(pretendAt); };
  s.resumePlan = function () { console.log('Stride.resumePlan'); };
  s.stopProgram = function () { console.log('Stride.stopProgram'); };
  global.Stride = s;
  return true;
}

/* ===========================================================================
   6b. WAKING THE MACHINE
   ---------------------------------------------------------------------------
   Two things on this console sleep, and the tap only ever woke one of them.

   The panel dims itself after five idle minutes; each UI owns that, because
   each owns its own sleep screen. The control board runs an idle timer of its
   own that STRIDE does not set, and when it expires the machine goes dormant —
   FitPro.Mode.SLEEP, which the HUD reads every poll and used to render as a
   shrug. Come back after a week away and everything looks right: the screen
   lights, the buttons answer, and the belt will not move for anything.

   iFit's own console had the step this restores. A tap woke the display, and
   then it asked, separately, whether to wake the machine as well. Keeping the
   two apart is right and not merely nostalgic: waking the board spins a motor
   controller up in a dark room, and somebody walking past to read the clock
   has not asked for that.

   So the tap always wakes the panel. If the board is already up — the ordinary
   morning — nothing else happens and the tap is the whole gesture, exactly as
   it has always been. The question is only put when there is something to ask.
   =========================================================================== */

var WAKE_POLL_MS = 300;
var WAKE_LINES = {
  asleep:      ['The treadmill is asleep.',
                'The screen is awake. Wake the machine as well?'],
  waking:      ['Waking the machine\u2026', 'It takes a moment to come back.'],
  unreachable: ['The machine did not answer.',
                'Switch it off at the wall, wait a moment, and switch it back on.']
};

/* One wake at a time. Every press inside the question also reaches the
   overlay's own tap handler underneath it, and without this each one would
   tear down the exchange it was answering. */
var wakeBusy = false;

/**
 * The tap on a sleeping console.
 *
 * Always wakes the panel. Calls `done` — the UI's own "put the sleep screen
 * away" — either immediately, when the machine is up and there is nothing to
 * ask, or once the question has been answered one way or the other.
 */
function wakeStep(overlay, done) {
  /* Unconditionally and first: whatever gets decided about the machine, the
     tap that arrived was aimed at a dark screen. */
  Stride.dim(false);
  setDeepSleep(false);
  if (wakeBusy) return;
  if (!overlay || Stride.wakeState() === 'awake') { done(); return; }
  wakeBusy = true;

  var ask = overlay.querySelector('.wakeask');
  if (!ask) {
    /* Built here rather than in five documents, and styled inline for the same
       reason: this is one question with one answer, and the five sleep screens
       are all but identical — a dark field with a clock on it. Deliberately
       colourless, so it does not have to pick a side between five accents. */
    ask = document.createElement('div');
    ask.className = 'wakeask';
    ask.style.cssText = 'position:absolute;top:0;right:0;bottom:0;left:0;' +
      'display:flex;flex-direction:column;align-items:center;justify-content:center;' +
      'text-align:center;color:#d6d1cb;font-weight:200;z-index:1';
    ask.innerHTML =
      '<div class="wt" style="font-size:44px;letter-spacing:.01em"></div>' +
      '<div class="ws" style="margin-top:20px;font-size:20px;color:#837d75"></div>' +
      '<div class="wb" style="margin-top:54px;display:flex"></div>';
    overlay.appendChild(ask);
  }

  /* The clock and "tap to wake" belong to the sleeping screen, not to this
     one. Hidden rather than removed — they are the UI's markup, and they go
     back exactly as they were. */
  var hidden = [];
  for (var i = 0; i < overlay.children.length; i++) {
    if (overlay.children[i] === ask) continue;
    hidden.push(overlay.children[i]);
    overlay.children[i].style.visibility = 'hidden';
  }

  var timer = null;

  function button(label, fn) {
    var b = document.createElement('div');
    b.style.cssText = 'margin:0 14px;padding:0 46px;height:84px;line-height:84px;' +
      'font-size:19px;letter-spacing:.22em;border:1px solid #4d4841;color:#d6d1cb;' +
      'touch-action:manipulation';
    b.textContent = label;
    return tap(b, fn);
  }

  function show(state, buttons) {
    ask.querySelector('.wt').textContent = WAKE_LINES[state][0];
    ask.querySelector('.ws').textContent = WAKE_LINES[state][1];
    var row = ask.querySelector('.wb');
    row.innerHTML = '';
    buttons.forEach(function (b) { row.appendChild(b); });
    ask.style.display = 'flex';
    /* The finger that opened this is still on the glass, over whichever
       button has just been drawn under it. Same rule as waking the screen. */
    suppress(400);
  }

  function close() {
    if (timer) { global.clearInterval(timer); timer = null; }
    ask.style.display = 'none';
    hidden.forEach(function (c) { c.style.visibility = ''; });
    wakeBusy = false;
    done();
  }

  show('asleep', [
    button('WAKE', function () {
      Stride.wakeBoard();
      show('waking', []);
      timer = global.setInterval(function () {
        var state = Stride.wakeState();
        if (state === 'awake') { close(); return; }
        if (state === 'unreachable') {
          global.clearInterval(timer);
          timer = null;
          show('unreachable', [button('CLOSE', close)]);
        }
      }, WAKE_POLL_MS);
    }),
    button('NOT NOW', close)
  ]);
}

/* ===========================================================================
   6c. NO TREADMILL TO START
   ---------------------------------------------------------------------------
   Until the board connects there are no frames, so no interface has anything
   to draw a warning from, and a START that went nowhere looked like a START
   that was ignored. This panel is shared for the same reason the wake question
   is. It opens by itself when there is something to do about it, and whenever
   the console refuses a start. It closes by itself once the board is there.
   =========================================================================== */

var BOARD_POLL_MS = 1000;
var BOARD_LINES = {
  permission: ['STRIDE needs permission to use the treadmill.',
               'When Android asks, tick \u201cAlways\u201d and tap OK.'],
  asking:     ['Waiting for permission to use the treadmill.',
               'When Android asks, tick \u201cAlways\u201d and tap OK.'],
  missing:    ['STRIDE can\u2019t find the treadmill.',
               'Switch it off at the wall, wait a moment, and switch it back on.'],
  openfailed: ['STRIDE could not open the treadmill\u2019s USB connection.',
               'Close any other app using the treadmill, then try again.'],
  starting:   ['Connecting to the treadmill\u2026', 'This takes a few seconds.'],
  silent:     ['The treadmill did not answer.',
               'Switch it off at the wall, wait a moment, and switch it back on.']
};

var boardPanel = null, boardShown = '', boardTimer = null, boardClosed = false;

function boardHide() {
  if (boardPanel) boardPanel.style.display = 'none';
  boardShown = '';
}

function boardShow(state) {
  if (boardShown === state || !BOARD_LINES[state]) return;
  if (!boardPanel) {
    boardPanel = document.createElement('div');
    /* Under every sleep screen (z-index 80), over everything else. */
    boardPanel.style.cssText = 'position:absolute;top:0;right:0;bottom:0;left:0;' +
      'display:flex;flex-direction:column;align-items:center;justify-content:center;' +
      'text-align:center;background:#100f0e;color:#d6d1cb;font-weight:200;z-index:79';
    document.body.appendChild(boardPanel);
  }
  boardPanel.innerHTML =
    '<div style="font-size:44px;letter-spacing:.01em">' + BOARD_LINES[state][0] + '</div>' +
    '<div style="margin-top:20px;font-size:22px;color:#a39c93">' + BOARD_LINES[state][1] + '</div>' +
    '<div class="bb" style="margin-top:54px;display:flex"></div>';
  function button(label, fn) {
    var b = document.createElement('div');
    b.style.cssText = 'margin:0 14px;padding:0 46px;height:84px;line-height:84px;' +
      'font-size:19px;letter-spacing:.22em;border:1px solid #4d4841;touch-action:manipulation';
    b.textContent = label;
    boardPanel.querySelector('.bb').appendChild(tap(b, fn));
  }
  if (state === 'permission' || state === 'asking' || state === 'openfailed') {
    button(state === 'openfailed' ? 'RETRY' : 'ASK AGAIN', function () {
      boardClosed = false;
      suppress(400);
      boardHide();
      global.Stride.askForBoard();
    });
  }
  button('CLOSE', function () { boardClosed = true; suppress(400); boardHide(); });
  boardPanel.style.display = 'flex';
  boardShown = state;
  /* The finger that pressed START is still on the glass. */
  suppress(400);
}

function boardCheck() {
  var state = global.Stride.boardState();
  if (state === 'ready') {
    boardHide();
    global.clearInterval(boardTimer);
    boardTimer = null;
    return;
  }
  if (boardShown) { boardShow(state); return; }
  /* Android's own box is up, or about to be; or it is an ordinary start-up. */
  if (boardClosed || state === 'asking' || state === 'starting') return;
  boardShow(state);
}

function boardWatch() {
  if (!boardTimer) boardTimer = global.setInterval(boardCheck, BOARD_POLL_MS);
}

/** The console refused a start. Say why, whatever was closed before. */
function boardTrouble() {
  boardClosed = false;
  boardShow(global.Stride.boardState());
  boardWatch();
}

if (typeof document !== 'undefined') {
  document.addEventListener('DOMContentLoaded', function () {
    if (global.Stride && global.Stride.boardState) boardWatch();
  });
}

/* ===========================================================================
   6d. APPS  (Fork, ernie/stride)
   ---------------------------------------------------------------------------
   The other apps on the console, one tap away: `btnApps` on the profile screen
   and `btnAppsLive` in the workout bar, in every theme. Built like the board
   panel above, with inline styles. The list is whatever is installed; Kotlin
   filters it (see AppList.kt). A workout keeps running behind the app that
   opens, held by the keep-alive service (KeepAliveService.kt).

   Themed (owner 2027-01-01): colours come from the page's own :root custom
   properties, read with getComputedStyle when the panel opens. The themes name
   them differently, so each colour is the first candidate the page defines
   (APPS_VARS); a missing one keeps the old neutral value (APPS_NEUTRAL, which
   is exactly the colourless panel this used to be). The font is the page's
   body font. The corner radius is not a variable in any page, so it is a
   table (APPS_RADIUS), the same numbers as HudTheme in WorkoutHud.kt.

   Rows answer on lift, not on touchstart like `tap`: the list scrolls, and a
   finger that drags it must not open whatever it landed on.
   =========================================================================== */

var appsPanel = null;

/* First present name wins. `base` sits under `surface`, so a translucent
   surface (ember --panel, vista --glass) is drawn over the theme's own
   background rather than over whatever screen the panel covers. */
var APPS_VARS = {
  text: ['--ink'],
  dim: ['--dim', '--ink-dim'],
  surface: ['--panel', '--card', '--glass', '--bg-1'],
  base: ['--bg', '--bg-0', '--paper', '--dock'],
  accent: ['--accent', '--coral', '--amber'],
  border: ['--line', '--rule', '--track-line']
};
var APPS_NEUTRAL = {
  text: '#d6d1cb', dim: '#a39c93', surface: '#100f0e', base: '#100f0e',
  accent: '#4d4841', border: '#2a2724'
};
/* Page px: clay .sum .card, cluster .sum .grid .cell, daylight .card,
   ember .card, original .card, pacer .tele .cell, vista .panel. */
var APPS_RADIUS = { clay: 30, cluster: 10, daylight: 10, ember: 3, original: 14, pacer: 14, vista: 20 };

function appsPalette() {
  var out = {}, root = null, body = null;
  try { root = global.getComputedStyle(document.documentElement); } catch (e) { root = null; }
  try { body = global.getComputedStyle(document.body); } catch (e) { body = null; }
  Object.keys(APPS_VARS).forEach(function (k) {
    var v = '', names = APPS_VARS[k];
    for (var i = 0; root && i < names.length && !v; i++) v = root.getPropertyValue(names[i]).trim();
    out[k] = v || APPS_NEUTRAL[k];
  });
  out.radius = APPS_RADIUS[currentUi()] || 0;
  out.font = body ? body.fontFamily : '';
  out.weight = body ? body.fontWeight : '200';
  return out;
}

function closeApps() {
  if (appsPanel) appsPanel.style.display = 'none';
  suppress(400);
}

function appRow(app, pal) {
  var row = document.createElement('div');
  row.style.cssText = 'display:flex;align-items:center;padding:10px 32px;' +
    'border-bottom:1px solid #2a2724;touch-action:pan-y';
  row.style.borderBottomColor = pal.border;
  var img = document.createElement('img');
  img.style.cssText = 'width:64px;height:64px;flex:none';
  if (app.icon) img.src = app.icon;
  var label = document.createElement('div');
  label.style.cssText = 'margin-left:28px;font-size:26px;letter-spacing:.02em';
  label.textContent = app.label || app.pkg;
  row.appendChild(img);
  row.appendChild(label);
  var y0 = null, moved = false, touched = false;
  function open() {
    if (justWoke()) return;
    if (global.Stride.launchApp(app.pkg)) closeApps();
  }
  row.addEventListener('touchstart', function (e) {
    touched = true;
    moved = false;
    y0 = e.touches[0].clientY;
  }, { passive: true });
  row.addEventListener('touchmove', function (e) {
    if (y0 !== null && Math.abs(e.touches[0].clientY - y0) > 10) moved = true;
  }, { passive: true });
  row.addEventListener('touchend', function () {
    if (!moved) open();
    y0 = null;
  });
  row.addEventListener('click', function () { if (!touched) open(); });
  return row;
}

function openApps() {
  var list = [];
  try { list = JSON.parse(global.Stride.apps ? global.Stride.apps() : '[]') || []; }
  catch (e) { list = []; }
  if (!appsPanel) {
    appsPanel = document.createElement('div');
    /* Under every sleep screen (z-index 80), over everything else. */
    appsPanel.style.cssText = 'position:absolute;top:0;right:0;bottom:0;left:0;' +
      'display:flex;flex-direction:column;background:#100f0e;color:#d6d1cb;' +
      'font-weight:200;z-index:79';
    document.body.appendChild(appsPanel);
  }
  var pal = appsPalette();
  appsPanel.style.background = 'linear-gradient(' + pal.surface + ',' + pal.surface + '),' + pal.base;
  appsPanel.style.color = pal.text;
  if (pal.font) appsPanel.style.fontFamily = pal.font;
  appsPanel.style.fontWeight = pal.weight || '200';
  appsPanel.innerHTML = '';
  /* Only the apps not hidden in Settings → Apps (owner addition 2027-01-01). */
  var shown = list.filter(function (app) { return !app.hidden; });
  var allHidden = list.length > 0 && !shown.length;
  var rows = document.createElement('div');
  rows.style.cssText = 'flex:1;overflow-y:auto;-webkit-overflow-scrolling:touch';
  if (!shown.length) {
    var none = document.createElement('div');
    none.style.cssText = 'padding:60px 32px;text-align:center;font-size:26px;color:#a39c93';
    none.style.color = pal.dim;
    none.textContent = allHidden ? 'No apps. Choose them in Settings.' : 'No apps to show.';
    rows.appendChild(none);
  }
  shown.forEach(function (app) { rows.appendChild(appRow(app, pal)); });
  appsPanel.appendChild(rows);
  var foot = document.createElement('div');
  foot.style.cssText = 'display:flex;justify-content:center;padding:18px 0';
  function footButton(label, fn) {
    var b = document.createElement('div');
    b.style.cssText = 'margin:0 14px;padding:0 46px;height:84px;line-height:84px;' +
      'font-size:19px;letter-spacing:.22em;border:1px solid #4d4841;touch-action:manipulation';
    b.style.borderColor = pal.accent;
    b.style.borderRadius = pal.radius + 'px';
    b.textContent = label;
    foot.appendChild(tap(b, fn));
  }
  if (allHidden && global.STRIDE_SETTINGS) {
    footButton('SETTINGS', function () {
      closeApps();
      global.STRIDE_SETTINGS.open('apps');
    });
  }
  footButton('CLOSE', closeApps);
  appsPanel.appendChild(foot);
  appsPanel.style.display = 'flex';
  /* The finger that pressed APPS is still on the glass. */
  suppress(400);
}

if (typeof document !== 'undefined') {
  document.addEventListener('DOMContentLoaded', function () {
    ['btnApps', 'btnAppsLive'].forEach(function (id) {
      var b = document.getElementById(id);
      if (b) tap(b, openApps);
    });
    /* Fork (ernie/stride): the version line on the profile screen, plain
       text. BuildConfig.VERSION_NAME: 1.0.3-EV<n> on a console build. */
    var ver = document.getElementById('verLine');
    if (ver && global.Stride && global.Stride.about) {
      try { ver.textContent = 'STRIDE ' + JSON.parse(global.Stride.about()).version; }
      catch (e) {}
    }
  });
}

/* ===========================================================================
   6e. QUICK PICK  (Fork, ernie/stride, EV7)
   ---------------------------------------------------------------------------
   Tapping the big SPEED or INCLINE readout opens eight presets under it, and
   one tap on a preset sets that target. The owner asked for it so that going
   from a walk to a jog does not take twenty presses of +.

   A preset goes through the same bridge calls as the bar's +/- keys,
   Stride.speed(delta) and Stride.incline(delta), sent as one delta. So this is
   not a second way to set a target, and the existing rules still apply: speed
   only moves while the belt is moving, miles land on the 0.1 mph grid, and
   incline takes the hill back from the plan.

   It is themed the way the Apps panel is (appsPalette, APPS_RADIUS). It lives
   in the page, and it is at most 426 px wide, a third of the 1280 px screen.

   It closes in three cases:
   - on a preset;
   - on a tap anywhere outside it. That tap is swallowed, so it does not also
     press whatever it landed on;
   - when the target it was opened for changes under it. The treadmill's own
     speed and incline keys move the board, Kotlin adopts the board's value
     (FOLLOW_SETTLE_MS), and the next snapshot carries the new target, which
     qpSeen() notices. A ramp that moves the target on its own closes the
     panel the same way.
   =========================================================================== */

var QP_MAX_W = 426;
var qpRaw = null, qpEl = null, qpKind = '', qpSpeed = 0, qpIncline = 0;

function qpHalfUp(v) { return Math.ceil(v * 2 - 1e-9) / 2; }
function qpHalf(v) { return Math.round(v * 2) / 2; }

/**
 * Eight presets for `kind`, in the unit the screen shows (km/h, mph or %).
 * Pure, so it can be tried in a browser console.
 *
 * Speed is whole numbers only (EV8, owner: "Instead of 4.5 do 5"). It runs
 * from a slow walk up to the board's maximum: the board's minimum, but at
 * least 2 km/h or 1 mph. The values are packed towards the low end (power
 * 1.6), because walking paces sit close together and running paces do not.
 * Rounding can make two neighbours equal; each is then pushed one apart, so
 * the panel still shows eight. A range with fewer than eight whole numbers
 * shows them all.
 *
 * Incline gives the lowest grade when the deck goes below level, then 0, then
 * even steps up to the top.
 */
function quickPresets(kind, lim, miles) {
  lim = lim || boardLim;
  var out = [], i, v;
  function add(x) { if (out.indexOf(x) < 0) out.push(x); }
  if (kind === 'speed') {
    var k = miles ? MI_PER_KM : 1;
    var lo = Math.ceil(Math.max((lim.minKph || 0) * k, miles ? 1 : 2) - 1e-9);
    var hi = Math.max(lo, Math.floor((lim.maxKph || 19) * k + 1e-9));
    if (hi - lo < 8) {
      for (v = lo; v <= hi; v++) out.push(v);
      return out;
    }
    for (i = 0; i < 8; i++) {
      out.push(Math.round(lo + (hi - lo) * Math.pow(i / 7, 1.6)));
      if (i > 0 && out[i] <= out[i - 1]) out[i] = out[i - 1] + 1;
    }
    for (i = 6; i >= 0; i--) if (out[i] >= out[i + 1]) out[i] = out[i + 1] - 1;
    return out;
  }
  var min = lim.minGrade || 0, max = lim.maxGrade || 0, base, n;
  if (min < 0) { add(qpHalfUp(min)); base = 0; n = 6; }
  else { base = qpHalfUp(min); n = 7; }
  add(base);
  for (i = 1; i <= n; i++) add(Math.min(max, qpHalf(base + (max - base) * i / n)));
  return out;
}

function qpAllowed(kind, mode) {
  mode = String(mode || '').toLowerCase();
  var moving = mode === 'warmup' || mode === 'running' || mode === 'active' || mode === 'cooldown';
  /* Stride.speed() ignores a stopped belt; incline is serviced in any state. */
  return kind === 'speed' ? moving : moving || mode === 'paused';
}

/** The current target, in the unit the screen shows. */
function qpCurrent(kind) {
  var r = qpRaw || {};
  if (kind === 'speed') return (r.targetSpeed || 0) * (mi() ? MI_PER_KM : 1);
  return r.targetIncline || 0;
}

function qpOpenNow() { return !!qpEl && qpEl.style.display !== 'none'; }

function qpClose(byTap) {
  if (!qpOpenNow()) return;
  qpEl.style.display = 'none';
  if (byTap) suppress(400);
}

/** Every snapshot passes through adapt(), which calls this. */
function qpSeen(raw) {
  qpRaw = raw;
  if (!qpOpenNow()) return;
  if (!qpAllowed(qpKind, raw.mode) ||
      Math.abs((raw.targetSpeed || 0) - qpSpeed) > 1e-6 ||
      Math.abs((raw.targetIncline || 0) - qpIncline) > 1e-6) qpClose(false);
}

function qpApply(kind, v) {
  qpClose(true);
  if (!global.Stride) return;
  var d;
  if (kind === 'speed') {
    /* Kotlin steps miles from the shown 0.1 mph value, so send the gap from
       that value. speedStep() turns it into km/h, as for the +/- keys. */
    var cur = qpCurrent('speed');
    d = v - (mi() ? Math.round(cur * 10) / 10 : cur);
    if (Math.abs(d) > 1e-6) global.Stride.speed(speedStep(d));
  } else {
    d = v - qpCurrent('incline');
    if (Math.abs(d) > 1e-6) global.Stride.incline(d);
  }
}

/* A tap outside closes the panel and goes no further. The exception is the
   sleep screen, whose wake tap must always arrive. */
function qpOutside(e) {
  if (!qpOpenNow() || qpEl.contains(e.target)) return;
  qpClose(true);
  if (e.target && e.target.closest && e.target.closest('#sleep')) return;
  e.preventDefault();
  e.stopPropagation();
}

function qpOpen(anchor, kind) {
  if (!qpRaw || !global.Stride || !qpAllowed(kind, qpRaw.mode)) return;
  var miles = mi();
  var list = quickPresets(kind, progLimits(qpRaw, limits()), kind === 'speed' && miles);   // Fork (ernie/stride), EV9: the cap
  var cur = qpCurrent(kind);
  var pal = appsPalette();
  if (!qpEl) {
    qpEl = document.createElement('div');
    document.body.appendChild(qpEl);
    document.addEventListener('touchstart', qpOutside, { capture: true, passive: false });
    document.addEventListener('mousedown', qpOutside, true);
  }
  /* Same layer as the Apps panel: under every sleep screen (z-index 80). */
  qpEl.style.cssText = 'position:absolute;left:0;top:0;z-index:79;visibility:hidden;' +
    'display:flex;flex-wrap:wrap;box-sizing:border-box;width:' + QP_MAX_W + 'px;' +
    'padding:10px;border:1px solid;box-shadow:0 14px 34px rgba(0,0,0,.35)';
  qpEl.style.background = 'linear-gradient(' + pal.surface + ',' + pal.surface + '),' + pal.base;
  qpEl.style.color = pal.text;
  qpEl.style.borderColor = pal.border;
  qpEl.style.borderRadius = pal.radius + 'px';
  if (pal.font) qpEl.style.fontFamily = pal.font;
  qpEl.style.fontWeight = pal.weight || '200';
  qpEl.innerHTML = '';
  var cap = document.createElement('div');
  cap.style.cssText = 'width:100%;padding:2px 6px 6px;font-size:15px;letter-spacing:.2em';
  cap.style.color = pal.dim;
  cap.textContent = kind === 'speed' ? 'SPEED ' + (miles ? 'MPH' : 'KM/H') : 'INCLINE %';
  qpEl.appendChild(cap);
  var lit = false;
  list.forEach(function (v) {
    var on = Math.abs(v - cur) < 0.05;
    if (on) lit = true;
    var cell = document.createElement('div');
    cell.style.cssText = 'box-sizing:border-box;width:25%;padding:5px;touch-action:manipulation';
    var face = document.createElement('div');
    face.style.cssText = 'box-sizing:border-box;height:72px;line-height:66px;text-align:center;' +
      'font-size:30px;font-variant-numeric:tabular-nums;border:3px solid transparent';
    face.style.borderRadius = Math.min(pal.radius, 30) + 'px';
    face.style.borderColor = on ? pal.accent : pal.border;
    face.style.color = on ? pal.accent : pal.text;
    if (on) face.style.fontWeight = '600';
    face.textContent = kind === 'speed' ? String(v) : v.toFixed(1);   // EV8: speed is whole
    cell.appendChild(face);
    qpEl.appendChild(tap(cell, function () { qpApply(kind, v); }));
  });
  /* EV8: a target between presets (4.5 with whole-number speeds) lights
     none of them, so the panel says where the target is now. */
  if (!lit) {
    var now = document.createElement('div');
    now.style.cssText = 'width:100%;padding:6px 6px 2px;text-align:center;font-size:18px;' +
      'letter-spacing:.06em;font-variant-numeric:tabular-nums';
    now.style.color = pal.dim;
    now.textContent = 'now ' + cur.toFixed(1);
    qpEl.appendChild(now);
  }
  /* Under the readout, inside the 1280 x 800 page. Every page zooms its root
     to fit the screen, and the WebView's rects may or may not include that
     zoom, so the position is measured against the panel itself at 0,0 and
     scaled by its own laid-out width over its drawn width. */
  var p0 = qpEl.getBoundingClientRect(), a = anchor.getBoundingClientRect();
  var s = p0.width ? qpEl.offsetWidth / p0.width : 1;
  var w = qpEl.offsetWidth, h = qpEl.offsetHeight;
  var x = (a.left + a.width / 2 - p0.left) * s - w / 2;
  var y = (a.bottom - p0.top) * s + 10;
  if (y + h > 800 - 12) y = (a.top - p0.top) * s - h - 10;
  qpEl.style.left = Math.round(Math.max(12, Math.min(1280 - w - 12, x))) + 'px';
  qpEl.style.top = Math.round(Math.max(12, Math.min(800 - h - 12, y))) + 'px';
  qpEl.style.visibility = 'visible';
  qpKind = kind;
  qpSpeed = qpRaw.targetSpeed || 0;
  qpIncline = qpRaw.targetIncline || 0;
}

/** Make `el` (the SPEED or INCLINE readout) open the presets for `kind`. */
function quickPick(el, kind) {
  if (!el) return el;
  el.style.touchAction = 'manipulation';
  return tap(el, function () { qpOpen(el, kind); });
}

/* ===========================================================================
   6f. TRAINING PROGRAMS  (Fork, ernie/stride, EV9)
   ---------------------------------------------------------------------------
   A program sets the belt speed and the incline by itself (ProgramEngine.kt).
   The page only lists the programs, shows a session before it starts, asks
   for the warning to be read, and draws the strip during the run.

   EV13: on every interface (owner: "It should be for all themes and everyone
   should have their own information. The exception is guests."). These
   helpers only make text, numbers and states; each page owns the look. The
   contract a page keeps so the same words land in the same places:
     screens   stPrograms (list, cards in #progs), stProgStart (#psName,
               #psSum, #psPick, #psBanner, #psTable), stProgSum (#psums,
               #psEmpty), the control-step card #pickPrograms
     dock      #btnSkipDay, #btnMyProgress, #btnSumMore, and the page's own
               BACK and BEGIN
     live      #psLive holding #psBadge, #psTitle, #psMeta, #segNext (the
               NEXT, notice and warning line) and #progResume with #progChip
               inside (RESUME PLAN and the percent)
     classes   .notice and .warn on the next line; on the heart chip
               .hchip plus its tone (ease, give, in, out, off); .on on the
               chosen level (Clay's own screens use .pick); .dn for a done
               mark; .on and .nx on the done bar; .red on a key that has been
               pressed once and asks SURE?; .mute on BEGIN until it may start
   All seven pages keep it since EV13. A page without #pickPrograms shows no
   Programs card, so it never reaches a screen it does not have.

   Every speed arrives in km/h and leaves through spd(), so a walker in miles
   sees miles. Grades and times are as everywhere else.
   =========================================================================== */

/** True with the bridge able to list programs and `programs_on` on. Any theme since EV13. */
function progHere() {
  if (!global.Stride || typeof global.Stride.programs !== 'function') return false;
  mi();
  return progCfgOn;
}

/** The programs on offer, or [] (switched off, or nothing to list). */
function progList() {
  if (!progHere()) return [];
  try {
    var l = JSON.parse(global.Stride.programs() || '[]');
    return Array.isArray(l) ? l : [];
  } catch (e) { return []; }
}

function progById(id) {
  var l = progList();
  for (var i = 0; i < l.length; i++) if (l[i].id === id) return l[i];
  return null;
}

/** One session's steps, km/h and percent, or []. */
function progSession(sel) {
  if (!sel || typeof global.Stride.programSession !== 'function') return [];
  try {
    var l = JSON.parse(global.Stride.programSession(sel.id, sel.level, sel.week, sel.day) || '[]');
    return Array.isArray(l) ? l : [];
  } catch (e) { return []; }
}

/** The most days any week has: "3 days a week". */
function progDays(p) {
  return (p.weeks || []).reduce(function (n, w) { return Math.max(n, (w.days || []).length); }, 0);
}

/**
 * One line for the picker, from the program's own shape: how many weeks, how
 * many days, how many levels, and how long a timed session runs. No new data,
 * so a program added later describes itself the same way.
 */
function progBlurb(p) {
  var w = (p.weeks || []).length, d = progDays(p), n = (p.levels || []).length, lo = 1e9, hi = 0;
  (p.weeks || []).forEach(function (wk) {
    (wk.days || []).forEach(function (day) {
      if (day.m > 0 || !(day.sec > 0)) return;   // a distance session has no fixed time
      lo = Math.min(lo, day.sec); hi = Math.max(hi, day.sec);
    });
  });
  var when = w === 1 ? d + ' sessions, repeating' : w + ' weeks, ' + d + ' days a week';
  var mins = hi > 0 ? (Math.round(lo / 60) === Math.round(hi / 60) ? Math.round(hi / 60) + ' min'
    : Math.round(lo / 60) + ' to ' + Math.round(hi / 60) + ' min') : '';
  return when + (mins ? ', ' + mins : '') + '. ' + (n === 1 ? 'One level.' : n + ' levels.');
}

/** "up to 10 km/h", or "" when the program sets no top speed. */
function progMaxText(kph) {
  return kph > 0 ? 'up to ' + String(+spd(kph)) + ' ' + spdUnit() : '';
}

/** A distance for the table and the strip: metres under a kilometre, else km or mi. */
function progDist(m) {
  if (mi()) return miles(m) + ' mi';
  return m >= 1000 ? (m / 1000).toFixed(2) + ' km' : Math.round(m || 0) + ' m';
}

/** A heart-rate range as text, or "" when the step has none. Shown only: nothing controls it yet. */
function progHr(lo, hi) {
  return lo > 0 && hi > 0 ? 'heart ' + Math.round(lo * 100) + ' to ' + Math.round(hi * 100) + '% of max' : '';
}

/** The start screen's table, one row per step, every number already in the walker's unit. */
function progRows(steps) {
  return (steps || []).map(function (s) {
    return { kind: s.kind, label: s.label || '', len: s.m > 0 ? progDist(s.m) : mmss(s.sec),
             speed: spd(s.kph), grade: (s.grade || 0).toFixed(1), hr: progHr(s.hrLo, s.hrHi) };
  });
}

/** "31 min · top 5 km/h · top 3.0%" for the start screen. */
function progSummary(steps) {
  var sec = 0, m = 0, top = 0, grade = 0;
  (steps || []).forEach(function (s) {
    sec += s.sec || 0; m += s.m || 0;
    top = Math.max(top, s.kph || 0); grade = Math.max(grade, s.grade || 0);
  });
  var len = [];
  if (sec > 0) len.push(Math.round(sec / 60) + ' min');
  if (m > 0) len.push(progDist(m));
  return len.join(' plus ') + ' · top ' + spd(top) + ' ' + spdUnit() + ' · top ' + grade.toFixed(1) + '%';
}

/* ---- the warning ----------------------------------------------------------
   With `program_banner_every` on (the default) it shows before every session.
   Off, it shows once per walker. Kotlin keeps no record of that and Settings
   cannot read back a key it does not know, so "seen" lives in this page's own
   storage, keyed by the walker's id. A Guest has no id and always sees it. The
   safety-key line is not part of this: it shows whenever the key is out. */
var PROG_SEEN_KEY = 'stride.programBannerSeen';

function progSeenAll() {
  try { return JSON.parse(global.localStorage.getItem(PROG_SEEN_KEY) || '{}') || {}; }
  catch (e) { return {}; }
}

/** The stable id for a name on the profile screen, or "" for a Guest. */
function progWalkerId(name) {
  var l = people();
  for (var i = 0; i < l.length; i++) if (l[i].name === name) return l[i].id || '';
  return '';
}

function progNeedsBanner(walkerId) {
  mi();
  if (progCfgEvery || !walkerId) return true;
  return !progSeenAll()[walkerId];
}

function progBannerSeen(walkerId) {
  if (!walkerId) return;
  var all = progSeenAll();
  all[walkerId] = true;
  try { global.localStorage.setItem(PROG_SEEN_KEY, JSON.stringify(all)); } catch (e) { /* no storage: it shows again, which is the safe side */ }
}

/** The key line, which never switches off. */
function progKeyLine(keyOut) {
  return keyOut ? 'The safety key is out. Clip it on before you begin.' : 'Clip the safety key to your clothing.';
}

/**
 * BEGIN on the start screen. "" when the program started, else the reason in
 * a sentence. Kotlin checks all of this again and refuses on its own; the
 * reasons here are the ones the page can know.
 */
function progBegin(sel, acked, keyOut) {
  if (!sel) return 'Pick a program first.';
  if (keyOut) return progKeyLine(true);
  if (!acked) return 'Read the warning and tap I UNDERSTAND first.';
  if (!progHere()) return 'Training programs are off in Settings.';
  var ok = false;
  try { ok = global.Stride.chooseProgram(sel.id, sel.level, sel.week, sel.day, true); } catch (e) { ok = false; }
  /* The bridge hands back a real boolean; anything else is a refusal too. */
  return ok === true || ok === 'true' ? '' : 'The console did not start it. Check the safety key and the treadmill, then try again.';
}

/** adapt()'s `program`, from the snapshot fields (Session.kt). */
function progOf(raw) {
  return {
    name: raw.program || '', id: raw.programId || '', level: raw.programLevel || '',
    week: raw.programWeek || 0, day: raw.programDay || 0,
    step: raw.programStep || 0, steps: raw.programSteps || 0,
    kind: raw.stepKind || '', label: raw.stepLabel || '',
    left: raw.stepLeft || 0, leftIsDistance: !!raw.stepLeftIsDistance,
    kph: raw.stepKph || 0, grade: raw.stepGrade || 0,
    nextKind: raw.nextStepKind || '', nextLabel: raw.nextStepLabel || '',
    nextKph: raw.nextKph || 0, nextGrade: raw.nextGrade || 0,
    nextIn: raw.nextIn == null ? -1 : raw.nextIn,
    notice: !!raw.notice, scalePct: raw.scalePct == null ? 100 : raw.scalePct,
    capKph: raw.capKph || 0, overCap: !!raw.overCap,
    stopped: !!raw.programStopped, bannerEvery: raw.programBanner !== false,
    /* EV12: heart-rate control. inZone is null while control is off. */
    hrLo: (raw.hrZone && raw.hrZone.lo) || 0, hrHi: (raw.hrZone && raw.hrZone.hi) || 0,
    hrInZone: raw.hrZone && typeof raw.hrZone.inZone === 'boolean' ? raw.hrZone.inZone : null,
    hrControl: raw.hrControl || 'off', hrSource: raw.hrSource || 'none',
    hrNote: raw.hrNote || ''
  };
}

/* EV12: what the engine takes off or gives back in one look, km/h (ProgramEngine.HR_STEP_KPH). */
var PROG_HR_STEP_KPH = 0.2;

/**
 * The heart chip: {text, tone}. Tones are the page's chip colours: `ease`
 * (coral, trimming), `give` (ocean, giving back), `in` (sea, in the zone),
 * `out` (outside the zone with nothing to change: a held step, or low with
 * nothing to give back) and `off` (no strap, the program follows its steps).
 */
function progHeartChip(p) {
  if (p.hrSource !== 'strap' || p.hrControl === 'off') return { text: 'no strap: zone off', tone: 'off' };
  if (p.hrControl === 'trim') return { text: 'easing', tone: 'ease' };
  if (p.hrControl === 'giveback') return { text: 'giving back', tone: 'give' };
  return p.hrInZone ? { text: 'in zone', tone: 'in' } : { text: 'out of zone', tone: 'out' };
}

/** The heart message for the notice line, in the walker's unit, or ''. */
function progHeartLine(p) {
  var by = spd(PROG_HR_STEP_KPH) + ' ' + spdUnit();
  return p.hrNote === 'high' ? 'Heart high: easing ' + by
    : p.hrNote === 'low' ? 'Heart low: giving back ' + by
    : p.hrNote === 'noage' ? 'No age set: the zone uses 220 minus 40'
    : '';
}

/**
 * The strip during a run, as text, from adapt()'s `program`. Null when there
 * is no program or programs are off. The page decides where each line goes.
 *   title   "Work · 1:45 left"
 *   meta    "Hill walk · 3 of 12"
 *   max     "MAX 6 km/h", or ""; `over` when the belt is above it
 *   next    "NEXT Rest 5 km/h · 0.0% in 0:12" while `notice`; EV12: else a
 *           heart message ("Heart high: easing 0.2 km/h") for a few seconds,
 *           also with `notice`; else the plan now, with the level's zone
 *   chip    "90%" below 100, with RESUME PLAN offered (`resume`)
 *   note    "program stopped" and "above the cap" lines, or ""
 *   heart   EV12: the heart chip, {text, tone} (progHeartChip)
 * EV12: the step's own hr range is no longer looked up for the plan line;
 * the zone held is the level's, and the snapshot carries it.
 */
function progStrip(s) {
  var p = s && s.program;
  if (!p || !progHere()) return null;
  var u = ' ' + spdUnit();
  var left = p.leftIsDistance ? progDist(p.left) : mmss(p.left);
  /* EV12: the zone that is held is the level's, in bpm, not a step's range. */
  var hr = p.hrLo > 0 && p.hrHi > 0 ? 'zone ' + p.hrLo + '-' + p.hrHi + ' bpm' : '';
  /* The step notice outranks a heart message: a change of step is the bigger news. */
  var heart = p.notice ? '' : progHeartLine(p);
  var next = p.notice && p.nextKind ? 'NEXT ' + p.nextLabel + ' ' + spd(p.nextKph) + u + ' · ' + p.nextGrade.toFixed(1) + '%' +
                 (p.nextIn >= 0 ? ' in ' + mmss(p.nextIn) : '')
    : heart ? heart
    : !p.nextKind ? 'Last step, then the belt eases to a stop'
    : 'Plan ' + spd(p.kph) + u + ' · ' + p.grade.toFixed(1) + '%' + (hr ? ' · ' + hr : '') +
      ' · then ' + p.nextLabel;
  var note = p.stopped ? 'Program stopped. RESUME PLAN starts the belt again.'
    : p.overCap ? 'Above the max of ' + spd(p.capKph) + u + '. The program will not pull you down.' : '';
  return {
    kind: p.kind, title: p.label + ' · ' + left + ' left',
    meta: p.name + ' · ' + p.step + ' of ' + p.steps,
    badge: 'WEEK ' + p.week + ' · DAY ' + p.day,
    max: p.capKph > 0 ? 'MAX ' + spd(p.capKph) + u : '', over: p.overCap,
    next: next, notice: (p.notice && !!p.nextKind) || !!heart,
    chip: p.scalePct < 100 ? p.scalePct + '%' : '', resume: p.scalePct < 100 || p.stopped,
    note: note, bannerEvery: p.bannerEvery,
    heart: progHeartChip(p)   // EV12
  };
}

/* ---- progress (EV10) ------------------------------------------------------
   Kept by Kotlin per walker, program and level (ProgramProgress.kt): the
   session that is next and the sessions done. A Guest has none, so every one
   of these answers null or false for a Guest and the screen shows nothing. */

/** {week, day, done: [[w, d], ...], complete}, or null when nothing is kept. */
function progProgress(id, level) {
  if (!progHere() || typeof global.Stride.programProgress !== 'function') return null;
  try {
    var o = JSON.parse(global.Stride.programProgress(id, level) || '{}');
    return o && o.week > 0 && o.day > 0 ? o : null;
  } catch (e) { return null; }
}

/** SKIP THIS DAY: the new progress, or null if nothing was kept (a Guest). */
function progSkip(id, level) {
  if (!progHere() || typeof global.Stride.skipProgramDay !== 'function') return null;
  try {
    var o = JSON.parse(global.Stride.skipProgramDay(id, level) || '{}');
    return o && o.week > 0 ? o : null;
  } catch (e) { return null; }
}

function progIsDone(pr, week, day) {
  return !!pr && (pr.done || []).some(function (d) { return d[0] === week && d[1] === day; });
}

/** Every day of the week done. `days` is how many the week has. */
function progWeekDone(pr, week, days) {
  for (var d = 1; d <= days; d++) if (!progIsDone(pr, week, d)) return false;
  return days > 0;
}

/** "Next up: Week 2, Day 3", "Program complete", or "". */
function progNextText(pr) {
  if (!pr) return '';
  return pr.complete ? 'Program complete' : 'Next up: Week ' + pr.week + ', Day ' + pr.day;
}

/** The picker card's line: the first level with a place kept, named when there is more than one. */
function progCardLine(p) {
  var levels = p.levels || [];
  for (var i = 0; i < levels.length; i++) {
    var pr = progProgress(p.id, levels[i].id);
    if (!pr) continue;
    var at = pr.complete ? 'Complete' : 'Week ' + pr.week + ', Day ' + pr.day;
    return levels.length > 1 ? levels[i].name + ': ' + at : at;
  }
  return '';
}

/* ---- the summary screen (EV10) ---------------------------------------------
   Every program and level this walker has started, with the sessions kept
   (ProgramHistory.kt). A Guest has nothing kept, so the list is empty. */

/** Programs and levels with something kept, or []. See MainActivity.programSummary. */
function progSummaryList() {
  if (!progHere() || typeof global.Stride.programSummary !== 'function') return [];
  try {
    var l = JSON.parse(global.Stride.programSummary() || '[]');
    /* `started` is the native's word for it (a place stored, or a session kept).
       A place moved off Week 1, Day 1 by a skip or a restart, a done mark or a
       kept session counts too, in case an older build leaves the flag out. */
    return Array.isArray(l) ? l.filter(function (e) {
      return e && (e.started || e.week > 1 || e.day > 1 || (e.done || []).length > 0 ||
                   e.runs > 0 || (e.last || []).length > 0);
    }) : [];
  } catch (e) { return []; }
}

/** RESTART PROGRAM: the walker's place and sessions in it, cleared. */
function progReset(id, level) {
  if (!progHere() || typeof global.Stride.resetProgram !== 'function') return;
  try { global.Stride.resetProgram(id, level); } catch (e) { /* nothing to undo */ }
}

/** DO THIS ONE AGAIN: that session is next. The new progress, or null. */
function progRestart(id, level, week, day) {
  if (!progHere() || typeof global.Stride.restartSession !== 'function') return null;
  try {
    var o = JSON.parse(global.Stride.restartSession(id, level, week, day) || '{}');
    return o && o.week > 0 ? o : null;
  } catch (e) { return null; }
}

var PROG_MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

/** "3 Jan", by hand like nf(): no locale data to depend on. 0 is a walk the console could not date. */
function progDate(ms) {
  if (!(ms > 0)) return 'no date';
  var d = new Date(ms);
  return d.getDate() + ' ' + PROG_MONTHS[d.getMonth()];
}

/**
 * One kept session as two lines of text, every number in the walker's unit.
 *   head   "3 Jan · Week 1, Day 2 · done" or "... · ended early"
 *   stats  "31:20 · 3.15 km · 6.3 km/h · max 6.0% · 142 kcal · 90%"
 */
function progRunText(r) {
  return {
    head: progDate(r.started_epoch_ms) + ' · Week ' + r.week + ', Day ' + r.day + ' · ' +
          (r.completed ? 'done' : 'ended early'),
    stats: mmss(r.sec) + ' · ' + progDist(r.m) + ' · ' + spd(r.avg_kph) + ' ' + spdUnit() +
           ' · max ' + (r.max_grade || 0).toFixed(1) + '% · ' + nf(r.kcal) + ' kcal · ' +
           (r.scale_avg == null ? 100 : r.scale_avg) + '%'
  };
}

/** The done-days bar: per week, per day, done or not, and which one is next. */
function progWeekBar(e) {
  var done = {};
  (e.done || []).forEach(function (d) { done[d[0] + '|' + d[1]] = true; });
  return (e.weeks || []).map(function (w) {
    var days = [];
    for (var d = 1; d <= w[1]; d++) {
      days.push({ day: d, done: !!done[w[0] + '|' + d], next: !e.complete && e.week === w[0] && e.day === d });
    }
    return { week: w[0], days: days };
  });
}

/** The quick pick's limits: the board's, with the program's cap as the top while one runs. */
function progLimits(raw, lim) {
  var cap = raw && raw.program ? raw.capKph || 0 : 0;
  if (!(cap > 0) || cap >= lim.maxKph) return lim;
  return { minKph: lim.minKph, maxKph: cap, minGrade: lim.minGrade, maxGrade: lim.maxGrade };
}

/* ===========================================================================
   6g. THE PROGRAM SCREENS, FOR ANY THEME  (Fork, ernie/stride, EV13)
   ---------------------------------------------------------------------------
   Clay draws its own (EV9 to EV12), and stays that way. Every other page
   gets the same screens from here, so the rules (which level opens, what
   SKIP and RESTART ask, when BEGIN may start) are written once. What goes on
   screen is made here as plain elements with the class names in the §6f
   contract; how they look is the page's CSS, in its own colours.

   progScreens(o), once per page:
     o.go(step)   show 'programs', 'progstart' or 'progsum' (a flow page
                  passes flow.go; Original has its own steps)
     o.walker()   the name picked on the profile screen
     o.btn        class for every button made here (level pills, steppers,
                  I UNDERSTAND, RESTART PROGRAM, DO THIS ONE AGAIN)
     o.card       class for a program card on the list
     o.sumCard    class for a card on My progress
     o.begin      the page's BEGIN, given .mute until it may start
     o.fit        rows of the step table that fit, 16 if not said
   and the page calls, from its own code:
     onStep(step) on every step change, so the three dock keys and the
                  screen it arrived at are drawn
     offer()      true when the control step should show its Programs card
     begin()      from BEGIN on the start screen
     keyOut(out)  from render(), so the warning's key line and BEGIN follow
                  the safety key
     strip(s)     from render(), the adapted snapshot or the raw one; fills
                  the live strip and returns progStrip()'s text, or null
   Every show and hide here is style.display, not a page class, so a page
   need not share anybody's CSS names to use it.
   =========================================================================== */
function progScreens(o) {
  o = o || {};
  var byId = function (id) { return global.document.getElementById(id); };
  var btnCls = o.btn || '';
  var fit = o.fit || 16;
  var sel = null, acked = false, why = '', keyIsOut = false, bannerShown = true, step = '';
  var skipArmed = false, skipTimer = null, sumPage = 0, sumArmed = '', sumTimer = null;

  function show(el, on) { if (el) el.style.display = on ? '' : 'none'; }
  /* A dock key may carry its words in a .lab child (Cluster, Original's own
     buttons do not); write where the words are. */
  function label(el, text) {
    if (!el) return;
    var l = el.querySelector('.lab');
    (l || el).textContent = text;
  }
  function make(tag, cls, html) {
    var e = global.document.createElement(tag);
    if (cls) e.className = cls;
    if (html != null) e.innerHTML = html;
    return e;
  }
  function walkerId() { return progWalkerId(o.walker ? o.walker() : ''); }
  function weeksOf(p) { return (p.weeks || []).map(function (w) { return w.week; }); }

  /* ---- the list ---------------------------------------------------------- */
  function renderList() {
    var box = byId('progs');
    if (!box) return;
    box.innerHTML = '';
    progList().forEach(function (p) {
      var b = make('button', o.card || '',
        '<span class="nm">' + esc(p.name) + '</span>' +
        '<span class="bl">' + esc(progBlurb(p)) + '</span>' +
        '<span class="lv">' + (p.levels || []).map(function (l) { return '<span>' + esc(l.name) + '</span>'; }).join('') + '</span>' +
        '<span class="wk">' + esc(progCardLine(p)) + '</span>' +
        '<span class="mx">' + esc(progMaxText(p.maxKph)) + '</span>');
      tap(b, function () { openProgram(p); });
      box.appendChild(b);
    });
  }

  /* The session a program opens at: where this walker left off, on the first
     level with a place kept; a Guest, or somebody new, at week 1 day 1. The
     same rule as flow.setProgram on Clay. */
  function openProgram(p) {
    var level = ((p.levels || [])[0] || {}).id || '', pr = null;
    for (var i = 0; i < (p.levels || []).length && !pr; i++) {
      pr = progProgress(p.id, p.levels[i].id);
      if (pr) level = p.levels[i].id;
    }
    var weeks = weeksOf(p);
    sel = { id: p.id, level: level, week: pr ? pr.week : (weeks[0] || 1), day: pr ? pr.day : 1 };
    o.go('progstart');
  }

  function openAt(s) {
    sel = { id: s.id, level: s.level, week: s.week, day: s.day };
    o.go('progstart');
  }

  /* ---- the start screen -------------------------------------------------- */
  function stepper(word, value, max, set, done) {
    var frag = global.document.createDocumentFragment();
    var minus = make('button', btnCls + ' sq', '&minus;'), plus = make('button', btnCls + ' sq', '+');
    var mid = make('span', 'wd', word + ' ' + value + ' of ' + max + (done ? '<span class="dn">done</span>' : ''));
    tap(minus, function () { if (value > 1) set(value - 1); });
    tap(plus, function () { if (value < max) set(value + 1); });
    frag.appendChild(minus); frag.appendChild(mid); frag.appendChild(plus);
    return frag;
  }

  function again() { acked = false; why = ''; renderStart(); }

  function renderStart() {
    var p = sel && progById(sel.id);
    if (!p || !(p.weeks || []).length) return;
    var week = (p.weeks || []).filter(function (w) { return w.week === sel.week; })[0] || p.weeks[0];
    sel.week = week.week;
    sel.day = Math.max(1, Math.min(sel.day, (week.days || []).length || 1));
    var steps = progSession(sel);
    var pr = progProgress(sel.id, sel.level), next = progNextText(pr);
    if (byId('psName')) byId('psName').textContent = p.name;
    if (byId('psSum')) byId('psSum').textContent = (next ? next + ' · ' : '') + progSummary(steps);

    var pick = byId('psPick');
    if (pick) {
      pick.innerHTML = '';
      (p.levels || []).forEach(function (l) {
        var b = make('button', btnCls + ' lvl' + (l.id === sel.level ? ' on' : ''));
        b.textContent = l.name;
        tap(b, function () {
          /* Each level keeps its own place. */
          var at = progProgress(sel.id, l.id);
          sel.level = l.id; sel.week = at ? at.week : weeksOf(p)[0]; sel.day = at ? at.day : 1;
          again();
        });
        pick.appendChild(b);
      });
      var weeks = weeksOf(p);
      if (weeks.length > 1) {
        pick.appendChild(make('span', 'gap'));
        pick.appendChild(stepper('WEEK', weeks.indexOf(sel.week) + 1, weeks.length,
          function (n) { sel.week = weeks[n - 1]; sel.day = 1; again(); },
          progWeekDone(pr, sel.week, (week.days || []).length)));
      }
      pick.appendChild(make('span', 'gap'));
      pick.appendChild(stepper('DAY', sel.day, (week.days || []).length, function (n) { sel.day = n; again(); },
        progIsDone(pr, sel.week, sel.day)));
    }

    /* SKIP THIS DAY: a named walker, on the session that is next, with one after it. */
    skipDisarm();
    var at = pr || { week: weeksOf(p)[0], day: 1 };
    var lastWeek = p.weeks[p.weeks.length - 1];
    var isLast = at.week === lastWeek.week && at.day >= (lastWeek.days || []).length;
    show(byId('btnSkipDay'), step === 'progstart' && !!walkerId() &&
      sel.week === at.week && sel.day === at.day && !isLast);

    var table = byId('psTable');
    if (table) {
      var rows = progRows(steps), shown = rows.length > fit ? rows.slice(0, fit - 1) : rows;
      table.innerHTML = '<div class="tr th"><span class="c1">STEP</span><span class="c2">TIME</span>' +
        '<span class="c3">SPEED ' + esc(spdUnit().toUpperCase()) + '</span><span class="c4">INCLINE</span></div>' +
        shown.map(function (r) {
          return '<div class="tr"><span class="c1"><i class="kd k-' + esc(r.kind) + '"></i>' + esc(r.label) +
            (r.hr ? ' · ' + esc(r.hr) : '') + '</span><span class="c2">' + esc(r.len) + '</span><span class="c3">' +
            r.speed + '</span><span class="c4">' + r.grade + '%</span></div>';
        }).join('') +
        (shown.length < rows.length ? '<div class="more">and ' + (rows.length - shown.length) + ' more steps</div>' : '');
    }
    renderBanner();
  }

  /* The warning card, and the key line that never switches off. */
  function renderBanner() {
    var b = byId('psBanner');
    if (!b) return;
    var walker = walkerId();
    bannerShown = progNeedsBanner(walker);
    var ok = acked || !bannerShown;
    b.innerHTML = (bannerShown
        ? '<div class="kk">EXPERIMENTAL</div><div class="tx">This program changes the belt speed and the incline by itself. ' +
          'Use caution, and test it first with the safety key clipped on. Hold a rail when it speeds up. ' +
          'Minus always works. STOP ends it.</div>'
        : '<div class="kk">BEFORE YOU BEGIN</div>') +
      '<div class="hz">With a heart strap the program holds your pace in a zone for your level; without one it follows the steps.</div>' +
      '<div class="ky' + (keyIsOut ? ' out' : '') + '">' + esc(progKeyLine(keyIsOut)) + '</div>' +
      (bannerShown && !acked ? '<button class="' + btnCls + ' ack" id="psAck">I UNDERSTAND</button>'
        : bannerShown ? '<div class="ok">Understood. Tap BEGIN when you are ready.</div>' : '') +
      (why ? '<div class="why">' + esc(why) + '</div>' : '');
    var a = byId('psAck');
    if (a) tap(a, function () {
      acked = true; why = '';
      progBannerSeen(walker);
      renderBanner();
    });
    if (o.begin) o.begin.classList.toggle('mute', !ok || keyIsOut);
  }

  /* SKIP THIS DAY asks twice: SURE? for four seconds, then it skips. */
  function skipDisarm() {
    skipArmed = false;
    clearTimeout(skipTimer);
    var k = byId('btnSkipDay');
    if (k) { label(k, 'SKIP THIS DAY'); k.classList.remove('red'); }
  }
  function skipPress() {
    var k = byId('btnSkipDay');
    if (!skipArmed) {
      skipArmed = true;
      label(k, 'SURE?');
      k.classList.add('red');
      skipTimer = setTimeout(skipDisarm, 4000);
      return;
    }
    skipDisarm();
    var pr = sel && progSkip(sel.id, sel.level);
    if (pr) { sel.week = pr.week; sel.day = pr.day; }
    again();
  }

  function begin() {
    why = progBegin(sel, acked || !bannerShown, keyIsOut);
    renderBanner();
  }

  /* ---- My progress ------------------------------------------------------- */
  function sumDisarm() { sumArmed = ''; clearTimeout(sumTimer); }

  function renderSum() {
    var list = [];
    try { list = progSummaryList(); } catch (e) { list = []; }
    var pages = Math.max(1, Math.ceil(list.length / 2));
    if (sumPage >= pages) sumPage = 0;
    show(byId('psEmpty'), list.length === 0);
    var more = byId('btnSumMore');
    show(more, step === 'progsum' && list.length > 2);
    label(more, 'MORE ' + (sumPage + 1) + '/' + pages);
    var box = byId('psums');
    if (!box) return;
    box.innerHTML = '';
    list.slice(sumPage * 2, sumPage * 2 + 2).forEach(function (e) {
      var key = e.id + '|' + e.level;
      var where = e.complete ? 'Program complete' : 'Week ' + e.week + ', Day ' + e.day;
      var c = make('div', (o.sumCard || '') + ' pcard',
        '<div class="pn">' + esc(e.name) + ' · ' + esc(e.levelName) + '</div>' +
        '<div class="pst">' + where + ' · ' + e.sessions + (e.sessions === 1 ? ' session' : ' sessions') + ' done</div>' +
        '<div class="bar">' + progWeekBar(e).map(function (w) {
          return '<span class="wk">' + w.days.map(function (d) {
            return '<i class="' + (d.done ? 'on' : d.next ? 'nx' : '') + '"></i>';
          }).join('') + '</span>';
        }).join('') + '</div>' +
        ((e.last || []).length ? '' : '<div class="none">No sessions kept yet.</div>'));
      var armed = sumArmed === key;
      var reset = make('button', btnCls + ' reset' + (armed ? ' red' : ''));
      reset.textContent = armed ? 'SURE?' : 'RESTART PROGRAM';
      tap(reset, function () {
        if (sumArmed !== key) {
          sumArmed = key;
          clearTimeout(sumTimer);
          sumTimer = setTimeout(function () { sumDisarm(); if (step === 'progsum') renderSum(); }, 4000);
        } else {
          sumDisarm();
          progReset(e.id, e.level);
        }
        renderSum();
      });
      c.appendChild(reset);
      (e.last || []).forEach(function (r) {
        var t = progRunText(r), row = make('div', 'run',
          '<div class="rt"><div class="h">' + esc(t.head) + '</div><div class="s">' + esc(t.stats) + '</div></div>');
        var go = make('button', btnCls + ' again', 'DO THIS<br>ONE AGAIN');
        tap(go, function () {
          progRestart(e.id, e.level, r.week, r.day);
          openAt({ id: e.id, level: e.level, week: r.week, day: r.day });
        });
        row.appendChild(go);
        c.appendChild(row);
      });
      box.appendChild(c);
    });
  }

  /* ---- steps ------------------------------------------------------------- */
  function onStep(s) {
    step = s;
    show(byId('btnSkipDay'), false);
    show(byId('btnSumMore'), false);
    /* My progress is for a walker with a name; a Guest keeps nothing to show. */
    show(byId('btnMyProgress'), s === 'programs' && !!walkerId());
    if (o.begin && s !== 'progstart') o.begin.classList.remove('mute');
    if (s === 'programs') renderList();
    if (s === 'progstart') { acked = false; why = ''; renderStart(); }
    if (s === 'progsum') renderSum();
  }

  function keyOut(out) {
    out = !!out;
    if (out === keyIsOut) return;
    keyIsOut = out;
    if (step === 'progstart') renderBanner();
  }

  /* ---- the live strip ----------------------------------------------------
     Takes the adapted snapshot or the raw one: Original reads the raw. */
  var stripShown = false;
  function strip(s) {
    var a = s && typeof s.program === 'string' ? { program: s.program ? progOf(s) : null } : s;
    var ps = progStrip(a);
    var phase = s && (s.phase || String(s.mode || '').toLowerCase());
    var live = !!ps && (phase === 'active' || phase === 'running');
    show(byId('psLive'), !!ps && phase !== 'warmup' && phase !== 'cooldown');
    var resume = byId('progResume');
    show(resume, live && ps.resume && s.ramping !== 'resuming');
    if (ps) {
      var chip = byId('progChip');
      if (chip) { chip.textContent = ps.chip; show(chip, !!ps.chip); }
      if (byId('psTitle')) byId('psTitle').innerHTML = '<i class="kd k-' + esc(ps.kind) + '"></i>' + esc(ps.title);
      if (byId('psBadge')) byId('psBadge').textContent = ps.badge;
      if (byId('psMeta')) byId('psMeta').innerHTML = esc(ps.meta) +
        (ps.max ? ' · <span class="' + (ps.over ? 'warnc' : '') + '">' + esc(ps.max) + (ps.over ? ', above the cap' : '') + '</span>' : '') +
        '<span class="hchip ' + ps.heart.tone + '">' + esc(ps.heart.text) + '</span>';
      var n = byId('segNext');
      if (n) {
        n.textContent = ps.note || ps.next;
        n.classList.toggle('notice', !ps.note && ps.notice);
        n.classList.toggle('warn', !!ps.note);
      }
    }
    stripShown = !!ps;
    return ps;
  }

  if (byId('btnSkipDay')) tap(byId('btnSkipDay'), skipPress);
  if (byId('btnMyProgress')) tap(byId('btnMyProgress'), function () { sumPage = 0; sumDisarm(); o.go('progsum'); });
  if (byId('btnSumMore')) tap(byId('btnSumMore'), function () { sumPage++; sumDisarm(); renderSum(); });
  if (byId('progResume')) tap(byId('progResume'), function () { global.Stride.resumePlan(); });
  ['btnSkipDay', 'btnSumMore', 'btnMyProgress', 'progResume', 'psLive'].forEach(function (id) { show(byId(id), false); });

  return {
    onStep: onStep,
    offer: function () { return progList().length > 0; },
    begin: begin,
    keyOut: keyOut,
    strip: strip,
    open: openProgram,
    openAt: openAt,
    showing: function () { return stripShown; }
  };
}

/* ===========================================================================
   6h. THE ROUTE LIBRARY  (Fork, ernie/stride, EV14)
   ---------------------------------------------------------------------------
   Owner: "store them in like github and have search/selector. The person
   enters the name of a route or sees all of the submitted ones and then it
   downloads to the console." BROWSE on the route picker (routeBar, section
   3) opens this screen; Kotlin does the network (Library.kt) and reads the
   GPX (Gpx.kt), and a route that arrives is on the picker like any other.

   Made here once, on every theme, the way section 6g makes the program
   screens: plain elements with the names below, and each page's CSS gives
   them its own colours. BACK, MORE and GET are copies of the page's own BACK
   key, so they are that theme's keys already; a card carries the class of the
   page's own route cards as well as .libcard.

   The contract (ids, then classes):
     #libScreen (.libscreen)   the screen, over the setup steps
     #libHead, #libSub         the title, and the count and licence line
     #libFilter (.lib-filter)  the filter box; the on-screen keyboard types
                               into it and the list narrows on every key
     #libSays (.lib-says)      what is happening, or what went wrong (.warn)
     #libList (.lib-list)      up to six cards (.libcard) of .nm name, .ar
                               area, .ds distance and climb, .dc description,
                               and a key, .get, or .get.on for ON CONSOLE
     #libEmpty (.lib-empty)    nothing to list, or nothing matches
     #libBack, #libMore        the page's BACK key, twice over
   Distances go through kmText(), so a walker in miles sees miles.
   =========================================================================== */
var lib = null, LIB_PER_PAGE = 6;

function canBrowse() {
  try { return typeof global.Stride.libraryRoutes === 'function'; } catch (e) { return false; }
}

/* The page's own route card class, so a library card is one of the theme's cards. */
function libCardClass() {
  var box = document.getElementById('shapes') || document.getElementById('plans');
  var c = box && box.firstElementChild;
  if (!c) { box = document.getElementById('people'); c = box && box.firstElementChild; }
  return c ? c.className.replace(/\b(pick|down|on|gone)\b/g, ' ').replace(/\s+/g, ' ').trim() : '';
}

/* A copy of the page's BACK, keeping its look and none of its listeners. */
function libKey(back, id, text) {
  var b = back.cloneNode(true);
  if (id) b.id = id; else b.removeAttribute('id');
  b.classList.remove('gone');
  (b.querySelector('.lab') || b).textContent = text;
  return b;
}

/* Layout only, at class weight, so a page's #libScreen rules win. The
   background is the page's own, read once. */
function libCss() {
  var bg = getComputedStyle(document.body).backgroundColor || '#000';
  return '.libscreen{position:absolute;top:0;left:0;width:1280px;height:800px;z-index:45;background:' + bg + ';display:none}' +
    '.libscreen .lib-head{position:absolute;left:60px;top:36px;font-size:44px;line-height:52px}' +
    '.libscreen .lib-sub{position:absolute;left:62px;top:92px;width:1100px;font-size:17px;opacity:.75;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}' +
    '.libscreen .lib-filter{position:absolute;left:60px;top:128px;width:540px;height:62px;padding:0 20px;font:inherit;font-size:22px;' +
    'border:2px solid currentColor;border-radius:12px;background:transparent;color:inherit;outline:none}' +
    '.libscreen .lib-says{position:absolute;left:630px;top:128px;width:590px;height:62px;line-height:62px;font-size:18px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}' +
    '.libscreen .lib-list{position:absolute;left:60px;top:212px;width:1160px;display:flex;flex-wrap:wrap}' +
    '.libscreen .libcard{position:relative;display:block;flex:0 0 370px;width:370px;height:200px;margin:0 25px 20px 0;padding:0;text-align:left;overflow:hidden}' +
    '.libscreen .libcard:nth-child(3n){margin-right:0}' +
    '.libscreen .libcard .nm{position:absolute;left:22px;right:20px;top:18px;font-size:24px;line-height:30px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}' +
    '.libscreen .libcard .ar{position:absolute;left:22px;right:20px;top:52px;font-size:15px;opacity:.8;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}' +
    '.libscreen .libcard .ds{position:absolute;left:22px;right:20px;top:78px;font-size:17px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}' +
    '.libscreen .libcard .dc{position:absolute;left:22px;right:190px;top:108px;height:76px;font-size:14px;line-height:19px;opacity:.75;overflow:hidden}' +
    '.libscreen .libcard .get{position:absolute;left:auto;top:auto;right:16px;bottom:16px;width:160px;height:56px;margin:0;padding:0;min-width:0;' +
    'display:flex;align-items:center;justify-content:center;text-align:center;font-size:16px;white-space:nowrap}' +
    '.libscreen .libcard .get .lab{position:static;display:inline;width:auto;top:auto;left:auto}' +
    '.libscreen .libcard .get.on{opacity:.55}' +
    '.libscreen .lib-empty{position:absolute;left:240px;top:330px;width:800px;text-align:center;font-size:22px;line-height:1.5;opacity:.8}';
}

function libBuild() {
  if (lib) return lib;
  var back = document.getElementById('btnBack');
  if (!back) return null;
  var st = document.createElement('style');
  st.textContent = libCss();
  document.head.appendChild(st);
  var s = document.createElement('div');
  s.id = 'libScreen';
  s.className = 'libscreen';
  s.innerHTML = '<div id="libHead" class="lib-head">Route library</div>' +
    '<div id="libSub" class="lib-sub"></div>' +
    '<input id="libFilter" class="lib-filter" readonly maxlength="30" placeholder="Type a name or a place">' +
    '<div id="libSays" class="lib-says"></div>' +
    '<div id="libList" class="lib-list"></div>' +
    '<div id="libEmpty" class="lib-empty"></div>';
  /* On the body, over the whole canvas, whatever BACK happens to sit in: the
     safety key and sleep screens are above it, Settings and the keyboard far above. */
  document.body.appendChild(s);
  lib = { el: s, back: back, routes: [], page: 0, says: '', warn: false, sub: '', busy: '', loaded: false, open: false,
          card: libCardClass() };
  lib.keyBack = libKey(back, 'libBack', 'BACK');
  lib.keyMore = libKey(back, 'libMore', 'MORE');
  s.appendChild(lib.keyBack);
  s.appendChild(lib.keyMore);
  tap(lib.keyBack, function () { closeLibrary(); });
  tap(lib.keyMore, function () { lib.page++; libDraw(); });
  var f = s.querySelector('#libFilter');
  f.sxLabel = 'Filter';
  // Every key narrows the list, not only DONE: the owner types a name and watches it appear.
  f.sxInput = function () { lib.page = 0; libDraw(); };
  f.sxCommit = f.sxInput;
  tap(f, function () {
    if (global.STRIDE_SETTINGS && global.STRIDE_SETTINGS.typeInto) global.STRIDE_SETTINGS.typeInto(f);
  });
  return lib;
}

/* BACK and MORE sit where the picker's BACK and its first key sit. */
function libPlace() {
  var b = lib.back, gap = 16, x = 0, y = 0;
  // Canvas pixels: offsets summed up to the body, which zoom does not touch.
  for (var e = b; e && e !== document.body; e = e.offsetParent) { x += e.offsetLeft; y += e.offsetTop; }
  var at = 'position:absolute;right:auto;bottom:auto;margin:0;min-width:0;max-width:none;text-align:center;white-space:nowrap;' +
    'display:' + (getComputedStyle(b).display === 'none' ? 'block' : getComputedStyle(b).display) + ';' +
    'top:' + y + 'px;height:' + b.offsetHeight + 'px;width:' + b.offsetWidth + 'px;';
  lib.keyBack.style.cssText = at + 'left:' + x + 'px';
  lib.keyMore.style.cssText = at + 'left:' + (x + b.offsetWidth + gap) + 'px';
}

function libHere() {
  var out = {};
  try {
    JSON.parse(global.Stride.routes() || '[]').forEach(function (r) { if (r.library_id) out[r.library_id] = true; });
  } catch (e) {}
  return out;
}

/* Kotlin's words are short and lower case ("no network"); the screen says them as a sentence. */
function libSentence(t) {
  t = String(t || 'no network');
  t = t.charAt(0).toUpperCase() + t.slice(1);
  return /[.!?…]$/.test(t) ? t : t + '.';
}

function libLine(r) {
  return kmText((r.distance_m || 0) / 1000) + ' · ' + Math.round(r.climb_m || 0) + ' m of climb';
}

function libCard(r, here) {
  var c = document.createElement('div');
  c.className = (lib.card ? lib.card + ' ' : '') + 'libcard';
  c.innerHTML = '<span class="nm">' + esc(r.name) + '</span>' +
    '<span class="ar">' + esc(r.area || '') + '</span>' +
    '<span class="ds">' + esc(libLine(r)) + '</span>' +
    '<span class="dc">' + esc(r.desc || '') + '</span>';
  var g = libKey(lib.back, '', here ? 'ON CONSOLE' : lib.busy === r.id ? 'GETTING…' : 'GET');
  g.style.cssText = '';
  g.classList.add('get');
  if (here) g.classList.add('on');
  // One press: GET asks nothing that REMOVE would not undo.
  if (!here) tap(g, function () { if (!lib.busy) libGet(r); });
  c.appendChild(g);
  return c;
}

function libDraw() {
  if (!lib) return;
  var q = (lib.el.querySelector('#libFilter').value || '').trim().toLowerCase();
  var shown = lib.routes.filter(function (r) {
    return !q || String(r.name || '').toLowerCase().indexOf(q) >= 0 || String(r.area || '').toLowerCase().indexOf(q) >= 0;
  });
  var pages = Math.max(1, Math.ceil(shown.length / LIB_PER_PAGE));
  if (lib.page >= pages) lib.page = 0;
  var here = libHere(), list = lib.el.querySelector('#libList');
  list.innerHTML = '';
  shown.slice(lib.page * LIB_PER_PAGE, (lib.page + 1) * LIB_PER_PAGE).forEach(function (r) {
    list.appendChild(libCard(r, !!here[r.id]));
  });
  lib.el.querySelector('#libSub').textContent = lib.sub;
  var says = lib.el.querySelector('#libSays');
  says.textContent = lib.says;
  says.classList.toggle('warn', !!lib.warn);
  lib.el.querySelector('#libEmpty').textContent = !lib.loaded ? ''
    : !lib.routes.length ? (lib.warn ? 'The library could not be reached. Check the treadmill’s wifi, or the address in Settings, My routes.'
                                     : 'The library has no routes yet.')
    : !shown.length ? 'No route matches “' + q + '”.' : '';
  lib.keyMore.style.display = shown.length > LIB_PER_PAGE ? lib.keyBack.style.display : 'none';
  (lib.keyMore.querySelector('.lab') || lib.keyMore).textContent = 'MORE ' + (lib.page + 1) + '/' + pages;
}

function openLibrary() {
  if (!canBrowse() || !libBuild()) return;
  libPlace();
  lib.open = true;
  lib.el.style.display = 'block';
  lib.routes = []; lib.page = 0; lib.busy = ''; lib.loaded = false; lib.sub = '';
  lib.says = 'Looking at the library…'; lib.warn = false;
  lib.el.querySelector('#libFilter').value = '';
  libDraw();
  try { global.Stride.libraryRoutes(); } catch (e) { libraryListed({ ok: false, error: 'no network' }); }
}

/* Kotlin's answer to Stride.libraryRoutes(). */
function libraryListed(r) {
  if (!lib || !lib.open) return;
  lib.loaded = true;
  if (!r || !r.ok) {
    lib.routes = [];
    lib.says = libSentence(r && r.error);
    lib.warn = true;
  } else {
    lib.routes = r.routes || [];
    var n = lib.routes.length;
    lib.sub = n + (n === 1 ? ' route' : ' routes') + (r.license ? ' · shared under ' + r.license : '');
    lib.says = r.stale ? 'Offline: this is the list from the last time the library answered.' : '';
    lib.warn = !!r.stale;
  }
  libDraw();
}

function libGet(r) {
  lib.busy = r.id;
  lib.says = 'Getting ' + (r.name || 'the route') + '…';
  lib.warn = false;
  libDraw();
  try { global.Stride.libraryFetch(r.id); } catch (e) { libraryFetched({ ok: false, id: r.id, error: 'no network' }); }
}

/* Kotlin's answer to Stride.libraryFetch(id). */
function libraryFetched(r) {
  if (!lib) return;
  lib.busy = '';
  if (r && r.ok) {
    lib.says = 'Added ' + ((r.route && r.route.name) || 'the route') + '. It is on your routes now.';
    lib.warn = false;
  } else {
    lib.says = libSentence(r && r.error);
    lib.warn = true;
  }
  if (lib.open) libDraw();
}

/* BACK: the picker again, with whatever was fetched on it. `quiet` when the
   picker itself is going away. */
function closeLibrary(quiet) {
  if (!lib || !lib.open) return;
  lib.open = false;
  lib.el.style.display = 'none';
  if (global.STRIDE_SETTINGS && global.STRIDE_SETTINGS.closeKeyboard) global.STRIDE_SETTINGS.closeKeyboard();
  if (quiet === true || !bar || !bar.on) return;
  pageNo = 0;
  bar.clear();
  if (routeCount()) bar.render();
  else lib.back.dispatchEvent(new Event('click', { bubbles: true }));
}

/* ===========================================================================
   6i. THE ROUTE MAP  (Fork, ernie/stride, EV14)
   ---------------------------------------------------------------------------
   Owner: "I want that map in the middle of the screen using the theme. Not a
   big full screen image on its own." So the map is not a screen. Each page
   has one empty element, #routeMap, in its live screen, and its CSS puts it
   in the box where that theme draws a route's hills, with the theme's own
   frame and colours. stride-route.js draws the panel inside it; this
   section decides when it shows and keeps it fed.

   When. While walking a route from a GPX file (Kotlin sends its id in the
   plan: `route`, and `routeBack` for there and back), in the running and
   paused phases, unless Settings, My routes says HILLS (`route_view`). A
   route with no shape always shows its hills. OVERVIEW until the first metre
   of the route, then FOLLOW. On the route picker, PREVIEW (a copy of the
   page's BACK in the row between BACK and BEGIN) shows the chosen route's
   map in the same place, over the picker's cards; its own BACK returns.

   The shape is asked for once per route (Stride.routeShape, answered through
   STRIDE.routeShaped) and kept for the rest of the page's life.

   The contract:
     #routeMap (.routemap)   the page's element: the box, placed by the page,
                             in its live screen where the hills are. Shown
                             with .on; .preview while on the route picker,
                             moved to the setup screen for as long as that lasts
     body.rm-live            the map is in the middle place; a page hides the
                             hills it draws there
     body.rm-preview         the picker is showing a preview; the cards
                             (#shapes or #plans) and the extra keys are hidden
                             here, and a page hides anything else of its own
     #rmBack                 the preview's BACK, a copy of the page's
   and inside #routeMap, stride-route.js's #rmHead, #rmName, #rmFigs, #rmMap,
   #rmStrip, #rmAttr and #rmSays, coloured through --rm-line, --rm-ink,
   --rm-fill, --rm-done and --rm-font (see that file's header).
   Distances go through kmText(), so a walker in miles sees miles.
   =========================================================================== */
var rm = { el: null, home: null, next: null, panel: null, shapes: {}, asked: {}, items: {},
           live: { id: '', back: false }, viewSet: 'map', on: '', preview: null, keyId: null, keyOk: false };

function canMap() {
  try { return typeof global.Stride.routeShape === 'function' && !!global.STRIDE_ROUTE; } catch (e) { return false; }
}

/* Layout only, at class weight; a page's #routeMap rules win. z-index 0 so
   the panel stacks in page order: the coach, the paused card and the safety
   screen that come after it in the page stay on top of it. */
function rmCss() {
  return '.routemap{position:absolute;display:none;overflow:hidden;z-index:0}' +
    '.routemap.on{display:block}' +
    '.routemap .rm-head{position:absolute;left:0;right:0;top:0;height:44px;display:flex;align-items:center;padding:0 16px}' +
    '.routemap .rm-name{flex:1;min-width:0;font-size:20px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}' +
    '.routemap .rm-figs{margin-left:16px;font-size:16px;white-space:nowrap}' +
    '.routemap .rm-map{position:absolute;left:0;right:0;top:44px;bottom:25%}' +
    '.routemap .rm-says{position:absolute;left:0;right:0;top:44px;bottom:25%;display:none;padding:40px 30px;text-align:center;font-size:18px;z-index:500}' +
    '.routemap .rm-strip{position:absolute;left:0;bottom:0;width:100%;height:25%;display:block}' +
    '.routemap .rm-attr{position:absolute;right:6px;bottom:calc(25% + 4px);padding:1px 6px;font:11px/15px sans-serif;' +
    'background:rgba(255,255,255,.78);color:#333;z-index:500;pointer-events:none}';
}

/** The page's #routeMap, made into a panel the first time, or null on a page without one. */
function rmFind() {
  if (rm.el) return rm.el;
  if (typeof document === 'undefined') return null;   // loaded by a test, with no page
  var el = document.getElementById('routeMap');
  if (!el || !canMap()) return null;
  var st = document.createElement('style');
  st.textContent = rmCss();
  document.head.insertBefore(st, document.head.firstChild);   // first, so every page rule wins
  rm.el = el;
  rm.home = el.parentNode;
  rm.next = el.nextSibling;
  el.classList.add('routemap');
  rm.panel = global.STRIDE_ROUTE.panel(el);
  document.addEventListener('stride-settings-closed', function () { rm.viewSet = rmViewSetting(); });
  return el;
}

function rmViewSetting() {
  try { return JSON.parse(global.Stride.settingsJson() || '{}').route_view === 'hills' ? 'hills' : 'map'; }
  catch (e) { return 'map'; }
}

/** A route as the list has it, without its shape. Kept, since it does not change under one id. */
function rmItem(id) {
  if (!id) return null;
  if (rm.items[id]) return rm.items[id];
  var found = null;
  try {
    JSON.parse(global.Stride.routes() || '[]').forEach(function (r) { if (r.id === id) found = r; });
  } catch (e) {}
  if (found) rm.items[id] = found;
  return found;
}

function rmAsk(id) {
  if (!id || rm.asked[id]) return;
  rm.asked[id] = true;
  try { global.Stride.routeShape(id); } catch (e) { routeShaped({ ok: false, id: id }); }
}

/* Kotlin's answer to Stride.routeShape(id). */
function routeShaped(r) {
  if (!r || !r.id) return;
  rm.shapes[r.id] = r.ok && r.shape && r.shape.length >= 2 ? r : null;
  if (rm.preview && rm.preview.id === r.id) {
    if (rm.shapes[r.id]) rmFill(r.id, rm.preview.back, false, 0);
    else rm.panel.says('This route has no map.');
  }
}

/** Kotlin sent a plan: is it a route with a map? Called from setPlan(). */
function rmPlan(p) {
  rm.live = { id: (p && p.route) || '', back: !!(p && p.routeBack) };
  rm.viewSet = rmViewSetting();
  if (rm.live.id && canMap() && document.getElementById('routeMap')) rmAsk(rm.live.id);
}

/* The panel's route and header. `walked` only on the live screen. */
function rmFill(id, back, live, d) {
  var data = rm.shapes[id], item = rmItem(id) || {};
  if (!data) return;
  var loop = !!data.loop;
  back = back && !loop;
  rm.panel.route({ id: id, name: (item.name || 'Route') + (back ? ', there and back' : ''),
                   shape: data.shape, elevation: data.elevation || [], loop: loop,
                   distance_m: data.distance_m || data.shape[data.shape.length - 1][2], back: back });
  var len = rm.panel.length();
  var t = kmText(len / 1000) + ' · ' + Math.round(back ? loopedClimb(item) : (item.climb_m || 0)) + ' m climb';
  if (live) t += ' · ' + kmText(Math.min(len, d || 0) / 1000) + ' walked';
  rm.panel.figures(t);
}

function rmShow(kind) {
  var was = rm.on;
  rm.on = kind || '';
  rm.el.classList.toggle('on', !!kind);
  document.body.classList.toggle('rm-live', kind === 'live');
  document.body.classList.toggle('rm-preview', kind === 'preview');
  if (kind && was !== kind) rm.panel.shown();
}

/** Every frame, from adapt() (or straight from a page that skips it). */
function rmSeen(raw) {
  if (!rmFind()) return;
  raw = raw || {};
  var mode = String(raw.mode || 'welcome').toLowerCase();
  rmKey();
  if (rm.preview) {
    if (mode === 'welcome') return;
    closePreview(true);
  }
  var id = rm.live.id, d = raw.planElapsed || 0;
  var want = (mode === 'running' || mode === 'paused') && (raw.segments || 0) > 0 &&
             !!id && !!rm.shapes[id] && rm.viewSet !== 'hills';
  if (want) {
    if (rm.on !== 'live') rmShow('live');
    rmFill(id, rm.live.back, true, d);
    rm.panel.view(mode === 'running' && d > 0 ? 'follow' : 'overview');
    rm.panel.at(d);
  } else if (rm.on === 'live') {
    rmShow('');
  }
}

/* The route chosen on the picker: STRIDE.flow's, or, in Original, which keeps
   its own choice, what that page's hook says (window.strideChosenRoute). */
function rmChosen() {
  if (lastFlow) return { id: lastFlow.route, loop: lastFlow.loop };
  if (typeof global.strideChosenRoute === 'function') {
    try { return global.strideChosenRoute() || null; } catch (e) {}
  }
  return null;
}

/** PREVIEW is there only while the chosen route has a map. */
function rmKey() {
  if (!bar || !bar.preview) return;
  var c = bar.on ? rmChosen() : null, id = c ? c.id : null;
  if (id !== rm.keyId) {
    rm.keyId = id;
    var item = rmItem(id);
    rm.keyOk = !!(item && item.hasShape);
  }
  bar.preview.style.visibility = bar.on && rm.keyOk ? '' : 'hidden';
}

/** Whether PREVIEW needs a place in the row at all: any route with a map, on a page with the panel. */
function rmAnyShape() {
  if (!canMap() || !document.getElementById('routeMap')) return false;
  try {
    return JSON.parse(global.Stride.routes() || '[]').some(function (r) { return !!r.hasShape; });
  } catch (e) { return false; }
}

function openPreview() {
  var f = rmChosen();
  if (!f || !f.id || rm.preview || !rmFind()) return;
  f = { route: f.id, loop: !!f.loop };
  var item = rmItem(f.route);
  if (!item || !item.hasShape) return;
  var back = document.getElementById('btnBack');
  var scr = back;
  while (scr && !(scr.classList && scr.classList.contains('screen'))) scr = scr.parentNode;
  scr = scr || document.body;
  rm.preview = { id: f.route, back: !!(f.loop && !item.loop), hid: [] };
  [document.getElementById('shapes') || document.getElementById('plans'),
   bar && bar.edit, bar && bar.browse, bar && bar.preview, bar && bar.more].forEach(function (e) {
    if (!e) return;
    rm.preview.hid.push([e, e.style.visibility]);
    e.style.visibility = 'hidden';
  });
  scr.appendChild(rm.el);
  rm.el.classList.add('preview');
  // Its own BACK, over the page's, so the page's BACK keeps its one job.
  var k = back.cloneNode(true), x = 0, y = 0;
  k.id = 'rmBack';
  k.classList.remove('gone');
  (k.querySelector('.lab') || k).textContent = 'BACK';
  for (var e = back; e && e !== document.body; e = e.offsetParent) { x += e.offsetLeft; y += e.offsetTop; }
  k.style.cssText = 'position:absolute;right:auto;bottom:auto;margin:0;left:' + x + 'px;top:' + y + 'px;' +
    'width:' + back.offsetWidth + 'px;height:' + back.offsetHeight + 'px;display:' +
    (getComputedStyle(back).display === 'none' ? 'block' : getComputedStyle(back).display);
  tap(k, function () { closePreview(); });
  scr.appendChild(k);
  rm.preview.key = k;
  rmShow('preview');
  if (rm.shapes[f.route]) rmFill(f.route, rm.preview.back, false, 0);
  else { rm.panel.says('Getting the map…'); rmAsk(f.route); }
  rm.panel.view('overview');
  rm.panel.at(0);
}

/* BACK on the preview, or the picker going away underneath it. */
function closePreview() {
  var p = rm.preview;
  if (!p) return;
  rm.preview = null;
  p.hid.forEach(function (h) { h[0].style.visibility = h[1]; });
  if (p.key && p.key.parentNode) p.key.parentNode.removeChild(p.key);
  rm.panel.says('');
  rm.el.classList.remove('preview');
  rmShow('');
  rm.home.insertBefore(rm.el, rm.next && rm.next.parentNode === rm.home ? rm.next : null);
  rmKey();
}

/** Is this route a GPX loop? For the card's mark. */
function rmIsLoop(id) {
  var item = rmItem(id);
  return !!(item && item.loop && item.hasShape);
}

/* ===========================================================================
   7. DESKTOP DEMO
   ---------------------------------------------------------------------------
   Only runs when the bridge is a stub, so it can never fight the real
   renderer on the console. Drives window.render at the same 5 Hz Kotlin does,
   which is the only honest way to check that a layout does not jitter.

       ?screen=live-guided   open straight onto one screen
       ?dmk=1                safety key out
       ?coach=1              a coach line on arrival

   Number keys 1-9 and 0 jump between screens while it runs.
   =========================================================================== */

var DEMO_SCREENS = ['welcome', 'warmup', 'live-casual', 'live-guided',
                    'paused', 'cooldown', 'summary'];

function demo(opts) {
  opts = opts || {};
  var q = {};
  global.location.search.replace(/^\?/, '').split('&').forEach(function (kv) {
    if (!kv) return;
    var p = kv.split('=');
    q[decodeURIComponent(p[0])] = decodeURIComponent(p[1] || '');
  });

  var screen = q.screen || opts.screen || 'live-guided';
  var guided = screen === 'live-guided' || screen === 'warmup' || opts.guided;

  /* Rolling hills at 30 minutes, resolved the way Plan.kt would. */
  var shape = SHAPES[1].points;
  var total = 30 * 60, steps = [], at = 0;
  var shares = [0.11, 0.09, 0.07, 0.12, 0.06, 0.05, 0.09, 0.08, 0.07, 0.12, 0.14];
  var labels = ['Settle in', 'First rise', 'Down the far side', 'The long one',
                'Short recovery', 'The wall', 'Over the top', 'One more',
                'Long descent', 'The last drag', 'Cool down'];
  var inclines = [0, 4, -1, 6.5, 1, 9.5, 2, 5.5, -1.5, 3, 0];
  for (var i = 0; i < shares.length; i++) {
    var end = i === shares.length - 1 ? total : at + total * shares[i];
    steps.push({ start: Math.round(at), end: Math.round(end),
                 incline: inclines[i], label: labels[i] });
    at = end;
  }

  // Mid-workout, mid-hill. ?at=1500 previews any other moment.
  var t = q.at ? +q.at : opts.elapsed == null ? 512 : opts.elapsed;
  var dist = 720, cals = 78, coolLeft = q.left ? +q.left : 130;

  function frame() {
    var phase = screen === 'live-casual' || screen === 'live-guided' ? 'running'
              : screen === 'welcome' ? 'welcome' : screen;
    var moving = phase === 'running' || phase === 'warmup' || phase === 'cooldown';
    var step = null, idx = 0;
    for (var j = 0; j < steps.length; j++) {
      if (t < steps[j].end) { step = steps[j]; idx = j + 1; break; }
    }
    if (!step) { step = steps[steps.length - 1]; idx = steps.length; }

    /* ?left=70 opens a cool-down with that long to go. */
    if (phase === 'cooldown') coolLeft = Math.max(0, coolLeft - 0.2);
    var speed = moving ? (phase === 'warmup' ? 2.0 : phase === 'cooldown' ? 2 + 7 * coolLeft / 180 : 5.4) : 0;
    if (moving) { t += 0.2; dist += speed / 3.6 * 0.2; cals += 0.02; }

    global.render({
      speed: speed, incline: guided ? step.incline : 1.5,
      targetSpeed: speed, targetIncline: guided ? step.incline : 1.5,
      distance: Math.round(dist), elapsed: Math.round(t),
      calories: Math.round(cals), pulse: 0, fan: q.fan ? +q.fan : 2,
      workout: 'workout', dmk: q.dmk === '1',
      ramping: q.ramping || '', phaseLeft: phase === 'warmup' ? 161 : phase === 'cooldown' ? coolLeft : 0,
      phaseTotal: phase === 'warmup' ? 180 : phase === 'cooldown' ? 180 : 0, boardMode: 2,
      avgSpeed: 5.2, maxSpeed: 6.1, avgIncline: 3.4, maxIncline: 9.5,
      who: 'Sam',
      /* ?hr=1 wore a strap; ?hr=noage did too, with no age on file. */
      avgPulse: q.hr ? 132 : 0, maxPulse: q.hr ? 164 : 0,
      zoneSecs: q.hr === '1' ? [40, 65, 130, 182, 84, 11] : [],
      plan: guided ? 'Rolling hills' : '',
      segment: guided ? idx : 0, segments: guided ? steps.length : 0,
      segmentLabel: guided ? step.label : '',
      segmentLeft: guided ? step.end - t : 0,
      suggestPace: guided ? 5.6 : 0, inclineAuto: true,
      mode: phase
    });
  }

  if (guided && global.plan) global.plan({ name: 'Rolling hills', steps: steps });
  if (q.coach === '1' && global.coach) {
    setTimeout(function () {
      global.coach({ line: 'Nine and a half percent for the next forty seconds. ' +
                           'Shorten your stride and stay tall.', kind: 'local' });
    }, 400);
  }

  frame();
  setInterval(frame, 200);

  global.addEventListener('keydown', function (e) {
    var n = parseInt(e.key, 10);
    if (isNaN(n)) return;
    var pick = DEMO_SCREENS[n === 0 ? 9 : n - 1];
    if (!pick) return;
    screen = pick;
    guided = pick === 'live-guided' || pick === 'warmup';
    if (guided && global.plan) global.plan({ name: 'Rolling hills', steps: steps });
    if (pick === 'welcome') resetDerived();
  });

  return { screens: DEMO_SCREENS };
}

/* ===========================================================================
   ROUTES IN A PICKER
   ---------------------------------------------------------------------------
   Two helpers all five interfaces need, kept here rather than copied into each
   of them — a route's name is untrusted text in every one of the five, and a
   route's profile is sampled the same way whatever the card looks like.
   =========================================================================== */

/**
 * A route's own gradient profile, sampled evenly for a card sparkline.
 *
 * Strictly better than a generic shape icon: it is the ground you are about to
 * walk. Segments arrive as `[startM, endM, incline]` triples — see
 * RouteStore.swift for why they are bare arrays.
 */
function routePoints(r) {
  var segs = (r && r.segments) || [];
  if (!segs.length) return [0, 0];
  var total = segs[segs.length - 1][1] || 1, out = [];
  for (var i = 0; i <= 40; i++) {
    var d = i / 40 * total, v = segs[segs.length - 1][2];
    for (var j = 0; j < segs.length; j++) {
      if (d < segs[j][1]) { v = segs[j][2]; break; }
    }
    out.push(v);
  }
  return out;
}

/* ---------------------------------------------------------------------------
   THE LOOP MARK
   ---------------------------------------------------------------------------
   A recorded route is usually one way, and one way is not always a walk: the
   half hour from the hospital to the front door is a fine walk and half a
   workout. The mark turns that route into an out-and-back for *this* session —
   Kotlin reverses the ground and inverts the gradients, so the hill you climbed
   on the way out is the one you come down on the way home. See
   Route.outAndBack.

   The glyph is the repeat arrows everybody already knows from a music player,
   because that is what it means and nothing else needs explaining.

   It is a `<span>` inside the card's own button, not a button of its own. A
   button inside a button is invalid and Chromium does the obvious wrong thing
   with the nested tap; the card's single handler asks [tappedLoop] which half
   of itself was hit. That keeps five interfaces on one tap handler each.
   --------------------------------------------------------------------------- */

var LOOP_PATH = 'M7 7h10v3l4-4-4-4v3H5v6h2V7zm10 10H7v-3l-4 4 4 4v-3h12v-6h-2v4z';

/**
 * Total ascent in metres of walking this route out and back.
 *
 * Mirrors `Route.outAndBack` in Routes.kt, and has to: a card that says "68 m
 * of climb" beside a looped route is describing a walk nobody is going to take.
 * Reversing the ground turns every descent into a climb, so the answer is the
 * sum of the *absolute* rise of every segment — which for a route that does not
 * end where it started is not twice its one-way figure.
 */
function loopedClimb(r) {
  var segs = (r && r.segments) || [], m = 0;
  for (var i = 0; i < segs.length; i++) {
    m += Math.abs(segs[i][2]) / 100 * (segs[i][1] - segs[i][0]);
  }
  return m;
}

/** Markup for the mark. `on` lights it. Every UI styles `.loop` itself.
 *  Fork (ernie/stride), EV14: given the route's `id`, a GPX loop gets a mark
 *  that says LOOP (`.loop.lap`) instead, which only picks the route: a loop
 *  already ends where it began, so there is no out and back to offer. */
function loopMark(on, id) {
  if (id && rmIsLoop(id)) return '<span class="loop lap"><b>LOOP</b></span>';
  return '<span class="loop' + (on ? ' on' : '') + '">' +
         '<svg viewBox="0 0 24 24"><path d="' + LOOP_PATH + '"/></svg></span>';
}

/**
 * Did this tap land on the loop mark rather than on the card around it?
 *
 * Walks up from the target rather than using `closest`, which on this WebView
 * is not reliable from an SVG child, and the thing under a finger here is
 * usually the `<path>`.
 */
function tappedLoop(e) {
  for (var n = e && e.target; n; n = n.parentNode) {
    if (n.classList && n.classList.contains('loop')) return true;
  }
  return false;
}

/** Route names are typed by a person on a phone, and every UI builds its cards
 *  with innerHTML. */
function esc(t) {
  return String(t == null ? '' : t).replace(/[&<>"]/g, function (c) {
    return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c];
  });
}

/* ========================================================================= */

global.STRIDE = {
  track: track,
  groundTrack: groundTrack,
  profile: profile,
  hillCount: hillCount,
  adapt: adapt,
  setPlan: setPlan,
  screenFor: screenFor,
  resetDerived: resetDerived,

  flow: flow,
  routePoints: routePoints,
  routePage: routePage,
  routeBar: routeBar,
  canFetch: canFetch,
  routeFetched: function (r) { global.STRIDE_SETTINGS.routeFetched(r); },
  /* Fork (ernie/stride), EV14: the route library, section 6h. */
  canBrowse: canBrowse,
  openLibrary: openLibrary,
  closeLibrary: closeLibrary,
  libraryListed: libraryListed,
  libraryFetched: libraryFetched,
  /* Fork (ernie/stride), EV14: the route map, section 6i. */
  canMap: canMap,
  routeShaped: routeShaped,
  routeMapSeen: rmSeen,       // for a page that skips adapt()
  routeMapPlan: rmPlan,       // for a page that skips setPlan()
  openPreview: openPreview,
  closePreview: closePreview,
  loopMark: loopMark,
  tappedLoop: tappedLoop,
  loopedClimb: loopedClimb,
  esc: esc,
  profiles: profiles,
  allowGuest: allowGuest,
  DURATIONS: DURATIONS,
  SHAPES: SHAPES,

  UI_META: UI_META,
  people: people,
  defaultWalker: defaultWalker,
  uiList: uiList,
  currentUi: currentUi,

  tap: tap,
  leadLabel: leadLabel,
  pressLead: pressLead,
  redLabel: redLabel,
  pressRed: pressRed,
  pausedEnd: pausedEnd,
  pressEnd: pressEnd,
  stepper: stepper,
  hold: hold,
  suppress: suppress,
  justWoke: justWoke,
  wakeStep: wakeStep,
  boardTrouble: boardTrouble,
  openApps: openApps,   // Fork (ernie/stride)
  physicalStart: physicalStart,   // Fork (ernie/stride), EV5
  sleepMs: sleepMs,
  setDeepSleep: setDeepSleep,

  mmss: mmss,
  nf: nf,
  km: km,
  mi: mi,
  limits: limits,
  speedStep: speedStep,
  spd: spd,
  spdUnit: spdUnit,
  warmupText: warmupText,
  distUnit: distUnit,
  miles: miles,
  kmText: kmText,
  quickPick: quickPick,       // Fork (ernie/stride), EV7
  quickPresets: quickPresets, // Fork (ernie/stride), EV7
  quickSeen: qpSeen,          // Fork (ernie/stride), EV7: for a page that skips adapt()
  progressPct: progressPct,   // Fork (ernie/stride), EV6
  signPairs: signPairs,       // Fork (ernie/stride), EV6
  applyUnits: applyUnits,
  // Fork (ernie/stride), EV9: training programs (section 6f); every theme since EV13
  progHere: progHere,
  progScreens: progScreens,   // EV13: the program screens for a page that is not Clay (section 6g)
  progList: progList,
  progById: progById,
  progSession: progSession,
  progDays: progDays,
  progBlurb: progBlurb,
  progMaxText: progMaxText,
  progRows: progRows,
  progSummary: progSummary,
  progWalkerId: progWalkerId,
  progNeedsBanner: progNeedsBanner,
  progBannerSeen: progBannerSeen,
  progKeyLine: progKeyLine,
  progBegin: progBegin,
  progStrip: progStrip,
  // Fork (ernie/stride), EV10: progress (section 6f)
  progProgress: progProgress,
  progSkip: progSkip,
  progIsDone: progIsDone,
  progWeekDone: progWeekDone,
  progNextText: progNextText,
  progCardLine: progCardLine,
  progSummaryList: progSummaryList,
  progReset: progReset,
  progRestart: progRestart,
  progRunText: progRunText,
  progWeekBar: progWeekBar,
  // Fork (ernie/stride), EV12: heart-rate control (section 6f)
  progHeartChip: progHeartChip,
  progHeartLine: progHeartLine,
  durationLabel: durationLabel,
  fanName: fanName,
  fanLabel: fanLabel,

  ZONES: ZONES,
  zoneRows: zoneRows,
  effort: effort,
  beatStyle: beatStyle,

  stub: stub,
  demo: demo,

  /** document.getElementById, because every UI wants it on the first line. */
  $: function (id) { return document.getElementById(id); }
};

})(window);
