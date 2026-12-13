#!/usr/bin/env bash
# Native desktop JNI artifact for the architecture of the macOS packaging host.
set -euo pipefail
if [[ $# != 2 || -e "$2" || -L "$2" || "$(uname -s)" != Darwin ]]; then
  echo "Use on macOS: $0 <official mbedtls archive> <new-output-directory>" >&2
  exit 2
fi
: "${JAVA_HOME:?Point JAVA_HOME at a local JDK}"
test -f "$JAVA_HOME/include/darwin/jni_md.h"
arch="$(uname -m)"
case "$arch" in arm64|x86_64) ;; *) echo "Unsupported desktop architecture" >&2; exit 2 ;; esac
archive="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
dest="$(cd "$(dirname "$2")" && pwd)/$(basename "$2")"
scripts="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$scripts/../.." && pwd)"
source "$scripts/pake-archive.sh"
verify_pake_archive "$archive"
scratch="$(mktemp -d /tmp/kototoro-pake-macos.XXXXXX)"
trap 'if [[ "$scratch" =~ ^/tmp/kototoro-pake-macos\.[A-Za-z0-9]+$ ]]; then rm -rf -- "$scratch"; fi' EXIT
tar -xjf "$archive" -C "$scratch"
src="$scratch/mbedtls-$PAKE_MBEDTLS_VERSION"
stage="$scratch/package"
export LC_ALL=C SOURCE_DATE_EPOCH=0
cmake -S "$root/native-lan-pairing" -B "$scratch/out" -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_OSX_ARCHITECTURES="$arch" -DCMAKE_OSX_DEPLOYMENT_TARGET=13.0 \
  -DCMAKE_C_FLAGS="-ffile-prefix-map=$scratch=/kototoro-pake-build -ffile-prefix-map=$root=/kototoro-src" \
  -DKOTOTORO_MBEDTLS_SOURCE_DIR="$src" -DKOTOTORO_LAN_BUILD_JNI=ON
cmake --build "$scratch/out" --target kototoro_lan_pairing --parallel "${BUILD_JOBS:-4}"
mkdir -p "$stage/lib" "$stage/licenses"
cp "$scratch/out/libkototoro_lan_pairing.dylib" "$stage/lib/"
test "$(xcrun lipo -archs "$stage/lib/libkototoro_lan_pairing.dylib")" = "$arch"
cp "$src/LICENSE" "$stage/licenses/MbedTLS-LICENSE.txt"
cp "$src/tf-psa-crypto/LICENSE" "$stage/licenses/TF-PSA-Crypto-LICENSE.txt"
{
  printf 'target=macos-%s\nmbedtls=%s\nmbedtls.archive.sha256=%s\n' "$arch" "$PAKE_MBEDTLS_VERSION" "$PAKE_MBEDTLS_SHA256"
  cmake --version | sed -n '1p'
} > "$stage/BUILD-INFO.txt"
(cd "$stage" && shasum -a 256 ./BUILD-INFO.txt ./lib/* ./licenses/* > SHA256SUMS)
mkdir -- "$dest"
cp -R "$stage/." "$dest/"
