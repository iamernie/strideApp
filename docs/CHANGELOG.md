# Changelog for the console builds (ernie/stride)

The fork's own record. Every build that reaches the treadmill gets an entry here, in the same commit that bumps `strideEvVersion` in `console/stride/gradle.properties`. Upstream's own releases stay in `RELEASE_NOTES.md`; this file lists only what the fork adds or changes on top of them. Scheme: the upstream version, then `-EV<n>`; `n` goes up by one per console build.

## 1.0.3-EV16 (2027-01-02)

Base: upstream 1.0.3 (keranm/strideApp) plus the FitPro 2 cold-start fix. On top of EV15.

### Changed
- The map box is a middle box on every theme: Clay, Daylight and Pacer had taken nearly the whole width and now leave the theme's scene on either side, as the other four already did.
- The map now waits for the card to be laid out before it takes its size, so the first frame shows the whole box filled instead of the left half.

## 1.0.3-EV15 (2027-01-02)

Base: upstream 1.0.3 (keranm/strideApp) plus the FitPro 2 cold-start fix. On top of EV14. Owner: "I want that map in the middle of the screen using the theme. Not a big full screen image on its own."

### Added
- The map (`stride-route.js`, `Tiles.kt`, `RouteShape.kt`): a route with a shape draws its map in each theme's middle place, the box where the theme draws a route's hills, in the theme's frame and colours, with the theme's header, hero and control row untouched above and below. The orange line is the route, the green ring the start, the red dot where you are, placed by belt metres along the shape (there and back for an open route, a lap again for a loop). The elevation strip runs along the bottom edge of the same box, from the route's own heights, with the same dot on it. Two views: the whole route on the start screen (PREVIEW) and until the walk begins, then a closer view that follows the dot and recentres only when the dot nears the edge. Settings, My routes, While I walk a route chooses the map or the hills drawing (default map); slopes-only routes keep their hills whatever it says.
- Map tiles (`Tiles.kt`): from tile.openstreetmap.org over https, a 6 s timeout, a User-Agent that names STRIDE, each tile kept under the app's files (`tiles/z/x/y.png`) and served from there without the network; past 4000 tiles the longest unread go until 3000 remain. Nothing is fetched from anywhere but the tile host. The attribution line "© OpenStreetMap contributors" is drawn on the map.
- Leaflet 1.9.4 is vendored under `assets/ui/vendor/leaflet/` unmodified (BSD-2-Clause, its licence kept), loaded from the app's own assets with every interaction off; nothing loads from a CDN.
- The bridge: `routeShape(id)` answers a GPX route's shape, heights, loop flag and length; `tileBase()` answers where the page loads tiles from. A plain Node test (`src/test/js/route-map.test.js`, 5 cases) and `RouteShapeTest.kt` cover where the dot goes.

## 1.0.3-EV14 (2027-01-02)

Base: upstream 1.0.3 (keranm/strideApp) plus the FitPro 2 cold-start fix. On top of EV13. Owner: "I just really like the map for routes", and "store them in like github and have search/selector. The person enters the name of a route or sees all of the submitted ones and then it downloads to the console." The map and the height strip come in the next build; this one brings the files in and keeps their shape.

### Added
- Routes from GPX files, read on the console (`Gpx.kt`): the track points in file order (several track segments joined, waypoints left out), the distance along the track, thinned to about one point every 10 m and never more than 3000, and the heights by distance. The hills are worked out from the heights in chunks of about 100 m, each rounded to the nearest half percent and held at -3 % going down; chunks of the same grade are joined. A file without heights is flat. A file with fewer than two points, under 200 m of movement, or over 5 MB is refused with a plain message.
- Loops: a GPX whose last point is within 150 m of its first is walked once, one lap, and never turned round; its distance is one lap. Open GPX routes turn round as before when the loop mark is on, and their shape and heights turn round with the hills.
- The route library: an index file and GPX files beside it on a web server. Settings, My routes, Route library holds the address of the index (`route_library_url`, default `https://git.ernieverse.net/ernie/stride-routes/raw/branch/main/index.json`, changeable). The console only ever downloads files from the index's own address. The last index that answered is kept, and shown marked as old when the network is down.
- BROWSE on the route picker, on all seven interfaces, in each one's own keys and colours: the library's routes as cards (name, area, distance in the walker's unit, climb, description), a filter box on the on-screen keyboard that narrows the list on every key (by name or area), GET on a card, ON CONSOLE on a route that is already here, MORE when there are over six, BACK. With no routes on the console yet, the picker opens the library by itself.
- The errors it can show: no network, route not found, file too large, not a usable GPX, and a damaged index.
- The owner's library opens with one route, kept in the library and not in this build: "Toronto Marathon 10K", Toronto, Canada, "The 2027 race course at Exhibition Place: one flat loop of 10.1 km."
- A pretend library on the desktop preview (`?library=off` tries it with no network).

### Changed
- A route from a GPX file is kept in a file of its own with its shape, heights, source file and time added, and survives a restart; REMOVE deletes it.
- The route list the pages get says `hasShape` for each route, and leaves the shape itself out.

## 1.0.3-EV13 (2027-01-01)

Base: upstream 1.0.3 (keranm/strideApp) plus the FitPro 2 cold-start fix. On top of EV12. Owner: "It should be for all themes and everyone should have their own information. The exception is guests."

### Added
- Training programs on the Original, Ember, Cluster, Daylight, Pacer and Vista interfaces, the same as on Clay, so every interface has them: a Programs card on the control step, the program list with its warning strip, the start screen (levels, WEEK and DAY with done marks, the next session, the warning card with the heart-strap line and the key line, I UNDERSTAND, the step table, SKIP THIS DAY, BEGIN held until the warning is read and the key is in), the strip during the run (step, program line with the top speed and the heart chip, the plan line with the zone, NEXT and the notices, RESUME PLAN with the percent), and My progress with RESTART PROGRAM, DO THIS ONE AGAIN and MORE. Each drawn in that interface's own colours and shapes.
- Progress and history stay per walker on every interface; a Guest keeps nothing and sees no MY PROGRESS.
- The shared program screens live in one place (`progScreens` in stride-core.js), filled by a fixed set of ids and classes; each interface adds only its own markup and styles.
- Daylight: the program screens are sheets of card with the green for what is chosen and done, and the run strip is a card in the title's place over plain hills.
- Pacer: the program screens are slabs and pills in lime, and the run strip is a slab across the hero band with RESUME PLAN at its right-hand end.
- Vista: programs are keys like the other choices, what is read sits on the glass the live panels use, and the run strip is glass in the segment's place over the sky.

### Changed
- Programs are no longer limited to Clay: only the Settings switch `programs_on` turns them off.
- Daylight, Pacer and Vista: the control step's row widens to take the Programs card, only when there are programs to offer.
- The desktop preview's demo program shows on every interface.

## 1.0.3-EV12 (2027-01-01)

Base: upstream 1.0.3 (keranm/strideApp) plus the FitPro 2 cold-start fix. On top of EV11; the program screens are still on the Clay interface only.

### Added
- Heart-rate control in programs, with a heart strap only (the grips are ignored for it). Every 15 seconds, on a good reading: above the zone the program eases 0.2 km/h, below it gives 0.2 km/h back. A give-back never goes above the step's speed times the walker's percent, and an ease never goes under half the step's speed. The belt still moves at the gentle ramp speeds.
- The easing is separate from the walker's own percent: the percent shown stays the walker's, RESUME PLAN leaves the easing in place, and each new step starts again at its own speed. A speed-up by hand while easing keeps the percent and the next ease carries on from the new speed.
- No good strap reading for 30 seconds turns the zone off, and the program follows its steps as before.
- Zones by level, as a share of 220 minus age (`zone_lo`, `zone_hi` on each level in the program file; a level without them gets 55 to 65 %). A walker with no age is worked out as 40, and the strip says so once.
- Clay: a heart chip in the program strip ("in zone", "easing", "giving back", "out of zone", "no strap: zone off"), the heart messages on the notice line ("Heart high: easing 0.2 km/h", "Heart low: giving back 0.2 km/h", in the walker's unit), and the level's zone in bpm on the plan line.
- Clay: one line on the start screen's warning card: "With a heart strap the program holds your pace in a zone for your level; without one it follows the steps."

## 1.0.3-EV11 (2027-01-01)

- Clay: My progress drew no rows (its renderer shared a name with the workout summary's); fixed, and an empty state shows when nothing is stored.

## 1.0.3-EV10 (2027-01-01)

Base: upstream 1.0.3 (keranm/strideApp) plus the FitPro 2 cold-start fix. On top of EV9; the program screens are still on the Clay interface only.

### Added
- Program progress, remembered per walker, program and level (`program_progress` in Settings). A session counts as done only when the program's own last step ends. A session stopped, cooled down early or interrupted by the safety key stays the same one, to be walked again. A Guest keeps nothing.
- The next session opens by itself: a program's start screen opens at the week and day that are next, and after the last one it says "Program complete". The program list shows "Week 2, Day 3" on a program with progress.
- Done marks: the WEEK and DAY steppers say "done" for a finished day, and for a week whose days are all finished.
- SKIP THIS DAY on the start screen, pressed twice (SKIP, then SURE?). It moves on to the next session without marking the day done, and never goes past the last session.
- A setter for the walker's max speed in a program (`setMaxKph`). There is no screen for it yet.
- Progress is kept through Settings → reset, like the people list.
- Session history per walker, program and level (`program_history` in Settings): date, time, distance, average speed, highest incline, calories, whether it finished, and the average scale. Newest first, the last 60 kept. A session that ends early is kept only when it lasted 5 minutes or more. A Guest keeps nothing.
- My progress, from a MY PROGRESS key on the program list (named walkers only): one card per program and level started, with where the walker is ("Week 2, Day 3" or "Program complete"), sessions done, a bar of done days per week, and the last six sessions in the walker's unit. Two cards a page, MORE for the rest.
- RESTART PROGRAM on each card, pressed twice (RESTART PROGRAM, then SURE?). It clears that level's place, done marks and history.
- DO THIS ONE AGAIN on each session row: that session becomes the next one (done marks stay) and its start screen opens.

## 1.0.3-EV9 (2027-01-01)

Base: upstream 1.0.3 (keranm/strideApp) plus the FitPro 2 cold-start fix. The program screens are on the Clay interface only; the other six come later.

### Added
- Training programs that set the belt speed and the incline by themselves. A program has levels, weeks and days; each session is a list of steps by time or by distance. Speed changes only at a step boundary, rises at 0.5 km/h per second and falls at 1.0, and a stopped belt first goes to the board minimum. The incline follows each step at the Settings rate, and a hand on INCLINE takes it until the next step. Nothing is written while the safety key is out. The last step ends the workout. Pause holds the program clock; COOL DOWN hands over to the cool-down and the program waits.
- Six built-in programs: Couch to 5K, 10K builder, Hill walk, Steady 30, First steps and Speed walk (`assets/programs/builtin.json`). Every pace is between 4.8 and 11.5 km/h and every grade between 0 and 12 %.
- Scale factor: slowing down by hand sets the rest of the program to that share of its speed, measured from the step's own speed (10 to 9 km/h is 90 %, then 8 is 80 %), never below 50 %. Speeding up raises it, up to 100 %; a speed above the program is kept until the step ends. Incline is never scaled. RESUME PLAN clears the factor and climbs back at 0.5 km/h per second.
- Max speed in a program: the lowest of the board's maximum, the program's, the level's and the walker's (`max_kph` on the walker, not set by default). SPEED presses stop there. The treadmill's own speed keys can still go above it, and STRIDE follows them rather than pulling the belt down.
- A 15-second notice before each step change, with the next step's speed and incline, in the state sent to the page.
- Kill switch: Settings key `programs_on`, on by default. Off, no program can be listed or started.
- Clay: a Programs card beside Casual, My routes and Guided, shown when there are programs. It opens a list of the programs: name, a line on weeks, days, session length and levels, the level names, and the top speed.
- Clay: a start screen for one session: level, week and day, the time, top speed and top incline, and a table of the steps (time or distance, speed, incline, and a heart-rate range where the step has one).
- Clay: the warning before the belt moves. BEGIN stays off until I UNDERSTAND is tapped, and while the safety key is out, when the key line says so. The list carries a one-line version of the warning.
- Clay: during a program, the readout at the top shows the step and its time or distance left, the step number, the max speed (in the warning colour when the belt is above it), and the plan's speed and incline. For the 15 seconds before a change it shows NEXT in coral, with the next speed and incline and the seconds left. Slowed by hand, a percent chip and RESUME PLAN appear under SPEED. The badge reads WEEK and DAY.
- Clay: the speed presets stop at the program's max speed.
- Every program speed on screen is in the unit chosen in Settings, mph to one decimal.
- Settings → Treadmill → Training programs: "Training programs" on or off (`programs_on`), and "Show the program warning every session" (`program_banner_every`). With the second one off, each person sees the warning once, on that console.

## 1.0.3-EV8 (2027-01-01)

Base: upstream 1.0.3 (keranm/strideApp) plus the FitPro 2 cold-start fix.

### Added
- Speaker keep-alive against the amplifier hiss. While the screen is off during a workout (running or paused), STRIDE plays digital silence on one track at the output's native rate, so the audio output never powers down and the treadmill's amplifier always has a live input. No audio focus is taken and the volume is not touched. It stops when the screen turns on, the workout ends or the app closes. The log says "speaker keep-alive started" and "speaker keep-alive stopped (reason)". Settings → Display → "Keep the speakers live when the screen is off (stops the amp hiss)", on by default (`speaker_live`).

### Changed
- Quick pick: speed presets are whole numbers, in km/h and in mph: 2, 3, 4, 6, 9, 12, 15, 19 km/h or 1, 2, 3, 4, 5, 7, 9, 11 mph on a 0 to 19 km/h board. When the target is between presets (4.5, say), none is outlined and a "now 4.5" line under the presets shows the target. Incline presets are unchanged.

## 1.0.3-EV7 (2027-01-01)

Base: upstream 1.0.3 (keranm/strideApp) plus the FitPro 2 cold-start fix.

### Added
- Quick pick for speed and incline, in all seven themes: tap the big SPEED or INCLINE readout for eight presets under it. Speed runs from a slow walk to the board's maximum, packed towards walking paces; incline runs from the lowest grade through 0 to the top. The current target is outlined. One tap sets it, through the same path as the +/- keys, and closes the panel. It takes the theme's colours, font and corner radius, as the Apps panel does. It also closes on a tap outside it or on the treadmill's own speed or incline keys. Speed presets show only while the belt is moving.

### Fixed
- Fan on a Gen 7 (FitPro 2) board: the fan level the board reports is now the app's level. After the treadmill's own fan keys, the fan tile shows the real level, and a tap steps on from it. It used to step from the app's stale level. On this board the tap cycle is OFF, LOW, MEDIUM, HIGH; AUTO is never sent, so it no longer appears in the cycle.

## 1.0.3-EV6 (2027-01-01)

Base: upstream 1.0.3 (keranm/strideApp) plus the FitPro 2 cold-start fix.

### Changed
- Route sign (Clay and Vista, the two themes that draw one): a slope icon now stands before the grade and a flag icon before a new number, the progress along the course in whole percent (from the path marker's position; 100% only at the end). It was a bare grade, which read as progress on a flat route. Icons are inline SVG in the theme's accent; the sign is no wider than before.

## 1.0.3-EV5 (2027-01-01)

Base: upstream 1.0.3 (keranm/strideApp) plus the FitPro 2 cold-start fix.

### Added
- FAN on a Gen 7 (FitPro 2) board: the fan tile's OFF, LOW, MEDIUM, HIGH are written to the board's `FAN_STATE` (0x0081) as 0, 1, 2, 3 and read back into the log; AUTO is not sent. The encoding is a guess under hardware test (see protocol/FITPRO2_PROTOCOL.md). `FAN_STATE` is subscribed where the board advertises it, so a console fan key shows in the log.
- The treadmill's own START key on the "Who's up?" screen starts a Guest workout, through the same page path as tapping Guest and the casual start (warm-up, no coaching, no publishing). Only when Guest is offered on that screen, no workout is running, the safety key is in and the screen is awake. STOP keeps its existing behaviour.

### Changed
- Floating workout HUD: RETURN keeps its full rounded outline (it takes the width left beside a fixed chevron circle, 12 dp apart), and the HEART column is never narrower than its "bpm" unit. Card width unchanged at 330 dp.

## 1.0.3-EV4 (2027-01-01)

Base: upstream 1.0.3 (keranm/strideApp) plus the FitPro 2 cold-start fix.

### Changed
- Floating workout HUD: the card is 330 dp wide so the labels read in full (SPEED, INCLINE, DISTANCE, HEART); labels and units are larger (12 sp); the heart-rate column has a HEART label and a bpm unit like the others (a dash until a strap reads); PAUSED is drawn smaller so it fits its column.
- Floating workout HUD: the collapse button is a chevron toward the screen edge instead of a minus.
- Floating workout HUD: the card and the collapsed dot can be dragged; on release they snap to the nearest screen corner, which is remembered across restarts and in every theme. It keeps clear of the status and navigation bars (24 dp top and bottom, 16 dp at the sides).
- Settings → Display gets "Card position" (top left, top right, bottom left, bottom right; default top right), the same stored corner the drag writes.

## 1.0.3-EV3 (2027-01-01)

Base: upstream 1.0.3 (keranm/strideApp) plus the FitPro 2 cold-start fix.

### Added
- Floating workout HUD over other apps: speed, incline, distance, heart rate (a dash with no strap), RETURN to STRIDE, collapse to a round button showing the speed; the state is remembered across workouts. It shows only while another app is in front and the workout is running or paused (PAUSED replaces the speed). Follows the selected theme, card background about 88 percent opaque.
- The Apps panel takes the selected theme's colours (text, dim text, surface, accent, border) instead of the neutral grey; layout unchanged.

## 1.0.3-EV2 (2027-01-01)

Base: upstream 1.0.3 plus the FitPro 2 cold-start fix.

### Changed
- Clay and Vista: the workout bar is re-spaced to fit an APPS key (between +INCLINE and FAN), so apps can be launched mid-workout on those themes too; the other keys are narrower (Clay 196/150 px to 176/124 px, Vista 176/138/190 to 150/118/164).

## 1.0.3-EV1 (2027-01-01)

Base: upstream 1.0.3 plus the FitPro 2 cold-start fix. First build signed with the fork's persistent debug key (the data was carried over by hand from the throwaway-signed build).

### Added
- App launcher: an APPS button on the profile screen of all seven themes and on the workout bar of five (Clay and Vista came in EV2), opening a panel of the installed apps. System and iFIT packages are filtered out; nothing is hardcoded.
- Selectable apps: Settings gets an Apps section with a switch per installed app; the hidden list is saved with the other settings and survives restarts. "RESET every setting" clears it.
- Keep-alive foreground service while a workout runs behind another app, with a "Workout running, tap to return" notification; started when STRIDE leaves the front with the belt moving, stopped on return and once the belt rests, never on a pause.
- Version line: `1.0.3-EV<n>` from `strideEvVersion`, shown on the profile screen of every theme and in Settings, About.
- Fork build pipeline: `console` branch, fork-only `debug build` workflow on the mirror, one persistent debug key held as a repository secret, so updates install in place and keep the app data.

### Changed
- Settings rail buttons shrink from 66 to 60 px when the Apps section is present (ten entries did not fit at 66).
- Rows in the Apps panel open on finger lift so the list can scroll.
