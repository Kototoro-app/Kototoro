# MIGRATION_CHECKLIST.md — Kototoro Rust Progress Checklist

## Phase 0 — Environment & Repository Safety
- [x] Verify GitHub auth (`shadowguarda`)
- [x] Record original `Kototoro-app/Kototoro` commit (`f0b4d546853d7f0c0471dfbef51e6ded76e05852`, `devel`)
- [x] Fork backup repository (`shadowguarda/Kototoro`)
- [x] Create `rust-rewrite` development branch
- [x] Install `rust-analyzer`, `rust-src`, `aarch64-linux-android` target
- [x] Install Android NDK r28c (`28.2.13676358`)
- [x] Install `cargo-ndk`, `cargo-audit`, `cargo-nextest`
- [x] Verify host tests, `cargo audit`, and ARM64 `.so` compilation

## Phase 1 & 2 — Audit & Architecture
- [x] `PROJECT_AUDIT.md`
- [x] `FEATURE_INVENTORY.md`
- [x] `ARCHITECTURE_ANALYSIS.md`
- [x] `DEPENDENCY_AUDIT.md`
- [x] `RUST_MIGRATION_PLAN.md`
- [x] `MIGRATION_CHECKLIST.md`
- [x] `MIGRATION_REPORT.md`
- [x] `RELEASE_NOTES.md`

## Phase 3 — Workspace Foundation
- [x] `kototoro-rust/Cargo.toml` workspace
- [x] `crates/manga` models & natural sorting
- [x] `crates/database` SQLite schema & CRUD (`rusqlite 0.44` bundled)
- [x] `crates/settings` persisted settings
- [x] `crates/cache` bounded LRU disk/memory cache (`lru 0.18`)
- [x] `crates/network` async HTTP client (`rustls`)
- [x] `crates/parser` HTML + `ComicInfo.xml` parsers (`quick-xml 0.41`, `scraper 0.22`)
- [x] `crates/sources` `MangaSource` trait + MangaDex v5 + Local CBZ/folder (`zip 9.10`)
- [x] `crates/image_engine` decoder + downsampler
- [x] `crates/reader` pure reader state machine (Vertical/Webtoon/LTR/RTL/Single/Double)
- [x] `crates/downloads` persistent download queue + offline storage
- [x] `crates/ui` AMOLED dark egui UI
- [x] `crates/app` runtime coordinator
- [x] `crates/android` pure-Rust `NativeActivity` entry point

## Phase 4 — Build, Audit, CI/CD & Release
- [x] Host unit & integration tests passing (20/20 passed via `cargo nextest`)
- [x] `cargo fmt --all` & `cargo clippy --workspace --all-targets -- -D warnings` clean
- [x] `cargo audit`: **0 vulnerabilities** across 449 crate dependencies (4 unmaintained informational warnings)
- [x] Android `arm64-v8a` `.so` compiled with `cargo-ndk` (7.8 MB stripped ARM aarch64)
- [x] Installable APK packaged (`aapt2` + `zipalign -p` + `apksigner`, v2+v3 verified, **7.5 MB**)
- [x] `.github/workflows/rust-android.yml` added
- [x] Pushed `rust-rewrite` to `shadowguarda/Kototoro`
- [x] GitHub Actions verified **green** (`run 50639648268`, artifact `kototoro-rust-arm64-debug-apk`)
- [ ] Pre-release `v0.1.0-rust-alpha` published on `shadowguarda/Kototoro`

## Known Untested / Future Items
- [ ] Live on-device testing on Realme Narzo 50A (Android 13) — no physical device attached in remote VM
- [ ] Live network end-to-end call against `api.mangadex.org` from device
- [ ] Release keystore signing (debug APK produced until GitHub Secrets keystore is configured)
