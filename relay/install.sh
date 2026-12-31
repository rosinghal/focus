#!/usr/bin/env bash
# Sets up the Focus relay on a Linux server with systemd. Safe to run again: settings and data are kept.
#   curl -fsSL https://raw.githubusercontent.com/rosinghal/focus/main/relay/install.sh | sudo bash
set -euo pipefail

SOURCE="${SOURCE:-https://raw.githubusercontent.com/rosinghal/focus/main/relay/launcher.js}"
PORT="${PORT:-}"
NAME=focus-relay
DIR=/var/lib/$NAME

fail() { echo "$1" >&2; exit 1; }
# The relay can change everything in its folder, so root never writes there: a planted link would lead it elsewhere.
as_relay() { runuser -u "$NAME" -- "$@"; }
setting() { as_relay sed -n "s/^$1=//p" "$DIR/.env" | tail -n 1; }

main() {
  [ "$(id -u)" = 0 ] || fail "Run this as root (sudo)."
  [[ "$PORT" =~ ^[0-9]*$ ]] || fail "PORT must be a number."
  command -v systemctl >/dev/null || fail "This server doesn't use systemd. See docs/codes.md for running the relay by hand."
  local node
  node=$(command -v node) || fail "Install Node 20 or newer first."
  node=$(readlink -f "$node")
  [ "$("$node" -p 'process.versions.node.split(".")[0]')" -ge 20 ] || fail "Node 20 or newer is needed, this is $("$node" -v)."
  case "$node" in /root/* | /home/*) fail "Node is in $node, which the relay can't use. Install Node for the whole server." ;; esac

  id "$NAME" >/dev/null 2>&1 || useradd --system --home-dir "$DIR" --shell /usr/sbin/nologin "$NAME"
  install -d -m 700 -o "$NAME" -g "$NAME" "$DIR"
  cd "$DIR"
  as_relay curl -fsSL "$SOURCE" -o "$DIR/launcher.js.new"
  as_relay mv "$DIR/launcher.js.new" "$DIR/launcher.js"

  if ! as_relay test -f "$DIR/.env"; then
    local key
    key=$("$node" -p 'require("crypto").randomBytes(32).toString("base64url")')
    printf 'HOST=127.0.0.1\nPORT=%s\nBOOTSTRAP_ADMIN_TOKEN=%s\n' "${PORT:-3000}" "$key" |
      as_relay sh -c 'umask 077; cat > "$1"' sh "$DIR/.env"
  elif [ -n "$PORT" ]; then
    as_relay sed -i '/^PORT=/d' "$DIR/.env"
    as_relay sh -c 'echo "PORT=$2" >> "$1"' sh "$DIR/.env" "$PORT"
  fi
  PORT=$(setting PORT)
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
  local health=""
  for _ in $(seq 60); do
    health=$(curl -fs "http://127.0.0.1:$PORT/healthz" 2>/dev/null | grep '"provisioned"') && break
    sleep 1
  done
  [ -n "$health" ] || fail "The relay hasn't started. See why with: journalctl -u $NAME. If port $PORT is taken, run this again with another PORT."
  echo "The relay is running on 127.0.0.1:$PORT. Point your web server's HTTPS address at it."
  if [[ "$health" == *'"provisioned":false'* ]]; then
    echo "Setup key for Focus (keep it private): $(setting BOOTSTRAP_ADMIN_TOKEN)"
  fi
}

main
