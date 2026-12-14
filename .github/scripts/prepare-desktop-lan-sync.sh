#!/usr/bin/env bash
set -euo pipefail
: "${RUNNER_TEMP:?CI scratch directory required}"
: "${GITHUB_ENV:?GitHub Actions env file required}"
if [[ $# != 1 ]]; then
    echo "Use: $0 <linux|macos>" >&2
    exit 2
fi
scratch="$(mktemp -d "$RUNNER_TEMP/kototoro-desktop-lan.XXXXXX")"
bash tools/lan-sync/fetch-pake-archive.sh "$scratch/mbedtls.tar.bz2"
case "$1" in
  linux) bash tools/lan-sync/build-elf-pake.sh linux "$scratch/mbedtls.tar.bz2" "$scratch/artifact" ;;
  macos) bash tools/lan-sync/build-macos-pake.sh "$scratch/mbedtls.tar.bz2" "$scratch/artifact" ;;
  *) exit 2 ;;
esac
printf 'ORG_GRADLE_PROJECT_desktopLanPairingArtifact=%s\n' "$scratch/artifact" >> "$GITHUB_ENV"
