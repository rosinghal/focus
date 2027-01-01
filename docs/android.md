# Focus for Android

The Android companion: a sleep-hours lock, modes you start yourself, and an optional home screen that looks like the
sleep screen. Back to the [overview](../README.md); the Mac app is [Focus for Mac](mac.md).

<p>
  <img src="screenshots/android-home.png" alt="Home screen" width="260" />
  <img src="screenshots/android-modes.png" alt="Modes tab" width="260" />
  <img src="screenshots/android-report.png" alt="Report tab" width="260" />
</p>

## Features

### Sleep-hours lock
Between your sleep hours (default 20:00 – 08:00) a lock screen covers every app that isn't allowed. It shows the clock,
the time left and the apps you chose, with Phone, Messages and Camera at the bottom.

- **Swipe left** opens the list of every allowed app, like the launcher's apps page: grouped by category, with search (the field is focused and the keyboard is up) and the whole screen to itself; **swipe right** goes back. On the main page **swipe right** opens Google if it is allowed during sleep hours (nothing happens if it is blocked), **swipe down** shows the notifications, and tapping the clock opens the alarms. **Back** returns from the apps page.
- The only way out is **Skip sleep mode**: 5 minutes up to 2 hours a night, after a 30 second wait and your phone lock. You can optionally start one of your modes with the skip (it runs for the same minutes).
  There is no passcode and no One More Minute on Android. **Lock now** trims a skip so unused time comes back.
- **Running mode**: a mode already on when sleep hours start finishes first, then the phone locks. One started later doesn't delay it.
- **Preview** (Modes tab) shows the sleep screen for 5 minutes outside sleep hours.

### Modes
Create modes like Entertainment, Work or Study. Each ticks apps, websites or whole categories and is either:

- **Locked until you start it** (allow-only): its apps and sites are held back; while it runs only they, and essentials,
  open. Starting needs your phone lock, and a break follows.
- **Blocked while it runs**: everything works as usual until you start it.

You can end any mode early without confirming. While a mode runs, the Modes tab, the blocked-app screen and the notification count down the time left and say what time
it ends.

**Always allowed apps** are never blocked by any mode or by Sleep. Essential apps (dialer, messages, contacts, clock,
camera, payments, system screens) are always open. **Home and sleep screen apps** (Modes tab) picks which apps are listed
on the sleep screen and the home screen, and how they are named.

### Categories and websites
The Categories tab sorts apps and websites into categories shared by every mode. An app you uninstall and install again keeps its category. **Visited in the last 24 hours**
lists the time you spent on each site (incognito and private tabs left out, as far as the browser shows it), sites
without a category first, each with a category menu. After 15 minutes on an uncategorised site in 24 hours, Focus
offers a category once; **Not now** waits a day.

**Website blocking** (Setup) blocks the page you see, not what it loads. While a browser (any app in the Browsers
category) is in front, Focus reads its address bar. If that site is blocked, the block screen opens and a local VPN
refuses that one site, so a reload fails too; a blocked video embedded in another page still plays. The VPN runs only
while a browser is in front and only for browsers. Setup needs only the VPN permission. The address-bar reader is
optional: without it, Focus guesses the page you opened from your browser's lookups (a blocked site's own address looked
up after a quiet moment), which can miss a page your browser already has open or catch an embed, and time on websites
isn't counted. To add it, grant `WRITE_SECURE_SETTINGS` once over adb so Focus switches the reader on only while a
browser is in front (payment apps refuse to open next to an accessibility service), or turn it on in Accessibility
settings. A page opened from a link can finish loading before the address bar shows it; the block screen covers it then. Private DNS and the browser's
Secure DNS bypass the VPN. A blocked site offers its mode once per visit: **Not now** returns to the browser, and the site
stays blocked without asking again until you open another site. A page that had already loaded can stay usable in its tab.

A website installed as an app (a web app from Chrome) follows the modes like any other app, also when you reopen it while
it is still loaded. Android doesn't say which web app a browser screen shows, so with several installed Focus goes by the
one opened last.

### Home screen (optional)
Choose Focus as your home app from **Setup**. It looks like the sleep screen: your chosen apps as plain text, with
Phone, Messages and Camera below. **Swipe left** for every app in expandable category groups with search, and the **cog** at the top right opens Focus settings, **swipe right** for Google, **swipe down** for notifications. In sleep hours it shows the lock. The sleep screen waits for the phone's own unlock first, so it never draws over the phone's lock screen.

### Sign-in codes (optional)
Codes from your other phones, Mac and email arrive as a notification with **Copy code**, and the newest one sits on the
home and sleep screens for 10 minutes. This phone can share the codes texted to it. Set it up under **Setup › Codes**, with or without a Mac;
details are in [Sign-in codes](codes.md).

### Pomodoro, report and updates
A Pomodoro tab (25/5, optional ClickUp tasks, an optional mode running alongside, a once-a-morning prompt), a Report tab
with today's pomodoros, modes and unlocks, the last 7 nights and your streak (the same as on the Mac), a reminder before sleep hours, and updates from GitHub releases.

## Install

Download `focus-<version>.apk` from the [latest release](https://github.com/rosinghal/focus/releases/latest) and sideload
it (Android 11+). Have a screen lock or fingerprint set up, then grant **Usage access** and **Display over other apps**
when asked. The phone's own lock confirms starting a locked mode and changing settings.

### Build from source

Needs JDK 17 and the Android SDK.

```sh
cd android
./gradlew :core:test            # unit tests, once
./gradlew :app:assembleDebug    # APK in app/build/outputs/apk/debug/
```

## Privacy

Everything stays on the phone, except sign-in codes if you connect a relay ([what is sent](codes.md#privacy)). With Website blocking on, Focus reads only the browser's address bar while a browser is
in front, and keeps time per site (not per page) for 24 hours. The network is used for the update check, ClickUp (if you add a token), your relay (if you connect one) and the
local VPN's DNS forwarding.

## Limits

A self-control tool, not a security boundary. Safe mode, a factory reset, another user profile or changing the clock
get around it.

## Development

See [AGENTS.md](../AGENTS.md) for the layout (`core/` is pure JVM and tested, `app/` has the side effects) and
[CHANGELOG.md](../CHANGELOG.md) for release history.


### Cloned apps

Apps cloned into another profile (OnePlus Parallel apps) are listed separately, labelled "(clone)", in the launcher and the sleep screen. In **Home and sleep screen apps** a clone is ticked and renamed on its own, so picking an app no longer adds its clone. Modes and the sleep lock do not cover them yet.
