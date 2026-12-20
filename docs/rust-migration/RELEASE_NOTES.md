# Kototoro Rust `v0.1.0-rust-alpha` Release Notes

First installable alpha build of **Kototoro Rust** — a lightweight, pure-Rust, manga-only native Android reader rewritten from `Kototoro-app/Kototoro` (`v2.7.4`, commit `f0b4d546853d7f0c0471dfbef51e6ded76e05852`).

## Highlights
- **100% Pure Rust Android App:** Runs directly via `android.app.NativeActivity` (`android:hasCode="false"`) with `egui`/`eframe` (`glow` / OpenGL ES 3.0). No Kotlin/Java app wrapper, no DEX bytecode.
- **Compact `arm64-v8a` APK:** **7.5 MB** signed debug APK (stripped `libkototoro_rust.so` + minimal manifest).
- **Manga-Only Identity:** Dedicated to manga, manhwa, manhua, webtoons, and comics. All video, anime, novel, EPUB, OCR/ML, TVBox, CloudStream, and Nostr code removed.
- **AMOLED Dark UI:** Pure-black theme (`#000000`) with Library (Favorites, History, Bookmarks), Discover, Manga Details, Chapter List, Full-Screen Reader, Downloads, and Settings.
- **Reader Modes:** Webtoon (seamless vertical), Vertical Scroll, Single Page (LTR/RTL), Double Page (LTR/RTL), zoom clamping, progress slider, prefetch window, auto-next chapter, and bookmarks.
- **Sources Included:**
  - **MangaDex** public REST API v5 (browse, search, chapter feed, at-home pages)
  - **Local CBZ / ZIP / Folder** reader with `ComicInfo.xml` metadata and natural page ordering
- **Offline Storage & Persistence:** Bundled SQLite database (`rusqlite 0.44`), bounded LRU memory/disk caches (`lru 0.18`), and persistent download queue.
- **Security Verified:** `cargo audit` passes with **0 vulnerabilities** across 449 dependencies. All **20/20 unit tests** pass in CI (`run 50639648268`).

## Requirements
- Android 8.0+ (`minSdk 26`, `targetSdk 34`)
- `arm64-v8a` CPU (primary target: Realme Narzo 50A, Android 13)
- OpenGL ES 3.0 GPU support

## Installation
### Via ADB
```bash
adb install -r kototoro-rust-arm64-debug.apk
```

### Direct Install on Device
1. Download `kototoro-rust-arm64-debug.apk` from this release.
2. Open the APK on your Android device and allow installing from unknown sources if prompted.
3. Launch **Kototoro Rust**.

## Known Alpha Limitations
- Signed with a **debug keystore** (not for Play Store distribution; uninstall any conflicting signature if upgrading later).
- Not yet tested on a physical Realme Narzo 50A device in this remote build environment — please test startup, scrolling, and live MangaDex browsing on-device.
- Dynamic JVM/DEX extension APKs (Mihon/Aniyomi/CloudStream) are not supported in a pure-Rust runtime.
- Long background downloads do not yet use an Android ForegroundService JNI bridge.
- 4 unmaintained informational crate warnings remain in `cargo audit` with no upstream fix (`chrono`, `fxhash`, `paste`, `ttf-parser`).

## License
Apache License 2.0 (matching upstream Kototoro).
