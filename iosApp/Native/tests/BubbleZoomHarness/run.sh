#!/usr/bin/env bash
set -euo pipefail
[[ $# == 1 ]] || { echo "Usage: $0 <booted iPhone Simulator UUID>" >&2; exit 2; }
device=$1
xcrun simctl list devices booted | grep -F "$device" >/dev/null || {
    echo 'Please choose an already-booted iPhone simulator; this script never creates/erases devices.' >&2
    exit 2
}
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../../../.." && pwd)
work=$(mktemp -d "${TMPDIR:-/tmp}/kototoro-bubble-qa.XXXXXX")
mkdir -p "$work"/{iosApp/Native/include,app/src/main/cpp/smartzoom}
cp -R "$here"/{BubbleQA.xcodeproj,BubbleQA,UITests} "$work/"
# Copy actual production files, never substitutes. No KMP build or third-party model runtime.
cp "$root/iosApp/Kototoro/ReaderBubbleZoom.swift" "$work/BubbleQA/"
cp "$root/iosApp/Native/KototoroSmartZoom.cpp" "$work/iosApp/Native/"
cp "$root/iosApp/Native/include/KototoroSmartZoom.h" "$work/iosApp/Native/include/"
cp "$root/app/src/main/cpp/smartzoom/"smart_zoom.{cpp,h} "$work/app/src/main/cpp/smartzoom/"
cp "$root/app/src/pure/assets/models/smart_zoom.weights" "$work/BubbleQA/"
echo "Isolated harness build / test artifacts: $work"
# Retain diagnostic artifacts here even after failure. Only the dedicated QA app has data modified.
result=0
xcodebuild -project "$work/BubbleQA.xcodeproj" -scheme BubbleQA -sdk iphonesimulator \
    -destination "platform=iOS Simulator,id=$device" -derivedDataPath "$work/derived" \
    -parallel-testing-enabled NO -collect-test-diagnostics never -test-timeouts-enabled YES \
    -default-test-execution-time-allowance 120 ONLY_ACTIVE_ARCH=YES test \
    | tee "$work/test.log" || result=$?
if [[ "$result" == 0 ]]; then
    container=$(xcrun simctl get_app_container "$device" org.skepsun.bubblezoomqa.isolated data)
    cp "$container/Documents"/bubble-{narrow,wide}-*.png "$work/"
fi
exit "$result"
