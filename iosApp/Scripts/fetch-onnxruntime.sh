#!/usr/bin/env bash
# Puts Microsoft's ONNX Runtime for iOS where the local package Packages/OnnxRuntime expects it. Run it once before
# opening or building the Xcode project; later runs return at once. The files come from the official NuGet package,
# whose SHA-512 is the one nuget.org lists. The version is the one Android uses (gradle/libs.versions.toml).
set -euo pipefail

version=1.24.3
sha512=6eb8cc89cf4a516dd79c69479437dcd8ce9132a508dd8933a7aa6e823f8b7a274dd3c1b258fa97506812c9193851d27ab44332f7e8b40251ea57034d91d0b29c

package="$(cd "$(dirname "$0")/../Packages/OnnxRuntime" && pwd)"
framework="$package/onnxruntime.xcframework"
marker="$package/.onnxruntime-version"
if [[ -d "$framework" && "$(cat "$marker" 2>/dev/null)" == "$sha512" ]]; then exit 0; fi

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
echo "Downloading ONNX Runtime $version (125 MB)…"
# A dropped transfer (curl exit 92 on HTTP/2) is not retried without --retry-all-errors.
curl --fail --location --silent --show-error --retry 3 --retry-all-errors --output "$work/package.zip" \
    "https://api.nuget.org/v3-flatcontainer/microsoft.ml.onnxruntime/$version/microsoft.ml.onnxruntime.$version.nupkg"
actual="$(shasum -a 512 "$work/package.zip" | cut -d ' ' -f 1)"
if [[ "$actual" != "$sha512" ]]; then
    echo "The ONNX Runtime package does not match its checksum: $actual" >&2
    exit 1
fi
unzip -q "$work/package.zip" runtimes/ios/native/onnxruntime.xcframework.zip LICENSE ThirdPartyNotices.txt -d "$work/package"
unzip -q "$work/package/runtimes/ios/native/onnxruntime.xcframework.zip" -d "$work/framework"
source="$(find "$work/framework" -type d -name onnxruntime.xcframework -not -path '*/__MACOSX/*' | head -n 1)"
if [[ -z "$source" ]]; then
    echo "The ONNX Runtime package has no iOS framework." >&2
    exit 1
fi
rm -rf "$framework" "$marker"
mv "$source" "$framework"
mv "$work/package/LICENSE" "$work/package/ThirdPartyNotices.txt" "$package/"
echo "$sha512" > "$marker"
