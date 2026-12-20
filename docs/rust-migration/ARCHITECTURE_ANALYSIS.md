# ARCHITECTURE_ANALYSIS.md — Target Rust Architecture & UI Framework Evaluation

## 1. Upstream Architecture Summary
Kototoro v2.7.4 uses a Kotlin Multiplatform + Jetpack Compose + Hilt + Room + OkHttp/Ktor + WorkManager architecture across 30+ Gradle modules. While `reader-core` and `core-db` are reasonably modular, `app` concentrates 3,126 source files covering manga, novels, video, OCR, social/community, and dynamic JVM extension loading.

## 2. Rust Android UI Framework Evaluation

| Criterion | **`egui` + `eframe` (`glow` / GLES 3.0)** | **Slint** | **Iced** |
| :--- | :--- | :--- | :--- |
| Native Android integration | Mature via `android-activity` (`native-activity`) | Good via `slint` Android backend | Less mature on Android touch/IME |
| Zero Kotlin/Java app layer | Yes (`cdylib` only) | Yes (`cdylib` only) | Yes (`cdylib` only) |
| Touch responsiveness & scrolling | Excellent (custom inertia, pinch-zoom, webtoon) | Good, requires custom gesture bindings | Needs custom fixes for mobile fling |
| Dynamic image rendering | Direct GL texture upload & LRU eviction | Possible but heavier boilerplate | `wgpu`-only, heavier overhead |
| GPU compatibility (Realme Narzo 50A / Mali-G52) | OpenGL ES 3.0 — rock solid | Software/Skia/GLES | Vulkan/`wgpu` can hit driver quirks |
| Memory footprint (4 GB RAM target) | Very low with bounded texture LRU | Low | Moderate-to-high (`wgpu` staging) |
| License | MIT / Apache-2.0 | GPLv3 / Royalty-free / Commercial | MIT |
| Compile speed & APK size | Fast, compact `.so` | Moderate | Larger (pulls `wgpu` + `naga`) |

### Selected Framework
**`egui` + `eframe` with `glow` (OpenGL ES 3.0) + `android-activity` (`native-activity`)**.
- Pure Rust `cdylib` (`libkototoro_rust.so`), **no Kotlin or Java application classes**.
- Direct AMOLED dark palette (`#000000` background, `#0D0D10` elevated surfaces, `#1A1A22` cards, `#7C4DFF` / `#B388FF` accent).
- Custom touch-friendly vertical webtoon scroll, LTR/RTL single & double page modes, and bounded GPU texture cache.

## 3. Workspace Crate Architecture

```text
kototoro-rust/
├── Cargo.toml
└── crates/
    ├── manga/          # Pure domain models (Manga, Chapter, Page, Tag, ContentType, NaturalOrder)
    ├── database/       # SQLite persistence (rusqlite bundled) matching Kototoro manga schema
    ├── settings/       # Persisted user preferences (theme, reader mode, cache/download config)
    ├── cache/          # Bounded disk + memory LRU cache (cover & page bytes)
    ├── network/        # HTTP client (reqwest + rustls-tls), rate limiting, retry, user-agent
    ├── parser/         # HTML selector extraction (scraper) & ComicInfo.xml metadata parser
    ├── sources/        # MangaSource trait, SourceRegistry, MangaDex v5 REST client, Local CBZ/folder source
    ├── image_engine/   # Image decoding (JPEG/PNG/WebP/GIF), downsampling, dimension inspection
    ├── reader/         # Pure reader state machine (Vertical, Webtoon, LTR, RTL, Single, Double, prefetch window)
    ├── downloads/      # Download queue (pause, resume, retry, persistence) + offline chapter reader
    ├── ui/             # AMOLED Material-inspired egui UI (Library, Discover, Sources, Details, Reader, Downloads, Settings)
    ├── app/            # Application controller wiring runtime (tokio), db, sources, downloads, cache, settings, UI
    └── android/        # Pure-Rust Android cdylib entry point (`android_main`) via `android-activity`
```

### Dependency Direction (Acyclic)
```text
manga  <──  parser, database, settings, cache, reader, image_engine
network <── sources
manga + parser + network + downloads <── sources
manga + database + cache + image_engine + sources + downloads + reader + settings <── app
app + reader + image_engine + ui <── android
```

## 4. Platform-Specific Integration Boundary
- **UI & App Logic:** 100% Rust.
- **APK Packaging:** Minimal `AndroidManifest.xml` referencing `android.app.NativeActivity` (`android.app.lib_name = "kototoro_rust"`) — **zero Kotlin/Java source files**.
- **Permissions (Minimal):** `INTERNET`, `ACCESS_NETWORK_STATE`, `WAKE_LOCK`, `POST_NOTIFICATIONS`.
- **Target ABI:** `arm64-v8a` (`aarch64-linux-android`, NDK r28c `28.2.13676358`).
- **TLS:** `rustls` (no OpenSSL cross-compile fragility, pure Rust TLS with `webpki-roots`).
- **SQLite:** `rusqlite` with `bundled` feature (consistent SQLite 3.x across Android 13 and host Linux tests).
