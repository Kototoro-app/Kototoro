# MIGRATION_REPORT.md — Kototoro Rust Transformation Report

## Summary
Transformed `Kototoro-app/Kototoro` (`v2.7.4`, commit `f0b4d546853d7f0c0471dfbef51e6ded76e05852`, Apache-2.0) into **Kototoro Rust (`v0.1.0-rust-alpha`)** on the `rust-rewrite` branch of the backup fork [`shadowguarda/Kototoro`](https://github.com/shadowguarda/Kototoro). Upstream `Kototoro-app/Kototoro` and fork branch `devel` remain untouched.

## What Was Built
A **100% pure-Rust native Android manga reader** (`android:hasCode="false"`, zero Kotlin/Java application code, zero DEX files) organized as a 13-crate acyclic Cargo workspace inside `kototoro-rust/`:

- **Domain & Storage:** `kototoro-manga`, `kototoro-database` (`rusqlite 0.44` bundled SQLite matching Kototoro manga tables), `kototoro-settings`, `kototoro-cache` (`lru 0.18` byte-budgeted memory & disk LRU caches)
- **Networking, Parsing & Sources:** `kototoro-network` (`reqwest` + `rustls-tls`), `kototoro-parser` (`quick-xml 0.41` `ComicInfo.xml` + `scraper 0.22`), `kototoro-sources` (real **MangaDex API v5** client + **Local CBZ/ZIP/folder** source with `zip 9.10` and `NaturalOrder` sorting)
- **Media, Reader & Offline:** `kototoro-image-engine` (JPEG/PNG/WebP/GIF/BMP decoding with mobile downsampling), `kototoro-reader` (Webtoon, Vertical, LTR, RTL, Double-Page LTR/RTL, zoom clamp, prefetch window), `kototoro-downloads` (persistent download queue & offline storage)
- **UI & Android Runtime:** `kototoro-ui` (AMOLED dark `egui`), `kototoro-app` (Tokio runtime + event-driven `eframe::App`), `kototoro-android` (`android-activity` `NativeActivity` entry point producing `libkototoro_rust.so`)

## Product Scope Cleanup
Eliminated all non-manga modules and dependencies from the Rust runtime:
- Video streaming, ExoPlayer/Media3, FFmpeg, `libass`, Danmaku, Anime4K, DLNA/LAN pairing
- Light novels, web novels, EPUB, TXT reader, Legado novel sources
- TVBox, CloudStream3, NewPipeExtractor
- Local OCR / ML translation (MLKit, PaddleOCR, ONNX Runtime, OpenCV, DJL)
- Nostr community indexer, Telegram backup bot, Google Play Services Auth
- Desktop / iOS / macOS KMP modules and JVM/DEX extension loaders
- Manifest reduced from **78 KB** (20+ permissions) to minimal `NativeActivity` manifest with 4 permissions: `INTERNET`, `ACCESS_NETWORK_STATE`, `WAKE_LOCK`, `POST_NOTIFICATIONS`.

## Verification Evidence
| Check | Result | Evidence |
| :--- | :--- | :--- |
| Unit tests (`cargo nextest`) | **20 passed, 0 failed** (0.593s) | Local & GitHub Actions |
| Formatting (`cargo fmt --all -- --check`) | **Passed** | GitHub Actions run `50639648268` |
| Static lint (`cargo clippy --workspace --all-targets -- -D warnings`) | **Passed** | Local & GitHub Actions |
| Security audit (`cargo audit`) | **0 vulnerabilities** across 449 dependencies (4 unmaintained informational warnings with no fixed upgrade: `chrono`, `fxhash`, `paste`, `ttf-parser`) | Local & GitHub Actions |
| ARM64 native library (`cargo-ndk`, NDK r28c `28.2.13676358`) | `libkototoro_rust.so` (7.8 MB stripped ARM aarch64 ELF) | Local & GitHub Actions |
| Signed debug APK (`aapt2` + `zipalign -p` + `apksigner`) | **7.5 MB** (`kototoro-rust-arm64-debug.apk`), v2 + v3 signatures verified | Local & GitHub Actions |
| CI Artifact | `kototoro-rust-arm64-debug-apk` (`id: 17371469047`, 3.98 MB zipped) | [Run 50639648268](https://github.com/shadowguarda/Kototoro/actions/runs/50639648268) |

## Security Hardening Performed
Initial `cargo audit` flagged vulnerabilities in older locked crate versions; all patched dependencies were upgraded and re-verified before delivery:
- `rusqlite`: `0.32` → `0.44` (`libsqlite3-sys >= 0.39.0`, fixes CVE-2026-119375)
- `quick-xml`: `0.37` → `0.41` (fixes RUSTSEC-2026-0194, RUSTSEC-2026-0195)
- `zip`: `2.6` → `9.10` (fixes RUSTSEC-2026-0367/0368/0369/0429/0545/0548)
- `lru`: `0.12` → `0.18` (fixes RUSTSEC-2026-0002, RUSTSEC-2026-0253)

## Known Limitations & Next Steps
- **On-device testing pending:** No physical Realme Narzo 50A (Android 13) was connected in the remote build VM. Live startup, touch scroll pacing, RAM RSS, and live `api.mangadex.org` requests should be verified on-device.
- **Debug signature only:** APK is signed with a debug keystore; configure GitHub Secrets keystore before production release signing.
- **Legacy extension APKs:** Mihon/Aniyomi/CloudStream DEX bytecode extensions cannot run without a JVM/ART runtime; future source support should be added as native Rust HTTP/JSON/HTML adapters.
- **Future roadmap:** Kototoro Room backup JSON import tool, Android ForegroundService bridge for long background downloads, additional native manga sources, and release signing automation.
