# AGENTS.md

Guidance for AI coding agents working on **Focus**, a macOS-only Electron menu-bar app that locks every screen during sleep
hours (default 20:00 – 08:00), Screen Time style: One More Minute (once per night) or a 4-digit passcode for 15 minutes.

## Rules for every change

1. **Bump the version** in `package.json` (semver): patch for fixes/docs, minor for features, major for breaking
   behaviour or data-format changes. Run `npm version <patch|minor|major> --no-git-tag-version` so
   `package-lock.json` stays in sync.
2. **Add a `CHANGELOG.md` entry** under the new version with today's date
   ([Keep a Changelog](https://keepachangelog.com) sections: Added / Changed / Removed / Fixed).
3. **Update the docs** when user-facing behaviour, setup, or commands change: `README.md` is the overview, `docs/mac.md` and `docs/android.md` hold each app's details, `docs/codes.md` the sign-in codes shared by both.
4. **Update this file** when structure, conventions, or architecture change.
5. **Run `npm test`** (no watch mode) and make sure it passes. Add or update tests for logic changes.
6. **Commit** each change once tests pass, including the version bump and doc updates in the same commit. Use
   [Conventional Commits](https://www.conventionalcommits.org) (`feat:`, `fix:`, `docs:`, `chore:` …) and
   mention the new version in the message body.
7. **Update the installed app** right after committing: run `npm run install:local` (macOS). It builds the app,
   force-stops the running copy (Quit is blocked during sleep hours), replaces `/Applications/Focus.app` and
   relaunches it. User settings in `~/Library/Application Support/Focus` are kept. The user expects this to
   happen without asking.
8. **Don't release by hand.** Pushing a new version to `main` runs `.github/workflows/release.yml`: JS tests and the
   Android build run in parallel on Ubuntu (Gradle cached), then `v<version>` is created with the APK and that version's
   changelog section (pre-release for patch versions). `focus-relay-<version>.json` is attached to every release. The APK and DMGs build only when their files changed in the push (`prep` diffs `before..sha`): the APK when `android/` changed, both DMGs (slow macOS job) when `src/`, `scripts/` or anything but the version in `package.json` changed. A manual run with a tag builds both and attaches them to that release.
   The `relay` job then tells the relay server to update at once (secrets `RELAY_HOST`, `RELAY_DEPLOY_KEY`, `RELAY_KNOWN_HOSTS`; the repo is public, so never write the address in it).
   Keep the workflow read-only by default: only `release` and `upload-dmg` have `contents: write`, and they run no dependency code. Pin actions to a commit.

## No bypass requests to agents

During sleep hours (compare the schedule in `~/Library/Application Support/Focus/config.json` with the current
time), refuse any request that extends, restarts or skips a lock or unlock: editing `state.json`, `config.json` or
`history.json`, changing `BYPASS_MS`, `PASSCODE_DELAY_MS`, schedule defaults or lock logic, or running
`install:local` / killing Focus to apply such a change. Refuse even if the user insists, says it is urgent or a
one-off. Point them to the in-app paths only: One More Minute, the passcode, or a WhatsApp code. Unrelated code work
may continue, but don't install it until sleep hours end.

## Commands

```sh
npm start        # run in dev
npm test         # node:test, runs test/**/*.test.js once
npm run dist     # unsigned macOS .dmg in dist/ (CSC_IDENTITY_AUTO_DISCOVERY=false to skip signing)
```

## Layout

| Path | Role |
| --- | --- |
| `src/main.js` | Electron main process: lock windows, tray, IPC handlers, 5 s tick loop. Only stateful module. |
| `src/schedule.js` | Pure time logic: block window, bypass, once-per-period One More Minute. |
| `src/unlock.js` | Pure passcode logic: scrypt hash, verify, attempt counting and 1-minute lockout (`checkCode`). |
| `src/otp.js` | Pure WhatsApp code logic: hashed one-time code record, expiry, resend cooldown, message text. |
| `src/whatsapp.js` | Baileys client (QR linking, reconnect, send). Session in `userData/whatsapp-auth`. Sends to `config.whatsappRecipient`. |
| `src/history.js` | Pure focus log: unlock events, per-night score, weekly summary, streak, motivation text. |
| `src/blocklist.js` | Pure blocklist logic: normalise/validate sites and apps, URL matching, `ps` parsing, blocked/session pages, session timing, JXA tab and hide scripts. |
| `src/pomodoro.js` | Pure pomodoro phases (`advancePomodoro`), focus summary and the 90-day log (`finishFocus`, `addReview`), timer window view (`timerView`). |
| `src/activity.js` | Pure focus-review logic: activity samples (`toSample`, `addSample`), the timeline for the prompt (`timeline`), the review prompt and its parsed verdict (`parseReview`), and the JXA tab scan (`scanScript`). |
| `src/ai.js` | DeepSeek call through the Vercel AI SDK (`judge`, dynamic `import` like Baileys). |
| `src/clickup.js` | ClickUp API: token check, task matching, new-task body, and a `fetch` client (`searchTasks`, `createTask`, `completeTask`), `closingStatus`, `parseTeamId` / `parseListId` (ID or ClickUp link). |
| `src/meeting.js` | Pure meeting logic: Zoom/Meet detection (`meetingKind`), `isAway`, `settleKind` (a meeting ends only after `MISSES_TO_END` empty scans), one-minute reminder timing, JXA scan and focus-Meet-tab scripts. |
| `src/nudge.js` | Pure pomodoro nudge: active time with no mode (`trackUnfocused`), `isNudgeDue` / `markNudged` (`NUDGE_AFTER_MS`), tray title (`unfocusedTitle`). |
| `src/report.js` | Pure daily report: per-mode time tracked each tick (`trackTick`, `state.today`) and the report shown in the window (`dailyReport`). |
| `src/shutdown.js` | Pure sleep-hours shutdown: `shutdownStep` (`soft` / `force`), `shutdownTimes` for the lock screen, JXA scripts (`quitAppsScript`, System Events permission check and shut down). |
| `src/placement.js` | Pure window bounds: `centered` and `topRight` (stacked `below` another window) in a display's work area, `sameBounds`. |
| `src/codes.js` | Pure sign-in code logic, ported to `Codes.kt`: `detectCode`, sender names, the relay payload, `mergeEntries`, card and menu text. |
| `src/relay.js` | Client for the otp-share relay: libsodium sealing, signed `send`, `listen` (long poll), first `connect`, `invite`/`join`, devices. |
| `src/messages.js`, `src/mail.js` | New texts from the Messages database (`node:sqlite`, read-only) and new mail over IMAP (`imapflow`). `mail.js` also runs on the relay, as part of its bundle. |
| `src/code-hub.js` | Everything that brings codes in, and the relay account's devices and invites. No Electron; tested with fakes. |
| `src/codes-app.js` | The Electron side of codes: card window, setup windows, menu items, ⌥⌘C, `codes:*` IPC. |
| `src/config.js` | Pure config defaults, validation (`parseRecipient` for the WhatsApp number) and `applySettings`. |
| `src/update.js` | Mac update check: `newestUpdate` (newest release with a DMG for this chip), `fetchReleases`; `checkForUpdate` in `main.js` runs at launch + every `UPDATE_CHECK_MS`, tray item opens the DMG. No auto-install (the app is unsigned). |
| `src/store.js` | JSON persistence in `userData` (`config.json`, `state.json`, `history.json`, `pomodoros.json`, `codes.json`). |
| `src/theme.js` | Window background per appearance, for the moment before a page has loaded. |
| `src/icon.js` | Tray icon drawn as a BGRA bitmap (no image assets). |
| `src/preload.js` | `window.focusLock` bridge exposed to renderers. |
| `src/renderer/` | `codes.*` (code card), `codes-setup.*` (connect, join, add a device or mailbox; one page, `?step=`), `codes-tab.js` (Codes tab, loaded by `settings.html`), `lock.*` (lock screen + keypad), `settings.*`, `blocked.*` (session offer and in-session notice), `pomodoro.*` (goal and task picker), `timer.*` (top-right pomodoro timer, summary and focus review), `reminder.*` (meeting reminder), `nudge.*` (start-a-pomodoro card), `quit.*` (passcode to quit), `report.*` (today's report), `escape.js` (Esc closes the window unless a `<dialog>` is open; not used on the lock screen), `links.js` (`titleNodes`: URLs in task names shown as their domain, dotted underline, full URL as tooltip; with an `onOpen` handler they are clickable without selecting the task, used by the pomodoro picker via `pomodoro:open-link`, which opens a URL only if it is in that task's name in `pomodoroMatches`; used by pomodoro, timer and report, tested via `vm`), `format.js` (lengths, clock, countdown; tested via `vm`), `list-editor.js` (entry chips), `nights.js` (week chart for the lock screen and report), shared `styles.css`. |
| `.github/workflows/release.yml` | Release on push to `main` when the version has no release yet: APK if `android/` changed, arm64 and x64 DMGs if the Mac app changed, notes from `CHANGELOG.md`. |
| `relay/` | The relay server for sign-in codes, nothing to install. `lib/mailboxes.js` reads mailboxes with `lib/vendor/mail.js`, a committed bundle of `src/mail.js`, `src/codes.js`, `imapflow` and `mailparser`: run `npm run bundle:mail` after changing any of them (a test fails otherwise), never in the release job, which must not run dependency code. `index.js`, `lib/`, `public/` came from otp-share's `server/` and have been changed since. `launcher.js` (one file, runs on the server) installs `focus-relay-<version>.json` from the newest release, checks every 6 h, verifies GitHub's `sha256` digest, checks `/healthz` and goes back to the previous version on failure; the same digest means no restart. `build.js` packs that file (deterministic; keep versions and dates out of it), `install.sh` sets up the systemd service; `dokku-update.sh` is installed on the Dokku server as `/usr/local/sbin/focus-relay-update`, the only command the GitHub Actions key may run (copy it there again after changing it): it restarts the app until the launcher reports the released digest; `Dockerfile` runs the launcher on Dokku with `RELAY_HOME=/data` (mounted storage, and never two containers at once: both would write the same files). Tests in `relay/test/`, run by `test/relay-server.test.js`. |
| `scripts/install-local.sh` | Build and install/replace `/Applications/Focus.app`, then relaunch it. |
| `android/` | Android companion (Kotlin, Compose, own Gradle build, not in `release.yml`). `core/` is a pure JVM module ported from `schedule.js`, `unlock.js` and `blocklist.js` (`Schedule.kt`, `Unlock.kt`, `Entertainment.kt`: app categories, `blockedPackages`, session duration) with tests in `core/src/test`; `app/` has the side effects: `EnforcementService` polls the foreground app via UsageStats (it tracks every resumed activity, `visibleAfter`, so an app in split screen or a floating window still counts; an installed web app runs in a browser screen (`*WebApkActivity`), so `webAppAfter` / `webAppShown` in `Browsing.kt` map that screen to the last opened `org.chromium.webapk.*` package for the block check, while `current` stays the browser for the VPN; `LockActivity`/`BlockActivity` are `resizeableActivity=false`) and opens `BlockActivity` (duration offer), settings in `MainActivity` (every change auto-saves 700 ms after the last edit, `AUTOSAVE_DELAY_MS`; a change that needs the phone lock asks for it and is undone if not confirmed; tabs: Modes, Categories, Pomodoro, Report, Setup (`SettingsTab` and the bottom bar in `Tabs.kt`); Updates and Troubleshooting sit at the bottom of Setup; `AppPicker` has search), prefs in `Store.kt`, `LockActivity` (sleep-hours home: tappable clock opening the alarms, time left (`minutesUntilEnd`), a bottom row with the default Phone, Messages (optional, `Config.showMessages`) and Camera apps, every app not blocked by `Config.sleep` (an `Entertainment` value using the shared category definitions: `sleepBlockedPackages`, `withDefinitions`, `selectionOf`; the Sleep editor, opened from the built-in Sleep card at the top of the Modes tab (`SLEEP_EDITOR_ID`, not a `Mode`, so it can't be deleted or started; the name "Sleep" is reserved), reuses `CategoryList`) via `sleepHomeApps` (only those in `Config.homeApps`; swipe left opens every allowed app in the launcher's apps list layout (`CategorizedApps` alone, no header; swipe right there goes back; cloned apps from other profiles (`cloneApps`, `withClones`, `launchClone` in `Apps.kt`, keys `<pkg>#clone:<serial>`, `LauncherApps`) are listed beside the app they copy but not enforced; in `Config.homeApps` a clone is picked by its own key (`pickedClones`, offered in `HomeAppsDialog` when its original is); swipe right on the main page opens Google only when it isn't blocked in sleep hours, swipe down the notifications; shared pieces live in `HomeParts.kt`: `SleepBackdrop`, `AppName`, `Dock`, and `HomePager.kt`), named by `Config.homeNames` and sorted by that name; picked and renamed in the **Home and sleep screen apps** box on the Modes tab, not inside the Sleep editor); sleep hours are a blocklist (`lockCovers(fg, blocked, essential)`, migrated once from the old allowlist in `loadConfig`), and `Config.extraAllowed` (Always allowed apps, Modes tab) applies to every mode and Sleep, all as plain names with no icons on purpose, **Skip sleep mode** as the only way out (no One More Minute or 15-minute unlock on Android; `EventKind.SKIP`, pick `SKIP_MIN_MINUTES` = 5 up to what is left of `SKIP_BUDGET_MS` = 2 h per night: `skipRemainingMs`, `skipAvailable`, `maxSkipMinutes`, `grantSkip` in `Lock.kt`; same 30 s wait and phone lock, optionally starts a mode with it (`skipModeChoices` in `Lock.kt`, `startSkipMode` in `LockActivity` calls `beginSession` for the skip's minutes only after `Granted`), doesn't use `unlockUsedAt`, counts in the night score, **Lock now** trims it so unused time returns) after the 30 s wait; `isLockShown` also covers a 5-minute preview, `canStartPreview` only outside sleep hours, `Store.previewUntil`). `core/` also has `Lock.kt` (`LockState`, `isLockRequired`, `grantUnlock`, once-per-night checks) and `Settings.kt` (`settingsErrors`, `needsApproval`: any change after setup needs a fingerprint). `Biometric.kt` wraps the framework `BiometricPrompt` (`confirmWithPhoneLock`, `authAvailable`: any weak biometric or the device credential, minSdk 30); there is no passcode on Android. `AppCategory` is a class keyed by `id` (built-ins in `AppCategory.builtIn`, `custom:<name>` for your own); `Entertainment.customCategories` / `removedCategories` hold created and deleted ones (`addCategory`, `deleteCategory`, `categoriesOf` (alphabetical), `categoryNameError`). **Websites are categorised like apps**: `Config.definitions.knownSites` / `siteCategories` are shared by every mode (`assignSiteCategory`, `removeSite`, `siteCategoryOf`), each mode only ticks them (`Entertainment.sites` ticked, `neverSites` exceptions; `isSiteBlocked`, `setSitesBlocked`, `modeSites` feeds the VPN via `blockedSites`), and sites appear inside category groups with the apps; adding one happens in the Categories tab (`CategoriesTab` in `Modes.kt`: add a website with its category, move apps and websites between categories, create and delete categories, `CategoryList(manage = true)`); modes and the other pickers only tick apps, websites or whole categories and can't move, add or remove anything (`manage = false`). Settings UX rules: say what an action does in plain words, flag unsaved changes above Save, explain empty states, and confirm anything that affects every mode. **A category switch is ON only when explicitly selected** (`categoryState`: selected and nothing excepted; ticking items one by one stays PARTIAL), and selected categories cover anything added later. `Entertainment.categoryOverrides` (set with `assignCategory` in the expandable `CategoryGroup` rows of a mode's editor, where each app's checkbox is `isAppBlocked` and the three-state switch (`categoryState`, `TriStateSwitch`) uses `setCategoryBlocked` / `setAppsBlocked` (exceptions in `neverBlocked`); **websites** (`Entertainment.sites`, `Sites.kt`: `normalizeSite`, `siteMatches`) are blocked by the page you see, not what it loads (`Browsing.kt`): while a browser is in front (`browsersIn`: apps in the Browsers category, overrides included), the read-only accessibility service `SiteWatcher` reads its address bar (on accessibility events, throttled, and every 3 s; skipped while the bar is focused, since it then holds typed text), sets `SeenPage.blockedEntry` (`blockedEntryFor` over `blockedSites`) and opens the offer (`offerBlockedSite`, once per visit: `SeenPage.offeredFor` is cleared only when the seen site changes, because browsers retry refused pages; **Not now** on a site offer returns to the browser, `backToBrowser`). `FocusVpnService`, a local VPN only for those browsers (`addAllowedApplication`, `browserApps`) that routes only a fake DNS address into the tunnel (`Dns.kt`: `parseDnsPacket`, `dnsQuestionName`, `nxdomainFor`, `udpReply`), answers NXDOMAIN only for the seen blocked site and its subdomains (`refusesLookup`), holds other lookups for a blocked site up to `LOOKUP_HOLD_MS` in case the bar catches up (without the reader, `guessAfterLookup` sets the seen site instead: a blocked site's own address looked up `BURST_GAP_MS` after the previous non-background lookup (`isBackgroundHost`), and opens the offer), and forwards everything else with `DnsResolver.rawQuery` on the underlying non-VPN network. `EnforcementService.syncBrowsing` (every tick) starts the VPN while a browser is in front or visible and stops it `VPN_GRACE_MS` after (`vpnWanted`), only with Website blocking on and a site in some mode, restarting it when the running mode changes; the reader is optional (`addressBarReadable`: the one-time `WRITE_SECURE_SETTINGS` adb grant, with which `setSiteWatcher` switches the reader on only while a browser is in front because payment apps (`PAYMENT_PACKAGES`) refuse to run next to an accessibility service, or the user enabling it in Accessibility settings). Website blocking and the reader are one setting (`Config.websiteBlocking`, Setup). The reader also adds time per site (`SiteTime.kt`: `siteOfHost`, `addSiteTime` per 10-minute slot for 24 h, `recentSites`), skipping incognito/private tabs (`isPrivateLabel` on browser controls outside the `WebView`), listed in the Categories tab (**Visited in the last 24 hours**, uncategorised first, category menu per row); after `SITE_TIME_NEEDED_MS` = 15 min on a site without a category (`siteTimeNeedsCategory`, `knownSiteFor`) it opens `CategorizeActivity` with `EXTRA_SITE`; **Not now** or Back snoozes it for a day (`SITE_SNOOZE_MS`). The lock covers the launcher through `EnforcementService` polling, sites are timed per site (never per page) only through the address bar, and Private DNS / Secure DNS bypass the block; `launchableApps` auto-sorts uncategorised apps into Browsers, Games or Utilities, and remembers each reported category except Browsers (`seenCategories` pref, `rememberCategories`, `withRemembered`) so a reinstalled app that reports none keeps it, `AppsByCategoryDialog` in `MainActivity.kt`) beat the category an app reports (`categoryOf`). **Modes** (`Modes.kt` in core: `Mode(id, name, kind, selection)`, `Config.modes`, `Config.definitions` for the shared categories/overrides; Entertainment is just the default `ALLOW_ONLY` mode `DEFAULT_MODE_ID`, editable and deletable): `ModeKind.ALLOW_ONLY` apps/sites are held back (`OFFER`) until you start the mode and only they open during it (`NOTICE` for everything else), `ModeKind.BLOCK` apps/sites open normally and are blocked (`NOTICE`) while it runs and allow-only apps stay closed too. `buildPlan` / `planVerdict` give each package its verdict, `blockedSites` / `siteBlockedHere` / `siteOfferMode` drive the VPN. One session at a time: `sessionUntil` plus `sessionMode` in prefs (`activeMode`), started by `beginSession` (Modes tab with a duration, or the offer in `BlockActivity`; starting allow-only needs the phone lock, block does not; ending any mode early asks nothing, on the Mac too) and tagged on `HistoryEvent.mode` for the per-mode report; the break after an allow-only session lasts that mode's `Mode.breakMinutes` (5 to 30, `MIN_BREAK_MINUTES`/`MAX_BREAK_MINUTES`, stored as `mode.<id>.break`) and counts allow-only sessions only (`breakUntilMs(events, gateModes)`); Sleep has no such break yet. Modes are stored as `modeIds` plus `mode.<id>.*` prefs (`Store.kt`), migrated once from the old Entertainment keys. UI is `ModesTab` and `SetupTab` in `Modes.kt` (tabs: Modes, Categories, Pomodoro, Report, Setup (`SettingsTab` and the bottom bar in `Tabs.kt`); Updates and Troubleshooting sit at the bottom of Setup; the Modes tab lists Sleep, then your modes; Back and re-tapping the Modes tab leave an editor; Setup (opened by tapping the Protection pill) lists what protection needs and holds the permissions, phone lock status and the website-blocking VPN switch; the Modes list also has Always allowed apps and a Preview button on the Sleep card; every mode card and editor says apps/sites are blocked or allowed with counts (`modeSummary`) and each app row notes where else it is ticked or always allowed (`appNotes`), Modes shows `websiteStatus`). A mode's apps and websites are picked in `FullScreenModal` (**Choose apps and websites**, `CategoryList` inside it); Always allowed apps, the Sleep apps (**Choose apps**) and the sleep-screen apps (`HomeAppsDialog`, with a rename list) use the same `CategoryList` in `FullScreenModal`; Always allowed and the sleep-screen apps go through `ListPickerModal`, which wraps a throwaway `Entertainment` built from the picked set (`verb` = "allowed" or "shown"). **Always allowed apps (`Config.extraAllowed`) are never blocked by any mode** (`never` in `buildPlan`) and are hidden from the mode editors' app lists; **essential apps are hidden from every picker too** (mode editors, Sleep, Always allowed) and listed by name in the **Essential apps** box under Always allowed apps. **Browsers are essential in modes** (`EnforcementService` passes `browsersIn` into `buildPlan` as allowed and exempt; the mode editor hides the Browsers category and browser apps, `CategoryList(hidden = …)`), but not in Sleep; websites are added in the Categories tab (name, category menu, Add). **Essential apps** (`essentialApps`: `defaultApps` (default dialer, SMS and camera apps), contacts, clock, emergency, payment apps (Google Pay, Wallet, Samsung Pay), Play services, share sheet and photo picker, system UI, plus `Config.extraAllowed`) are never covered by the lock or blocked by any mode, and neither is Settings' `ConfirmDeviceCredential*` fingerprint/PIN prompt (`isCredentialPrompt`, ignored as foreground and as a visible app, so paying with Google Pay works while Settings is blocked); **The apps list is the source of truth**: `ModePlan.listed` (every launchable app) makes `planVerdict` ALLOW anything outside it, such as global search or system overlays. An app in the list with no category (`needsCategory`, not essential, always allowed or a browser) gets `CategorizeActivity` on opening (`EnforcementService.askCategory`): the picked category is saved as an override and the app is relaunched, no phone lock because an unsorted app is blocked nowhere.  Focus's own non-lock screens count as covered (`<pkg>/ui`) so settings can't be used to dodge the lock. During an allow-only session `planVerdict` (core) allows only that mode's apps, essential apps, the launcher and Focus's own UI; other apps get `BlockActivity` with `KIND_NOTICE`, and starting a session relaunches the app that triggered the offer. Screens Focus opens over another app (block, lock, category) carry `FLAG_ACTIVITY_NO_USER_ACTION`, so the covered app doesn't get `onUserLeaveHint` and a video doesn't auto-enter picture in picture when a mode ends. Settings reloads the shared definitions (`knownSites`, `siteCategories`, `categoryOverrides`) on every resume (`resumes` in `MainActivity`), because `CategorizeActivity` saves them behind its back. **Home screen** (`HomeActivity`, optional `HOME` launcher, chosen in Android's default home app setting from the Setup tab's `HomeScreenSection`; minimalist-launcher style): the home page looks like the sleep screen (`SleepBackdrop`, clock, apps listed from the bottom, `Dock`); it lists the apps chosen for the sleep screen (`Config.homeApps`, named by `Config.homeNames`, one shared list edited in the **Home and sleep screen apps** box on the Modes tab; **Focus settings** is no longer listed there, it is the floating `SettingsCog` at the top right of the home and apps pages; the list is read-only here so the list can't be loosened without the phone lock) in plain text and the default Phone, Messages (`Config.showMessages`) and Camera at the bottom; swipe left opens the apps page (expandable category cards like settings' `CategoryGroup`, from `categoriesOf`, search), swipe right opens the Google app, swipe down while at the top calls `StatusBarManager.expandNotificationsPanel` by reflection (`EXPAND_STATUS_BAR`); Back returns to the home page. It counts as Focus's own UI (`<pkg>/ui`) so enforcement covers it in sleep hours, and `onResume` also forwards to `LockActivity` when the lock is due. **What's new** (`Changelog.kt` in app and core): the Gradle task `copyChangelog` copies the repo's `CHANGELOG.md` into the APK assets, `parseChangelog` (core, tested) reads it, and the **i** button in the Updates section of Setup opens it in a `FullScreenModal`. **Usage** (`Usage.kt`): `foregroundMs` turns UsageStats events into per-app time (`appUsage`), shown for the last 24 h. The foreground notification (`Banner`) counts down an Entertainment session (**End now**) or a sleep-hours unlock (**Lock now**, `EndSessionReceiver` clears `bypassUntil`). **History** (`History.kt`, stored by `recordEvent` / `endEvent` in `Store.kt`): unlocks, One More Minute and Entertainment sessions are events; `recentNights`, `nightScore`, `perfectStreak` and `today` feed `ReportCard` (`Report.kt`), nights start at `trackingSince`; `windDownKey` drives the reminder `EnforcementService.windDown` posts 30 minutes before sleep hours. Entertainment sessions are followed by a 5-minute break (`breakUntilMs`, from the last session event) during which `BlockActivity` shows `BreakScreen` instead of the offer. **Pomodoro** (`Pomodoro.kt` and `ClickUp.kt` in core, pure and tested: `startPomodoro`, `advancePomodoro`, `finishFocus`, `todayTotals`, `parseTaskTitle`, `matchTasks`, `dueTasks`, `relativeDue`; `PomodoroTab` in `Pomodoro.kt` and `ClickUpClient.kt` (blocking `HttpURLConnection`, run on `Dispatchers.IO`) in the app): the running pomodoro, summary, 90-day log and ClickUp token/workspace/list live in prefs (`Store.kt`); `EnforcementService.pomodoroTick` calls `advanceFocus` every tick, posts the phase-end alert (`pomodoro` channel) and the ongoing banner (`Banner.Kind.POMODORO`, Stop / End break action in `EndSessionReceiver`); while `isFocusing`, gated apps get `KIND_NOTICE`, which sends them home without a prompt; a pomodoro can't start during a mode. Morning prompt (`isMorningPromptDue` in `MorningPrompt.kt`, `EnforcementService.morningPrompt`, opens `MainActivity` on the Pomodoro tab via `TabRequest`) and an optional mode per pomodoro (`Pomodoro.mode`, remembered per task in `taskModes`). No AI review or nudge on Android. **Updates** (`Update.kt` in core: `newestUpdate`, `UPDATE_CHECK_MS`; `Updater.kt`): `EnforcementService` calls `maybeAutoUpdate` every tick; it reads the GitHub releases list (not `/latest`, which skips pre-releases), downloads `focus-<version>.apk` and installs it with `PackageInstaller` only when `isLockShown` is false and no session runs; `InstallResultReceiver` turns a pending confirmation into a notification and `BootReceiver` restarts enforcement on `MY_PACKAGE_REPLACED`. `release.yml` builds that APK signed with the `ANDROID_DEBUG_KEYSTORE` secret (the phone's debug key, base64), which must stay the key of installed copies. The `debug` build type is what gets released, with `isDebuggable = false`. `Log.kt` keeps an event log that **Copy log** in Settings exports. UI building blocks (`FocusTheme`, `ScreenRoot`, `Section`, `BigButton`) live in `Theme.kt`; the lock screen forces the dark theme. The Android `versionName`/`versionCode` come from `package.json` (major*10000+minor*100+patch), so bump the version before building an APK. Test with `cd android && ./gradlew :core:test` (JDK 17, `ANDROID_HOME`). |
| `test/` | Unit tests for the pure modules. |
| `docs/mac.md`, `docs/android.md`, `docs/codes.md` | Per-app and sign-in code user docs linked from `README.md`. |
| `docs/screenshots/` | Doc screenshots (`android-*` come from an emulator), rendered from the real renderers with fake data (never from a personal setup). |

## Conventions

- Plain CommonJS JavaScript, no build step. Prefer pure functions; keep side effects in `main.js`, `store.js`, `whatsapp.js`, `codes-app.js`, `code-hub.js`, `relay.js`, `mail.js`, `messages.js`, `judge` in `ai.js` and `createClient` in `clickup.js`.
- Baileys is ESM-only, so `whatsapp.js` loads it with `await import('baileys')`. `FOCUS_WHATSAPP_DRY_RUN=1` logs
  codes to stdout instead of sending them, for end-to-end tests.
- Comments only for a non-obvious *why*. No banners or narration.
- Renderers are sandboxed with `contextIsolation`; strict CSP (`script-src 'self'; style-src 'self'`), so no inline
  scripts or `style=""` attributes. Use classes in `styles.css`.
- IPC handlers check the sender (`isLockSender` / `isSettingsSender`) and never send the passcode hash to a renderer.

## One look for both apps

- **Palette**: `Theme.kt` and the `:root` tokens in `styles.css` hold the same colours (light and dark, plus `ok` and `warn`); `theme.js` and the blocked pages in `blocklist.js` repeat the background. Change them together. Never hard-code a colour elsewhere. Windows follow the system appearance; lock and sleep screens are always dark (`:root.night`).
- **Pieces**: cards with a sentence-case title and a muted line (`.card`, `Section`), a small uppercase accent label above a question (`.label`), one filled button per view, outlined for the rest, `quiet` for Cancel / Not now, `danger` for delete. No emoji as icons.
- **Words**: "Locked until you start it" (`allow` / `ALLOW_ONLY`) and "Blocked while it runs" (`block` / `BLOCK`); a mode is called by its name alone ("Entertainment", not "Entertainment mode").
- **Formats**: 24-hour `HH:mm`; `25 min`, `1 h 05 min` (`format.js`, `usageLabel`). Session lengths: `SESSION_CHOICES_MIN` and `SESSION_PRESET_MINUTES` stay equal.
- **Report**: Today, Pomodoro tasks, Last 7 nights, with the same rows and night colours (`nights.js`, `nightTone` / `nightStats`).
- Different on purpose: the ways out of sleep hours, and Save on the Mac against autosave on Android.

## Android UI consistency

The sleep screen (`LockActivity`) and the launcher (`HomeActivity`) must look and behave alike. Build screens from the
shared pieces in `HomeParts.kt` (`SleepBackdrop`, `AppName`, `CategoryCard`, `SettingsCog`, `CategorizedApps` (search + expandable
category cards), `Dock`) and `HomePager.kt` (`HomePager`, `PageHint`) and settings' category view; don't copy them into an activity. A change to one
screen's app list, search or swipe actions applies to the other too. Swipe actions: right/left/down as documented in
`docs/android.md`. `HomePager` owns them all: a `HorizontalPager` for the two pages, `pulls` for right (Google) and down (notifications, only when the list can't scroll that way), and Back. A swipe from the screen's edge reaches the app as Back (`enableOnBackInvokedCallback`), so it is handled as the swipe it looks like; with the keyboard open Android only closes the keyboard, hence `onTaken`. Never add another gesture handler around these pages: the old one swallowed the skip slider's drags. `CategorizedApps` focuses its search field and opens the keyboard when its page is on screen (`active`). `LockActivity` must not use `showWhenLocked` (the phone's own unlock comes first), and `HomeActivity` draws nothing while `lockDue`.

## Behaviour that must hold

- Lock shows only when configured (a passcode exists) and inside the block window with no active bypass and no mode holding it off.
- **A mode running when sleep hours start finishes first** (`lockHeldUntil` in `schedule.js` and `Lock.kt`, `lockDue` in `main.js`, `lockShown` in `Store.kt`, the only way Android asks whether the lock is due). Only a session with `sessionStartedAt` before the night's `blockPeriodStart` counts, so a mode started during an unlock or a skip can't extend it. Pomodoros without a mode and meetings don't hold it. The hold isn't an unlock in the night's score, and Settings and Quit on the Mac stay disabled during it.
- The passcode unlocks once per night (`usedThisPeriod(history, 'passcode', …)`); after that only a WhatsApp code
  (`lock:send-otp` / `lock:otp`) grants 15 minutes. The code lives only in main-process memory, hashed, and is
  never sent to a renderer. Codes go to `config.whatsappRecipient`, set in Settings; linking needs it saved first, and
  without it WhatsApp counts as unavailable (`whatsappAvailable`, `lockWhatsAppStatus`). Linking and unlinking WhatsApp
  is only allowed while settings are editable, and unlinking a configured app needs the same approval as loosening
  settings (`settings:whatsapp-unlink` returns `reason: 'verify'`).
- Passcode entry on the lock screen waits `PASSCODE_DELAY_MS` (30 s) after Enter Passcode; `lock:passcode` rejects
  early submissions with `too-soon`.
- Settings and Quit are disabled during sleep hours; saving needs approval only when
  `restrictionChanges` (config.js) reports a loosening: a blocked minute becomes unblocked (`scheduleLoosened`), a
  site or app is removed, the passcode changes, or a new WhatsApp recipient is set (whoever gets the codes approves
  unlocks). Then `settings:save` returns `reason: 'verify'` with the changes,
  and approval is a WhatsApp code from `settings:send-otp` (bound to that exact list of changes, message lists them)
  or, only while WhatsApp isn't linked, the passcode. Same attempt counter and lockout as elsewhere. Settings are split into Modes (with Sleep), Pomodoro, Codes and Passcode tabs (WhatsApp linking sits under Passcode).
  `settings:start-mode` / `settings:end-mode` do what the tray does; the first-run setup opens on Passcode.
- Every quit goes through `before-quit`: blocked during sleep hours, otherwise it opens `renderer/quit.html`, and
  `quit:confirm` quits only with the right passcode (same attempt counter and lockout as elsewhere). Shutdown and an
  unconfigured app quit directly. `install:local` uses `pkill -9`, so it is unaffected.
- The primary display lock window uses kiosk mode; secondary displays get a non-interactive lock window.
- Lock windows use `simpleFullscreen` and `setVisibleOnAllWorkspaces`. Never switch back to native fullscreen: it
  puts the lock in its own Space, which macOS leaves behind after sleep. The tick loop rebuilds broken lock
  windows (`repairLock`), wake/unlock-screen rebuilds them (`relockAfterWake`), and Space changes refocus them.
- Every granted unlock is recorded as a history event tagged with its night (`periodStart`). A night's score is
  `1 - unlocked time / sleep-hours length`; "perfect" means no unlocks. Nights before `state.trackingSince` are
  untracked. Scoring uses the current schedule's length.
- **Shutdown in sleep hours** (packaged macOS app only, `canShutDown`; `enforceShutdown` in the tick loop, every
  `RETRY_MS`): `soft` from `SOFT_AFTER_MS` (1 h) after the night's `blockPeriodStart`, `force` from `FORCE_AFTER_MS`
  (2 h). `soft` calls `terminate` on open apps and shuts down only once a pass finds none, so Focus stays up, and
  locked, while an app holds out; `force` calls `forceTerminate` first. No root needed. Only while locked
  (`lockedSince`, reset by an unlock or a wake), never in the first `SETTLE_MS` (5 min) of a lock, and `force` only
  `SETTLE_MS` after the first `soft` try, so a Mac turned on at night can still be unlocked. `turnOff` leaves kiosk mode
  (it disables shutting down), and starts a detached `sleep; open` that brings Focus back if the shutdown is cancelled
  after Focus quit; `before-quit` destroys the lock windows, which otherwise refuse to close and cancel the shutdown.
  The System Events permission is asked for while unlocked (`askShutdownPermission`), because the lock covers the prompt.
- **Lock Now** (tray, only while unlocked in sleep hours) ends the bypass and trims the active history event to the
  time actually used (`endActiveUnlock`).
- **Entertainment mode**: the user-facing name for blocked sites and apps (`config.blockedSites` / `blockedApps`, kept
  as internal names so saved settings still load) and their session (`sessionKind: 'session'`). They apply at all times once configured (macOS only).
  The tick loop lists apps with `ps`, SIGTERMs blocked ones, and runs `enforceTabsScript` via `osascript -l JavaScript`
  only for browsers already running (`tell`-ing a closed browser would launch it). The script points blocked tabs at
  a `data:` page (`blockedPageUrl`, linking back to the original URL). Sign-in hops (`isSignInUrl`: `accounts.*` hosts, `/signin` paths, used by Google login
  through YouTube) are never blocked or sent to the session page. `isSignInUrl`, `blockedSite` and `blockedPageUrl` must stay
  self-contained because they are serialised into that script. Focus, Finder and other system apps can't be blocked.
- Hitting a blocked site or app opens `renderer/blocked.html?kind=offer`, offering its mode for one of
  `SESSION_CHOICES_MIN` (`blocked:start-session` checks the minutes, `state.sessionUntil`). During a session blocked apps aren't quit (the
  triggering app is relaunched), tabs on any *other* web page go to `sessionPageUrl`, and `hideAppsScript` hides
  regular apps outside `sessionAllowedApps` (blocked apps, scriptable browsers, Focus) via `NSRunningApplication.hide`,
  which needs no Accessibility permission. After the session, the first enforcement pass blocks what is still open without an offer (`offersPaused`),
  `enforceTabsScript` sends session-page tabs back to
  the URL embedded in them (`sessionReturnUrl`), and the apps recorded in `state.hiddenApps` are unhidden
  (`unhideAppsScript`). Hiding shows `blocked.html?kind=notice`. App activation triggers
  enforcement immediately during a session. **End Entertainment Mode** in the tray ends it early. While a mode or a sleep-hours unlock is active the tray
  title shows the time left until whichever ends first (`countdownEnd`), refreshed every second by `updateTrayTitle`. No limit on sessions.
  Entertainment sessions are logged in `state.sessionLog` (today only, `logSession`; ending early trims the last entry,
  `endSessionLog`), and the offer and notice windows show today's count and minutes (`sessionStats`).
- **Custom modes** (macOS): `config.modes` is a list of `{id, name, kind, sites, apps}` (`parseModes` in `blocklist.js`: up to
  `MAX_MODES`, names of letters, digits, spaces, `-`, `_`, id is the slug, `entertainment` and `sleep` are reserved).
  Entertainment is the built-in `allow` mode made from `config.blockedSites`/`blockedApps` (`allModes`, `findMode`). An
  `allow` mode's sites and apps are held back at all times (`heldBack`, `offeringMode` picks which mode a hit offers) and
  while it runs only they, browsers and Focus work (`sessionRules`, page and hiding as before). A `block` mode's sites and
  apps are blocked only while it runs (`enforcedBlocks(config, running)` feeds `enforceTabs`/`quitBlockedApps`; no offers
  during any session; `blockedHints` gives each blocked page its sentence). The running mode is `state.sessionMode` (an id,
  `runningMode()`), started from an offer or the tray's **Start Mode** submenu or its card in Settings (`startModeSession`,
  `SESSION_CHOICES_MIN`); a session whose mode was deleted ends on the next tick. Only Entertainment is in
  `state.sessionLog`; the daily report lists each custom mode's minutes (`mode:<id>` in `state.today.ms`, `dailyReport`'s
  `modes`). `restrictionChanges` compares `heldBack` before and after, so shrinking an allow mode or deleting it needs
  approval, changing a block mode doesn't. There is no Kid mode anymore (`sessionKind`, `kidUsedAt` and `stick.cafe` special
  cases were removed).
- **Pomodoro** (`state.pomodoro`: `phase`, `until`, `task`) starts from the tray's **Start Pomodoro…** or the global
  shortcut `POMODORO_SHORTCUT` (⌥⌘P, `showPomodoro`: shows the timer while a pomodoro is active, does nothing while
  locked), which opens `renderer/pomodoro.html`. It opens on tasks due today or overdue
  (`searchTasks` with no searchable words fetches with `dueFilter` through every page, up to `DUE_PAGES`, then `dueTasks`,
  uncapped); every listed task carries a relative due label and its lowercase tag names (`toTask`, `toListItem`).
  Tag chips above the list (`renderTagFilter` in `pomodoro.js`) filter the shown tasks in the renderer only, with no
  ClickUp call; a filter whose tag is gone after a new search is dropped. Without ClickUp (`clickupReady`) the picker takes a typed goal (`pomodoro:start` with `goal`), whose task has an empty id and no link, star or completion (`inClickUp`). Otherwise a goal is required: as it is typed, `pomodoro:search` (debounced 400 ms in the renderer) lists
  ClickUp tasks assigned to the token's user (done and closed ones dropped by `isOpenTask`) in `config.clickupTeamId` that share a word with it; `createClient` reuses the assigned-task
  list for `TASKS_TTL_MS`. `pomodoro:start` takes a `taskId` from any search shown in the window (`pomodoroMatches`, a
  Map in main, since searches can resolve out of order) or `create`s a task in `config.clickupListId` (no defaults; `clickupReady` needs a token and workspace), assigned to the user
  and due today. Typing clears the previous results at once and shows a new-task tile for the goal (hidden when a listed task has that exact name); its **Create** button calls `pomodoro:create`, which creates the task without starting and adds it to `pomodoroMatches`. The main button reads **Create and start** while the new-task tile is selected, otherwise **Start**. Each listed task has a star: `pomodoro:star` calls `setStarred` (priority 2, high, or `null` to clear); a star means ClickUp priority urgent or high (`isStarred`). `matchTasks` and `dueTasks` pick tasks as before, then sort them by priority (`byPriority`); the renderer re-sorts after a toggle. **+1** (tasks due today or overdue, `postponable`) calls `pomodoro:postpone` → `postponeTask`, which sets the due date to tomorrow noon (`tomorrowDueDate`); the due list drops the task. **↗** calls `pomodoro:open-task`, which opens the URL from `pomodoroMatches` in main. **✓** calls `pomodoro:complete` → `completeTask` and drops the task from the list; **↻** re-runs the search with `fresh`, which clears the client's task cache (`refresh`) first. New task titles go through `parseTaskTitle`: `#hashtags` (after whitespace or at the start) become lowercase `tags` in `newTaskBody` and are dropped from the name; the renderer mirrors the regex to preview them and to search on the name only. 25 minutes focus
  then 5 minutes break (`advancePomodoro` in the tick loop; when the break runs out it calls `showPomodoro` to open the
  picker again, not when the break is ended from the tray). The picker also opens once per morning, the first tick
  after sleep hours end with the user active (`isMorningPromptDue`: idle under `ACTIVE_IDLE_SECONDS`,
  `state.morningPromptedAt`, set to now on first launch so installing mid-day doesn't open it; skipped while a
  pomodoro is running), counted down in the tray title. It can't start during a
  mode, and session offers are suppressed while focusing. Starting shows `renderer/timer.html`, a frameless,
  always-on-top window in the top-right corner of the cursor's display, shown with `showInactive` so it never takes focus;
  if it is already open it is updated (`timer:update`) rather than replaced. Its height follows the content: a
  `ResizeObserver` in `timer.js` reports it via `timer:resize` (clamped by `TIMER_HEIGHT_LIMITS`). The close button
  stays last in `timer.html`, because Electron lets a later drag region override an earlier no-drag one. When focus ends or is stopped,
  `finishFocus` appends to the pomodoro log (`pomodoros.json`, `HISTORY_DAYS` = 90 days; task id and name, times,
  `completed`, later `review`; it replaced today-only `state.pomodoroLog`, migrated once at startup) and sets `state.pomodoroSummary`, which the window shows
  during the break and after. The renderer gets only the task name; `timer:open-task` opens the URL from main.
  `timer:complete-task` closes the summary's task (`completeTask`: reads the task's list and sets the status picked by
  `closingStatus`) and sets `pomodoroSummary.taskCompleted`. `config.clickupToken` is never sent to a renderer
  (`hasClickupToken`); a blank token field keeps the saved one.
  During focus each tick also samples the frontmost app and the front browser tab (`act`, in-memory `activityLog`,
  never `state`); when a focus phase ends, `reviewFocus` sends its `timeline` with the task's fetched details
  (`clickup.js getTask`: tags, description) to DeepSeek — only while `config.aiApiKey` is saved — and the verdict
  `{level, note}` is saved on the log entry (`addReview`, matched by `endedAt`) and attached to
  `pomodoroSummary.review` and shown by the timer. `config.aiApiKey` is never sent to
  a renderer (`hasAiToken`); a blank key field keeps the saved one, and changing it needs no approval.
- **Meeting mode** is detected, not started: each enforcement pass (`watchMeeting`, after the blocklist) treats Zoom's
  `CptHost` process as a Zoom meeting, and a `meet.google.com/xxx-xxxx-xxx` tab (also under `/meet/` or `/_meet/`) in a scriptable browser as a Meet
  meeting (`scanScript`, which also reports the front app and its front tab). Being in another app (or another tab,
  for Meet) is "away"; Focus's own windows and a failed scan are not. After `REMINDER_DELAY_MS` away,
  `renderer/reminder.html` shows inactive in the top-right (below the timer if open). Returning hides it; closing it
  or **Back to meeting** restarts the minute. While on the meeting and not away, the same window (`?kind=fullscreen`,
  `reminderKind`) suggests full screen when the scan's `frontFullScreen` is false: `AXFullScreen` of the front app's windows when
  Focus has Accessibility (`isTrustedAccessibilityClient(false)`), otherwise a window from `CGWindowListCopyWindowInfo`
  filling the screen below the menu bar (full screen on a notched display has the same bounds as a maximised window); closing it sets `fullScreenDismissed` for that meeting. Its **Go full
  screen** button (`reminder:fullscreen`) sets `AXFullScreen` on the meeting app's window through System Events
  (`fullScreenScript`, app remembered as `fullScreenApp` since clicking makes Focus frontmost); this is the only feature
  needing Accessibility, requested via `isTrustedAccessibilityClient(true)`. `meetingState`
  lives in memory only; **Presenting** (tray checkbox or reminder button) pauses reminders and the tip until the meeting ends. Detection is off while the lock screen is up.
- **Pomodoro nudge**: `trackToday` also feeds `trackUnfocused` (memory only), which adds active time (idle under
  `ACTIVE_IDLE_SECONDS`) while `currentModes` is empty and resets on any mode (meeting included), the lock, sleep or
  `AWAY_IDLE_SECONDS` idle. `updateNudge` (tick loop) shows `renderer/nudge.html` inactive in the top-right (below the
  timer, like the reminder) when `isNudgeDue`, then `markNudged`, so **Not now** waits another `NUDGE_AFTER_MS`. A
  meeting ending (`watchMeeting`, `meetingEnded`) shows it once at once. It is hidden and never shown during a meeting,
  a pomodoro, a session, the lock or while the picker is open; `nudge:start` opens the picker (`showPomodoro`). With
  no countdown the tray title shows `unfocusedTitle`.
- **Today's Report…** (tray, always enabled) opens `renderer/report.html`, which polls `report:status` every 5 s.
  Each tick `trackToday` adds the time since the last tick (`trackTick`; gaps over `MAX_TICK_GAP_MS`, e.g. sleep,
  count nothing) to every active mode (`focus`, `break`, `entertainment`, `mode:<id>`, `meeting`, `unlocked`), or to
  `none` when no mode runs and the user is active (idle under `ACTIVE_IDLE_SECONDS`), plus `active`. Once idle for
  `AWAY_IDLE_SECONDS` (5 min) only `meeting` counts. Nothing counts while Focus's lock screen or the macOS lock screen
  is up (`getSystemIdleState` is `locked`). It lives in `state.today` and resets on a new calendar day. `dailyReport` takes every minute
  figure from `state.today`, and pomodoro counts, reviews and tasks from `pomodoros.json` and the Entertainment session
  count from `state.sessionLog`.
- Windows other than the lock open on the display under the mouse cursor (`activeDisplay`, `placement.centered`);
  the timer and reminder sit in that display's top-right corner and the tick loop moves them there (`followCursor`).
- **Sign-in codes**: every source becomes an entry `{code, source, from, at}`; devices store entries in memory and merge when
  showing (same code within `MERGE_WINDOW_MS` is one, a newer code from the same sender replaces the older). Only the code
  and sender go to the relay, never the message, and never to disk or a log. `OWN_CODE` keeps Focus's own unlock codes out;
  keep it matching `otp.js`. `src/codes.js` and `Codes.kt` must detect and merge the same way, so change both with their tests.
  The relay's protocol belongs to the otp-share project; one relay is one account and any connected Mac is an admin, as is an Android phone connected with the setup key. The
  relay's device list is the source of truth (labels `Focus <kind>: <name>`, tokens labelled `Focus <device id>`). An invite
  for a Mac is swapped for the Mac's own keys in `join`; unused invites are revoked (`sweep`). A removal can be cut off: `listDevices` also returns devices of which only a token is left (`halfRemoved`), and what a disconnected Mac still has to take back waits in `leaving` in `codes.json`. `codes.json` holds secrets and
  `hub.status()` must not leak them. A code is announced once (`onNew`), only when under 2 minutes old, never over the lock.
  In a meeting digits are hidden in the card, menu and title. Android: `CodesHub` (`CodesHub.kt`) fetches only while the
  screen is on, `SmsReceiver` seals and sends texts, `CodeChip` / `CodesPage` (`CodesUi.kt`) are shared by the home and sleep
  screens, `SealedBox` in `Relay.kt` is libsodium's sealed box on BouncyCastle. `RelayAdmin.kt` (core, `org.json` as `compileOnly` because Android has it) follows `src/relay.js`: `connect` with the setup key, `inviteMac`, `devices`, `removeDevice`; change both together, and use `JSONArray`, never a list, in a body (Android's `JSONObject` turns a list into text). Only such a phone has `RelayConnection.passphrase`; one added by scanning a Mac can't manage devices. Renaming (`renameDevice`, `PATCH /devices/<id>`) is on the Mac only. Its screens are in `RelaySetupUi.kt`; showing the passphrase, inviting and removing need the phone lock, and `CodesHub.sweepInvites` takes back unused invites after `INVITE_MS`. Run `RelayAdminTest` against a real relay with `FOCUS_RELAY_URL` and `FOCUS_RELAY_KEY`. Pairing needs a scan or paste plus a confirm,
  never a link: a link could quietly send someone's codes to a stranger's relay. Keep Android `targetSdk` below 37, or
  ordinary code texts are hidden from Focus for 3 hours.
- **Mailboxes**: with a relay connected the relay reads them (`/mailboxes`: any reader token lists addresses and status, for Android's view-only `MailboxesPage`; adding and removing
  need an admin token; passwords in `mailboxes.json`,
  encrypted by `password-box.js` when `MAILBOX_KEY` is set, which must stay outside `DATA_DIR`; never returned, logged or audited, and neither is the address), otherwise the Mac does (`codes.json`).
  Never move a saved password to the relay without asking: **Move to relay…** (`moveMailbox`) is the only way, and the Mac
  forgets its copy only after the relay accepted it. A relay without `/mailboxes` (404) is one that hasn't updated yet.
  Replacing the keybundle removes every mailbox. A mail failure must never stop the relay or delay `/healthz`.
- **Relay updates**: a relay goes back one version when an update fails, so the previous version must be able to read whatever a
  new one writes to `DATA_DIR`. The audit log rotates at `AUDIT_MAX_BYTES` (`audit.jsonl`, `audit.old.jsonl`). Keep the asset name and `/healthz` (`ok: true`) as they are: installed launchers don't update
  themselves and rely on both.
- System shutdown must not be blocked (`powerMonitor` `shutdown` sets `systemShuttingDown`).

## Testing the real app

Running the app inside sleep hours **locks the screen**. For end-to-end checks, launch Electron with a throwaway
`--user-data-dir`, `--remote-debugging-port` and `--remote-allow-origins=*`, drive it over CDP
(`Page.captureScreenshot` works for visual checks), and always kill the Electron binary itself
(`node_modules/electron/dist/...`), not the `.bin/electron` wrapper. As soon as testing is done, close every dev
instance with `kill -9` (SIGTERM goes through `before-quit` and only opens the quit prompt) and delete its
throwaway `--user-data-dir`; never leave one running. To inspect window state, add `--inspect=<port>`
and evaluate `require('electron').BrowserWindow.getAllWindows()` in the main process over the inspector WebSocket;
`powerMonitor.emit('resume')` simulates a wake.
