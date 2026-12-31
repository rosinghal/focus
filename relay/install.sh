#!/usr/bin/env bash
# Sets up the Focus relay on a Linux server with systemd. Safe to run again: settings and data are kept.
#   curl -fsSL https://raw.githubusercontent.com/rosinghal/focus/main/relay/install.sh | sudo bash
set -euo pipefail

SOURCE="${SOURCE:-https://raw.githubusercontent.com/rosinghal/focus/main/relay/launcher.js}"
PORT="${PORT:-3000}"
NAME=focus-relay
DIR=/var/lib/$NAME

fail() { echo "$1" >&2; exit 1; }

main() {
  [ "$(id -u)" = 0 ] || fail "Run this as root (sudo)."
  command -v systemctl >/dev/null || fail "This server doesn't use systemd. See docs/codes.md for running the relay by hand."
  local node
  node=$(command -v node) || fail "Install Node 20 or newer first."
  node=$(readlink -f "$node")
  [ "$("$node" -p 'process.versions.node.split(".")[0]')" -ge 20 ] || fail "Node 20 or newer is needed, this is $("$node" -v)."
  case "$node" in /root/* | /home/*) fail "Node is in $node, which the relay can't use. Install Node for the whole server." ;; esac

  id "$NAME" >/dev/null 2>&1 || useradd --system --home-dir "$DIR" --shell /usr/sbin/nologin "$NAME"
  install -d -m 700 -o "$NAME" -g "$NAME" "$DIR"
  curl -fsSL "$SOURCE" -o "$DIR/launcher.js.new"
  mv "$DIR/launcher.js.new" "$DIR/launcher.js"

  local key=""
  if [ ! -f "$DIR/.env" ]; then
    key=$("$node" -p 'require("crypto").randomBytes(32).toString("base64url")')
    (umask 077 && printf 'HOST=127.0.0.1\nPORT=%s\nBOOTSTRAP_ADMIN_TOKEN=%s\n' "$PORT" "$key" > "$DIR/.env")
  fi
  chown "$NAME:$NAME" "$DIR/launcher.js" "$DIR/.env"
  PORT=$(sed -n 's/^PORT=//p' "$DIR/.env" | tail -n 1)
  PORT="${PORT:-3000}"

  cat > "/etc/systemd/system/$NAME.service" <<UNIT
[Unit]
Description=Focus relay (updates itself)
After=network-online.target
Wants=network-online.target

[Service]
User=$NAME
WorkingDirectory=$DIR
ExecStart=$node $DIR/launcher.js
Restart=always
RestartSec=5
KillMode=mixed
NoNewPrivileges=true
PrivateTmp=true
ProtectHome=true
ProtectSystem=strict
ReadWritePaths=$DIR

[Install]
WantedBy=multi-user.target
UNIT
  systemctl daemon-reload
  systemctl enable "$NAME"
  systemctl restart "$NAME"

  echo "Waiting for the relay to download and start..."
  local up=""
  for _ in $(seq 60); do
    if curl -fs "http://127.0.0.1:$PORT/healthz" 2>/dev/null | grep -q '"provisioned"'; then up=1; break; fi
    sleep 1
  done
  [ -n "$up" ] || fail "The relay hasn't started. See what happened with: journalctl -u $NAME"
  echo "The relay is running on 127.0.0.1:$PORT. Point your web server's HTTPS address at it."
  [ -z "$key" ] || echo "Setup key for Focus (keep it private): $key"
}

main
