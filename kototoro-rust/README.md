# Kototoro Rust (`kototoro-rust/`)

A lightweight, pure-Rust, manga-only native Android reader transformed from `Kototoro-app/Kototoro` (`v2.7.4`, commit `f0b4d546853d7f0c0471dfbef51e6ded76e05852`).

## Highlights
- **100% pure Rust Android runtime:** `android-activity` (`NativeActivity`, `android:hasCode="false"`) + `egui`/`eframe` (`glow` / OpenGL ES 3.0). Zero Kotlin/Java app code, zero DEX files.
- **Manga-only:** Removes video streaming, anime, movies, light novels, EPUB, OCR/ML translation, TVBox, CloudStream3, Nostr, and unrelated integrations.
- **Compact ARM64 APK:** `7.5 MB` signed debug APK (`arm64-v8a`, `minSdk 26`, `targetSdk 34`), tuned for Realme Narzo 50A (Android 13, 4 GB RAM / Mali-G52 MC2).
- **Zero known CVEs:** Verified with `cargo audit` (0 vulnerabilities across 449 crate dependencies).
- **Verified tests:** `20/20` unit tests passing via `cargo nextest`.

## Workspace Crates
| Crate | Responsibility |
| :--- | :--- |
| `crates/manga` | Manga-only domain models, `stable_id`, `natural_cmp`, image filters |
| `crates/settings` | Atomic JSON settings (AMOLED mode, reader defaults, cache/image caps) |
| `crates/cache` | Bounded LRU memory and disk caches |
| `crates/database` | Bundled SQLite schema aligned with Kototoro `core-db` manga tables |
| `crates/parser` | `ComicInfo.xml` (`quick-xml`) and HTML CSS selectors (`scraper`) |
| `crates/network` | Async HTTP client (`reqwest` + `rustls-tls`), retry & Cloudflare detection |
| `crates/image_engine` | Safe decoding (JPEG/PNG/WebP/GIF/BMP) + mobile downsampling |
| `crates/reader` | Pure reader state machine (Webtoon/Vertical/LTR/RTL/Double, prefetch) |
| `crates/downloads` | Persistent download queue + offline chapter storage |
| `crates/sources` | `MangaSource` trait, MangaDex public API v5, Local CBZ/folder source |
| `crates/ui` | AMOLED dark `egui` UI (Library, Discover, Details, Reader, Downloads, Settings) |
| `crates/app` | Tokio runtime + event-driven `eframe::App` coordinator |
| `crates/android` | `android_main` entry point (`libkototoro_rust.so`) |

## Build Locally
```bash
cd kototoro-rust
cargo nextest run --workspace --exclude kototoro-android
cargo audit
./build-apk.sh
```

Output: `kototoro-rust/dist/kototoro-rust-arm64-debug.apk`

## Install on Android (ADB)
```bash
adb install -r kototoro-rust/dist/kototoro-rust-arm64-debug.apk
```

## Documentation
See [`docs/rust-migration/`](../docs/rust-migration/) for:
- `PROJECT_AUDIT.md`
- `FEATURE_INVENTORY.md`
- `ARCHITECTURE_ANALYSIS.md`
- `DEPENDENCY_AUDIT.md`
- `RUST_MIGRATION_PLAN.md`
- `MIGRATION_CHECKLIST.md`

## License
Apache License 2.0 (matching upstream Kototoro).
