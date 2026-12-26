#!/usr/bin/env bash
# Builds the llama.cpp libraries in jniLibs/ again: update.sh <empty work directory>
# Needs ANDROID_HOME with NDK 28.2.13676358 and CMake 3.22.1. Change COMMIT here and in README.md for another version.
set -euo pipefail

COMMIT=f5e6915c28f10330885fcb9243a93ae98d3115ab
VARIANTS="android_armv8.0_1 android_armv8.2_1 android_armv8.2_2 android_armv8.6_1"
HERE=$(cd "$(dirname "$0")" && pwd)
WORK=${1:?usage: update.sh <empty work directory>}
NDK="$ANDROID_HOME/ndk/28.2.13676358"
CMAKE="$ANDROID_HOME/cmake/3.22.1/bin"

mkdir -p "$WORK"
git init -q "$WORK/src"
git -C "$WORK/src" fetch -q --depth 1 https://github.com/ggml-org/llama.cpp.git "$COMMIT"
git -C "$WORK/src" checkout -q FETCH_HEAD

"$CMAKE/cmake" -S "$WORK/src" -B "$WORK/build" -G Ninja \
    -DCMAKE_MAKE_PROGRAM="$CMAKE/ninja" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_shared \
    -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=ON \
    -DGGML_BACKEND_DL=ON -DGGML_CPU_ALL_VARIANTS=ON -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_LLAMAFILE=OFF \
    -DLLAMA_BUILD_COMMON=OFF -DLLAMA_BUILD_TOOLS=OFF -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_TESTS=OFF \
    -DLLAMA_BUILD_SERVER=OFF -DLLAMA_BUILD_APP=OFF -DLLAMA_OPENSSL=OFF -DLLAMA_USE_PREBUILT_UI=OFF \
    -DCMAKE_C_FLAGS="-ffunction-sections -fdata-sections" \
    -DCMAKE_CXX_FLAGS="-ffunction-sections -fdata-sections -fvisibility-inlines-hidden" \
    -DCMAKE_SHARED_LINKER_FLAGS="-Wl,--gc-sections -Wl,-z,max-page-size=16384"
"$CMAKE/ninja" -C "$WORK/build"

STRIP=$(echo "$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip)
OUT="$HERE/jniLibs/arm64-v8a"
rm -f "$OUT"/*.so
for name in llama ggml ggml-base $(printf 'ggml-cpu-%s ' $VARIANTS); do
    "$STRIP" --strip-unneeded "$WORK/build/bin/lib$name.so" -o "$OUT/lib$name.so"
done
cp "$WORK/src/include/llama.h" "$HERE/include/"
for name in ggml ggml-cpu ggml-backend ggml-alloc ggml-opt gguf; do
    cp "$WORK/src/ggml/include/$name.h" "$HERE/include/"
done
cp "$WORK/src/LICENSE" "$HERE/LICENSE"
