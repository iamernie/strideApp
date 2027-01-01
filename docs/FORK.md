# Fork rules (stride, fork of keranm/strideApp for the NordicTrack T10 console)

Read this before any change in this fork. Design of the current fork features (app launcher, keep-alive service, floating workout HUD): `design/launcher-fgs.md`.

## What this is

A private fork of STRIDE (Apache-2.0, github.com/keranm/strideApp), the replacement console app for the NordicTrack T10 treadmill (Android 13, iFIT Gen 7). The console is a real machine with a moving belt: code here drives it.

## Layout

- `main` = the upstream release commit. `fitpro2-cold-start-lock` = the upstream PR branch (the cold-start fix only). `console` = what runs on the treadmill (main + fix + fork features). Fork features build on `console`.
- App code: `console/stride/app/src/main/java/dev/stride/hud/` (Kotlin; the UI bridge is the `bridge` object in `MainActivity.kt`, exposed to the page as `window.Stride`).
- UI: `console/stride/app/src/main/assets/ui/` with 7 theme pages (`clay`, `cluster`, `daylight`, `ember`, `original`, `pacer`, `vista`) plus the shared `stride-core.js` and `stride-settings.js`. Buttons are the same id in every page and theme-specific markup: a new button gets one line per page with that theme's class.
- Builds: the fork-only workflow `.github/workflows/debug-build.yml` on `console` (unit tests + `assembleDebug`, one persistent debug key from the repo secret). Nobody builds locally; the dev box has no Android SDK.

## Version line

- Console builds read `<upstream version>-EV<n>` (EV = ErnieVerse), e.g. `1.0.3-EV1`; an upstream build has no suffix.
- Bumping is one line per console build: `strideEvVersion` in `console/stride/gradle.properties`. `app/build.gradle.kts` turns it into `versionNameSuffix`; `versionName` stays upstream's.
- Settings → About and the profile screen's version line (`#verLine`, filled by `stride-core.js`) both read `BuildConfig.VERSION_NAME` through `Stride.about()`.

## Hard rules

- `targetSdk` stays 28. It is load-bearing: `BootReceiver` starts STRIDE at power-on through the API 28 allowance for background activity starts.
- Never send KEYCODE_SLEEP or KEYCODE_WAKEUP to the console while STRIDE is in front (EGL context loss, black screen; cure is `adb reboot`). Tests on the console happen with nobody on the belt.
- Upstream (keranm) is read-only: no PR, issue, comment or push from this fork without the owner's explicit per-action OK.
- Minimal diff: keep upstream code in place, gate behaviour with small ifs, put fork code in new files, and give every modified upstream file a visible change notice (Apache-2.0 modified-files clause).
- Automation and assistants do not commit, push, tag or create releases: the operator does. No Co-Authored-By trailers or any tool attribution in commits or code.
- Every build that reaches the treadmill bumps `strideEvVersion` in `console/stride/gradle.properties` and adds its entry to `docs/CHANGELOG.md` in the same commit.
- The console's app data is the owner's: nothing in this repo may reset it (an uninstall resets it; a same-key `adb install -r` keeps it).
