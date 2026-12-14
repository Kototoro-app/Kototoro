#!/usr/bin/env bash
# Build local JNI test packages; no downloader, publishing, signing, or implicit opt-in.
set -euo pipefail
if [[ $# != 3 || ( "$1" != android && "$1" != linux ) || -e "$3" || -L "$3" ]]; then
  echo "Use: $0 <android|linux> <official mbedtls archive> <new-output-directory>" >&2
  exit 2
fi
platform="$1"
[[ "$(uname -s)" == Linux ]] || { echo "Run this ELF builder on Linux" >&2; exit 2; }
archive="$(cd "$(dirname "$2")" && pwd)/$(basename "$2")"
dest="$(cd "$(dirname "$3")" && pwd)/$(basename "$3")"
scripts="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$scripts/../.." && pwd)"
source "$scripts/pake-archive.sh"
verify_pake_archive "$archive"

cmake_bin="${CMAKE_BIN:-cmake}"
if [[ "$platform" == android ]]; then
  : "${ANDROID_NDK_HOME:?Point ANDROID_NDK_HOME at Android NDK r28c}"
  grep -Eq '^[[:space:]]*Pkg.Revision[[:space:]]*=[[:space:]]*28\.2\.13676358[[:space:]]*$' "$ANDROID_NDK_HOME/source.properties" ||
    { echo "Expected Android NDK r28c (28.2.13676358)" >&2; exit 2; }
else
  : "${JAVA_HOME:?Point JAVA_HOME at a local JDK}"
fi

scratch="$(mktemp -d /tmp/kototoro-pake-elf.XXXXXX)"
trap 'if [[ "$scratch" =~ ^/tmp/kototoro-pake-elf\.[A-Za-z0-9]+$ ]]; then rm -rf -- "$scratch"; fi' EXIT
tar -xjf "$archive" -C "$scratch"
stage="$scratch/package"
mkdir "$stage"
src="$scratch/mbedtls-$PAKE_MBEDTLS_VERSION"
export LC_ALL=C SOURCE_DATE_EPOCH=0
# Make compiler-embedded path strings independent of either checkout or build location.
cflags="-ffile-prefix-map=$scratch=/kototoro-pake-build -ffile-prefix-map=$root=/kototoro-src"
name=libkototoro_lan_pairing.so
build() {
  local target="$1" target_dir="$2"
  shift 2
  local out="$scratch/out-$target"
  "$cmake_bin" -S "$root/native-lan-pairing" -B "$out" \
    -DCMAKE_BUILD_TYPE=Release -DCMAKE_C_FLAGS="$cflags" \
    -DKOTOTORO_MBEDTLS_SOURCE_DIR="$src" -DKOTOTORO_LAN_BUILD_JNI=ON "$@"
  "$cmake_bin" --build "$out" --target kototoro_lan_pairing --parallel "${BUILD_JOBS:-4}"
  mkdir -p "$stage/$target_dir"
  cp "$out/$name" "$stage/$target_dir/"
}

if [[ "$platform" == android ]]; then
  for abi in arm64-v8a armeabi-v7a x86_64 x86; do
    build "$abi" "jniLibs/$abi" \
      -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
      -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-26 \
      -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON
  done
  license_dir="$stage/assets/kototoro-lan-pairing"
else
  build linux "lib"
  license_dir="$stage/licenses"
fi
mkdir -p "$license_dir"
cp "$src/LICENSE" "$license_dir/MbedTLS-LICENSE.txt"
cp "$src/tf-psa-crypto/LICENSE" "$license_dir/TF-PSA-Crypto-LICENSE.txt"
{
  printf 'target=%s\nmbedtls=%s\nmbedtls.archive.sha256=%s\n' "$platform" "$PAKE_MBEDTLS_VERSION" "$PAKE_MBEDTLS_SHA256"
  "$cmake_bin" --version | sed -n '1p'
  if [[ "$platform" == android ]]; then
    printf 'ndk=28.2.13676358\nandroid.api=26\n'
  else
    uname -m
    "${CC:-cc}" --version | sed -n '1p'
  fi
} > "$stage/BUILD-INFO.txt"
(
  cd "$stage"
  find . -type f ! -name SHA256SUMS -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS
)
# Reserve the requested path only after all binaries have built. Never overwrite.
mkdir -- "$dest"
cp -R "$stage/." "$dest/"
