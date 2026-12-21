# TECHNOLOGY_SELECTION_ADR.md — Multi-Language Architecture & Technology Optimization

## Decision
Use **Rust** as the primary engine and core implementation language, paired with strictly minimal **Kotlin / XML / Gradle** only where Android platform APIs genuinely require them. Do not introduce JavaScript/TypeScript or unnecessary C/C++ code.

## Investigation of Existing Kototoro (`v2.7.4`) Technologies
| Existing Upstream Tech | Location | Finding | Decision |
| :--- | :--- | :--- | :--- |
| **C++ / NCNN / Vulkan** | `app/src/main/cpp/` (`realesrgan.cpp`, `realcugan.cpp`, `ncnn-20240410-android-vulkan`) | Strictly AI video/image super-resolution shaders; heavy GPU/binary bloat for Helio G85 / Mali-G52 MC2 | **EXCLUDE** (no custom C++ needed for core manga reading) |
| **C / mbedTLS** | `native-lan-pairing/` | PAKE LAN pairing helper | **EXCLUDE** (not core manga functionality) |
| **C SQLite** | Room / Android SQLite | Proven embedded relational DB | **REUSE via `rusqlite 0.44` (`bundled`)** — compiles official SQLite C source with NDK clang |
| **Kotlin Services & Workers** | `app/.../download/ui/worker/DownloadWorker.kt`, `ImportService.kt`, etc. | Background download persistence, foreground notifications, SAF permissions, `WindowInsets`, TTS, OCR, ONNX, Community, AdList | **DROP** non-manga workers (`TtsService`, `Ocr`, `Onnx`, `Community`, `AdList`, `WebDav`); **PLAN thin Kotlin shim** solely for `DownloadForegroundService`, `WindowInsets`, SAF folder picker, and Share intent |
| **Android XML Resources** | `app/src/main/res/` | Launcher icons, adaptive icons, monochrome icon, theme styles, manifest | **REUSE directly** (`android/res/` compiled with `aapt2`) |
| **Kotlin Multiplatform / Compose UI** | `core-ui/`, `app/` | Original UI design system (`colors_kotatsu.xml`, `dimens.xml`, `SharedInterfaceStyleTokens.kt`, `KototoroTypography.kt`) | **FAITHFULLY RECREATED** in Rust (`crates/ui`) with exact color/shape/nav/spacing tokens |
| **JS / QuickJS / Rhino** | `libs.versions.toml` | Used for dynamic novel/video scripting rules | **EXCLUDE** (no WebView or JS engine in manga reader) |

## Approved Language Responsibilities (No Duplication)
| Language | Role in Kototoro Rust | Strict Boundary |
| :--- | :--- | :--- |
| **Rust** (`kototoro-rust/crates/*`) | **Primary Engine:** domain models, SQLite DB, HTTP/`rustls`, MangaDex v5 & Local CBZ sources, HTML/`ComicInfo.xml` parsing, image decoding/downsampling, LRU memory/disk cache, download queue + atomic cancellation/resume, reader state machine, UI (`egui`/`glow` GLES 3.0), i18n | Owns 100% of manga data, state, networking, parsing, and persistence |
| **Kotlin** (`kototoro-rust/android-kotlin/`) | **Thin Platform Shim (Reference / Phase 2):** `DownloadForegroundService` (Android 13 foreground notification), `WindowInsetsCompat` cutout/nav bar heights, Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`), `ACTION_SEND` share sheet | **Zero** manga logic, **zero** Room DB, **zero** OkHttp, **zero** Compose screens duplicating Rust UI |
| **C** (transitive only) | Official bundled SQLite 3.x compiled by `libsqlite3-sys` via NDK clang | No handwritten C/C++ unless benchmarks prove a bottleneck (e.g. `libjpeg-turbo`) |
| **XML** (`kototoro-rust/android/`) | `AndroidManifest.xml`, `styles.xml`, adaptive launcher icons, colors | Minimal 4 permissions (`INTERNET`, `ACCESS_NETWORK_STATE`, `WAKE_LOCK`, `POST_NOTIFICATIONS`) |
| **Gradle / Kotlin DSL** | Optional packaging step when activating the Kotlin platform shim alongside `cargo-ndk` | Not required for current fast CI builds (`build-apk.sh` uses `aapt2`/`zipalign`/`apksigner` directly) |
| **JS / TS** | Not used | Do not introduce WebView or JS runtimes |

## Communication Boundary (Efficient & Minimal)
- When the Kotlin shim is enabled in a Gradle-packaged build, Rust communicates across JNI with **flat primitive calls** (`int`, `long`, `UTF-8 String`, no heavy JSON serialization on hot paths):
  - Kotlin → Rust: `onWindowInsetsChanged(topDp, bottomDp)`, `onFolderPicked(treeUriOrPath)`, `onPauseDownload(mangaId, chapterId)`
  - Rust → Kotlin: `startDownloadNotification(title, progress, max)`, `stopDownloadNotification()`, `shareText(text)`, `pickLocalFolder()`
- Current CI/release APK (`v0.2.x-rust`) continues using `android:hasCode="false"` (`NativeActivity`) for zero DEX overhead until the thin Kotlin shim is verified via Gradle on-device.

## Future C/C++ Evaluation Trigger
Do not add custom C/C++ (`libjpeg-turbo`, `libwebp`, `libavif`) speculatively. Only introduce them if real-device profiling on Realme Narzo 50A (Helio G85, 4 GB RAM, Android 13) shows `kototoro-image-engine` decode time > 45 ms per 2048px page or unacceptable scroll jank.
