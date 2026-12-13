#!/usr/bin/env bash
# Fetch only the pinned upstream source used by the local builders.
set -euo pipefail
if [[ $# != 1 || -e "$1" || -L "$1" ]]; then
  echo "Use: $0 <new-output-archive>" >&2
  exit 2
fi
source "$(dirname "$0")/pake-archive.sh"
parent="$(cd "$(dirname "$1")" && pwd)"
dest="$parent/$(basename "$1")"
file="mbedtls-$PAKE_MBEDTLS_VERSION.tar.bz2"
url="https://github.com/Mbed-TLS/mbedtls/releases/download/mbedtls-$PAKE_MBEDTLS_VERSION/$file"
tmp="$(mktemp "$parent/.kototoro-mbedtls.XXXXXX")"
trap 'rm -f -- "$tmp"' EXIT
curl --proto '=https' --proto-redir '=https' --fail --silent --show-error --location --retry 3 \
  --connect-timeout 20 --max-time 240 "$url" --output "$tmp"
verify_pake_archive "$tmp"
# Atomic placement without overwriting another download.
ln -- "$tmp" "$dest"
