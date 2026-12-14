#!/usr/bin/env bash
# Cross-build the local Windows x64 JNI test package on Linux, without installing a compiler.
set -euo pipefail
if [[ $# != 2 || -e "$2" || -L "$2" || "$(uname -s)" != Linux ]]; then
  echo "Use on Linux: $0 <official mbedtls archive> <new-output-directory>" >&2
  exit 2
fi
: "${WINDOWS_CC:?Set WINDOWS_CC to the x86_64 MinGW compiler executable}"
: "${WINDOWS_JNI_INCLUDE:?Set WINDOWS_JNI_INCLUDE to the Windows JDK include directory}"
[[ -f "$WINDOWS_JNI_INCLUDE/jni.h" && -f "$WINDOWS_JNI_INCLUDE/win32/jni_md.h" ]] ||
  { echo 'The Windows JDK JNI headers (including win32/jni_md.h) are required' >&2; exit 2; }
[[ "$("$WINDOWS_CC" -dumpmachine)" =~ ^x86_64-.*(windows|mingw) ]] ||
  { echo 'The compiler must target x86_64 Windows' >&2; exit 2; }

archive="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
dest="$(cd "$(dirname "$2")" && pwd)/$(basename "$2")"
scripts="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$scripts/../.." && pwd)"
source "$scripts/pake-archive.sh"
verify_pake_archive "$archive"

scratch="$(mktemp -d /tmp/kototoro-pake-win.XXXXXX)"
trap 'if [[ "$scratch" =~ ^/tmp/kototoro-pake-win\.[A-Za-z0-9]+$ ]]; then rm -rf -- "$scratch"; fi' EXIT
tar -xjf "$archive" -C "$scratch"
export LC_ALL=C SOURCE_DATE_EPOCH=0
cmake_bin="${CMAKE_BIN:-cmake}"
src="$scratch/mbedtls-$PAKE_MBEDTLS_VERSION"
stage="$scratch/package"
# The default MSVCRT printf checker on some MinGW distributions rejects C99 %zu/%zx.
# Select MinGW's ANSI stdio rather than disabling format checks.
cflags="-D__USE_MINGW_ANSI_STDIO=1 -ffile-prefix-map=$scratch=/kototoro-pake-build -ffile-prefix-map=$root=/kototoro-src"
"$cmake_bin" -S "$root/native-lan-pairing" -B "$scratch/out" \
  -DCMAKE_SYSTEM_NAME=Windows -DCMAKE_SYSTEM_PROCESSOR=x86_64 \
  -DCMAKE_C_COMPILER="$WINDOWS_CC" -DCMAKE_C_FLAGS="$cflags" \
  -DCMAKE_SHARED_LINKER_FLAGS="-static -Wl,--no-insert-timestamp" \
  -DCMAKE_BUILD_TYPE=Release -DKOTOTORO_LAN_BUILD_JNI=ON \
  -DKOTO_JNI_INCLUDE="$WINDOWS_JNI_INCLUDE" -DKOTO_JNI_PLATFORM_INCLUDE="$WINDOWS_JNI_INCLUDE/win32" \
  -DKOTOTORO_MBEDTLS_SOURCE_DIR="$src"
"$cmake_bin" --build "$scratch/out" --target kototoro_lan_pairing --parallel "${BUILD_JOBS:-4}"
mkdir -p "$stage/lib" "$stage/licenses"
dlls=("$scratch/out/"*kototoro_lan_pairing.dll)
[[ "${#dlls[@]}" == 1 && -f "${dlls[0]}" ]]
# System.loadLibrary on Windows expects an unprefixed name.
cp "${dlls[0]}" "$stage/lib/kototoro_lan_pairing.dll"
cp "$src/LICENSE" "$stage/licenses/MbedTLS-LICENSE.txt"
cp "$src/tf-psa-crypto/LICENSE" "$stage/licenses/TF-PSA-Crypto-LICENSE.txt"
{
  printf 'target=windows-x86_64\nmbedtls=%s\nmbedtls.archive.sha256=%s\n' "$PAKE_MBEDTLS_VERSION" "$PAKE_MBEDTLS_SHA256"
  "$cmake_bin" --version | sed -n '1p'
  "$WINDOWS_CC" --version | sed -n '1p'
  (cd "$WINDOWS_JNI_INCLUDE" && sha256sum jni.h win32/jni_md.h)
} > "$stage/BUILD-INFO.txt"
(cd "$stage" && find . -type f ! -name SHA256SUMS -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS)
mkdir -- "$dest"
cp -R "$stage/." "$dest/"
