# DEPENDENCY_AUDIT.md — Upstream vs. Rust Dependencies

## 1. Upstream Gradle Dependencies Eliminated
The following heavy upstream dependency families from `gradle/libs.versions.toml` are **completely removed**:
- **Video / Media:** `media3-*`, `nextlib-media3ext`, `libass-media`, `danmaku-render-engine`, `newpipe-extractor`
- **Novel / EPUB:** `epublib`
- **ML / OCR / Vision:** `mlkit-*`, `paddleocr4android`, `onnxruntime-*`, `opencv-android`, `djl-tokenizers`, `djl-sentencepiece`
- **JVM / Extension Runtimes:** `rhino`, `quickjsAndroid`, `quickjsKt`, `rxjava` 1/2/3, `injekt-core`, `dagger`/`hilt`, `ksp`, `room-*`, `paging-*`
- **Android UI / Misc:** `compose-*`, `glance`, `appcompat`, `fragment`, `recyclerview`, `viewpager2`, `constraintlayout`, `cameraX`, `zxing-core`, `gmsAuth`, `acra`, `leakcanary`, `ucrop`, `nanohttpd`, `workinspector`
- **Networking / Crypto:** `okhttp-*`, `ktor-*`, `conscrypt`, `secp256k1-kmp`

## 2. Selected Rust Crates

| Crate | Purpose | License | Android `arm64-v8a` Notes |
| :--- | :--- | :--- | :--- |
| `serde` / `serde_json` | Models, settings, API JSON, backup | MIT / Apache-2.0 | Pure Rust, minimal |
| `thiserror` / `anyhow` | Structured crate errors & app errors | MIT / Apache-2.0 | Pure Rust |
| `tracing` | Lightweight structured logging | MIT | Pure Rust |
| `tokio` | Async runtime (multi/current-thread) | MIT | Works smoothly on Android |
| `reqwest` (`rustls-tls`) | HTTP/HTTPS client | MIT / Apache-2.0 | Avoids OpenSSL cross-compile |
| `rusqlite` (`bundled`) | SQLite database engine | MIT | Compiles SQLite C source via NDK clang |
| `scraper` | CSS selector HTML parsing | ISC | Pure Rust |
| `quick-xml` | `ComicInfo.xml` parsing | MIT | Pure Rust |
| `zip` (no default, `deflate`) | CBZ/ZIP local manga reading | MIT | Pure Rust |
| `image` (`jpeg`, `png`, `webp`, `gif`, `bmp`) | Manga page & cover decoding | MIT / Apache-2.0 | Pure Rust, memory-safe |
| `lru` | Bounded image/texture/bytes LRU cache | MIT | Pure Rust |
| `egui` / `eframe` (`glow`) | Pure-Rust AMOLED GPU UI | MIT / Apache-2.0 | OpenGL ES 3.0 on Android |
| `android-activity` (`native-activity`) | Android NDK NativeActivity entry point | MIT / Apache-2.0 | Zero Kotlin/Java app layer |
| `url` | Safe URL parsing & joining | MIT / Apache-2.0 | Pure Rust |
| `chrono` | Timestamps & history ordering | MIT / Apache-2.0 | Pure Rust |

## 3. Security Verification Tooling
Installed in this environment:
- `cargo-audit 0.23.0` (verified against `RustSec/advisory-db`, 1,663 advisories loaded)
- `cargo-nextest 0.9.154` (automated test runner)
- `clippy 0.1.100` & `rustfmt 1.11.0-stable`
- GitHub Actions runs `cargo fmt --check`, `cargo clippy`, `cargo nextest`, and `cargo audit` on every push/PR.
