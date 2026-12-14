#!/usr/bin/env bash
# The C JNI bridge needs only these two headers; no Windows JDK executable is used on Linux.
set -euo pipefail
if [[ $# != 1 || -e "$1" || -L "$1" ]]; then
    echo "Use: $0 <new-JNI-include-directory>" >&2
    exit 2
fi
parent="$(cd "$(dirname "$1")" && pwd)"
dest="$parent/$(basename "$1")"
tmp="$(mktemp -d "$parent/.kototoro-jni-headers.XXXXXX")"
trap 'if [[ "$(basename "$tmp")" =~ ^\.kototoro-jni-headers\.[a-zA-Z0-9]+$ ]]; then rm -rf -- "$tmp"; fi' EXIT
mkdir "$tmp/win32"
url='https://raw.githubusercontent.com/openjdk/jdk/jdk-25%2B36/src/java.base'
download() {
    curl --proto '=https' --proto-redir '=https' --location --fail --silent --show-error \
      --retry 3 --connect-timeout 15 --max-time 60 "$1" -o "$2"
    printf '%s  %s\n' "$3" "$2" | sha256sum -c -
}
download "$url/share/native/include/jni.h" "$tmp/jni.h" 1e03bd83d1662ac00647f7a06c11d32333767ee537803ec1d153e89888414520
download "$url/windows/native/include/jni_md.h" "$tmp/win32/jni_md.h" c989b8c6f03c26c6f170836df8531379eb5cb3f5891f5d53f3bd17c1fdb28938
mkdir -- "$dest"
cp -R "$tmp/." "$dest/"
