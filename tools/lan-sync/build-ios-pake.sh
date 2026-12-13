#!/usr/bin/env bash
# Assemble the optional native PAKE library for both Apple mobile targets from a pinned archive.
set -euo pipefail
if [[ $# != 2 || -e "$2" ]]; then
  echo "Use: $0 <official mbedtls-3.6.8.tar.bz2> <new-output.xcframework>" >&2
  exit 2
fi
archive="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
dest="$(cd "$(dirname "$2")" && pwd)/$(basename "$2")"
[[ "$dest" == *.xcframework ]] || { echo 'Output must end in .xcframework' >&2; exit 2; }
expected=bc54b818e87f49c0b3281dd85d24adaede0e63b4e822e3fbd49c005a38b9595b
actual="$(shasum -a 256 "$archive" | awk '{print $1}')"
[[ "$actual" == "$expected" ]] || { echo 'Mbed TLS archive checksum mismatch' >&2; exit 1; }

root="$(cd "$(dirname "$0")/../.." && pwd)"
scratch="$(mktemp -d /tmp/kototoro-pake-ios.XXXXXX)"
cleanup() {
  if [[ "$scratch" =~ ^/tmp/kototoro-pake-ios\.[A-Za-z0-9]+$ ]]; then rm -rf -- "$scratch"; fi
}
trap cleanup EXIT
tar -xjf "$archive" -C "$scratch"
mkdir "$scratch/include"
cp "$root/native-lan-pairing/kototoro_lan_pake.h" "$scratch/include/"
cp "$root/native-lan-pairing/module.modulemap" "$scratch/include/"
for sdk in iphoneos iphonesimulator; do
  cmake -S "$root/native-lan-pairing" -B "$scratch/$sdk" \
    -DKOTOTORO_MBEDTLS_SOURCE_DIR="$scratch/mbedtls-3.6.8" \
    -DCMAKE_SYSTEM_NAME=iOS -DCMAKE_OSX_SYSROOT="$sdk" -DCMAKE_OSX_ARCHITECTURES=arm64 \
    -DCMAKE_OSX_DEPLOYMENT_TARGET=26.0 -DCMAKE_BUILD_TYPE=Release
  cmake --build "$scratch/$sdk" --parallel 6
  mbed="$scratch/$sdk/mbedtls/library"
  xcrun libtool -static -o "$scratch/$sdk/libKototoroLanPakeNative.a" \
    "$scratch/$sdk/libkototoro_lan_pake.a" "$mbed/libmbedtls.a" "$mbed/libmbedx509.a" "$mbed/libmbedcrypto.a"
done
xcodebuild -create-xcframework \
  -library "$scratch/iphoneos/libKototoroLanPakeNative.a" -headers "$scratch/include" \
  -library "$scratch/iphonesimulator/libKototoroLanPakeNative.a" -headers "$scratch/include" \
  -output "$scratch/KototoroLanPakeNative.xcframework"
/usr/bin/ditto "$scratch/KototoroLanPakeNative.xcframework" "$dest"
# Preserve upstream licensing alongside the local artifact. It is not linked into the app by this script.
cp "$scratch/mbedtls-3.6.8/LICENSE" "$dest/MbedTLS-LICENSE.txt"
