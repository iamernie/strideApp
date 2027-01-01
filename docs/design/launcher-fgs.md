# Fork design: app launcher + foreground service + workout HUD

Owner decision 2027-01-01 (Ernie: "Have Claude build them", "this should become an official project on the development server").
Status: design, awaiting the plan pass. Lives in the fork only; may be offered upstream later (upstream is read-only until then).

## 1. Branch layout (fork)

| Branch | Holds | Builds |
|---|---|---|
| `main` | the upstream release commit (v1.0.3) | nothing |
| `fitpro2-cold-start-lock` | the upstream PR branch: the cold-start fix only | nothing |
| `console` | what runs on the treadmill: main + the fix branch + fork features | the CI debug APK |

The console must carry the cold-start fix, so every fork feature builds on `console`, never on `main`.

## 2. Launcher

Mechanics:

- Kotlin, in the existing `bridge` object of `MainActivity.kt` (the `window.Stride` bridge, `addJavascriptInterface(bridge, "Stride")`):
  - `apps()` answers a JSON array `[{pkg, label, icon}]` of installed apps with a launcher icon. Built from `queryIntentActivities(ACTION_MAIN + CATEGORY_LAUNCHER)`. Excluded: system packages (`com.android.*`, `android`, `com.google.android.*`), every `com.ifit.*` package, and `dev.stride.hud` itself. Sorted by label. The Android Settings app is included explicitly (`com.android.settings`). `icon` is a 96 px PNG as a `data:image/png;base64,...` string.
  - `launchApp(pkg)` does `packageManager.getLaunchIntentForPackage(pkg)` then `startActivity`; answers `true`/`false`.
- Manifest: a `<queries>` block for `ACTION_MAIN` + `CATEGORY_LAUNCHER`. Not required at targetSdk 28, kept so the code stays correct if the target ever moves.
- UI: one new button `btnApps` in each of the 7 theme pages (`clay`, `cluster`, `daylight`, `ember`, `original`, `pacer`, `vista`), placed next to that theme's SETTINGS button on the profile screen and in the workout screen's bottom bar, using that theme's own button class so it takes the theme's colours, font and radius. This is how every existing button (`btnSettings`, `btnFan`) follows the theme: same id in every page, theme-specific markup. The plan pass names the exact insertion line per page.
- `stride-core.js` binds `btnApps` by id, calls `Stride.apps()`, and opens a panel built the way the existing overlays are (the wake prompt and the board panel are deliberately colourless, inline styles, so they do not pick a side between the accents): a list of icon + label rows, a CLOSE row. Tap = `Stride.launchApp(pkg)`.
- No app is hardcoded: the list is what is installed. Hide-list candidates beyond the filters above are a setting, not code.

Owner addition 2027-01-01: the apps on the launcher are selectable. Settings has an "Apps" section (absent when no app is installed): one row per installed app with its icon, label and the page's switch, under the note "Hidden apps stay off the launcher." A switch calls `Stride.setAppHidden(pkg, hidden)`, which saves the setting `hidden_apps` (a list of package names, default empty, reported by `settingsJson()`) through the usual `saveSetting` path. `apps()` rows carry `hidden`, and the panel lists only the rest. When every app is hidden, the panel says "No apps. Choose them in Settings." and offers a SETTINGS button that opens that section.

## 3. Foreground service

- New file `KeepAliveService.kt`: `startForeground` with a notification on channel `stride` (created once in `MainActivity.onCreate`, so Android 13's one-time notification prompt appears while STRIDE is in front). Text: "Workout running" / "Tap to return"; `contentIntent` = the MainActivity launch intent (singleTop, so it returns to the running instance).
- Started from `MainActivity.onStop` when `Session.isMoving(session)`; stopped in `onResume` and in every session-end path if it was started. `START_NOT_STICKY` (nothing to restore: the board state lives in the activity).
- Manifest: `android.permission.FOREGROUND_SERVICE` and `<service android:name=".KeepAliveService" android:exported="false"/>`. targetSdk 28 means no `foregroundServiceType` and no type permission.
- `targetSdk` stays 28: it is load-bearing for `BootReceiver` (background activity start from a boot receiver closes at API 29).

Not in this build: media follow (belt pause pauses the video), the course view and the internal route server (board cards).

## 4. Builds and signing

- The console runs a debug build (needed for `run-as`, prefs edits and the WebView debug bridge). Debug builds come from the fork-only workflow `debug-build.yml` on `console`: unit tests plus `assembleDebug`, artifact `stride-debug-apk`.
- The fork keeps one debug key: `~/.android/debug.keystore` restored on the runner from the repo secret `STRIDE_DEBUG_KEYSTORE` (base64). Every console build is signed with it, so `adb install -r` keeps the app data across updates.
- One-time cost: the build installed today was signed with a throwaway runner key. The first build from `console` therefore needs an uninstall: snapshot the app data first (`run-as`, tar, `adb exec-out`), restore after. Later updates keep the data.

## 5. Test list (console on, nobody on the belt)

1. Each of the 7 themes shows the Apps button on the profile screen and the workout bar, in that theme's style.
2. The panel lists Moonfin; tapping it opens Moonfin.
3. Return by the notification or the Launcher3 icon: STRIDE is in its previous state, no black screen.
4. Belt at 2 km/h, open Moonfin, play 20 minutes of video: STRIDE survives, `dumpsys activity processes` shows the service as foreground.
5. End the session: the notification is gone.
6. Force-stop STRIDE during a moving session: the service dies with the process, the board stops the belt (its watchdog).

Display rules while testing: never send KEYCODE_SLEEP or KEYCODE_WAKEUP with STRIDE in front; a black screen is cured by `adb reboot`.

Owner change 2027-01-01: the Apps panel (§2) is no longer colourless. It takes the page's own colours from its `:root` custom properties at open time (first present of each candidate list: text `--ink`; dim `--dim`, `--ink-dim`; surface `--panel`, `--card`, `--glass`, `--bg-1` over base `--bg`, `--bg-0`, `--paper`, `--dock`; accent `--accent`, `--coral`, `--amber`; border `--line`, `--rule`, `--track-line`), the body font, and a per-theme corner radius. A missing variable keeps the old neutral value. Layout, rows, icons and the lift-to-open behaviour are unchanged; Settings → Apps is untouched.

## 6. Workout HUD (owner ask 2027-01-01)

A floating card over other apps while a workout runs behind them: speed, incline, distance, heart rate, RETURN, and a collapse button.

- New file `WorkoutHud.kt`: `HudFormat` (pure text), `HudState` (pure show rule and collapse), `HudTheme` (static palette per theme), and `WorkoutHud`, a plain `android.widget` tree added with `WindowManager.addView` as `TYPE_APPLICATION_OVERLAY`, `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_NO_LIMITS`, `WRAP_CONTENT`, top-end. Only the card's bounds take touches; swipes, keys and the remote stay with the app underneath. Nothing is drawn without `Settings.canDrawOverlays` (SYSTEM_ALERT_WINDOW, granted by `tools/unchain.sh`).
- Values: `MainActivity.lastSnap`, the Snapshot the page renders. Speed is `Snapshot.speed` (the setpoint), incline `Snapshot.incline`, distance `Snapshot.distance` (km/mi, 2 decimals), heart rate `Snapshot.pulse`; no reading (no strap, no grips) shows "—". Units follow Settings → units.
- Show rule: armed in `onStop` when the session is a workout (warm-up, running, cool-down or paused); removed in `onResume` and `onDestroy`. A 1 s main-thread tick re-reads the session: **paused shows PAUSED in place of the speed, RETURN still works** (owner ruling 2027-01-01); summary and welcome (home, idle) remove it and stop the tick.
- RETURN: `startActivity(MainActivity, NEW_TASK | SINGLE_TOP | REORDER_TO_FRONT)` from the application context, the notification's intent plus reorder; allowed from the background by SYSTEM_ALERT_WINDOW.
- Collapse: the chevron (EV4; "–" before) folds the card to a 56 dp round button showing the speed ("II" when paused); a tap unfolds it. Remembered across workouts in the private preferences file `stride_hud` (key `collapsed`).
- Theme (owner steering 2027-01-01): the card follows `chosenUi()` through a static table in `HudTheme` copied from each page's `:root` variables (card, text, dim, accent, border, radius), the card at alpha 0xE0 (≈0.88), text opaque. Unknown theme: the neutral dark card.
- Display rules: the window exists only while STRIDE is not in front, sends no key events, and does not touch MainActivity's window, brightness or keep-screen-on.

EV4 (owner decisions 2027-01-01, after the first run on the console):

- Layout: the expanded window is a fixed 330 dp wide (it was `WRAP_CONTENT`, which the platform first measures at its preferred dialog width: 264 px on the console, labels cut mid-word). Four columns SPEED, INCLINE, DISTANCE, HEART, each its content's width plus an equal share of the rest, single-line. HEART has the same shape as the others: a dash until a strap reads, unit bpm. Labels and units 12 sp; values 28 sp; PAUSED (a word, not a number) 20 sp. The collapse button is a chevron toward the screen edge (› on the right, ‹ on the left); the dot is unchanged.
- Corner: one stored setting, `hud_corner` (`top-left` | `top-right` | `bottom-left` | `bottom-right`, default `top-right`), in the usual settings store, so it survives restarts and applies to every theme. Settings → Display → Card position writes it through `saveSetting`; the HUD reads it on every show and every 1 s tick, so a change applies on the next show.
- Margins: 16 dp from the left or right edge (as before), 24 dp from the top or bottom. The window is laid out inside the system bars (`fitInsetsTypes` = system bars, and no `FLAG_LAYOUT_NO_LIMITS`), so it never sits under the status or navigation bar.
- Drag: on the card's background and on the dot, never on RETURN or the chevron (clickable, they take their own touches). A press becomes a drag only past 12 px; a shorter press moves nothing and the dot's tap still expands it. A drag moves the window with `updateViewLayout`; on lift it snaps to the corner of the screen quarter holding the window's centre and stores that corner in `hud_corner`, the same value the Settings row shows. `FLAG_NOT_TOUCH_MODAL` is unchanged: touches outside the card still go to the app underneath.

EV6 (owner 2027-01-01): the route sign (Clay `#sign`, Vista `.sign`; the other five themes draw no sign) carries icons because the owner read its grade as progress. It shows a slope icon before the grade and a flag icon before the progress, the whole percent of the course at the path marker's own position (`STRIDE.progressPct`, 100 only at the end). The icons are inline SVG in the theme's accent.

EV7 (owner 2027-01-01): tapping the big SPEED or INCLINE readout in any theme opens a quick pick (`STRIDE.quickPick`, stride-core.js §6e). It shows eight presets, the current target outlined in the accent. A tap sends the difference through `Stride.speed` / `Stride.incline`, the +/- keys' path, and closes the panel. The panel is themed like the Apps panel (`appsPalette`, `APPS_RADIUS`), at most 426 px wide, and sits under its readout. It closes on a tap outside it (which is swallowed), on a preset, or when the snapshot's target moves (the treadmill's own keys, or a ramp).

EV8 (owner 2027-01-01):
- **Speaker keep-alive** (`SpeakerKeepAlive.kt`). With the screen off, the audio output went to standby after 3 s of silence and the treadmill's amplifier hissed.
  - While `SpeakerRule.shouldRun` holds (setting `speaker_live` on, the display off per `ACTION_SCREEN_OFF`/`ON`, and a workout running or paused), one looping static AudioTrack of zeros keeps the output live.
  - It is checked on every snapshot (`push`) and on each screen broadcast.
- **Quick pick:** speed presets are whole numbers. A target between presets shows as "now x.x" under them.

Test list additions (EV4):

15. Card shows SPEED, INCLINE, DISTANCE, HEART in full; HEART shows "—" and bpm with no strap, the number once a strap reads.
16. The collapse button is a chevron pointing at the nearer side edge.
17. From each corner, drag the card to each other quarter and lift: it snaps there; Settings → Display → Card position shows the new corner.
18. Drag, then tap RETURN and the chevron: both work. A short press (under 12 px) on the dot expands it without moving it.
19. Change Card position in Settings, leave for Moonfin: the card appears in the chosen corner.
20. Restart STRIDE (force-stop and relaunch), start a workout, leave: same corner.

Test list (console on, nobody on the belt, belt at 2 km/h):

7. Start a workout, Apps → Moonfin: the card in the stored corner (default top-right) in the chosen theme's colours, speed/incline/distance, "—" for heart rate with no strap.
8. Swipe and tap Moonfin outside the card, use the remote: Moonfin responds; the card never takes focus.
9. The chevron collapses; end the workout, start another, go to Moonfin: still collapsed. Tap expands.
10. RETURN: STRIDE in its previous state, no black screen, the card gone.
11. Pause (or pull the safety key) while in Moonfin: the card stays, PAUSED in place of the speed, RETURN works.
12. Finish the workout from STRIDE, then open Moonfin: no card.
13. Revoke overlay with appops: no card, no crash; the notification still works.
14. Each of the 7 themes: the Apps panel and the card take that theme's colours.
