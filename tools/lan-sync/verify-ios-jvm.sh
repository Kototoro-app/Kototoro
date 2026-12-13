#!/usr/bin/env bash
# One already booted test simulator, localhost only. No users' existing certificates or data.
set -euo pipefail
if [[ $# -ne 1 || ! "$1" =~ ^[A-Fa-f0-9-]{36}$ ]]; then
  echo "Use: $0 <booted-simulator-uuid>" >&2
  exit 2
fi
udid="$1"
fixture_dir="$(cd "$(dirname "$0")" && pwd)"
scratch="$(mktemp -d /tmp/kototoro-ios-lan-fixture.XXXXXX)"
pid=""
cleanup() {
  if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || true; fi
  rm -f "$scratch"/{ios-fixture,ios.log,jvm.log,server.p12,client.p12}
  rmdir "$scratch"
}
trap cleanup EXIT
xcrun --sdk iphonesimulator swiftc -swift-version 5 -target arm64-apple-ios17.0-simulator \
  -parse-as-library "$fixture_dir/IosLanTlsFixture.swift" -o "$scratch/ios-fixture"
for identity in server client; do
  keytool -genkeypair -alias peer -keyalg EC -groupname secp256r1 -dname "CN=Kototoro $identity fixture" \
    -validity 1 -storetype PKCS12 -keystore "$scratch/$identity.p12" -storepass testfixture
done
client_pin="$(java "$fixture_dir/JvmTlsFixture.java" pin "$scratch/client.p12")"
wrong_pin="$(printf '%064d' 0)"
for case in good wrong-client-pin wrong-server-pin; do
  expect_client="$client_pin"
  if [[ "$case" == wrong-client-pin ]]; then expect_client="$wrong_pin"; fi
  xcrun simctl spawn "$udid" "$scratch/ios-fixture" "$scratch/server.p12" "$expect_client" >"$scratch/ios.log" 2>&1 &
  pid="$!"
  for ((i=0; i<32; ++i)); do
    grep -q '^READY ' "$scratch/ios.log" && break
    kill -0 "$pid" 2>/dev/null || break
    sleep .25
  done
  if ! read -r ready port server_pin < "$scratch/ios.log" || [[ "$ready" != READY ]]; then
    cat "$scratch/ios.log" >&2
    exit 1
  fi
  if [[ "$case" == wrong-server-pin ]]; then server_pin="$wrong_pin"; fi
  jvm=0
  java "$fixture_dir/JvmTlsFixture.java" "$scratch/client.p12" "$server_pin" "$port" >"$scratch/jvm.log" 2>&1 || jvm=$?
  ios=0
  wait "$pid" || ios=$?
  pid=""
  case "$case" in
    good) [[ "$jvm" -eq 0 && "$ios" -eq 0 ]] && grep -q '^PASS ' "$scratch/ios.log" && grep -q '^TLSv1.3:' "$scratch/jvm.log" ;;
    wrong-client-pin) [[ "$jvm" -ne 0 && "$ios" -ne 0 ]] && grep -q '^REJECT client pin' "$scratch/ios.log" ;;
    wrong-server-pin) [[ "$jvm" -ne 0 && "$ios" -ne 0 ]] && grep -q 'Wrong server identity' "$scratch/jvm.log" ;;
  esac || { cat "$scratch/ios.log" "$scratch/jvm.log" >&2; exit 1; }
  echo "$case: PASS"
done
