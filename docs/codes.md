# Sign-in codes on every device

Focus collects sign-in codes from your phones, your Mac and your email, and shows them on the Mac and on Android. The same
code arriving twice (a text and an email, or the same text on two devices) shows as one. Back to [Focus for Mac](mac.md) or
[Focus for Android](android.md).

<p>
  <img src="screenshots/codes-card.png" alt="A code in the corner of the Mac's screen" width="320" />
  <img src="screenshots/android-codes.png" alt="Recent codes on Android" width="240" />
</p>

## When a code arrives

**On the Mac**, a card in the top-right corner shows the code, who it's from and where it arrived, without taking focus.
Click **Copy** or press ⌥⌘C while it's open. It closes after 45 seconds; the code stays at the top of the menu for 10
minutes. During a meeting the digits stay hidden until you click **Show**, so they don't end up in a shared screen.

**On Android**, a notification has a **Copy code** button (codes texted to that same phone don't notify twice), and the
newest code sits under the clock on Focus's home and sleep screens for 10 minutes. Tap it for all recent codes. New codes
are fetched while the screen is on, and as soon as it turns on.

A new code from the same sender within 5 minutes replaces the earlier one.

**Copy automatically** is off by default on both. Turn it on in the Codes tab on the Mac, or under Setup › Codes on
Android. It replaces whatever you copied last.

## Where codes come from

| From | How |
| --- | --- |
| Android phone | Focus for Android reads texts as they arrive (SMS permission). |
| iPhone | A Shortcuts automation sends texts containing "OTP" or "code". Apple doesn't let apps read texts. |
| Mac | The Messages app on the Mac, which also has your iPhone's texts if text message forwarding is on. Needs Full Disk Access, which macOS may ask for again after an update because Focus isn't signed. |
| Email | Gmail or any mailbox with IMAP. Your relay reads it all the time; without a relay, the Mac does while it's awake. Gmail needs an [app password](https://myaccount.google.com/apppasswords). |

Email and Messages work on the Mac without a relay. Everything else needs one.

## Set up a relay

Devices reach each other through a relay: a small server you run yourself. Its code is in [`relay/`](../relay). You need a
Linux server with Node 20 or newer, and a web address for it with HTTPS, such as `codes.example.com`.

1. On the server, run:

   ```sh
   curl -fsSL https://raw.githubusercontent.com/rosinghal/focus/main/relay/install.sh | sudo bash
   ```

   It creates a `focus-relay` service that starts with the server, and prints the **setup key** Focus asks for. If port 3000
   is taken, end the command with `sudo PORT=3100 bash` instead.
2. Point your web address at it. With [Caddy](https://caddyserver.com), which also takes care of HTTPS, add this to
   `/etc/caddy/Caddyfile` and run `sudo systemctl reload caddy`:

   ```
   codes.example.com {
     reverse_proxy 127.0.0.1:3000
   }
   ```

   With nginx, use `proxy_pass http://127.0.0.1:3000;` and pass on `X-Forwarded-For` and `X-Forwarded-Proto`.
3. Open `https://codes.example.com/healthz`. It should say `"ok":true`.

After connecting your first device you can delete the `BOOTSTRAP_ADMIN_TOKEN` line from `/var/lib/focus-relay/.env` and run
`sudo systemctl restart focus-relay`. Focus only needs the setup key once.

### On Dokku instead

If you already have a [Dokku](https://dokku.com) server, run the relay there as an app. First point `codes.example.com` at the
server, then run these on it as root:

```sh
dokku apps:create otp-codes
dokku builder:set otp-codes selected dockerfile
dokku builder:set otp-codes build-dir relay
dokku storage:ensure-directory --chown heroku otp-codes
dokku storage:mount otp-codes /var/lib/dokku/data/storage/otp-codes:/data
dokku checks:disable otp-codes
dokku domains:set otp-codes codes.example.com
dokku config:set --no-restart otp-codes BOOTSTRAP_ADMIN_TOKEN="$(openssl rand -hex 32)" MAILBOX_KEY="$(openssl rand -hex 32)"
dokku git:sync --build otp-codes https://github.com/rosinghal/focus.git main
dokku letsencrypt:enable otp-codes
```

- `checks:disable` makes Dokku stop the old relay before it starts a new one. Two running at once would overwrite each
  other's data.
- The last line needs the [letsencrypt plugin](https://github.com/dokku/dokku-letsencrypt), with your email address set.
- `dokku config:get otp-codes BOOTSTRAP_ADMIN_TOKEN` shows the **setup key**. After connecting your first device, remove it with
  `dokku config:unset otp-codes BOOTSTRAP_ADMIN_TOKEN`.
- Devices, keys and the relay itself are in `/var/lib/dokku/data/storage/otp-codes`. Include that folder in your backups.
- The relay updates itself as described below; Dokku isn't involved. `dokku logs otp-codes` shows what it's doing and
  `dokku ps:restart otp-codes` checks for an update now. Repeat the `git:sync` line now and then to renew the updater and Node.

### Updates

The relay checks Focus's releases every 6 hours and installs a new version by itself, with a pause of a few seconds. If the
new version doesn't start, it goes back to the previous one. Nothing logs in to your server, and devices, keys and settings
in `/var/lib/focus-relay` are kept.

- See what it's doing: `journalctl -u focus-relay`.
- Check for an update now: `sudo systemctl restart focus-relay`.
- The updater itself (`launcher.js`) doesn't change on its own. Run the install command again to renew it.

If you release Focus from your own copy of this repository, a push to `main` can update a relay on Dokku right away:

1. Copy [`relay/dokku-update.sh`](../relay/dokku-update.sh) to `/usr/local/sbin/focus-relay-update` on the server and make it
   executable.
2. Make a key with `ssh-keygen -t ed25519 -N '' -f relay-key`, and add its public half to root's `authorized_keys` as
   `restrict,command="/usr/local/sbin/focus-relay-update otp-codes" ssh-ed25519 …`. It then can't do anything else there.
3. Add the repository secrets `RELAY_HOST` (the server's address), `RELAY_DEPLOY_KEY` (the private key) and
   `RELAY_KNOWN_HOSTS` (the output of `ssh-keyscan` for that address). Without them the step is skipped.

Whoever can publish a Focus release decides what runs on your relay. To run it without systemd, put `launcher.js` in a folder
of its own with a `.env` file (`BOOTSTRAP_ADMIN_TOKEN`, `PORT`, `HOST`) and start it with `node launcher.js`.

## Connect your devices

Start with the Mac or an Android phone, whichever you have at hand. The first one asks for the relay's address and setup key.

### Start with the Mac

<img src="screenshots/codes-settings.png" alt="Codes tab in the Mac's settings" width="360" align="right" />

1. **Mac:** Settings › Codes › **Connect…**, then enter the relay's address and setup key. Use **Copy recovery passphrase**
   and keep it in a password manager: it reconnects the relay if you lose the Mac.
2. **Android:** on the Mac choose **Add an Android phone**. On the phone, open Focus › Setup › Codes and tap **Scan the
   code on the Mac** (or paste it as text). The code stops working after 5 minutes. If Android calls the SMS permission
   restricted, open App info, tap ⋮ and allow restricted settings first.
3. **iPhone:** on the Mac choose **Add an iPhone** and follow the four steps in Shortcuts.
4. **Send a test code** checks the whole path.

<br clear="right" />

### Start with an Android phone

1. On the phone, open Focus › Setup › Codes and tap **Set up with a relay**. Enter the relay's address and setup key.
2. Save the **recovery passphrase** in a password manager. It reconnects the relay if you lose the phone. You can see it again
   under Codes, after your fingerprint or PIN.
3. To add a Mac later, open **Devices** there, tap **Make an invite** and send it to yourself. On the Mac choose Settings ›
   Codes › **Connect…** › **I have an invite**. It works once, within an hour, as long as the phone is on and online to take it back. The Mac can then add iPhones, more Android phones
   and email.

A relay that is already set up asks for its recovery passphrase. If you lost it, **start over** makes new keys and removes every
device, so they have to be added again.

## Add email

On the Mac: Settings › Codes › **Email** › **Add…**. With a relay connected, the relay signs in to the mailbox and watches the
inbox, so codes reach your phone even when the Mac is off. It never marks anything as read.

- **The relay keeps the mailbox password**, because it has to sign in on its own. Whoever runs or breaks into that server could
  open the mailbox. Use an app password, which you can take back at any time. If that's too much, use a separate mailbox and
  forward only sign-in emails to it.
- **Set `MAILBOX_KEY` to encrypt those passwords**, so a copy or backup of the relay's data folder doesn't give them away.
  Without it they are in plain text in `mailboxes.json`. On Dokku, run
  `dokku config:set otp-codes MAILBOX_KEY="$(openssl rand -hex 32)"`. With `install.sh`, add a `MAILBOX_KEY=…` line to
  `/var/lib/focus-relay/.env`, restart the relay and leave that file out of your backups. Passwords saved before are encrypted
  at the next start. If you lose or change the key, add the mailboxes again.
- A mailbox this Mac already reads stays on the Mac until you choose **Move to relay…**.
- Everyone connected can see which addresses the relay reads: on a Mac, and on Android under Setup › Codes ›
  **Email accounts**. Anyone with a connected Mac can also remove them. Disconnecting your Mac doesn't remove
  them, so remove them first if you want them gone. Starting the relay over does.
- The server must be able to reach mail servers on port 993.
- If Focus says the relay can't read email yet, it hasn't updated. See [Updates](#updates).

## Share with other people

One relay is one account, and several people can use it. Everyone connected sees every code from every phone and mailbox,
**including bank codes**, so only add people you trust.

- Their phone: **Add an Android phone** or **Add an iPhone**, with their name under **Name**
- Their Mac: **Invite another Mac** makes an invite to send them privately. They choose Settings › Codes › **Connect…** ›
  **I have an invite**. It works once, within an hour. Their Mac can then add their own phones.

Anyone with a connected Mac, or a phone that was connected with the setup key, can add and remove devices. To tell devices
apart, choose **Rename** next to one on the Mac, your own Mac included; everyone connected sees the new name. **Remove** stops a device from sending and seeing new codes at once.
People who shouldn't see each other's codes need separate relays.

## Privacy

- Codes are encrypted on the device that receives them, and only connected devices can open them. The relay keeps the
  encrypted code for 10 minutes. It can see when codes arrive and from which device.
- There are two exceptions. The iPhone's Shortcuts can't encrypt, so the relay sees the whole text for a moment before locking
  it. And the relay reads new email in the mailboxes you add to it, and keeps their passwords. It stores only the encrypted
  code and sender's name, never the email.
- From Android and the Mac, only the code and the sender's name leave the device, never the message.
- Focus never writes a code to disk. The Mac keeps the relay's keys, and passwords of mailboxes it reads itself, in plain text in
  `~/Library/Application Support/Focus/codes.json`, readable only by your account. Android encrypts its keys with the
  phone's key store.
- Focus's own unlock codes are never shared.

## Limits

- Android 17 hides texts made for autofill (ending like `@site.com #123456`) from apps for 3 hours, so those can't be shared.
- A number is treated as a code when the message says so ("OTP", "verification code"…). An email has to be explicit about
  it, so a few unusual ones are missed.
- Nothing shows while the Mac is locked for sleep hours. Android shows codes on the sleep screen too.
