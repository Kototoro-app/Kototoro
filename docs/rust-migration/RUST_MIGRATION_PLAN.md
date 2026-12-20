# RUST_MIGRATION_PLAN.md — Phased Migration Roadmap

## Principles
- **Preserve upstream:** `Kototoro-app/Kototoro` is untouched. `shadowguarda/Kototoro` `devel` preserves commit `f0b4d546853d7f0c0471dfbef51e6ded76e05852`.
- **Work on `rust-rewrite` branch:** All Rust rewrite commits live inside `kototoro-rust/` on `rust-rewrite` until full parity and device testing pass.
- **Manga-only identity:** Zero video, anime, novel, EPUB, OCR, TVBox, CloudStream, or Nostr code.
- **Pure Rust Android runtime:** `android-activity` (`native-activity`) + `egui`/`eframe` (`glow`). No Kotlin/Java app wrapper.

## Phases
1. **Phase 1 — Investigation (DONE):** Clone read-only snapshot, fork backup, audit modules, entities, dependencies, manifest permissions.
2. **Phase 2 — Design (DONE):** Select `egui` + `eframe` (`glow`), define 13-crate acyclic workspace, map `core-db` manga schema.
3. **Phase 3 — Foundation (IN PROGRESS):** Initialize `kototoro-rust/` workspace, configure `arm64-v8a` NDK r28c build, verify compilation & GitHub Actions APK pipeline.
4. **Phase 4 — Core Crates:** Implement `manga`, `database`, `settings`, `cache`, `network`, `parser`, `sources` (MangaDex v5 + Local CBZ/folder), `image_engine`, `reader`, `downloads` with unit & integration tests.
5. **Phase 5 — Application & UI:** Wire `app` + AMOLED `ui` (Library, Discover, Sources, Manga Details, Chapter List, Reader, Downloads, Settings) + `android` `NativeActivity` entry point.
6. **Phase 6 — Verification & Audit:** Run `cargo fmt`, `cargo clippy`, `cargo test` / `cargo nextest`, `cargo audit`, cross-compile `arm64-v8a` `.so`, package genuine debug APK with `aapt2`/`zipalign`/`apksigner`.
7. **Phase 7 — CI/CD & Delivery:** Add `.github/workflows/rust-android.yml`, push `rust-rewrite` to `shadowguarda/Kototoro`, verify GitHub Actions build & APK artifact upload.
8. **Phase 8 — Post-MVP Roadmap (Future):**
   - Full Kototoro backup JSON/ZIP import tool (read-only migration from legacy Room export)
   - Additional native Rust manga source adapters (HTML/JSON rule runner)
   - Android ForegroundService JNI bridge for uninterrupted long background downloads
   - Real-device profiling on Realme Narzo 50A (cold start, RAM RSS, scroll frame pacing)
   - Release signing via GitHub Secrets
