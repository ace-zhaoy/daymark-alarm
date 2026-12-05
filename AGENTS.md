---
description: Daymark Alarm (hk.daymark.clock) architecture, scheduling, UI refresh, dual-flavor, and release guardrails.
---

# Daymark Alarm Engineering Rules

## 1. Alarm Scheduling Architecture (Standard Implementation Only)
- Preserve **per-alarm independent registration** via `AlarmManager.setAlarmClock` (as specified in the Daymark 1.0.13 spec). Do **not** rewrite scheduling into single-alarm chaining unless explicitly requested.
- Every alarm's `fireIntent` and `showIntent` in `AlarmScheduler` must set a unique `Intent.setData(Uri)` (`daymark://alarm/<key>`, `daymark://show/<key>`) in addition to its `requestCode`, preventing OEM ROMs (such as Meizu Flyme) from deduplicating or overwriting earlier alarms via `Intent.filterEquals()`.
- When `reconcile()` runs with `forceReregister == false` (minute tick, `onResume`, or another alarm firing), preserve existing registered tickets without re-arming them. When `forceReregister == true` (cold start, boot, package replace, exact-alarm permission restored), re-register pending tickets including those still within the 10-minute late window (`LATE_WINDOW_MS`).
- Keep Direct-Boot-safe ring-buffer diagnostic logging (`AlarmLog`, capped at 300 lines, silent on no-op minute ticks) intact whenever modifying `AlarmScheduler`, `AlarmReceiver`, `RingService`, or `SystemReceiver`.

## 2. Root UI Refresh & Visual Continuity
- Root tabs (`AlarmsTab`, `CalendarTab`, `HolidaysTab`, `SettingsTab`) must use diff-based refresh (`DateRules.rootDisplaySignature` + `MainActivity.computeRootSignature`). Do not rebuild root view trees on idle `ACTION_TIME_TICK` broadcasts.
- Keep drag/settle deferral in `CalendarTab` / `MonthPagerView` so refreshes never interrupt month paging, and preserve scroll positions across updates.
- **State reference consistency**: In `MainActivity.onResume()` and `ACTION_TIME_TICK`, always run `AlarmScheduler.reconcile(this, false)` before `Store.loadState(this)`, and **never replace `MainActivity.state` when skipping a root re-render** (signature unchanged); otherwise existing view listeners retain a stale `State` instance and clicks silently mutate detached objects. As defense-in-depth, all UI click/switch/async callbacks across tabs and sub-screens must resolve live `Alarm`/`Source` via `host.state()` rather than mutating closure-captured `State` or model references.
- **Flicker-free scroll preservation & card anchoring**: Manage scroll state centrally in `MainActivity` (`tabScrollY[4]` + `ScreenEntry.scrollY`) across `saveAndReconcile()`, `refreshUi()`, `pushScreen()`, `popScreen()`, and `switchTab()`, restoring via `ViewTreeObserver.OnPreDrawListener` before the first frame draw (avoid `ScrollView.post()` top flashes). Use `saveAndReconcileKeepingAnchor(AlarmsTab.alarmCardAnchorTag(alarmId))` for alarm switch/skip/undo actions (do not anchor-shift when `prevScrollY == 0` so the top Hero card stays visible), and smoothly scroll to top when tapping the already-selected bottom tab.

## 3. Dual-Flavor (`direct` / `play`) & Settings Invariants
- Keep `play` flavor strictly free of `REQUEST_INSTALL_PACKAGES` and any in-app update UI (`BuildConfig.ENABLE_IN_APP_UPDATE == false`, no-op `UpdateInstaller` under `app/src/play/`).
- Keep version/update rows consolidated in the bottom **「关于」** card of `SettingsTab` (no duplicate top-right header version text).
- Keep the hidden diagnostic log trigger (**5 taps on the「软件版本」row** opening `DebugLogScreen`) decoupled from single-tap「检查更新」.

## 4. Repository, Secrets & Verification
- The default Git branch is `master` (not `main`).
- Never commit `keystore.properties`, `app/daymark-release.jks`, `local.properties`, or any Cloudflare/backup secrets.
- Before tagging or releasing, follow the `daymark-release` skill runbook in full: run all four local dual-flavor checks before pushing, then watch the GitHub Actions run (`gh run watch`) and verify live GitHub Release assets and `https://daymark.zhaoy.uk/latest.json`:
  `.\gradlew.bat testDirectReleaseUnitTest testPlayReleaseUnitTest assembleDirectRelease bundlePlayRelease`
- Primary real-device test targets include Meizu Flyme (Android 10 / API 29 & Android 13 / API 33); keep OEM `AlarmManager` and background-execution constraints in mind during diagnosis.

## 5. Communication
- Communicate with the user exclusively in Simplified Chinese (简体中文) across progress updates, plans, walkthroughs, and summaries, unless explicitly asked otherwise. Keep code identifiers, CLI flags, file paths, and log keys verbatim.
