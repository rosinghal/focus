# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow [Semantic Versioning](https://semver.org).

## [1.97.0] - 2027-01-01

### Changed
- Android sleep and home screens: pages follow your finger, quick flicks count, and swiping right shows **Google** before it opens. The hints at the bottom can be tapped too.
- A cleaner sleep screen, with lengths such as "9 h 05 min", and a rounder app search that opens the first match with the keyboard's Go key.

### Fixed
- Android: the Focus home screen now gives way to the sleep screen the moment sleep hours begin.
- Android: the slider for how long to skip sleep could not be dragged.
- Android: Back and swipes from the edge of the screen now move between the pages, also while the keyboard is open. Swiping down a long app list scrolls it instead of opening the notifications.

## [1.96.0] - 2027-01-01

### Changed
- Mac and Android: a mode that is running when sleep hours start now finishes first, and the lock comes when it ends or you end it. A mode started during sleep hours doesn't hold the lock off. The Mac warns a minute before, and the menu, the notification and the reminder show the real time.

## [1.95.0] - 2027-01-01

### Changed
- Android: ending a mode early no longer asks for your phone lock, as on the Mac. Modes that block apps also get **End now** in the notification, and stopping a pomodoro ends the mode that runs with it.

## [1.94.0] - 2027-01-01

Both apps now share one look, one vocabulary and the same formats.

### Added
- Mac: light appearance. Windows follow the system; the lock screen stays dark.
- Mac: start and end modes from Settings › Modes. Sites and apps are added one by one, with your installed apps suggested.
- Mac: a pomodoro works without ClickUp: type a goal and start.
- Mac: Today's Report shows the last 7 nights.
- Android: the report shows today's pomodoros and tasks, and night scores like the Mac, with streaks longer than 7 nights.

### Changed
- Mac: settings are in four tabs: Modes (with Sleep), Pomodoro, Codes and Passcode. Save appears only when something changed, with **Undo**.
- Modes are "Locked until you start it" or "Blocked while it runs" in both apps, and both offer 15, 25, 45, 60 or 90 minutes.
- Mac: a blocked site or app lets you choose how long instead of always 25 minutes. Deleting a mode asks first.
- Android: tabs are at the bottom and all visible: Modes, Categories, Pomodoro, Report, Setup. Texts are shorter, and the technical part of website blocking is behind **More**.
- Times use the 24-hour clock and lengths read "1 h 05 min" everywhere.

### Fixed
- Android: **Protection on** and sleep hours in Setup no longer show old values right after a change.
- Android: the app picker of a locked mode said its apps were blocked, and some texts named the wrong swipe or tab.
- Mac: the passcode keypad no longer pushes the week chart off small screens.

## [1.93.0] - 2027-01-01

### Added
- Android: **Email accounts** under Setup › Codes lists the mailboxes the relay checks for codes and whether each one works. Adding and removing them stays on the Mac.
- Mac: **Rename** next to each connected device under Settings › Codes, this Mac included. Everyone connected sees the new name.

### Changed
- Relay: every connected phone can see the addresses of the mailboxes it reads, not only Macs.
- A named device shows just its name, with what it is on the line below ("Priya", "iPhone · Last code 5 minutes ago").

## [1.92.0] - 2027-01-01

### Added
- Relay: set `MAILBOX_KEY` to encrypt the mailbox passwords it keeps, so a copy or backup of its data doesn't give them away. Passwords already saved are encrypted at the next start.

## [1.91.2] - 2027-01-01

### Fixed
- Updating a relay on Dokku right after a release works now: Dokku mistook the request for one of its own commands.

## [1.91.1] - 2027-01-01

### Added
- Releases can update a relay on Dokku right away instead of within 6 hours, with an SSH key that can do nothing else. See "Updates" in the sign-in codes guide.

## [1.91.0] - 2027-01-01

### Added
- The relay can read your email for sign-in codes, so they reach your phone even when the Mac is asleep or off. Add a mailbox under Settings › Codes as before; with a relay connected, the relay reads it. The relay then keeps the mailbox's password, so use an app password.
- Mac: **Move to relay…** hands over a mailbox the Mac already reads. Nothing moves until you choose it.

### Changed
- Mac: adding an email account gives up after 15 seconds when the mail server doesn't answer.

## [1.90.1] - 2026-12-31

### Fixed
- Mac: removing a device from the relay can't leave it with access anymore if the connection drops halfway. It stays listed until it's fully removed.
- Mac: disconnecting while the relay can't be reached takes this Mac and its unused invites off it later, as soon as the relay answers.

## [1.90.0] - 2026-12-31

### Added
- Android: connect to a relay from the phone, without a Mac. Under Setup › Codes, choose **Set up with a relay** and enter its address and setup key. Focus shows a recovery passphrase to save.
- Android: a phone connected this way lists the connected devices, can remove them, and makes invites for a Mac to join later. Each asks for your fingerprint or PIN.

## [1.89.1] - 2026-12-31

### Changed
- The Mac app's libraries, including Electron, are updated to versions without known security problems.
- Releases are built with fewer permissions: code from dependencies runs in jobs that can't publish, and the GitHub Actions used are pinned to exact versions.

### Fixed
- Relay: the activity log can't fill the server's disk anymore. It keeps the newest entries, up to 10 MB.
- Relay: limits on failed attempts count a whole IPv6 network as one address, and a request sent too slowly is dropped.
- Android: released copies are no longer debuggable, so Focus's data can't be read over USB debugging, and an update that isn't Focus is refused.

## [1.89.0] - 2026-12-31

### Added
- The sign-in code relay can run on a Dokku server, keeping its data and updating itself there too. See [docs/codes.md](docs/codes.md#on-dokku-instead).

## [1.88.0] - 2026-12-31

### Added
- The relay for sharing sign-in codes is now part of Focus, with one command to set it up on a Linux server. See [docs/codes.md](docs/codes.md#set-up-a-relay).
- Relays set up this way update themselves from Focus's releases, and go back to the previous version if an update doesn't start.

## [1.87.4] - 2026-12-31

### Added
- Groundwork for the relay: its web page for reading codes in a browser. Nothing runs it yet, so nothing looks or works differently.

## [1.87.3] - 2026-12-31

### Added
- Groundwork for the relay: the server that receives codes and passes them on. Nothing runs it yet, so nothing looks or works differently.

## [1.87.2] - 2026-12-31

### Added
- Groundwork for the relay: finding the code in an iPhone's text and encrypting it before it is stored. Nothing runs it yet, so nothing looks or works differently.

## [1.87.1] - 2026-12-31

### Added
- Groundwork for including the sign-in code relay in Focus: how it stores data and checks who is asking. Nothing runs it yet, so nothing looks or works differently.

## [1.87.0] - 2026-12-30

### Added
- Sign-in codes on Android. New codes arrive as a notification with **Copy code**, and the newest one sits on the home and sleep screens for 10 minutes. Set it up under **Setup › Codes**.
- Your Android phone can share the codes texted to it, encrypted, with everyone connected to your relay. This needs the SMS permission.
- Mac: **Add an Android phone** in the Codes tab shows a QR code to scan from Focus on the phone.
- Copy new codes automatically on Android too. Off by default.

## [1.86.0] - 2026-12-30

### Added
- Sign-in codes on the Mac. Codes texted to your iPhone or Mac, or sent by email, show in the corner with a **Copy** button (⌥⌘C) and stay at the top of the menu for 10 minutes. The same code from several places shows once, and digits stay hidden during meetings.
- A **Codes** tab in Settings to choose where codes come from. Email and Messages work on their own; iPhones and other Macs share codes, encrypted, through a relay you run yourself. Setup is in [docs/codes.md](docs/codes.md).
- Several people can share one account: invite another person's Mac, name each phone, and remove a device at any time. Everyone connected sees every code.
- Copy new codes automatically. Off by default.

## [1.85.3] - 2026-12-30

### Added
- Groundwork for sharing sign-in codes: collecting them on the Mac from Messages, email and a relay. Nothing uses it yet, so nothing looks or works differently.

## [1.85.2] - 2026-12-30

### Added
- Groundwork for sharing sign-in codes between devices: recognising and merging codes, and the encrypted connection to a relay. Neither app uses it yet, so nothing looks or works differently.

## [1.85.1] - 2026-12-29

### Fixed
- Android: a website installed as an app (such as a game added from Chrome) is blocked again each time you open it after its mode ends. It could be reopened and used while still loaded, because Android reports it as the browser.

## [1.85.0] - 2026-12-29

### Changed
- Android: while a mode runs, the Modes tab, the blocked-app screen and the notification also say what time it ends. The Modes tab shows the time left in large digits, and countdowns of an hour or more read as hours, minutes and seconds (`2:05:00` instead of `125:00`).

## [1.84.0] - 2026-12-27

### Removed
- Android: **Bluetooth and mobile data** in Setup, added in 1.82.0. Focus no longer turns either off during sleep hours and no longer uses Shizuku. You can uninstall Shizuku if nothing else needs it.

## [1.83.1] - 2026-12-25

### Fixed
- Releases that change only the Mac app include the Mac downloads again. They were skipped whenever the Android app wasn't built.

## [1.83.0] - 2026-12-25

### Added
- Mac: Focus shuts the Mac down during sleep hours. 1 hour after they start it quits open apps normally and shuts down; if an app holds that up, it force-quits everything and shuts down 2 hours after the start, losing unsaved work. The lock screen shows both times, nothing shuts down while you're unlocked, and a Mac turned on, woken or relocked later gets 5 minutes first. macOS asks once to let Focus control System Events.

### Fixed
- Mac: the lock screen no longer cancels a shutdown that is already under way.

## [1.82.1] - 2026-12-25

### Fixed
- Android: an app keeps its category when you uninstall it and install it again. Focus now remembers the category each app reported, because some apps come back without one; categories you picked yourself were already kept.

## [1.82.0] - 2026-12-24

### Added
- Android: **Bluetooth and mobile data** in Setup turns both off one hour into sleep hours, once a night. If you skipped sleep mode or are on a call, it waits until that ends. If you turn one back on, it stays on for that night, and Focus never turns them on for you. It is off until you switch it on, and needs the free Shizuku app, because Android doesn't let apps switch these off themselves. The reminder before sleep hours says when Shizuku isn't ready.

## [1.80.3] - 2026-12-18

### Fixed
- Android: picking an app for the home and sleep screens no longer shows its clone too. Clones are listed in **Home and sleep screen apps** on their own, to tick and rename separately.

## [1.80.2] - 2026-12-17

### Fixed
- Android: a blocked website offers its mode once per visit. After **Not now**, the browser's own retries of that site no longer bring the offer back; it stays blocked quietly until you open another site. **Not now** on a website now returns to the browser instead of the home screen, so you can open another site straight away.

## [1.80.1] - 2026-12-17

### Fixed
- Android website blocking works without the accessibility service. The VPN starts whenever a browser is in front; without the address-bar reader it guesses the page you opened from your browser's lookups (a blocked site's own address looked up after a quiet moment, not one inside another page's burst of lookups), refuses it and offers its mode. The reader is optional: with it, blocking follows the address bar exactly and time on websites is counted.
- Starting or ending a mode restarts the VPN so browsers drop lookups they cached under the old rules.

## [1.80.0] - 2026-12-17

### Changed
- Android website blocking is rebuilt around the page you see. While a browser is in front, Focus reads its address bar; if that site is blocked, the block screen opens and the local VPN refuses that one site, so a reload fails too. Blocked sites a page loads by itself (a video embedded in a blog) still load.
- The VPN now runs only while an app in the Browsers category is in front, and stops a few seconds after you leave it. Moving an app into or out of Browsers changes which apps it covers.
- Website blocking and the address-bar reader are one setting in Setup, with the VPN and address-bar steps listed together. The old **Time on websites** switch is gone.
- Time on websites (incognito and private tabs left out) is listed in the Categories tab under **Visited in the last 24 hours**, sites without a category first, each with a category menu. It moved there from the Report tab.
- The optional prompt to give a website a category now comes after 15 minutes on it in 24 hours (was 5), and **Not now** still waits a day.

### Removed
- Android: tracking sites from DNS lookups (visit counts and the prompt after three visits). Lookups no longer drive offers or prompts.

## [1.79.0] - 2026-12-16

### Added
- Android: cloned apps (OnePlus Parallel apps and other profile copies) are listed separately, labelled "(clone)", in the launcher's apps page and home list and in the sleep screen, next to the app they copy. Only clones of apps already listed there appear. Opening one starts it in its own profile.

### Known limits
- Whether a phone exposes its clone profile to Focus depends on the maker; Copy log shows an error if listing failed. Modes and the sleep lock block by package name and cannot see apps running in another profile, so clones are listed but not enforced.

## [1.78.0] - 2026-12-16

### Changed
- Android sleep screen: **swipe left** opens the apps list exactly like the launcher's apps page, with nothing above it (no clock or title) so it has the whole screen; swipe right goes back. It lists every allowed app, grouped by category, with search.
- Android sleep screen: **swipe right** opens the Google app when Google is allowed during sleep hours, and does nothing when it is blocked. Swipe left no longer opens the camera (the Camera button is still at the bottom).

## [1.77.0] - 2026-12-16

### Added
- Android: **Skip sleep mode** can optionally start a mode with the skip. Pick one under "Start a mode with it (optional)" (None by default; allow-only modes still in their break are left out, and nothing is offered while a mode already runs). The mode starts only once the skip is granted, after the same 30 s wait and phone lock, and runs for the skip's minutes.

## [1.76.0] - 2026-12-15

### Changed
- Android: every apps list (launcher and sleep screen, both use `CategorizedApps`) opens with the cursor in the search field and the keyboard up, and lifts above the keyboard.

### Fixed
- Android: the sleep screen no longer draws over the phone's own lock screen, so it and the apps on it can't be used before you unlock the phone. The launcher's home page stays blank while the sleep lock is due instead of flashing its apps before the lock opens.

## [1.75.2] - 2026-12-12

### Fixed
- Android: counts read "1 app" / "1 site" everywhere (category headers, the home and sleep screen apps box, the sleep swipe hint) through one shared `plural` helper instead of two copies.
- Android: the home and sleep screen app picker dialogs say "home and sleep screens", matching the Modes tab box; the sleep apps page shows its "Swipe left to go back" hint at the bottom like the launcher does.

## [1.75.1] - 2026-12-12

### Changed
- Android launcher: Focus settings is now a floating cog at the top right of the home and apps pages instead of a list row that looked like a heading.

## [1.75.0] - 2026-12-12

### Added
- Android sleep screen: the swipe-right list of allowed apps has the same search box as the launcher's apps page. Both now use one shared list (`CategorizedApps`), so they stay identical.

## [1.74.0] - 2026-12-12

### Changed
- Android home screen now looks like the sleep screen: same background, clock, plain app names from the bottom and Phone, Messages and Camera buttons. **Focus settings** is no longer a favourite; it is the first row of the apps page. Swipe left opens the apps page, which uses the same expandable category groups as settings (with search); swipe right opens Google, swipe down the notifications, tap the clock for alarms.
- Android sleep screen: swipe right shows the rest of the allowed apps (replaces the **More allowed apps** button); swipe left opens the camera, swipe down the notifications.
- Android: swiping over an app no longer opens it (the swipe is consumed once it is clearly horizontal).
- Android sleep screen: the swipe-right list of allowed apps is grouped in the same expandable category cards.
- README is now an overview linking `docs/mac.md` and `docs/android.md`, which hold each app's details.
- **Home and sleep screen apps** moved out of the Sleep editor to the Modes tab, below your modes.

## [1.73.0] - 2026-12-12

### Changed
- Android home screen: the apps on the home page are now the apps you chose for the sleep screen (same names, Messages included when enabled), so there is one list. Holding an app no longer adds it to home, because that would let you add to the sleep screen without the phone lock. The Sleep editor box is now called **Home and sleep screen apps**.

## [1.72.0] - 2026-12-12

### Changed
- Android home screen reworked to work like a minimalist launcher: the home page is just the clock, a short plain-text list of favourite apps (Focus settings by default) and Phone and Camera at the bottom. Swipe left for every app (categories on the left, search on top, Focus settings first), swipe right for Google, swipe down for notifications. Hold an app in the list to put it on the home screen, hold it on the home screen to remove it. Back goes to the home page.

## [1.71.0] - 2026-12-12

### Added
- Android: Focus can be your home screen (optional). Apps are listed by category on the left, **Focus settings** is the first app, swipe right opens the Google app, and swipe down (from the top of the list) opens the notifications. During sleep hours it shows the lock like any other Focus screen. Choose it from **Home screen** in Setup, which opens Android's default home app setting.

## [1.70.0] - 2026-12-12

### Changed
- Android: with "Measure time on websites" on, the block offer and the visit-based category prompt follow the page in the browser's address bar (checked every 3 s) instead of DNS lookups, so a browser's own background lookups can no longer trigger them. The site is still blocked at DNS level straight away; the offer appears within a few seconds. With the watcher off, offers still come from DNS lookups, ignoring Chrome's known background hosts.

## [1.69.2] - 2026-12-12

### Fixed
- Android: Chrome's own background lookups (`safebrowsing.google.com`, `client4.google.com` and similar) no longer count as opening a listed site, so they don't trigger the "How long do you want?" offer or get blocked while you browse something else.

## [1.69.1] - 2026-12-12

### Fixed
- Android: a category you pick for an app or website when Focus asks now shows up in the Categories list right away. Settings used to keep its old copy and could overwrite your choice on the next change.

## [1.69.0] - 2026-12-12

### Added

- Android: the Report tab has **Time on websites, last 24 h**: your top sites with their category and time, from the optional website-time service (Setup).

### Changed

- Android: the **i** button for What's new moved from the header into the Updates section in Setup, next to the version.

## [1.68.1] - 2026-12-12

### Fixed

- Android: fixes the build of 1.68.0 (a helper name clashed with the updater). 1.68.0 had no APK; this version includes the **What's new** screen.

## [1.68.0] - 2026-12-12

### Added

- Android: an **i** button next to the title opens **What's new**, the full change list (newest first, your installed version marked). The app ships the repo's `CHANGELOG.md`, so it works offline.

## [1.67.1] - 2026-12-12

### Fixed

- Android: fixes the build failure that stopped releases from 1.65.0 to 1.67.0 (the website category prompt's **Not now** button was bound to the wrong parameter). Those versions had no APK; this one includes everything from them.

## [1.67.0] - 2026-12-12

### Added

- Android: an **Essential apps** box under Always allowed apps on the Modes tab lists the apps Focus always keeps open (Phone, Messages, Contacts, Clock, Camera, payments and so on), with a plain explanation.

### Changed

- Android: essential apps are hidden from every app picker (mode editors, Sleep, Always allowed), as they can never be blocked. The Always allowed row now reads "None added yet" or "N added" and the texts say these are your own additions.

## [1.66.2] - 2026-12-12

### Fixed

- Android: when a mode ends and Focus covers the app you were in, a playing video no longer shrinks into picture in picture. Focus's screens are now opened with `FLAG_ACTIVITY_NO_USER_ACTION`, so the covered app isn't told you left it.

## [1.66.1] - 2026-12-12

### Changed

- Android: the website-time accessibility service is on only while a browser is in front and off everywhere else (it was off only for payment apps).

## [1.66.0] - 2026-12-12

### Added

- Android: optional **Measure time on websites** (Setup). A read-only accessibility service (`SiteWatcher`) reads only the browser address bar every 5 seconds and adds up time per site, so a site used for more than 5 minutes in 24 hours has to be given a category. After a one-time `adb shell pm grant app.focus.android android.permission.WRITE_SECURE_SETTINGS`, Focus switches the service on by itself and off while Google Pay, Wallet or Samsung Pay is open (they refuse to run next to an accessibility service). Without the grant you can still turn it on in Accessibility settings. Without the service, the visit-count prompt from 1.65.0 stays.

## [1.65.0] - 2026-12-12

### Added

- Android: a website you keep opening in a browser (3 separate visits within 24 hours, from the DNS lookups the website blocker sees) has to be given a category. A screen asks for it, **Not now** asks again tomorrow. Only a site's own address counts (example.com, www. or m.), not API, CDN or ad hosts. The website VPN now runs whenever website blocking is on, not only when a mode lists sites.

## [1.64.0] - 2026-12-12

### Added

- Android: an app with no category has to be sorted before it opens. A screen asks for its category, saves it (change it later in the Categories tab) and opens the app.

### Changed

- Android: the apps list in settings is the source of truth. Apps that are not in it (global search, system overlays) are never blocked by a mode.

## [1.63.4] - 2026-12-12

### Fixed

- Android: Always allowed apps are no longer covered by the sleep lock (WhatsApp was blocked through the Social category). They are hidden from the Sleep apps list and always open, as in modes.

## [1.63.3] - 2026-12-11

### Changed

- Android: the Sleep button **Choose apps** now reads **Choose apps to block**.

## [1.63.2] - 2026-12-11

### Changed

- Android: the Sleep editor is split into three clear boxes: **Sleep hours** (times only), **Blocked during sleep** (apps the lock covers) and **On the sleep screen** (Messages shortcut, how many apps are listed, **Choose apps for sleep screen**).

## [1.63.1] - 2026-12-11

### Changed

- Android: the sleep-screen apps chooser moved from the Sleep hours box into the Apps box, as a **Choose apps for sleep screen** button under **Choose apps**.

## [1.63.0] - 2026-12-11

### Added
- Android: a **Categories** tab. It is where you add websites with their category, move apps and websites between categories, remove websites and create or delete categories. It doesn't depend on any mode.

### Changed
- Android: modes (and the Sleep, Always allowed and sleep-screen pickers) only choose apps or whole categories. They no longer move apps, add or remove websites, or create and delete categories.

## [1.62.1] - 2026-12-11

### Changed
- Android: adding a website is now inside a mode's **Choose apps and websites** modal, above the category list, instead of below it in the editor.

## [1.62.0] - 2026-12-11

### Added
- Android: each locked (allow-only) mode has its own **Break between sessions**, 5 to 30 minutes (default 5). After a session of that mode, the locked modes can't start until the break is over; the break screen shows the mode's length.

## [1.61.2] - 2026-12-11

### Changed
- Android: the Sleep apps and **Shown on the sleep screen** choosers use the same category view in a full-screen modal as modes (Sleep has a **Choose apps** button). Renaming sleep-screen apps moved to a list at the bottom of that modal.

## [1.61.1] - 2026-12-11

### Changed
- Android: the Always allowed apps modal uses the same category view as a mode's editor (expandable categories with a switch, per-app ticks, usage, search, new categories), with "allowed" wording.

## [1.61.0] - 2026-12-11

### Changed
- Android: a mode's apps and websites are chosen in a full-screen modal (**Choose apps and websites**) instead of a long list in the editor.
- Android: Always allowed apps are picked in the same kind of modal, grouped by category with a count per group.

## [1.60.4] - 2026-12-11

### Changed
- Android: apps in Always allowed are hidden from every mode's editor, since no mode can block them.

## [1.60.3] - 2026-12-11

### Changed
- Releases build only what changed: the APK when `android/` changed, the DMGs when the Mac app's files (`src/`, `scripts/`, or more than the version in `package.json`) changed, instead of DMGs only for minor versions. Release notes list only the files attached. A manual run still builds both.

## [1.60.2] - 2026-12-11

### Fixed
- WhatsApp could not connect (error 405): Baileys' built-in WhatsApp Web version was out of date. Focus now fetches the current version at connect time and falls back to the built-in one.

## [1.60.1] - 2026-12-11

### Fixed
- Android: the build failed since 1.59.0 (a Compose call inside `remember`), so 1.59.0 and 1.60.0 had no APK. This release fixes it and includes both.

## [1.60.0] - 2026-12-11

### Added
- macOS: update check. Focus looks at GitHub releases at launch and every 6 hours, and when a newer release has a DMG for your Mac it notifies you once and adds **Update to x.y.z…** to the menu bar (opens the download). **Check for Updates…** checks on demand. Patch releases have no DMG, so they are not offered.

## [1.59.0] - 2026-12-11

### Changed
- Android: browsers always open in modes. A mode no longer lists or blocks browser apps (control browsing with websites instead); sleep hours still cover them.
- Android: adding a website is one step. Type the site, pick its category from the menu next to Add, and it is added and ticked in that mode.

## [1.58.0] - 2026-12-11

### Added
- macOS: your own modes. Settings › Modes creates named modes with websites and apps, either **Allow only** (held back until started, then only they work) or **Block** (blocked only while it runs). Start one from the menu bar's **Start Mode** (25, 50 or 90 minutes); the report shows time per mode.
- Android: the Pomodoro break now tells you to take a real break (stand up, stretch, look away) instead of working on.
- macOS: the pomodoro timer and break notification do the same.

### Changed
- Android: no more Save button. Every change saves by itself a moment after you stop editing; changes that need your phone lock ask for it and are undone if you cancel.
- Removing sites or apps from an allow-only mode (or deleting it) needs the same approval as unblocking an Entertainment site.

### Removed
- macOS: Kid mode and the always-blocked stick.cafe. Create an allow-only mode to get the same thing.

## [1.57.0] - 2026-12-11

### Added
- Android: morning prompt. The first time the phone is in use after sleep hours end, the Pomodoro tab opens, once per morning. It is skipped while a pomodoro, mode or lock is active, and can be turned off in the Pomodoro tab.
- Android: starting a pomodoro can run a mode with it (optional chips). The mode lasts the 25 focus minutes, an allow-only mode needs the phone lock, the last mode used is remembered per task, and Stop ends allow-only modes only.

## [1.56.1] - 2026-12-11

### Added

- Android: swipe left or right to move between the Modes, Setup, Pomodoro and Report tabs.

## [1.56.0] - 2026-12-11

### Added

- Android: a **Pomodoro** tab, like the Mac app. Type a goal (or pick one of your ClickUp tasks due today, or search
  your assigned tasks), then Start: 25 minutes of focus and a 5-minute break, counted down in the notification with a
  Stop / End break button and an alert when each phase ends. While focusing, apps held back by your modes close quietly
  instead of offering a session, and a pomodoro can't start during a running mode. A summary shows what you focused on
  with today's totals and a **Mark task complete** button, and the tab lists today's pomodoros (kept 90 days).
  ClickUp is optional (token, workspace and list in the same tab): tasks can be marked done, moved to tomorrow, starred
  or opened, and a goal with #tags creates a new task due today. The AI focus review, the morning prompt and the
  start-a-pomodoro nudge stay Mac-only for now.

## [1.55.3] - 2026-12-11

### Fixed

- Android: website blocking left browsers without working DNS (pages wouldn't load while the VPN ran). Focus looked
  up the real network to forward lookups without the `ACCESS_NETWORK_STATE` permission, so every query failed.
  The permission is now declared.

## [1.55.2] - 2026-12-11

### Fixed

- Android: Google Play services and the system share sheet / photo picker count as essential apps. During an
  allow-only mode (Work, Entertainment…) their screens (sign-in prompts, sharing, picking photos) were blocked as
  "not in this mode".

## [1.55.1] - 2026-12-11

### Changed

- Android: removed the "Tap the time for alarms" hint from the sleep screen (the clock still opens the alarms).

## [1.55.0] - 2026-12-11

### Added

- Android: **More allowed apps** on the sleep lock screen lists every app Sleep doesn't block that isn't already on the
  home screen, so you can see and open them during sleep hours.

## [1.54.0] - 2026-12-11

### Changed

- Android: the sleep lock screen no longer offers One More Minute or the 15-minute unlock. **Skip sleep mode** is the
  only way out, now 5 minutes up to 2 hours per night (was 15 minutes up to 4 hours).

### Fixed

- Android: the fingerprint prompt that Google Pay and other apps show (drawn by Settings on some phones, e.g. OnePlus)
  no longer triggers the sleep lock, which used to jump back to the lock screen as soon as the prompt appeared.

## [1.53.4] - 2026-12-10

### Fixed

- Android: the sleep lock no longer covers Google Pay / Google Wallet (and Samsung Pay) when it asks for your
  fingerprint to pay. Payment apps now count as essential, and the home screen showing behind a translucent screen
  no longer triggers the lock on its own.

## [1.53.3] - 2026-12-10

### Fixed

- The start-a-pomodoro suggestion no longer appears during a meeting: one failed or slow meeting scan used to count as
  the meeting ending, so a meeting now ends only after three empty scans in a row, and the lock screen no longer counts
  as a meeting ending.

## [1.53.2] - 2026-12-10

### Changed

- Pomodoro picker keyboard use: ↑/↓ in the goal field move through the tasks (Enter starts), the selected task is
  outlined, buttons show a focus ring and the icon buttons have accessible names.

## [1.53.1] - 2026-12-10

### Changed

- The pomodoro picker lists the new-task tile (with **Create**) above the matching tasks instead of below them.

## [1.53.0] - 2026-12-09

### Added

- Android: **Skip sleep mode** on the lock screen. Pick 15 minutes up to 4 hours; you get at most 4 hours of skipping
  per night. It uses the same 30 second wait and phone-lock confirmation as unlocking, doesn't use up the nightly
  15-minute unlock, counts against the night's score, and **Lock now** in the notification ends it early and gives
  the unused time back.

## [1.52.2] - 2026-12-09

### Changed

- Android: website blocking now uses a per-app VPN that only your installed browsers go through, so apps that refuse
  VPNs (like Claude) no longer see it. It restarts itself when a browser is installed or removed. Links opened inside
  other apps are no longer covered.

## [1.52.1] - 2026-12-09

### Changed

- Android: clearer settings. Mode kinds are described in plain words ("Blocked while it runs", "Locked until you
  start it"), the app list explains the category switch versus ticking apps one by one, a first-run welcome points
  to Save, unsaved changes are flagged above Save, empty modes say they do nothing (and can't be started), starting
  a mode says what will happen, and removing a website asks first because it leaves every mode.

## [1.52.0] - 2026-12-09

### Added

- Android: websites are filed under the same categories as apps. Adding a website asks for its category; it then
  sits inside that category's group (with a move and remove button) and follows the category switch. The website
  list and categories are shared by every mode, only the ticks are per mode.

### Changed

- Android: a category's switch is ON only when you turn it on yourself, which also covers apps and sites added
  later ("includes new ones"). Ticking its apps one by one leaves it partial and does not cover new ones.

## [1.51.0] - 2026-12-09

### Added

- Android: in a mode's or Sleep's app list, each app says where else it is blocked or allowed (other modes, Sleep) or
  that it is always allowed.
- Android: mode cards and editors say whether their apps and sites are blocked or allowed, with counts.

### Changed

- Android: Always allowed apps are back in Modes, and the Sleep preview button moved from the Sleep editor to the
  Sleep card in the list.

## [1.50.2] - 2026-12-09

### Changed

- Android: the Help tab is gone. Updates and Troubleshooting (Copy log, Clear log) are at the bottom of Setup, so the
  tabs are Modes, Setup and Report.

## [1.50.1] - 2026-12-09

### Changed

- Android: Sleep moved from its own tab into Modes as a built-in card that can be edited but not deleted or started
  (the name "Sleep" is reserved). Tabs are now Modes, Setup, Report and Help. The Protection pill opens Setup.
- Android: Back leaves a mode editor, tapping the Modes tab returns to the list, and Setup lists Phone lock once
  instead of twice.

## [1.50.0] - 2026-12-09

### Changed

- Android: tapping the Protection on / Setup needed pill opens the Setup tab, which lists what protection needs
  (permissions, saved settings, phone lock, modes, website blocking) and what is done.
- Android: Phone lock and Always allowed apps moved from Help and Modes into the Setup tab.

## [1.49.1] - 2026-12-09

### Changed

- Android: a new **Setup** tab holds the website blocking (VPN) switch and its help; Modes only shows its status.

## [1.49.0] - 2026-12-09

### Added

- Android: create your own modes. The Entertainment tab is now **Modes**: add modes like Work or Study, rename them,
  pick their apps (shared categories) and websites, or delete them, including Entertainment itself. A mode is either
  **Allow only these** (held back until you start it, and while it runs only its apps open, like Entertainment) or
  **Block these** (everything opens as usual, and while it runs its apps and sites are blocked).
- Android: start a mode from its card in Modes with a duration. Blocking modes start without a prompt, and ending one
  early needs the phone lock. The notification, the offer and notice screens and the report use the mode's name, and
  the report counts sessions per mode.

### Changed

- Android: the 5-minute break applies between Allow-only sessions only, so a Work session never delays Entertainment.
  The first run migrates your existing Entertainment settings into the Entertainment mode. Always allowed apps apply to every mode.

## [1.48.7] - 2026-12-08

### Fixed

- Android: the Website blocking switch follows the VPN when you disconnect it in Android settings, and turning it on
  with the button works again after the VPN permission was removed.

## [1.48.6] - 2026-12-08

### Fixed

- Android: release APKs are signed with the phone's key again (the Ubuntu build had signed with a fresh debug key,
  so updates failed with a signature mismatch). CI now fails if the APK's key differs from the keystore's.

## [1.48.5] - 2026-12-08

### Changed

- CI: tests and the Android build run in parallel on Ubuntu with a Gradle cache, and the release with the APK is
  created without waiting for macOS. DMGs are built only for minor and major versions. The package is macOS-only, so the Linux job installs with `--force`.

## [1.48.4] - 2026-12-08

### Fixed

- Android: the VPN service refuses to start while website blocking is switched off, whoever asks.

## [1.48.3] - 2026-12-08

### Fixed

- Android: disconnecting Focus's VPN from Android settings (or another VPN taking over) now keeps it off. Focus used
  to restart it within 30 seconds. Website blocking is switched off in Focus's settings until you turn it on again.

## [1.48.2] - 2026-12-08

### Fixed

- Android: the website-blocking VPN hands DNS lookups to Android's own resolver (retries, TCP fallback, IPv6-only
  mobile networks), answers failures at once instead of leaving apps waiting, and no longer handles Focus's own
  traffic, so updates always download.

## [1.48.1] - 2026-12-08

### Fixed

- Android: website-blocking VPN sends DNS lookups through the connected network (Wi-Fi or mobile, including
  IPv6-only mobile networks) and tries each of its DNS servers, so sites such as GitHub resolve while it is on. Failed
  lookups are written to the log.

## [1.48.0] - 2026-12-08

### Added

- Android: a Website blocking switch in the Entertainment tab turns the VPN off and on. Saving the change needs the
  phone lock, like any other setting.

## [1.47.1] - 2026-12-08

### Fixed

- Android: the Entertainment mode offer closes when you leave it, and no longer reappears when you open Focus.

## [1.47.0] - 2026-12-08

### Added

- Android: the Messages shortcut on the sleep screen can be turned off in Sleep settings.
- Android: search in the list of apps shown on the sleep screen.

## [1.46.2] - 2026-12-08

### Changed

- Android: Phone lock moved from the Sleep tab to Help, since Entertainment mode uses it too. A notice with a setup
  button shows on the other tabs while the phone has no screen lock.

## [1.46.1] - 2026-12-08

### Changed

- Android: when the system needs a tap to install an update, its prompt opens at once instead of waiting in a
  notification. Focus also asks to be the update owner so later updates can install without a prompt.

## [1.46.0] - 2026-12-08

### Changed

- Android: websites are blocked by a local DNS-filtering VPN instead of the accessibility service, so Google Pay and
  other UPI apps work again. Turn it on once from the Entertainment tab. The lock covers the home screen within about a
  second of pressing Home.

### Removed

- Android: the accessibility service, and the per-site usage list and "Most visited sites" report, which depended on it.
- Android: sites outside the list are no longer held back during an Entertainment session.

### Fixed

- Android: sleep hours now cover the home screen again after the move to Blocked apps.

## [1.45.0] - 2026-12-08

### Added

- Android: apps on the sleep screen can be renamed, and are sorted by that name.

### Changed

- Android: no app is shown on the sleep screen until you turn it on (it used to show every allowed app).

### Fixed

- Android: sites opened in an incognito tab are no longer counted in the website usage list.

## [1.44.0] - 2026-12-08

### Changed

- Android: sleep hours now use Blocked apps, picked with the same categories as Entertainment mode, instead of Always
  allowed apps. Existing setups are migrated so the same apps stay covered. Always allowed apps moved to the Entertainment tab and applies only to Entertainment mode.

## [1.43.1] - 2026-12-07

### Changed

- Android: an app newly added to Always allowed apps stays off the sleep screen until you tick it under Apps on the
  sleep screen.

## [1.43.0] - 2026-12-07

### Added

- Android: automatic updates. Focus checks the GitHub releases every six hours and installs the newest version when it
  is not sleep hours and no Entertainment session is running. The first time, allow "Install unknown apps" for Focus
  (Help tab, Updates); Android may still ask you to confirm, through a notification. **Check for updates** in the Help
  tab does it on demand, and enforcement restarts by itself after an update.
- Releases now carry `focus-<version>.apk`, built and signed by the release workflow.

## [1.42.2] - 2026-12-07

### Changed

- Android: categories are listed alphabetically, your own among the built-in ones, with No category last. The Move
  menu uses the same order.

## [1.42.1] - 2026-12-07

### Changed

- Android settings: Save is greyed out until something changes (still on during first-time setup), and the bar is
  hidden on the Report and Help tabs, which have nothing to save.
- Android: "Saved" shows as a short message above the Save bar instead of text inside it.

## [1.42.0] - 2026-12-07

### Added

- Android: create your own categories (**+ New category** in the Entertainment tab) and move apps into them with
  Move or Assign. Your categories are listed first.
- Android: delete any category with **Delete category** (after a confirmation). Its apps go back to their usual
  category, or to No category when a built-in one is deleted; adding a deleted built-in back by name restores it.

## [1.41.0] - 2026-12-07

### Added

- Android: a 5-minute break after every Entertainment session, whether it ran out or you ended it early. Until it is
  over, opening a blocked app or site shows a countdown instead of the duration offer.

## [1.40.0] - 2026-12-07

### Added

- Android: search in the app lists of **Always allowed apps** and **Apps on the sleep screen**.

### Changed

- Android settings are split into tabs: Sleep (hours, app lists, preview, phone lock), Entertainment (apps and
  websites), Report (nights and today) and Help (log). The Save bar stays visible on every tab.

## [1.39.1] - 2026-12-07

### Changed

- Android settings: the three buttons under Sleep hours are now tappable rows with a short description, and the
  nights and today report moved below Websites so the core settings come first.
- Android: the preview shows a countdown ("Preview ends in 4:59") instead of the time left until 08:00.

## [1.39.0] - 2026-12-07

### Added

- Android: **Preview sleep screen (5 min)** in settings shows the sleep-hours home so you can test it. It only
  appears and only runs outside sleep hours, never uses up a night's One More Minute or unlock, ends by itself, and
  **End preview** closes it at once.

## [1.38.2] - 2026-12-07

### Fixed

- Android: split screen and floating windows no longer get around the lock or Entertainment mode. The lock and offer
  screens refuse multi-window, and Focus now covers any app still visible beside another, not only the last one
  opened. Tested only on a small emulator, not on OnePlus floating windows.

## [1.38.1] - 2026-12-07

### Added

- Android: **Shown on sleep screen** in settings picks which always-allowed apps are listed on the sleep-hours home.
  Hidden apps stay allowed; they just aren't listed.

## [1.38.0] - 2026-12-07

### Added

- Android: **Your nights** in settings: a score per sleep night for the last 7 (100 minus the share of sleep hours spent
  unlocked, from One More Minute and the 15-minute unlock, trimmed when Lock now ends one early) and the streak of
  perfect nights. Nights before this version are not scored.
- Android: **Today** report with Entertainment sessions, time unlocked and the most used apps and sites of the last
  24 hours.
- Android: a reminder 30 minutes before sleep hours start.

## [1.37.2] - 2026-12-07

### Changed

- Android: the Phone, Messages and Camera buttons on the sleep-hours home show only their icon (still labelled for
  screen readers).

## [1.37.1] - 2026-12-07

### Changed

- Android: Phone, Messages and Camera on the sleep-hours home have thin, low-contrast line icons beside their names.

## [1.37.0] - 2026-12-07

### Changed

- Android: calmer sleep-hours home. A thin progress bar shows how far through the night you are, allowed apps are a
  left-aligned list at the bottom within thumb reach, Phone, Messages and Camera are three even buttons beneath, and
  **One more minute** and **Unlock for 15 min** are small quiet links instead of a large button.

## [1.36.0] - 2026-12-07

### Changed

- Android: the sleep-hours home shows app names only, with no icons, to make the phone less engaging: allowed apps as
  a plain list, and Phone, Messages and Camera as text at the bottom.

## [1.35.3] - 2026-12-07

### Changed

- Android: when website blocking (the accessibility setting) is on, Focus also listens to your launcher's window
  changes and opens the sleep-hours lock the moment you press Home, instead of waiting for the next check.

## [1.35.2] - 2026-12-07

### Fixed

- Android: the launcher no longer flashes before the sleep-hours screen (or an Entertainment offer) appears: Focus now
  checks the foreground app every 250 ms instead of every second.

## [1.35.1] - 2026-12-07

### Fixed

- Android: the sleep-hours dock takes the Phone, Messages and Camera icons from the dial, message and camera screens
  of the default apps, and opens those screens, instead of using the app's main icon. On phones where the dialer
  shares a package with Contacts this showed the wrong icon. The lock screen logs the apps it picked.

## [1.35.0] - 2026-12-07

### Added

- Android: while a sleep-hours unlock is active, the notification counts down and has a **Lock now** action that ends
  it early (the night's unlock stays used). Same as **End now** for Entertainment sessions.

### Fixed

- Android: **One More Minute** and **Unlock** share the row evenly so their names no longer wrap.

## [1.34.0] - 2026-12-07

### Changed

- Android: the sleep-hours home is laid out like a phone: time and date on top, allowed apps in the middle,
  **One More Minute** and **Unlock** side by side above a dock with the default Phone, Messages and Camera apps (real
  icons) at the bottom, within thumb reach. App names no longer get cut off.

## [1.33.0] - 2026-12-07

### Added

- Android: a **Camera** tile on the sleep-hours home; the default camera app is allowed during sleep hours and
  Entertainment sessions.

### Changed

- Android: the Phone and Messages tiles open the phone's default dialer and default messages app (`defaultApps`),
  and those are the only dialer and messaging apps treated as essential.

## [1.32.2] - 2026-12-07

### Changed

- Android: removed the Alarms tile from the sleep-hours home; the clock still opens the alarms.

### Fixed

- Android: essential apps are now only the default dialer and messages app, contacts, the system clock and system
  services. Before, every app that could handle a dial or SMS request (such as Truecaller) counted as essential and
  stayed open during sleep hours and Entertainment sessions.
- Android: tapping the clock falls back to the system clock app if the alarms request fails, and logs what happened.

## [1.32.1] - 2026-12-07

### Fixed

- Android: the **Recently used (24h)** websites list is always shown, with a hint when it is empty (website blocking
  off, or nothing browsed yet), and refreshes each time the app opens.

## [1.32.0] - 2026-12-07

### Added

- Android: time used in the last 24 hours. Apps show their foreground time (from Android's usage history) in each row
  and category, most used first. Websites show a **Recently used** list with time and a **Block** button; Focus counts
  the time a site is in the browser's address bar from now on (hosts only, stored on the phone, older than 24 h dropped).

## [1.31.0] - 2026-12-07

### Changed

- Android: a category switch sits in the middle when only some of its apps are blocked (`categoryState`); tapping it
  blocks them all, tapping again clears them.
- Android: the sleep-hours home is redesigned: gradient background, larger clock with the date and time left, Phone,
  Messages and Alarms tiles, and allowed apps as an icon grid.

## [1.30.0] - 2026-12-07

### Added

- Android: **Websites** in Entertainment mode. Add domains like youtube.com (subdomains included); an accessibility
  service reads the address bar of Chrome, Firefox, Brave, Edge, Samsung Internet, Opera, Vivaldi and DuckDuckGo and
  shows the same duration offer, notice and phone-lock confirmation as for apps. It reads nothing else.

### Changed

- Android: each app in the category list has a checkbox showing whether it is blocked. A category switch ticks or
  unticks all its apps; unticking one makes it an exception, and ticking one in a category that is off blocks just
  that app. The bulk-select bar is gone ("Select all" was just the switch); apps with no category get a Block all button.

### Fixed

- Android: the block screen now shows the latest app or site instead of the previous one when reopened.

## [1.29.0] - 2026-12-07

### Changed

- Android: the apps-by-category list moved onto the main page. Each category is a row that expands to show its apps,
  with its own on/off switch, a search box above, and the multi-select bar (**Assign to**) above Save. Searching opens
  every matching category. The separate **See apps by category** window is gone.

## [1.28.0] - 2026-12-07

### Added

- Android: more categories so no app is left without one: Shopping and Browsers (blockable like the rest), plus
  Maps & travel, Productivity, Finance, Food & delivery, Health & fitness, Education, Communication and Utilities &
  system under **Other categories**.
- Android: apps with no declared category are sorted automatically: browsers go to Browsers (even if they declare
  Productivity), games to Games, and other system apps to Utilities & system.
- Android: in **See apps by category**, tick several apps (or a whole category) and **Assign to** a category in one
  step, and search apps by name.

## [1.27.0] - 2026-12-07

### Added

- Android: **See apps by category** opens a list of every installed app under its category (with a "Blocked" tag on
  categories that are switched on and "Blocked by hand" on apps added individually). Apps with no category sit under
  "No category", and any app's category can be changed or assigned from its row; saved with the settings.

### Changed

- Android: confirmation uses whatever lock the phone supports (fingerprint, face or PIN) through Android's own
  prompt, instead of requiring a fingerprint. The settings show "Phone lock ready" or offer to set one up.

## [1.26.0] - 2026-12-07

### Changed

- Android: the passcode is gone. Your fingerprint now confirms starting Entertainment mode, any change to the
  settings, and the once-a-night 15-minute unlock in sleep hours (30 s wait first, then the fingerprint prompt).
  Saving needs a fingerprint enrolled on the phone; with none, the settings say so and offer to add one.
- Android: needs Android 11 or newer (the fingerprint prompt API). Existing setups keep working: a saved passcode
  counts as "setup done" and is dropped on the next save.

## [1.25.1] - 2026-12-07

### Fixed

- Android: Android's permission and package-installer screens are always allowed, so they no longer show the
  "isn't available" notice during Entertainment mode or get covered by the sleep lock.
- Android: the APK now carries the real version (name and code derived from `package.json`), so phones treat each
  build as an update and keep your settings instead of asking to uninstall first.
- Android: the app lists in settings refresh whenever you open the app, so a reinstalled app shows up already ticked,
  and ticked apps that are currently uninstalled stay listed as "(not installed)".

## [1.25.0] - 2026-12-07

### Changed

- Android: during sleep hours the lock screen is a home screen. A big clock in the middle opens the alarms (the phone's
  clock app), Phone and Messages are shortcuts under it, and every other allowed app is listed by name and opens on
  tap. One More Minute and Enter passcode sit at the bottom, and the lock always opens on this home view.

## [1.24.0] - 2026-12-06

### Changed

- Android: new look. An indigo theme that follows the system light/dark setting, settings as cards with a "Protection
  on" status, time pickers for the sleep hours, switches for categories and a Save bar that stays in view.
- Android: the duration prompt shows a large minutes figure with presets and a slider; the Entertainment notice shows
  a countdown; the sleep lock is always dark, with a big clock, a passcode dot display and a round keypad.

## [1.23.0] - 2026-12-06

### Changed

- Android: after you pick a duration, the app that triggered the prompt opens again instead of Focus.
- Android: while Entertainment mode is on, only entertainment apps, always-allowed apps (Phone, Messages, ...) and the
  launcher can be used. Any other app shows a notice with the time left, **Go home** and **End Entertainment mode**.

## [1.22.0] - 2026-12-06

### Added

- Android: **Copy log** (Troubleshooting, in the settings) copies a report to paste for support: device, Android
  version, permissions, blocked and allowed apps, and a timeline of the service (foreground apps, decisions, launches
  and errors). **Clear log** empties it.

### Removed

- Android: the status block added in 1.21.1, replaced by the log.

## [1.21.1] - 2026-12-06

### Added

- Android: a status block in the settings shows the service heartbeat, the last app Focus saw and when it last opened
  a block screen, to tell "not detected" from "not allowed to show".

### Fixed

- Android: the service keeps a 1 px invisible overlay while it runs, so phones that restrict starting screens from the
  background (OnePlus, Xiaomi, recent Android) still allow the block and lock screens.

## [1.21.0] - 2026-12-06

### Added

- Android: **Also block these apps** picks individual apps for Entertainment mode, for apps that report no category.
- Android: each category shows how many installed apps it matches, a note counts apps with no category, and a line
  shows how many apps are blocked by the saved settings.

### Fixed

- Android: the lock screen closes by itself once sleep hours end or a bypass starts, instead of staying up.

## [1.20.0] - 2026-12-06

### Added

- Android: sleep-hours lock. In sleep hours with a passcode set, any app except the always-allowed ones is covered by a
  lock screen with One More Minute (once a night) and a 4-digit passcode (30 s wait, then 15 minutes, once a night,
  5 tries then a 1-minute lockout).
- Android: phone, messages, contacts and clock apps (and the system UI) are always allowed, during the lock and in
  Entertainment mode. More apps can be added under **Also always allow**.
- Android: sleep hours and the passcode are set in the app. Loosening anything (a shorter schedule, a new passcode,
  fewer blocked categories, more allowed apps) asks for the current passcode, and Focus's own settings are covered by
  the lock during sleep hours.

## [1.19.1] - 2026-12-06

### Fixed

- Android: the duration presets on the blocked-app screen share the row evenly, so 60 is no longer squashed.

## [1.19.0] - 2026-12-06

### Added

- `android/`: first slice of an Android companion (Kotlin, Jetpack Compose, sideloaded). Entertainment mode blocks
  whole app categories (games, video, social, ...) and asks how long you want (15/25/45/60 min or 5-240 on a slider)
  when you open a blocked app. Pure logic (schedule, passcode checks, categories, session timing) is ported with tests.
  The Android app has no sleep lock yet and is not part of the release workflow.

### Fixed

- `npm test` only runs `test/**/*.test.js`, so build output elsewhere in the repo is never picked up as a test.

## [1.18.0] - 2026-11-26

### Added

- After 10 minutes at the Mac with no pomodoro, mode or meeting, a small top-right card asks you to start a
  pomodoro (again every 10 minutes after **Not now**), and it shows once when a meeting ends. It never shows during a
  meeting.
- With nothing running, the menu bar shows the minutes since you last had a mode on, e.g. `○ 12m`.

## [1.17.0] - 2026-11-26

### Added

- The pomodoro picker shows each task's ClickUp tags, and tag chips above the list filter the shown tasks without
  asking ClickUp again.

### Changed

- Tasks due today and overdue are fetched page by page until ClickUp has no more, and all of them are listed (it was
  10).

## [1.16.0] - 2026-11-24

### Changed

- With several displays, Focus windows open on the screen the mouse is on instead of the laptop screen, and the
  pomodoro timer and meeting reminder follow you to it.

## [1.15.1] - 2026-11-13

### Fixed

- Today's Report no longer counts time while the Mac sleeps, the macOS lock screen is up, or you've been away for
  5 minutes (a meeting still counts). Focus and Entertainment minutes come from tracked time, not start and end times.

## [1.15.0] - 2026-11-13

### Added

- A **✓** on each task in the pomodoro picker marks it complete in ClickUp, and **↻** reloads the task list.

## [1.14.0] - 2026-11-12

### Added

- **Today's Report…** in the menu bar: today's active time, pomodoros, breaks, meetings, Entertainment and Kid mode,
  sleep-hours unlocks, and time active outside every mode.

## [1.13.2] - 2026-11-11

### Added

- Releases are made by a GitHub Action whenever a new version reaches `main`, with both DMGs attached. Releases since
  1.7.1 had no DMGs.

## [1.13.1] - 2026-11-11

### Fixed

- The meeting full-screen tip no longer shows while the meeting is already full screen on a MacBook with a notch.
  With Accessibility allowed, Focus asks macOS whether the window is full screen; without it, a window filling the
  screen below the menu bar counts as full screen.

## [1.13.0] - 2026-11-11

### Added

- **Go full screen** button on the meeting full-screen tip. It needs Accessibility permission; macOS asks the first
  time.

## [1.12.0] - 2026-11-11

### Added

- Meeting mode suggests going full screen while you're on the meeting and not presenting (⌃⌘F for Google Meet, ⇧⌘F
  for Zoom). Closing the tip hides it for the rest of that meeting.

## [1.11.2] - 2026-11-11

### Fixed

- Meeting mode detects Google Meet links that put the meeting code under `/meet/` or `/_meet/`
  (such as `meet.google.com/meet/abc-defg-hij`).

## [1.11.1] - 2026-11-11

### Fixed

- Links in task names in the pomodoro picker can be clicked: they open the full URL in your browser instead of only
  selecting the task.

## [1.11.0] - 2026-11-09

### Added

- Pomodoro history: every pomodoro of the last 90 days is kept in `pomodoros.json` with its task, start and end,
  focused time, whether it finished, and its focus review (level and note). Before, only today's pomodoros were
  kept, without task or review. Today's pomodoros from `state.json` are moved over on first launch.

## [1.10.1] - 2026-11-09

### Fixed

- Focus reviews never appeared in the installed app: `zod`, a peer dependency of the AI SDK, wasn't packaged, so
  the DeepSeek call failed silently. It is now a direct dependency, and a test checks that required peer
  dependencies are declared.

## [1.10.0] - 2026-10-30

### Added

- Focus reviews for pomodoros. While a pomodoro focuses, Focus samples the frontmost app and the open browser
  page (kept in memory only). When the pomodoro ends, the timeline goes to DeepSeek along with the ClickUp task's
  name, list, status, tags and description, and the answer — a focus level 1–10 plus a one-sentence note — shows in
  the timer's summary. Needs a DeepSeek API key in Settings › Modes (saved as-is, never shown to a window; a blank
  field keeps the saved one).

## [1.9.1] - 2026-10-28

### Fixed

- Signing in to Google no longer trips Entertainment mode: its hops through YouTube (`accounts.youtube.com`,
  `youtube.com/signin`) are never blocked, during a session either.

## [1.9.0] - 2026-10-26

### Added

- The pomodoro window opens the first time you use the Mac after sleep hours end, to start the day with a pomodoro.

## [1.8.0] - 2026-10-26

### Added

- The pomodoro window opens on its own when a break runs out, so the next pomodoro is one click away.

## [1.7.1] - 2026-10-25

### Changed

- Pomodoro picker and timer: links in a ClickUp task name show as just the domain with a dotted underline; hover for
  the full URL.

## [1.7.0] - 2026-10-25

### Added

- Entertainment mode window shows today's sessions and minutes used in Entertainment mode.

## [1.6.2] - 2026-10-22

### Fixed

- Pomodoro timer: the window fits its content, so the summary no longer has empty space below **Mark task complete**
  or gets cut off after the task is completed.
- Pomodoro timer: the close button works when clicking the ×, not just to its right, and has more room around it.

## [1.6.1] - 2026-10-22

### Fixed

- Pomodoro: long URLs in a task name wrap inside the tile instead of overflowing it.

## [1.6.0] - 2026-10-22

### Added

- Pomodoro: `#hashtags` in a new task's goal become ClickUp tags instead of part of the task name. The new-task tile
  previews them, and search ignores them.

## [1.5.0] - 2026-10-22

### Added

- Pomodoro: **+1** after a task's due date (today or overdue) moves it to tomorrow in ClickUp, clearing it from
  today's list.
- Pomodoro: **↗** after a task's name opens it in the browser.

## [1.4.0] - 2026-10-22

### Added

- **⌥⌘P** opens Pomodoro from anywhere: the task picker, or the timer while a pomodoro or break is running.

## [1.3.0] - 2026-10-22

### Added

- Settings shows the app version in a small footer.

## [1.2.0] - 2026-10-22

### Added

- Pomodoro: a star on each task marks it high priority in ClickUp, or clears its priority. Starred (urgent or high)
  tasks are listed first.

## [1.1.1] - 2026-10-22

### Changed

- README pomodoro screenshot shows the new-task tile and **Create and start**.

## [1.1.0] - 2026-10-22

### Added

- Pomodoro: **Create** on the new-task tile adds the task to ClickUp without starting a pomodoro.

### Changed

- Pomodoro: typing a goal clears the previous results right away and shows the new-task tile while searching. The
  main button reads **Start** for an existing task and **Create and start** for a new one.

## [1.0.0] - 2026-10-22

First public release, macOS only.

### Added

- Sleep-hours lock on every display (default 8 PM – 8 AM) with One More Minute once per night, a 4-digit passcode
  for 15 minutes once per night (after a 30-second wait), then 6-digit WhatsApp codes sent to a number you set.
  Five wrong attempts lock the keypad for a minute. **Lock Now** in the menu bar ends an unlock early.
- Last 7 nights on the lock screen: nightly focus score, perfect nights, average and streak.
- Settings in Schedule, Modes and Passcode tabs. Settings and Quit are disabled during sleep hours; loosening
  changes (shorter sleep hours, unblocked sites or apps, a new passcode or WhatsApp recipient) need a WhatsApp code,
  or the passcode while WhatsApp isn't set up. Quit asks for the passcode.
- Entertainment mode: blocked sites (Safari, Chrome, Brave, Edge, Arc, Vivaldi, Chromium) and apps at all times, with
  an offer of 25 minutes where only they work and other apps are hidden.
- Kid mode: stick.cafe is always blocked and offers 31 minutes once a day where only it works.
- Pomodoro: 25 minutes on a ClickUp task (picked from tasks due today, searched as you type, or created), a 5-minute
  break, an always-on-top timer, and a summary with **Mark task complete**.
- Meeting mode: during a Zoom meeting or Google Meet room, a reminder after a minute away, with **Back to meeting**
  and **I'm presenting**.
- Menu-bar countdown while a mode, pomodoro or unlock is active.
