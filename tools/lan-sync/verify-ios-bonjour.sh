#!/usr/bin/env bash
# Use an isolated, already booted simulator. No endpoint outside its LAN is contacted.
set -euo pipefail
if [[ $# -ne 3 || ! "$1" =~ ^[A-Fa-f0-9-]{36}$ ]]; then
  echo "Use: $0 <simulator-uuid> <directory-containing-KototoroShared.framework> <native-xcframework>" >&2
  exit 2
fi
udid="$1"
framework_dir="$(cd "$2" && pwd)"
pake="$(cd "$3/ios-arm64-simulator" && pwd)"
fixture_dir="$(cd "$(dirname "$0")" && pwd)"
src="$fixture_dir/../../iosApp/Kototoro"
scratch="$(mktemp -d /tmp/kototoro-ios-bonjour.XXXXXX)"
trap 'rm -f "$scratch/run"; rmdir "$scratch"' EXIT
xcrun --sdk iphonesimulator swiftc -swift-version 5 -target arm64-apple-ios26.0-simulator \
  -I "$pake/Headers" -F "$framework_dir" -framework KototoroShared \
  -lsqlite3 -Xlinker -dead_strip "$pake/libKototoroLanPakeNative.a" \
  "$src/LanPeerTls.swift" "$src/IosNativeLanPairing.swift" "$src/IosLanBonjourDiscovery.swift" \
  "$fixture_dir/IosLanBonjourLiveFixture.swift" -o "$scratch/run"
SIMCTL_CHILD_NSUnbufferedIO=YES xcrun simctl spawn "$udid" "$scratch/run"
