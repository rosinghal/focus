#!/bin/sh
# Lets GitHub Actions update a relay on Dokku, and nothing else. It is the forced command of an SSH key (docs/codes.md):
#   restrict,command="/usr/local/sbin/focus-relay-update otp-codes" ssh-ed25519 ...
# The caller only names the digest it expects. The launcher still downloads and verifies the release itself.
set -eu

APP=$1
WANTED=${SSH_ORIGINAL_COMMAND:-}
STATE=${RELAY_STATE:-/var/lib/dokku/data/storage/$APP/relay.json}
TRIES=${RELAY_TRIES:-45}

case $WANTED in *[!0-9a-f]*) echo "Expected a sha256 digest"; exit 2 ;; esac
[ ${#WANTED} -eq 64 ] || { echo "Expected a sha256 digest"; exit 2; }

# Dokku would run this instead of the command it is given.
unset SSH_ORIGINAL_COMMAND

has() { grep -q "\"$1\": \"sha256:$WANTED\"" "$STATE"; }

if has digest; then echo "The relay already runs this build"; exit 0; fi

# GitHub can list a new release a little late, and the launcher checks only when it starts.
for attempt in 1 2 3; do
  dokku ps:restart "$APP" </dev/null >/dev/null
  i=0
  while [ "$i" -lt "$TRIES" ]; do
    if has digest; then echo "The relay is updated"; exit 0; fi
    if has failed; then echo "The new relay did not start, so the previous one is back"; exit 1; fi
    i=$((i + 1))
    sleep 1
  done
done
echo "The relay did not pick up the new build"
exit 1
