#!/usr/bin/env bash
# Requires a booted test iOS simulator, Xcode, a JDK, and the shared simulator framework.
# All databases and identities are created here; no capture, discovery or cloud account.
set -euo pipefail
if [[ $# != 2 || ! "$1" =~ ^[A-Fa-f0-9-]{36}$ ]]; then
  echo "Use: $0 <booted-test-simulator-uuid> <directory-containing-KototoroShared.framework>" >&2
  exit 2
fi
udid="$1"
framework="$(cd "$2" && pwd)"
fixture="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$fixture/../.." && pwd)"
cd "$root"
scratch="$(mktemp -d /tmp/kototoro-ios-room-test.XXXXXX)"
pid=""
cleanup() {
  if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || true; fi
  if [[ "$scratch" =~ ^/tmp/kototoro-ios-room-test\.[a-zA-Z0-9]+$ ]]; then rm -rf -- "$scratch"; fi
}
trap cleanup EXIT
src="$root/iosApp/Kototoro"
xcrun --sdk iphonesimulator swiftc -swift-version 5 -target arm64-apple-ios26.0-simulator \
  -D LAN_TLS_LOOPBACK_TEST -F "$framework" -framework KototoroShared -lsqlite3 -Xlinker -dead_strip \
  "$src/LanPeerTls.swift" "$src/IosLanDeviceIdentity.swift" "$src/IosLanPeerTrust.swift" \
  "$src/IosLanPeerSync.swift" "$fixture/IosLanRoomPeerFixture.swift" -o "$scratch/ios-peer"
for name in server client; do
  keytool -genkeypair -alias peer -keyalg EC -groupname secp256r1 -dname "CN=LAN Room fixture $name" \
    -validity 1 -storetype PKCS12 -keystore "$scratch/$name.p12" -storepass testfixture
done
client_pin="$(java "$fixture/JvmTlsFixture.java" pin "$scratch/client.p12")"
bash ./gradlew --offline :core-library:jvmTestClasses --console=plain
ios_db="$scratch/ios.sqlite"
xcrun simctl spawn "$udid" "$scratch/ios-peer" init "$ios_db"
sqlite3 -bail "$ios_db" <<'SQL'
INSERT INTO manga (manga_id,title,url,public_url,rating,nsfw,cover_url,large_cover_url,source) VALUES
 (1,'rewind','/rewind','https://example.org/rewind',0,0,'','','LAN_FIXTURE'),
 (2,'deleted','/deleted','https://example.org/deleted',0,0,'','','LAN_FIXTURE'),
 (3,'ios-incoming','/ios-incoming','https://example.org/ios-incoming',0,0,'','','LAN_FIXTURE'),
 (4,'jvm-incoming','/jvm-incoming','https://example.org/jvm-incoming',0,0,'','','LAN_FIXTURE');
INSERT INTO history (manga_id,created_at,updated_at,chapter_id,page,scroll,percent,deleted_at,chapters,furthest_chapter_id) VALUES
 (1,10,300,3,0,0,0,0,0,9),
 (2,10,100,7,0,0,0,0,0,0),
 (4,10,250,8,0,0,0,0,0,0);
SQL
for phase in seed replay; do
  changed=2
  if [[ "$phase" == replay ]]; then changed=0; fi
  xcrun simctl spawn "$udid" "$scratch/ios-peer" "$scratch/server.p12" "$client_pin" "$ios_db" "$changed" \
    >"$scratch/ios.log" 2>&1 &
  pid="$!"
  for ((i=0; i<44; ++i)); do
    grep -q '^READY ' "$scratch/ios.log" && break
    kill -0 "$pid" 2>/dev/null || break
    sleep .25
  done
  if ! read -r ready port peer < "$scratch/ios.log" || [[ "$ready" != READY ]]; then
    cat "$scratch/ios.log" >&2; exit 1
  fi
  bash ./gradlew --offline :core-library:runIosLanRoomPeer --console=plain \
    --args="$scratch/client.p12 $peer $port $scratch/jvm.sqlite $phase" || { cat "$scratch/ios.log" >&2; exit 1; }
  wait "$pid" || { cat "$scratch/ios.log" >&2; exit 1; }
  pid=""
  grep -F "PASS iOS Room: $changed changed, 1 unmatched" "$scratch/ios.log"
  actual="$(sqlite3 -bail "$ios_db" 'SELECT manga_id,chapter_id,updated_at,deleted_at FROM history ORDER BY manga_id')"
  expected="$(printf '%s\n' '1|3|300|0' '2|7|100|310' '3|77|280|0' '4|8|250|0')"
  [[ "$actual" == "$expected" ]] || { printf '%s\n' "$actual" >&2; exit 1; }
done
echo 'PASS: iOS Simulator and JVM Room databases exchanged progress; replay was idempotent'
