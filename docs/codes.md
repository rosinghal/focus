# Sign-in codes on every device

Focus collects sign-in codes from your iPhone, your Macs and your email, and shows them on the Mac. The same
code arriving twice (a text and an email, or the same text on two devices) shows as one. Back to [Focus for Mac](mac.md).

<p>
  <img src="screenshots/codes-card.png" alt="A code in the corner of the Mac's screen" width="320" />
</p>

## When a code arrives

**On the Mac**, a card in the top-right corner shows the code, who it's from and where it arrived, without taking focus.
Click **Copy** or press ⌥⌘C while it's open. It closes after 45 seconds; the code stays at the top of the menu for 10
minutes. During a meeting the digits stay hidden until you click **Show**, so they don't end up in a shared screen.

A new code from the same sender within 5 minutes replaces the earlier one.

**Copy automatically** is off by default. Turn it on in the Codes tab. It replaces whatever you copied last.

## Where codes come from

| From | How |
| --- | --- |
| iPhone | A Shortcuts automation sends texts containing "OTP" or "code". Apple doesn't let apps read texts. |
| Mac | The Messages app on the Mac, which also has your iPhone's texts if text message forwarding is on. Needs Full Disk Access, which macOS may ask for again after an update because Focus isn't signed. |
| Email | Gmail or any mailbox with IMAP, checked by the Mac while it's awake. Gmail needs an [app password](https://myaccount.google.com/apppasswords). |

Email and Messages work on the Mac without a relay. Everything else needs one.

## Set up a relay

Devices reach each other through a relay: a small server you run yourself. Focus works with the `otp-share` relay (its
repository is private, so ask its author for access). It needs Node 20 or newer, an HTTPS address, and two settings:

- `BOOTSTRAP_ADMIN_TOKEN`: a long random text, such as from `openssl rand -base64 32`. This is the **setup key** Focus asks
  for. Focus uses it once to make its own key, so you can remove it from the server afterwards.
- `DATA_DIR`: a folder that is kept when you update the server.

## Connect your devices

1. **Mac:** Settings › Codes › **Connect…**, then enter the relay's address and setup key. Use **Copy recovery passphrase**
   and keep it in a password manager: it reconnects the relay if you lose the Mac.
2. **iPhone:** on the Mac choose **Add an iPhone** and follow the four steps in Shortcuts.
3. **Send a test code** checks the whole path.

## Share with other people

One relay is one account, and several people can use it. Everyone connected sees every code from every phone and mailbox,
**including bank codes**, so only add people you trust.

- Their phone: **Add an iPhone**, with their name under **Whose is it?**
- Their Mac: **Invite another Mac** makes an invite to send them privately. They choose Settings › Codes › **Connect…** ›
  **I have an invite**. It works once, within an hour. Their Mac can then add their own phones.

Anyone with a connected Mac can add and remove devices. **Remove** stops a device from sending and seeing new codes at once.
People who shouldn't see each other's codes need separate relays.

## Privacy

- Codes are encrypted on the device that receives them, and only connected devices can open them. The relay keeps the
  encrypted code for 10 minutes. It can see when codes arrive and from which device.
- The exception is the iPhone: Shortcuts can't encrypt, so the relay sees the whole text for a moment before locking it.
- From the Mac and email, only the code and the sender's name leave the device, never the message.
- Focus never writes a code to disk. The Mac keeps the relay's keys and mailbox passwords in plain text in
  `~/Library/Application Support/Focus/codes.json`, readable only by your account.
- Focus's own unlock codes are never shared.

## Limits

- A number is treated as a code when the message says so ("OTP", "verification code"…). An email has to be explicit about
  it, so a few unusual ones are missed.
- Nothing shows while the Mac is locked for sleep hours.
