# Kototoro Rust `v0.2.1-rust` Release Notes

UI fidelity, navigation, multi-language foundation, and architecture optimization update for **Kototoro Rust** — a lightweight, pure-Rust primary engine native Android manga reader modeled faithfully after [`Kototoro-app/Kototoro`](https://github.com/Kototoro-app/Kototoro) (`v2.7.4`, commit `f0b4d546853d7f0c0471dfbef51e6ded76e05852`).

## Verified Build
- **Package:** `org.skepsun.kototoro.rust` (`versionCode=3`, `versionName=0.2.1-rust`, `minSdk=26`, `targetSdk=34`, `arm64-v8a`)
- **GitHub Actions Run:** [`50727184851`](https://github.com/shadowguarda/Kototoro/actions/runs/50727184851) (commit `89617a5`, `rust-rewrite`) — **SUCCESS**
- **Artifact:** `kototoro-rust-arm64-debug-apk` (`id: 17406524810`, 4.71 MB zipped → **8.8 MB** signed `arm64-v8a` APK)

## What's New in `v0.2.1-rust`
### Original Kototoro UI Fidelity
- **Exact Upstream Color Palettes:** Restored verbatim values from `colors_kotatsu.xml` (Light: primary `#0059C8`, background `#FEFBFF`, surface `#FBF8FD`), `values-night/colors_kotatsu.xml` (Dark: primary `#ABC7FF`, background `#1A1B1F`, surface `#121316`), and `AmoledSurfaceColors` (`#000000` / `#121212` / `#1A1A1A` / `#222222` / `#2A2A2A`).
- **Original 5-Tab Bottom Navigation:** Restored **`Home` · `History` · `Favorites` · `Explore` · `Feed`** (matching `NavItem.kt`'s `defaultMainNavItems`) with a custom vector `Icon::Feed`. Secondary utility pages (Downloads, Bookmarks, Statistics, Settings, Backup/Cache) live behind the top-bar Settings button on Home and Feed.
- **Exact Spacing & Touch Targets:** `16dp` screen padding (`screen_padding`), `12dp` poster cover radius (`ContentCoverCornerRadius`), `8dp` column / `16dp` row poster grid gaps (`posterGridRowSpacing(false)`), `44dp` top-bar buttons, and `48dp` reader Back/Options buttons (`ReaderChrome.kt`).
- **Documented Spec:** Added `docs/rust-migration/ORIGINAL_UI_SPEC.md`.

### Multi-Language Foundation
- Added lightweight static i18n module (`crates/ui/src/i18n.rs`), `ui_language` preference, and an **App Language** selector in Appearance (`en`, `hi`, `es`, `fr`, `pt-br`, `ru`, `ja`, `zh`; Latin fallback keeps APK size compact until CJK/Devanagari fonts are bundled).

### Architecture & Benchmarks (`f326b7f` on `rust-rewrite`)
- Added `docs/rust-migration/TECHNOLOGY_SELECTION_ADR.md` (Rust primary engine, thin zero-logic Kotlin platform shims prepared under `kototoro-rust/android-kotlin/`, XML reused directly, no JS/WebView or unnecessary C/C++).
- Added `docs/rust-migration/BENCHMARKS.md` and `bench_core.rs` with measured host Linux x86_64 `--release` baselines (10k `natural_cmp` sort: `10.23 ms`, 1k SQLite inserts: `82.50 ms`, filtered query: `0.648 ms`, LRU cache 5k+3k: `19.79 ms`, worst-case 4.4 MB noise PNG decode+downsample: `259.96 ms`).

## Verification
- `cargo fmt --all -- --check`: **Passed**
- `cargo clippy --workspace --all-targets -- -D warnings`: **Passed**
- `cargo nextest run --workspace --exclude kototoro-android`: **22/22 passed** (`0.578s`)
- `cargo audit`: **0 vulnerabilities** across 449 dependencies (4 unmaintained informational warnings with no fixed upgrade: `chrono`, `fxhash`, `paste`, `ttf-parser`)
- `apksigner verify`: **APK Signature Scheme v2 + v3 verified**

## Installation
```bash
adb install -r kototoro-rust-arm64-debug.apk
```
Upgrades cleanly over `v0.2.0-rust` (`versionCode` increased `2` → `3`, same debug keystore and package `org.skepsun.kototoro.rust`).

## Known Limitations
- Signed with a **debug keystore** until a release keystore is configured in GitHub Secrets.
- Not yet tested on a physical Realme Narzo 50A (Android 13) in this remote build VM — run `adb logcat -s KototoroRust` if debugging any on-device issue.
- Thin Kotlin shims (`DownloadForegroundService.kt`, `KototoroPlatformBridge.kt`) are prepared in-repo for future Gradle-packaged builds; this APK uses `android:hasCode="false"` (`NativeActivity`).
