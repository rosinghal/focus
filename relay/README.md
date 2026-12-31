# Focus relay

The server that passes encrypted sign-in codes between devices. Setup is in [docs/codes.md](../docs/codes.md#set-up-a-relay).

`index.js`, `lib/`, `public/`, `test/server.test.js` and `test/seal.test.js` come from the `server/` folder of
`otp-share` (commit `626973f`), added with its author's permission. They have since been changed here, so
don't copy a newer version over them: the git history shows what differs. The original extractor test reads a file from the
`otp-share` Android app, so `test/otp-extract.test.js` here replaces it.

The rest belongs to Focus:

- `launcher.js` runs the relay on a server and updates it from Focus's releases.
- `build.js` packs the relay into `focus-relay-<version>.json`, which `release.yml` attaches to every release.
- `Dockerfile` runs the launcher in a container, for Dokku. Everything it keeps is in `/data`.
- `install.sh` sets the launcher up as a systemd service.
