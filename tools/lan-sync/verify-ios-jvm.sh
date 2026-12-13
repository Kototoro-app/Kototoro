#!/usr/bin/env bash
# One already booted test simulator, localhost only. No users' existing certificates or data.
set -euo pipefail
if [[ $# -lt 1 || $# -gt 2 || ! "$1" =~ ^[A-Fa-f0-9-]{36}$ ]]; then
  echo "Use: $0 <booted-simulator-uuid> [<directory-containing-KototoroShared.framework>]" >&2
  exit 2
fi
udid="$1"
fixture_dir="$(cd "$(dirname "$0")" && pwd)"
scratch="$(mktemp -d /tmp/kototoro-ios-lan-fixture.XXXXXX)"
pid=""
cleanup() {
  if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || true; fi
  rm -f "$scratch"/{ios-fixture,ios.log,jvm.log,server.p12,client.p12,expired.p12}
  rmdir "$scratch"
}
trap cleanup EXIT
swift_args=(-swift-version 5 -target arm64-apple-ios26.0-simulator -D LAN_TLS_LOOPBACK_TEST -parse-as-library)
server_mode="$scratch/server.p12"
src="$fixture_dir/../../iosApp/Kototoro"
if [[ $# -eq 2 ]]; then
  swift_args+=(-D LAN_GENERATED_IDENTITY_FIXTURE -F "$2" -framework KototoroShared
               -lsqlite3 -Xlinker -dead_strip "$src/IosLanPeerTrust.swift" "$src/IosLanDeviceIdentity.swift")
  server_mode=generate
fi
xcrun --sdk iphonesimulator swiftc "${swift_args[@]}" "$src/LanPeerTls.swift"   "$fixture_dir/IosLanTlsFixture.swift" -o "$scratch/ios-fixture"
for identity in server client; do
  keytool -genkeypair -alias peer -keyalg EC -groupname secp256r1 -dname "CN=Kototoro $identity fixture" \
    -validity 1 -storetype PKCS12 -keystore "$scratch/$identity.p12" -storepass testfixture
done
keytool -genkeypair -alias peer -keyalg EC -groupname secp256r1 -dname "CN=Kototoro expired fixture" \
  -startdate -2d -validity 1 -storetype PKCS12 -keystore "$scratch/expired.p12" -storepass testfixture
expired_pin="$(java "$fixture_dir/JvmTlsFixture.java" pin "$scratch/expired.p12")"
client_pin="$(java "$fixture_dir/JvmTlsFixture.java" pin "$scratch/client.p12")"
wrong_pin="$(printf '%064d' 0)"
for case in good wrong-client-pin wrong-server-pin expired-client-pin oversized-frame idle-timeout cancel; do
  expect_client="$client_pin"
  client_identity="$scratch/client.p12"
  if [[ "$case" == wrong-client-pin ]]; then expect_client="$wrong_pin"; fi
  if [[ "$case" == expired-client-pin ]]; then
    expect_client="$expired_pin"
    client_identity="$scratch/expired.p12"
  fi
  ios_args=("$server_mode" "$expect_client")
  if [[ "$case" == cancel ]]; then ios_args+=(cancel); fi
  xcrun simctl spawn "$udid" "$scratch/ios-fixture" "${ios_args[@]}" >"$scratch/ios.log" 2>&1 &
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
  jvm_args=("$client_identity" "$server_pin" "$port")
  if [[ "$case" == oversized-frame ]]; then jvm_args+=(oversized); fi
  if [[ "$case" == idle-timeout || "$case" == cancel ]]; then jvm_args+=(idle); fi
  java "$fixture_dir/JvmTlsFixture.java" "${jvm_args[@]}" >"$scratch/jvm.log" 2>&1 || jvm=$?
  ios=0
  wait "$pid" || ios=$?
  pid=""
  case "$case" in
    good) [[ "$jvm" -eq 0 && "$ios" -eq 0 ]] && grep -q '^PASS ' "$scratch/ios.log" && grep -q '^TLSv1.3:' "$scratch/jvm.log" ;;
    wrong-client-pin|expired-client-pin) [[ "$jvm" -ne 0 && "$ios" -ne 0 ]] && grep -q '^FAIL ' "$scratch/ios.log" && grep -Ei -q 'certificate_unknown|bad_certificate' "$scratch/jvm.log" ;;
    wrong-server-pin) [[ "$jvm" -ne 0 && "$ios" -ne 0 ]] && grep -q 'Wrong server identity' "$scratch/jvm.log" ;;
    oversized-frame) [[ "$jvm" -eq 0 && "$ios" -ne 0 ]] && grep -q 'oversized frame rejected' "$scratch/jvm.log" && grep -q 'invalidFrame' "$scratch/ios.log" ;;
    idle-timeout) [[ "$jvm" -eq 0 && "$ios" -ne 0 ]] && grep -q 'idle socket closed' "$scratch/jvm.log" && grep -q '^FAIL timedOut' "$scratch/ios.log" ;;
    cancel) [[ "$jvm" -eq 0 && "$ios" -ne 0 ]] && grep -q 'idle socket closed' "$scratch/jvm.log" && grep -q '^FAIL closed' "$scratch/ios.log" ;;
  esac || { cat "$scratch/ios.log" "$scratch/jvm.log" >&2; exit 1; }
  echo "$case: PASS"
done
