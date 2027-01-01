# Fork design: app launcher + foreground service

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
