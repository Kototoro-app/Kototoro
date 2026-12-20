# PROJECT_AUDIT.md — Kototoro v2.7.4 Audit

## Original Repository Snapshot
- **Upstream repository:** `https://github.com/Kototoro-app/Kototoro`
- **Default branch:** `devel`
- **Original commit hash:** `f0b4d546853d7f0c0471dfbef51e6ded76e05852`
- **Commit date:** `2026-12-20T05:11:01Z` (`chore: prepare Kototoro v2.7.4 release`)
- **License:** Apache License 2.0 (`LICENSE`)
- **Backup fork:** `https://github.com/shadowguarda/Kototoro` (`devel` preserved untouched)
- **Active rewrite branch:** `rust-rewrite`
- **Primary target device:** Realme Narzo 50A (Android 13, `arm64-v8a`, MediaTek Helio G85 / Mali-G52 MC2)

## Repository Scale & Module Map
The upstream repository is a large Kotlin Multiplatform (KMP) super-app with **5,461+ source files** across 30+ Gradle modules:

| Module | Source Files | Role | Migration Disposition |
| :--- | ---: | :--- | :--- |
| `app` | 3,126 | Android Compose UI, DI (Hilt), workers, OCR/translate, video, TVBox, updater | **REWRITE (manga-only in Rust)** |
| `core-domain` | 208 | Shared domain models & use cases | **REWRITE in `crates/manga`** |
| `core-db` | 200 | Room SQLite database (37 entities) | **REWRITE in `crates/database`** (manga tables only) |
| `core-ui` | 234 | Shared Compose UI (includes `video`, `community`) | **REWRITE in `crates/ui`** |
| `parser-api` | 172 | Source/parser contracts & enums | **REWRITE in `crates/sources` & `crates/manga`** |
| `reader-core` | 93 | Platform-isolated reader math & tile/prefetch logic | **REWRITE in `crates/reader`** |
| `core-net` | 70 | HTTP/TLS/OkHttp/Ktor networking & Nostr crypto | **REWRITE in `crates/network`** (drop Nostr) |
| `core-library` | 61 | Library / favourites / history orchestration | **REWRITE in `crates/app` & `crates/database`** |
| `core-source` | 43 | Source protocol, dynamic filters, extension store index | **REWRITE in `crates/sources`** (manga only) |
| `core-backup` | 41 | Backup / restore JSON/ZIP | **REWRITE (future phase, manga data only)** |
| `parser-host` | 36 | Dynamic JVM parser host | **DROP JVM host** (reimplement native Rust sources) |
| `source-host` | 49 | External extension runtime host | **DROP JVM host** |
| `core-local` | 10 | Local CBZ/ZIP/ComicInfo importer (also EPUB/TXT/VIDEO) | **REWRITE CBZ/ZIP/ComicInfo only** |
| `core-cloudflare` | 7 | Cloudflare challenge metadata/handling | **REWRITE basic detection in `crates/network`** |
| `backdrop` | 40 | Liquid-glass visual effect library | **REMOVE** (unnecessary GPU overhead on Mali-G52) |
| `reader-novel` | 22 | Novel/EPUB text reader | **REMOVE** |
| `source-legado` | 67 | Legado novel source engine | **REMOVE** |
| `source-tvbox` | 9 | TVBox video source engine | **REMOVE** |
| `cloudstream-shared` / `cloudstream-desktop` | 26 | CloudStream3 video plugins | **REMOVE** |
| `desktop-app` / `desktop-player` / `desktop-runtime` | 510 | Windows/desktop KMP app & video player | **REMOVE** |
| `iosApp` / `ios-shared` / `mihon-ios-*` | 131 | iOS SwiftUI preview & shims | **REMOVE** |
| `mihon-desktop-compat` | 59 | Desktop Mihon compat runtime | **REMOVE** |
| `dex-convert` | 14 | DEX bytecode converter | **REMOVE** |
| `community-indexer` | 7 | Nostr community indexer | **REMOVE** |
| `native-lan-pairing` | 7 | C/mbedTLS LAN pairing JNI helper | **REMOVE** (not manga-core) |
| `macrobenchmark` | 5 | Android JVM Compose benchmark | **REMOVE** |

## Key Findings
1. **Zero existing Rust code** in the upstream repository (`find -name Cargo.toml` returned empty). Only a small C/mbedTLS helper exists in `native-lan-pairing/`.
2. **Product bloat in `app/build.gradle` & `libs.versions.toml`:** Upstream bundles Media3/ExoPlayer, FFmpeg (`nextlib-media3ext`), `libass`, Danmaku, NewPipeExtractor, EPUB (`epublib`), MLKit OCR/Translate, PaddleOCR, ONNX Runtime, OpenCV, DJL Tokenizers, CameraX, ZXing, Google Play Services Auth, NanoHTTPD, ACRA, LeakCanary, Rhino JS, QuickJS, RxJava 1/2/3, Hilt/Dagger, Room, Compose, and Glance.
3. **Manifest bloat:** `app/src/main/AndroidManifest.xml` is **78 KB** and requests unnecessary permissions including `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `CHANGE_WIFI_MULTICAST_STATE`, `ACCESS_LOCAL_NETWORK`, `GET_ACCOUNTS`, `MANAGE_ACCOUNTS`, `AUTHENTICATE_ACCOUNTS`, `USE_CREDENTIALS`, `READ_SYNC_STATS`, `READ_SYNC_SETTINGS`, `WRITE_SYNC_SETTINGS`, `REQUEST_DELETE_PACKAGES`, and a `com.github.tvbox.osc.tvbox.bootstrap` provider.
4. **High-value reusable architecture:**
   - `core-db` manga entities (`MangaEntity`, `ChapterEntity`, `FavouriteEntity`, `HistoryEntity`, `BookmarkEntity`, `TagEntity`, `MangaTagsEntity`, `FavouriteCategoryEntity`, `MangaPrefsEntity`, `MangaSourceEntity`, `LocalMangaIndexEntity`) map cleanly to SQLite in Rust (`rusqlite`).
   - `reader-core` is already cleanly isolated pure geometry/state math — directly portable to `crates/reader`.
   - `core-local` defines CBZ/ZIP image extensions and `NaturalOrder` alphanumeric comparator — directly portable to `crates/manga` & `crates/downloads`.
5. **Licensing note:** Kototoro is Apache-2.0. Rust rewrite retains Apache-2.0 license compliance. Dynamic third-party Android APK extensions (Mihon/Aniyomi/CloudStream DEX bytecode) cannot execute in a pure-Rust runtime without a JVM/ART runtime; therefore Kototoro Rust implements native HTTP/JSON/HTML Rust sources (e.g., MangaDex public REST API v5, OPDS/JSON feeds, and local CBZ/ZIP/folder sources) and documents this architectural boundary transparently.
