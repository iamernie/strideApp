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
- Collapse: "–" folds the card to a 56 dp round button showing the speed ("II" when paused); a tap unfolds it. Remembered across workouts in the private preferences file `stride_hud` (key `collapsed`).
- Theme (owner steering 2027-01-01): the card follows `chosenUi()` through a static table in `HudTheme` copied from each page's `:root` variables (card, text, dim, accent, border, radius), the card at alpha 0xE0 (≈0.88), text opaque. Unknown theme: the neutral dark card.
- Display rules: the window exists only while STRIDE is not in front, sends no key events, and does not touch MainActivity's window, brightness or keep-screen-on.

Test list (console on, nobody on the belt, belt at 2 km/h):

7. Start a workout, Apps → Moonfin: the card at top-end in the chosen theme's colours, speed/incline/distance, "—" for heart rate with no strap.
8. Swipe and tap Moonfin outside the card, use the remote: Moonfin responds; the card never takes focus.
9. "–" collapses; end the workout, start another, go to Moonfin: still collapsed. Tap expands.
10. RETURN: STRIDE in its previous state, no black screen, the card gone.
11. Pause (or pull the safety key) while in Moonfin: the card stays, PAUSED in place of the speed, RETURN works.
12. Finish the workout from STRIDE, then open Moonfin: no card.
13. Revoke overlay with appops: no card, no crash; the notification still works.
14. Each of the 7 themes: the Apps panel and the card take that theme's colours.
