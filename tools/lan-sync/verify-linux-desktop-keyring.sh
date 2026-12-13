#!/usr/bin/env bash
# Uses the real GNOME Secret Service under a throwaway HOME and an isolated D-Bus.
set -euo pipefail
if [[ "$(uname -s)" != Linux || $# != 1 || -z "$1" ]]; then
  echo "Use: $0 '<desktop-app.jar and dependency jars on the Java classpath>'" >&2
  exit 2
fi
for executable in dbus-run-session gnome-keyring-daemon secret-tool java; do
  command -v "$executable" >/dev/null || { echo "Missing $executable" >&2; exit 2; }
done
fixture="$(cd "$(dirname "$0")" && pwd)/DesktopLanIdentityFixture.java"
scratch="$(mktemp -d /tmp/kototoro-lan-keyring-fixture-XXXXXX)"
cleanup() {
  if [[ "$scratch" =~ ^/tmp/kototoro-lan-keyring-fixture-[a-zA-Z0-9]+$ ]]; then
    rm -rf -- "$scratch"
  fi
}
trap cleanup EXIT
export HOME="$scratch/home" XDG_DATA_HOME="$scratch/home/data" XDG_CONFIG_HOME="$scratch/home/config"
export XDG_CACHE_HOME="$scratch/home/cache" XDG_RUNTIME_DIR="$scratch/runtime"
unset GNOME_KEYRING_CONTROL SSH_AUTH_SOCK
mkdir -m 700 -- "$HOME" "$XDG_RUNTIME_DIR"
for phase in create reopen clear; do
  # Each phase gets a separate bus and daemon to exercise actual credential persistence.
  dbus-run-session -- bash -euo pipefail -c '
    printf %s kototoro-isolated-test-only | gnome-keyring-daemon --login --components=secrets >/dev/null
    gnome-keyring-daemon --start --components=secrets >/dev/null
    java --class-path "$1" "$2" "$3" "$4"
  ' _ "$1" "$fixture" "$scratch" "$phase"
done
