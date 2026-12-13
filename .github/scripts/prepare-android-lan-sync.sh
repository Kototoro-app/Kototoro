#!/usr/bin/env bash
set -euo pipefail
: "${ANDROID_HOME:?Android SDK required}"
: "${RUNNER_TEMP:?CI scratch directory required}"
: "${GITHUB_ENV:?GitHub Actions env file required}"
sdkmanager="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
ndk="$ANDROID_HOME/ndk/28.2.13676358"
cmake="$ANDROID_HOME/cmake/3.22.1/bin/cmake"
if [[ ! -f "$ndk/source.properties" || ! -x "$cmake" ]]; then
  "$sdkmanager" --install 'ndk;28.2.13676358' 'cmake;3.22.1'
fi
work="$(mktemp -d "$RUNNER_TEMP/kototoro-lan-android.XXXXXX")"
bash tools/lan-sync/fetch-pake-archive.sh "$work/mbedtls.tar.bz2"
ANDROID_NDK_HOME="$ndk" CMAKE_BIN="$cmake" bash tools/lan-sync/build-elf-pake.sh android \
  "$work/mbedtls.tar.bz2" "$work/artifact"
{
  printf 'ORG_GRADLE_PROJECT_kototoroLanSyncRelease=true\n'
  printf 'ORG_GRADLE_PROJECT_kototoroLanPairingNativeArtifact=%s\n' "$work/artifact"
} >> "$GITHUB_ENV"
