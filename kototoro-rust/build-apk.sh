#!/usr/bin/env bash
set -euo pipefail

# Packages the pure-Rust Kototoro ARM64 library + real launcher icons/resources
# into a genuine signed debug APK using only official Android SDK build-tools
# (aapt2, zipalign, apksigner) and NDK r28c.
# Zero Kotlin or Java source files required (android:hasCode="false").

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
ANDROID_HOME="${ANDROID_HOME:-/opt/android-sdk}"
ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-/opt/android-sdk/ndk/28.2.13676358}"
BUILD_TOOLS_DIR="${ANDROID_HOME}/build-tools/34.0.0"
PLATFORM_JAR="${ANDROID_HOME}/platforms/android-34/android.jar"
OUT_DIR="${ROOT_DIR}/dist"
STAGE_DIR="${OUT_DIR}/apk_stage"
RES_DIR="${ROOT_DIR}/android/res"
COMPILED_RES="${OUT_DIR}/compiled_res.zip"
SO_PATH="${ROOT_DIR}/target/aarch64-linux-android/release/libkototoro_rust.so"
KEYSTORE="${OUT_DIR}/debug.keystore"
APK_UNALIGNED="${OUT_DIR}/kototoro-rust-arm64-unaligned.apk"
APK_ALIGNED="${OUT_DIR}/kototoro-rust-arm64-aligned.apk"
APK_FINAL="${OUT_DIR}/kototoro-rust-arm64-debug.apk"

echo "=== 1. Compiling pure-Rust ARM64 library ==="
ANDROID_NDK_HOME="${ANDROID_NDK_HOME}" \
  cargo ndk -t arm64-v8a build --release -p kototoro-android

if [[ ! -f "${SO_PATH}" ]]; then
  echo "ERROR: expected ${SO_PATH} not found" >&2
  exit 1
fi

echo "=== 2. Compiling Android resources (launcher icons & theme) ==="
rm -rf "${STAGE_DIR}" "${COMPILED_RES}" "${APK_UNALIGNED}" "${APK_ALIGNED}" "${APK_FINAL}"
mkdir -p "${STAGE_DIR}/lib/arm64-v8a" "${OUT_DIR}"
cp "${SO_PATH}" "${STAGE_DIR}/lib/arm64-v8a/libkototoro_rust.so"

"${BUILD_TOOLS_DIR}/aapt2" compile \
  --dir "${RES_DIR}" \
  -o "${COMPILED_RES}"

echo "=== 3. Linking AndroidManifest.xml + resources with aapt2 ==="
"${BUILD_TOOLS_DIR}/aapt2" link \
  --manifest "${ROOT_DIR}/android/AndroidManifest.xml" \
  -I "${PLATFORM_JAR}" \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  -o "${APK_UNALIGNED}" \
  "${COMPILED_RES}"

echo "=== 4. Adding arm64-v8a native library into APK ==="
(cd "${STAGE_DIR}" && zip -r -0 "${APK_UNALIGNED}" lib/arm64-v8a/libkototoro_rust.so)

echo "=== 5. Aligning APK ==="
"${BUILD_TOOLS_DIR}/zipalign" -p -f 4 "${APK_UNALIGNED}" "${APK_ALIGNED}"

echo "=== 6. Signing APK ==="
if [[ ! -f "${KEYSTORE}" ]]; then
  keytool -genkeypair -v \
    -keystore "${KEYSTORE}" \
    -storepass android \
    -alias androiddebugkey \
    -keypass android \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=Kototoro Rust Debug,O=Kototoro,C=US" >/dev/null 2>&1
fi

"${BUILD_TOOLS_DIR}/apksigner" sign \
  --ks "${KEYSTORE}" \
  --ks-pass pass:android \
  --key-pass pass:android \
  --ks-key-alias androiddebugkey \
  --out "${APK_FINAL}" \
  "${APK_ALIGNED}"

"${BUILD_TOOLS_DIR}/apksigner" verify --verbose "${APK_FINAL}"
ls -lh "${APK_FINAL}"
echo "=== DONE: ${APK_FINAL} ==="
