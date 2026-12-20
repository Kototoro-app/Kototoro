# Kototoro Rust `v0.2.0-rust` Release Notes

Major UI & feature rebuild of **Kototoro Rust** — a lightweight, 100% pure-Rust, manga-only native Android reader modeled closely after [`Kototoro-app/Kototoro`](https://github.com/Kototoro-app/Kototoro) (`v2.7.4`, commit `f0b4d546853d7f0c0471dfbef51e6ded76e05852`).

## Download APK (Verified CI Build)
- **GitHub Actions Run:** [`50645194520`](https://github.com/shadowguarda/Kototoro/actions/runs/50645194520) (commit `2e94ad0`, `rust-rewrite`) — **PASS**
- **Artifact:** `kototoro-rust-arm64-debug-apk` (`id: 17374385208`, 4.70 MB zipped → **8.8 MB** signed `arm64-v8a` APK)
- **Package:** `org.skepsun.kototoro.rust` (`versionCode=2`, `versionName=0.2.0-rust`, `minSdk=26`, `targetSdk=34`)

## What's New in `v0.2.0-rust`
### UI Overhaul (Faithful to Kototoro)
- **Real Kototoro Color Palettes:** Light, Dark, and AMOLED Pure Black themes using Kototoro Blue (`#0A84FF` / `#007AFF`) instead of the old placeholder purple.
- **Crisp Fonts & Vector Icons:** Embedded **Liberation Sans Regular & Bold** fonts and a custom anti-aliased `egui::Painter` vector icon set (zero missing glyph boxes on Android).
- **Real Launcher Icon & Android Theme:** Compiled Kototoro's adaptive launcher icons (`mdpi`–`xxxhdpi`, round, foreground, monochrome) and edge-to-edge cutout `AppTheme` XML with `aapt2`.
- **Floating Pill Bottom Dock:** Centered 5-tab pill navigation bar (`Home`, `History`, `Favorites`, `Explore`, `More`).
- **Home:** Continue Reading hero card with progress bar, 4-card stats strip, Recently Read horizontal rail, Favorites preview grid, Trending MangaDex rail.
- **History:** Date-grouped (`Today` / `Yesterday` / `Earlier`) with progress bars, Resume button, individual Remove, and Clear History.
- **Favorites:** Top header with pill Search, `+` category & overflow (`Sort`, `2/3/4 col`), rounded category strip, filter chips (`On device`, reading statuses), 3/4-column poster grid with rating, source, and `MANGA`/`MANHWA`/`MANHUA` badges.
- **Explore:** Auto-loads MangaDex popular titles on startup, source & sort chips, expandable Genre/Tag filter panel, poster grid with real ratings, and **Load more** pagination.
- **Manga Details:** Tinted cover backdrop, floating Back + Share/Download-unread/Refresh pills, hero poster + rating badge, source chip, Category/Heart/Reading Status buttons, 2-column Metadata card + progress bar, expandable Description, tappable genre chips, Chapters/Bookmarks tabs (filter + search + reverse + read/DL toggles), and floating bottom action bar with wide blue **Continue / Start reading** pill.
- **Reader:** Edge-to-edge canvas, floating top bar (Back + Title/Chapter pill + Options), floating bottom scrubber (`|<` slider `>|`), options bottom sheet (mode, Black/Dark/White/Sepia background, zoom), page counter badge, and quick chapter picker.
- **More / Settings:** Downloads queue, Bookmarks list with covers, Reading Statistics, Sources & language/NSFW/data-saver/local folder config, Appearance (`Light`/`Dark`/`AMOLED`, grid columns, safe-area inset sliders), Reader Defaults, Backup & Cache, and About.

### Core Fixes & Features
- **MangaDex v5:** Filters out external/unavailable/0-page chapters, paginates feeds (up to 500 chapters) with language fallback, batch-fetches real `/statistics/manga` ratings, loads `/manga/tag` genre filters, and supports Data Saver mode.
- **Local CBZ/ZIP/Folder:** Extracts the first image page as the real cover thumbnail and computes accurate page counts.
- **Real Download Pause/Resume/Cancel:** Atomic cancellation flags stop active tasks cleanly and skip already-saved pages on resume. Works for Explore-only titles via `db.get_manga(id)`. Includes **Download All Unread**.
- **Database Upgrades:** Full category CRUD, `manga_prefs` (reading statuses & reverse chapter order), `chapter_read` tracking (auto-marked read at ≥ 92% or final spread), joined Bookmarks list, Statistics, and **JSON Backup Export/Restore**.
- **Reader Fixes:** Bounded prefetch window only (no longer spams every page on frame 1), automatic vertical scroll-offset page tracking, aspect-ratio placeholders, and double-page completion fix.
- **Android Stability:** Safe-area top/bottom insets, proper Android Back/`Escape` stack navigation, and `adb logcat -s KototoroRust` panic logging.

## Verification
- `cargo fmt --all -- --check`: **Passed**
- `cargo clippy --workspace --all-targets -- -D warnings`: **Passed**
- `cargo nextest run --workspace --exclude kototoro-android`: **21/21 passed**
- `cargo audit`: **0 vulnerabilities** across 449 dependencies (4 unmaintained informational warnings with no fixed upgrade: `chrono`, `fxhash`, `paste`, `ttf-parser`)
- `apksigner verify`: **APK Signature Scheme v2 + v3 verified**

## Installation
```bash
adb install -r kototoro-rust-arm64-debug.apk
```

If upgrading from `v0.1.0-rust`, both use the debug keystore and package `org.skepsun.kototoro.rust` (`versionCode` increased `1` → `2`).

## Known Limitations
- Debug-signed APK (until a release keystore is configured in GitHub Secrets).
- Not yet tested on a physical Android device in this remote build VM — run `adb logcat -s KototoroRust` if debugging any on-device issue.
- Dynamic JVM/DEX extension APKs (Mihon/Aniyomi/CloudStream) are not supported in a pure-Rust runtime.
