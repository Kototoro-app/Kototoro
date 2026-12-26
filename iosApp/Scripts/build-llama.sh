#!/usr/bin/env bash
# Builds llama.cpp (MIT), which runs the PLaMo translation models, into the local package Packages/LlamaCpp: the
# commit that Android's app/src/main/cpp/llama uses, made by llama.cpp's own build-xcframework.sh for iPhone and the
# simulator. Its releases only carry an iPhone build, and the framework is not part of the repository, so run this
# once before building the app; later runs return at once. Needs CMake (brew install cmake); takes some minutes.
# Change COMMIT here, in app/src/main/cpp/llama/README.md and update.sh together.
set -euo pipefail

COMMIT=f5e6915c28f10330885fcb9243a93ae98d3115ab

package="$(cd "$(dirname "$0")/../Packages/LlamaCpp" && pwd)"
framework="$package/llama.xcframework"
marker="$package/.llama-commit"
if [[ -d "$framework" && "$(cat "$marker" 2>/dev/null)" == "$COMMIT" ]]; then exit 0; fi
if ! command -v cmake > /dev/null; then
    echo "Building llama.cpp needs CMake: brew install cmake" >&2
    exit 1
fi

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
echo "Building llama.cpp $COMMIT for iOS…"
git init -q "$work/src"
git -C "$work/src" fetch -q --depth 1 https://github.com/ggml-org/llama.cpp.git "$COMMIT"
git -C "$work/src" checkout -q FETCH_HEAD
# The script builds Metal in as well; the app runs the models on the CPU only, as Android does.
(cd "$work/src" && ./build-xcframework.sh ios-sim ios-device)
rm -rf "$framework" "$marker"
mv "$work/src/build-apple/llama.xcframework" "$framework"
cp "$work/src/LICENSE" "$package/LICENSE"
echo "$COMMIT" > "$marker"
