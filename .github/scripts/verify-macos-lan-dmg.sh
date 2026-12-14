#!/usr/bin/env bash
# Inspect the artifact that users download, rather than the pre-sign staging directory.
set -euo pipefail
dmg="$1"
case "$2" in
  arm64) arch=arm64 ;;
  x64) arch=x86_64 ;;
  *) echo "Unsupported macOS packaging architecture: $2" >&2; exit 1 ;;
esac
mountpoint="$(mktemp -d "${TMPDIR:-/tmp}/kototoro-dmg.XXXXXX")"
cleanup() {
  hdiutil detach "$mountpoint" >/dev/null 2>&1 || true
  rmdir "$mountpoint" 2>/dev/null || true
}
trap cleanup EXIT
hdiutil attach -readonly -nobrowse -noautoopen -mountpoint "$mountpoint" "$dmg" >/dev/null
app="$mountpoint/Kototoro.app"
lan="$app/Contents/app/resources/lan-pairing"
library="$lan/libkototoro_lan_pairing.dylib"
[[ "$(xcrun lipo -archs "$library")" == "$arch" ]]
[[ "$(shasum -a 256 "$library" | awk '{print $1}')" == "$(cat "$lan/SHA256")" ]] || {
  echo "The signed LAN library does not match its packaged receipt." >&2
  exit 1
}
test -s "$lan/licenses/MbedTLS-LICENSE.txt"
test -s "$lan/licenses/TF-PSA-Crypto-LICENSE.txt"
codesign --verify --deep --strict "$app"
echo "Verified the signed $arch LAN component and notices in the DMG."
