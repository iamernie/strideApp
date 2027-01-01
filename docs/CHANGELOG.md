# Changelog for the console builds (ernie/stride)

The fork's own record. Every build that reaches the treadmill gets an entry here, in the same commit that bumps `strideEvVersion` in `console/stride/gradle.properties`. Upstream's own releases stay in `RELEASE_NOTES.md`; this file lists only what the fork adds or changes on top of them. Scheme: the upstream version, then `-EV<n>`; `n` goes up by one per console build.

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
