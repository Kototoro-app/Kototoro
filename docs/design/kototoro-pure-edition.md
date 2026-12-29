# Kototoro Pure Edition — Design & Architecture Specification (Direction C)

## 1. Overview & Product Positioning

**Kototoro Pure** is a focused, manga-only edition of Kototoro built from the same codebase via Gradle product flavors (`edition`: `standard` vs `pure`). It targets readers who want a fast, calm, native Android **Material 3 Expressive 1.5** manga reading experience without multi-media clutter, AI/community modules, or heavy glass-blur compositing.

### 1.1 Product Scope

| Dimension | Kototoro Standard (`standard`) | Kototoro Pure (`pure`) |
| --- | --- | --- |
| Application ID | `org.skepsun.kototoro` | `org.skepsun.kototoro.pure` (parallel installable) |
| App Name | `Kototoro` | `Kototoro Pure` |
| Content Types | Manga, Novel, Video | **Manga only** |
| Source Engines | Built-in JAR, Mihon, Aniyomi, Legado, LNReader, IReader, Cloudstream, TVBox, JSON, Local | **JAR + Mihon + Local Manga (CBZ/ZIP/PDF/folders) only** |
| Visual Architecture | Selectable Material 3 Expressive / iOS Liquid Glass (`:backdrop`) | **Locked Material 3 Expressive 1.5 (ZERO `:backdrop` blur)** |
| Color System | Android XML theme attrs + optional dynamic color | **MaterialKolor HCT Monet (`SPEC_2025`) + AMOLED Pure Black + Cover-Adaptive Tinting** |
| Navigation IA | Customizable tabs + Spaces | **4 fixed tabs** `[浏览 / 作品库 / 记录 / 设置]` + detached circular Search FAB |
| Continue Reading | Standard floating/pinned bar | **MD3E 1.5 `SplitButton` Continue Reading bar** |
| Settings | Multi-level categorized settings tree | **Single-page 21-item flat settings** |
| Reader Chrome | Full multi-drawer manga/novel/video toolbars | **4-control dark manga reader** |
| Excluded Subsystems | All enabled | No Novel, No Video, No Spaces, No AI Translation/OCR, No Nostr Community, No Discord RPC |

---

## 2. Visual System: Native MD3E 1.5 + MaterialKolor HCT Monet

### 2.1 Dependency & Rendering Stack

- **Compose BOM `2026.11.01`** (Material 3 `1.5.0` stable) on Android and **Compose Multiplatform `1.13`** in `:core-ui`.
- **`com.materialkolor:material-kolor-core:6.1.0`** added directly to `:core-ui` `commonMain` (`implementation`) — explicitly avoiding `material-kolor-material3` so there is **no transitive Material 3 version conflict** with Compose BOM / CMP 1.13.
- **Lightweight Pure UI Primitives (`:core-ui` `commonMain`)**:
  - **`io.github.dokar3:sonner:0.6.0`** (`libs.compose.sonner`): stacked, swipe-to-dismiss floating toasts so Pure feedback ("Added to bookmarks", "Downloading N chapters", palette switch) never collides with the floating SplitButton Continue Reading bar + 4-tab dock.
  - **`com.composables:composeunstyled-scrollbars:2.11.0`** & **`com.composables:composeunstyled-modal-bottom-sheet:2.11.0`**: single-primitive modules only (NOT the full Compose Unstyled bundle), supplying lightweight cross-platform fast scrollbars and minimal sheet primitives for the 4-control dark reader overlay.
- **Dev-Only Compose Hot Reload (`org.jetbrains.compose.hot-reload:1.4.0-alpha01`, 0 KB in Android APK)**:
  - Gated behind `-PwithComposeHotReload=true` (defaults to `false`) in root `build.gradle`, `core-ui/build.gradle`, and `desktop-app/build.gradle` so CI and standard Android builds never resolve or apply it.
  - Local invocation on a JetBrains Runtime (JBR) JDK for rapid shared `core-ui` iteration:
    ```bash
    ./gradlew :desktop-app:hotRunJvm -PwithDesktopApp=true -PwithComposeHotReload=true --auto
    ```
- **Zero `:backdrop` / Liquid Glass**: `UiEditionPolicy.Pure` sets `disableLiquidGlassBackdrop = true` and `useFixedMd3Expressive = true`. All surfaces rely on native Material 3 tonal surface container elevation (`surfaceContainerLowest` through `surfaceContainerHighest`), expressive shapes, and `MotionScheme.expressive()`.

### 2.2 MaterialKolor HCT Monet Engine (`MaterialKolorScheme.kt`)

`buildMaterialKolorScheme(seedColor, darkTheme, isAmoled, expressive)` generates a full Material 3 `ColorScheme` in pure KMP (`core-ui/src/commonMain`):

- Uses Material Color Utilities / MaterialKolor `DynamicScheme` with **`ColorSpec.SpecVersion.SPEC_2025`**.
- Defaults to **`PaletteStyle.Expressive`** when `expressive = true`, and falls back to **`PaletteStyle.TonalSpot`** when `expressive = false`.
- Secondary roles take the primary hue and keep their own chroma and tone. Expressive otherwise turns them 90 to 160 degrees away from the seed, so tonal buttons and selected chips would not look like the chosen theme. Tertiary stays the contrasting accent.
- Maps every Material 3 semantic role, including fixed tones and the full surface container ramp (`surfaceDim`, `surfaceBright`, `surfaceContainerLowest`, `surfaceContainerLow`, `surfaceContainer`, `surfaceContainerHigh`, `surfaceContainerHighest`).
- **AMOLED Pure Black Mode (`darkTheme && isAmoled`)**: overrides `background`, `surface`, `surfaceDim`, and `surfaceContainerLowest` to `#000000`, while stepping `surfaceContainerLow` (`#0D0D0D`), `surfaceContainer` (`#141414`), `surfaceContainerHigh` (`#1C1C1C`), `surfaceContainerHighest` (`#242424`), `surfaceVariant` (`#202020`), and `surfaceBright` (`#2B2B2B`) cleanly above pure black so cards, sheets, and chips remain visually distinct without gray washout.

### 2.3 Curated Seed Palettes (`PureSeedPalette`)

Users choose either **Wallpaper Dynamic Monet** (system wallpaper seed on Android 12+, falling back to Warm Terracotta when unavailable) or one of five curated HCT seed presets:

| Preset | Seed Hex | Role / Mood |
| --- | --- | --- |
| Warm Terracotta | `#B04420` | Default Pure signature — warm ink & paper terracotta |
| Sunset Gold | `#C47B1A` | Amber-gold editorial tone |
| Totoro Sage | `#2E6B4E` | Calm forest green |
| Cobalt Blue | `#2B6AF0` | Crisp modern ink blue |
| Plum Berry | `#9B3B6E` | Expressive deep magenta-plum |
| Wallpaper Dynamic | Dynamic (`null` fixed seed) | Tracks system Monet wallpaper color |

### 2.4 Cover-Adaptive Gradient Tinting (`buildCoverTintedGradientColors`)

Details headers and featured cards can tint their gradient backdrop from the manga cover's dominant color (`CoverDominantColor`):

- Converts the cover color (or `fallbackPrimary` when null/achromatic) into HCT space (`Hct.fromInt(...)`).
- Preserves the cover's hue while clamping HCT **chroma** and **tone**:
  - **Dark theme**: moderate chroma (`[18, 42]`) with dark tones (top tone ~`18`, bottom tone ~`10`) so white / `onSurface` foreground text always achieves **WCAG AA (`>= 4.5:1`)** contrast.
  - **Light theme**: soft chroma (`[16, 36]`) with high-luminance tones (top tone ~`90`, bottom tone ~`96`) so dark `onSurface` foreground text always achieves **WCAG AA (`>= 4.5:1`)** contrast.

---

## 3. Information Architecture & Core Flows

### 3.1 Top-Level Navigation (4 Fixed Tabs + Detached Search FAB)

- **Fixed 4-Tab Bar**:
  1. **浏览 (Browse)** — Enabled JAR / Mihon sources, source catalog, and local folder entry.
  2. **作品库 (Library)** — Favorites and downloaded/local manga with Connected Button Group category/filter controls.
  3. **记录 (History)** — Reading timeline and recent chapters.
  4. **设置 (Settings)** — Single-page 21-item flat settings screen.
- **Detached Circular Search FAB**: Placed beside the floating/docked navigation bar (`useFourTabWithDetachedSearch = true`) for instant global manga search without cluttering top app bars or consuming a 5th tab slot.
- **No Spaces**: `hideSpaces = true` removes multi-workspace switching and media-type tabs (Novel/Video).

### 3.2 `SplitButton` Continue Reading Bar

- Uses Material 3 Expressive 1.5 `SplitButtonLayout` (`useSplitButtonContinueBar = true`):
  - **Leading action**: One-tap resume of the most recently read manga chapter.
  - **Trailing dropdown trigger**: Opens a compact recent-reads picker (last 3–5 manga titles) or jumps to the manga details page.
- Replaces legacy multi-action floating chrome and avoids glass blur layers.

### 3.3 Expressive Controls & Shapes

- **Connected Button Groups** (`useConnectedButtonGroups = true`): Used for tightly scoped mutually exclusive switches (e.g., Library view/filter toggles, Reading mode selector, Sort direction).
- **Expressive Material Shapes** (`useExpressiveMaterialShapes = true`): Concentric rounded cards, pill badges, and distinct shape contrast between containers and interactive pills per `docs/design/material3-expressive.md`.

### 3.4 Single-Page 21-Item Settings

Pure replaces the multi-level settings hierarchy with a single scrollable page (`PureSettingsTabScreen.kt`) of **21 items** in five tonal groups:

**Sources & extensions**
1. **Extensions & repositories** (opens extension management: JAR + Mihon)
2. **Show adult manga (18+)** (Toggle)

**Appearance & language**
3. **Theme mode** (System / Light / Dark)
4. **Color palette** (5 `PureSeedPalette` seeds + wallpaper dynamic where supported)
5. **AMOLED pure black** (Toggle)
6. **Cover-adaptive tinting** (Toggle)
7. **Language** (Choice)

**Reading & downloads**
8. **Default reading mode** (Paged RTL / Paged LTR / Webtoon). It applies to manga without a recorded mode; both a choice made by hand and a detected mode are recorded and outlast a change of the default. The paged choices keep webtoon detection on; Webtoon skips detection, so all those manga open as webtoons. A stored mode that only the full app offers shows as LTR and is not rewritten until the user picks one.
9. **Double page** on landscape and unfolded screens (Toggle)
10. **Keep screen on** (Toggle, on by default)
11. **Volume button page turns** (Toggle, off by default)
12. **Background chapter checks** (Toggle)
13. **Wi-Fi only downloads** (Toggle)
14. **Download directory & options** (sub-page)

**Data & tracking**
15. **Local backup & restore** (sub-page)
16. **Cloud sync** (sub-page)
17. **Tracking accounts** (sub-page)
18. **Clear cache** (sub-page)

**Privacy & about**
19. **App lock** (Toggle)
20. **Screenshot policy** (Choice)
21. **About Kototoro Pure** (sub-page)

`PureSettingsRow` defines the title, group and search target of these rows for both the page and the settings search. A row edited here is found as this page: tapping the result closes the search, scrolls to the row and highlights it. A row that opens a sub-page is found as that sub-page and only opens it, without looking for a row there (`SettingsItem.locatesRow`).

Two more pages are reachable without a row here (`PureSettingsPolicy`): **Extension settings**, from extension management, holds the JAR priority order and the install behavior of the two supported types; **Proxy** opens from a proxy error or the settings search. Every other settings destination redirects to this page, so an entry that leads to one must be hidden or retargeted in Pure.

Sub-pages shared with the full app leave out rows that only serve novels, video, AI or unsupported extension types; `PureSettingsPolicy.hiddenSearchKeys` keeps the settings search in step. Stored values of hidden rows are not touched.

Excluded from Pure settings: Interface style switcher (locked to MD3E), Liquid Glass/backdrop controls, Novel/TTS settings, Video/Danmaku/Subtitle settings, AI Translation/OCR models, Nostr Community, Discord RPC, Spaces customization.

### 3.5 4-Control Dark Manga Reader

The Pure manga reader (`simplifiedFourControlReader = true`) stays on a distraction-free pure dark canvas (`#000000`) with a minimal overlay exposing **4 primary controls**:

1. **Top Navigation & Chapter Title** (Back + current chapter title + quick chapter list sheet)
2. **Page Scrubber** (Expressive bottom slider with page counter `current / total`)
3. **Reading Mode Quick Toggle** (Connected switch: Auto / Webtoon / RTL / LTR)
4. **Compact Reader Sheet** (Brightness/dimming, screen orientation lock, landscape/foldable double-page & cover-page/split-page toggles, crop toggle)

Landscape and foldable double-page reading preferences (`isReaderDoubleOnLandscape`, `isReaderDoubleOnFoldable`, `isReaderDoubleCoverPage`, `isReaderSplitPagesEnabled`) remain **unlocked, user-editable, and backup-restorable** in Pure (`BackupSettingsFilter.kt`). AI translation overlays, OCR buttons, community comment drawers, and video/novel controls are completely absent.

**Auto reading mode.** Detection measures one page of the chapter and has three outcomes: webtoon, paged (the default direction) or unknown. An unknown result uses the default mode for this session, stores nothing and is tried again next time. The `preferences.mode_origin` column records whether the stored mode was detected (1) or chosen by hand (2), and the sheet highlights *Auto* or the chosen mode from it. A mode stored before v97 has no origin and shows as the actual mode. Tapping *Auto* detects again from the current chapter, whatever is stored; the reader stays usable meanwhile, keeps its mode when detection fails, and a mode chosen by hand in the meantime wins (`ReaderModeSession`). With Webtoon as the default mode, *Auto* skips detection, opens the title as Webtoon and clears its stored mode, so it is detected normally once the default is paged again; the sheet says so under *Auto*.

### 3.6 Zero-Onboarding Empty State

Pure skips multi-step onboarding wizards. On a fresh install with an empty library or no enabled sources:

- **Browse / Library Empty State** presents a calm expressive card with two direct, zero-friction actions:
  1. **Install / Enable Manga Sources** (opens JAR / Mihon extension & repo management directly).
  2. **Open Local Manga** (opens folder/CBZ/ZIP/PDF directory picker directly).
- Users can begin reading local manga or add a Mihon repo in two taps without completing a setup wizard.

---

## 4. Gradle Flavor & Shared Policy Architecture

### 4.1 Gradle Product Flavors (`app/build.gradle`)

- `flavorDimensions += 'edition'`
  - `standard` (`isDefault = true`): preserves `org.skepsun.kototoro` application ID, existing task defaults, and full multi-media feature set.
  - `pure`: adds `applicationIdSuffix '.pure'` and sets `resValue 'string', 'app_name', 'Kototoro Pure'`.
- **AGP 9 Nightly Variant Selector**: `onVariants(selector().withBuildType('nightly'))` replaces `selector().withName('nightly')` so both `standardNightly` and `pureNightly` receive date-generated `versionCode` (`yyMMdd`) and `versionName` (`NyyyyMMdd`).
- **Parallel-Install Collision Prevention**:
  - `sync_authority_history`, `sync_authority_favourites`, and `account_type_sync` are generated per variant in `androidComponents.onVariants` from `variant.applicationId` (removing hardcoded duplicates from `constants.xml`):
    - `standardRelease`: `org.skepsun.kototoro.{history,favourites}` / `org.kototoro.sync` (100% backwards-compatible)
    - `standardDebug`: `org.skepsun.kototoro.debug.{history,favourites}` / `org.kototoro.debug.sync`
    - `standardNightly`: `org.skepsun.kototoro.nightly.{history,favourites}` / `org.kototoro.nightly.sync`
    - `pureRelease`: `org.skepsun.kototoro.pure.{history,favourites}` / `org.kototoro.pure.sync`
    - `pureDebug`: `org.skepsun.kototoro.pure.debug.{history,favourites}` / `org.kototoro.pure.debug.sync`
    - `pureNightly`: `org.skepsun.kototoro.pure.nightly.{history,favourites}` / `org.kototoro.pure.nightly.sync`
- **Macrobenchmark**: `macrobenchmark/build.gradle` declares `missingDimensionStrategy 'edition', 'standard'` so benchmark configuration continues resolving against the default edition cleanly.
- **Shared UI String ID Generation**: `GenerateAndroidUiStringIdsTask` and `:core-ui:verifyUiStrings` scan `src/standard/kotlin` and `src/pure/kotlin` in addition to `core-ui/src/commonMain/kotlin` and `app/src/main/kotlin`.

### 4.2 Shared Policy & Platform Entrypoints (CMP Boundary)

Following [CMP Shared UI Guidelines](../architecture/shared-ui-guidelines.md):

- **Shared (`core-ui/src/commonMain`)**:
  - `org.skepsun.kototoro.core.ui.edition.UiEditionPolicy` (`@Immutable` capability flags + `Standard` / `Pure` presets + `LocalUiEditionPolicy`).
  - `org.skepsun.kototoro.core.ui.theme.MaterialKolorScheme` (`buildMaterialKolorScheme`, `buildCoverTintedGradientColors`, `PureSeedPalette`).
- **Android Flavor Wiring (`app/src/{standard,pure}/kotlin`)**:
  - `org.skepsun.kototoro.core.edition.EditionProfile` exposes compile-time `isPure` and `uiPolicy` (`UiEditionPolicy.Standard` vs `UiEditionPolicy.Pure`), provided into `LocalUiEditionPolicy` at the Compose theme root.
- **Pure Manifest (`app/src/pure/AndroidManifest.xml`)**:
  - Drops external video MIME `<queries>`, TTS, TVBox, and Aniyomi extension queries.
  - Replaces `UnifiedSourcesActivity`'s intent filter to drop `aniyomi://add-repo` and `anikku://add-repo` while retaining `kototoro://add-repo` and `tachiyomi://add-repo`.

### 4.3 Pure Preference Locks & Details/Grid Refinements (`AppSettings.kt`)

Pure enforces read-through preference locks in `AppSettings.kt` (verified by `AppSettingsPureLockTest.kt`) so legacy or restored Standard preferences cannot drift Pure's UX:

- **Selectable List Layouts (`ListModePolicy`)**: Not locked. Each page offers `LIST`, `DETAILED_LIST`, `GRID` and `COMPACT_GRID`, starts as `COMPACT_GRID`, and stores its layout and grid size under its own `ListDisplaySection`. The movie-poster layouts are not offered; a stored `MOVIE_GRID` is read as `GRID` and `COMPACT_MOVIE_GRID` as `COMPACT_GRID`. `core/prefs/ListModePolicy.kt` is the only place that holds the choices, defaults and this mapping (verified by `ListModePolicyTest`).
  - The grid-size slider is shown only while a grid layout is selected.
  - The browse home is made of horizontal rails and offers no layout choice; the tracking-site category lists opened from it do (section `BROWSE`).
  - Records shows a single display-options button instead of the ⋮ menu, whose other entries do nothing there. Its timeline is the page's `DETAILED_LIST` and stays until another layout is picked. Segments map to the `HISTORY`, `UPDATED` and `LOCAL` sections; All and Bookmarks share `FEED`.
  - Pure has no general layout: `listMode` ignores a stored value, so pages without a choice keep `COMPACT_GRID`. `BackupSettingsFilter.kt` restores the per-page layouts, sizes and extra card info, the source health banner and the browse row count from Pure's own backups. A new setting that Pure can edit has to be added there.
- **Details Half-Screen Panorama & Compact Summary Cards**: `isPanoramaCoverEnabled`, `isDetailsPanoramaLimitedToInfoCardMidpoint`, and `isDetailsSummaryCardsEnabled` are locked to `true` in Pure so manga details keep the half-screen cover-tinted panorama header and tight summary info cards below the cover (still with zero Liquid Glass / `:backdrop` blur).
- **Unlocked User Preferences**: Theme mode, AMOLED pure black, `PureSeedPalette`, cover-adaptive tinting, and landscape/foldable double-page reader settings (`isReaderDoubleOnLandscape`, `isReaderDoubleOnFoldable`, `isReaderDoubleCoverPage`, `isReaderSplitPagesEnabled`) remain fully editable and included in `BackupSettingsFilter.kt`.

### 4.3.1 Library Content Boundary (`PureContentPolicy`)

One policy decides which works and sources may live in Pure's database: backup restore, Mihon/Aniyomi/Usagi imports, Google Drive, the sync server and the start-up clean-up all use `core/edition/PureContentPolicy`.

- Ecosystems Pure cannot run are recognised by source key prefix, parser (JAR) sources by the installed, stored or recorded (`source_origins`) content type. Undecidable sources are kept.
- `PureLibraryGuard.purgeUnsupportedWorks` removes such works left by older builds. It deletes rows for real: a `deleted_at` tombstone would propagate to the full app.
- `PureDriveSnapshotPartition` keeps the full app's novels and videos in the Drive file, because Pure's upload is built from its own database.

### 4.3.2 Sync Boundary with the Full App

The two editions share the library and never the settings; Pure also takes over repositories and extensions it lacks from Drive. The application id inside a backup decides who wrote it (`BackupEdition`); file names only decide who lists and trims it.

| Channel | Shared | Kept apart | Deletions |
| --- | --- | --- | --- |
| WebDAV | Categories, favourites, history, bookmarks, statistics, tracking (`CrossEditionRestore.LIBRARY_SECTIONS`), always merged | Remote files: `kototoro-pure-work-v*.purebk` for Pure, `kototoro-v3-work-v*.zip` for the full app. Each trims and clears only its own. Settings, reader grid, source switches, extension repositories and groups | Not carried: a backup holds no tombstones |
| Local ZIP | Same as WebDAV | Same as WebDAV. Copies in a shared folder: `kototoro_pure-*.bk.zip` and `kototoro_*.bk.zip` | Not carried |
| Google Drive | Categories, favourites, history, statistics, update feed and tracking links in the library file, manga only on Pure's side | In the library file: source states, repositories, JSON sources, extension packages and the `config` map (unused by current apps). Pure returns them as Drive had them and only takes over manga repositories and extensions it lacks, see below. Settings file: `kototoro_pure_sync_settings_v1.json` for Pure, `kototoro_sync_settings_v1.json` for the full app. Pure's "clear remote" deletes only its settings file | Carried both ways. A category Pure deleted stays on Drive while any active favourite is left in it; one that Drive never held is not mentioned there |
| Legacy sync server | Favourites, history | Pure does not upload category deletions and ignores deleted categories the server sends back | Carried, except categories from Pure. The code currently suppresses this channel |
| Local network | History | Everything else | Not carried for categories |

- **Automatic WebDAV restore** merges this edition's backups it has not merged yet, then the other's newest, and uploads once under its own name, also when there was nothing to merge. A backup this device has merged or uploaded is not restored again; one older than the newest only adds missing categories and bookmarks. It looks at the server again right before uploading and merges what arrived in between. If its own newest backup cannot be read or some of its records cannot be stored, it does not upload, tries up to three times and tells the user. The other edition's backup being unreadable does not stop the daily upload; it is tried again the same day, without a second upload. With the automatic restore on, it also makes the periodical WebDAV upload; local and Telegram copies do not wait for it.
- **Trimming** after an upload removes only backups this device has merged or uploaded, never the one just uploaded (`WebDavSyncState`, stored outside backups). Only one WebDAV restore or upload runs at a time, on the connection set when it starts. What was merged counts for one address, path and account, and is forgotten before a restore replaces the library.
- **WebDAV settings stay with the device.** A restore from WebDAV keeps this device's connection, switches, interval and count; a backup file restored on a new phone brings them along (full app only).
- **Manual restore** of the other edition's backup offers merge only and names the origin. "Latest" means this edition's backup and falls back to the other's.
- **`.purebk`** instead of `.zip`: released full apps treat any unknown `.zip` as an old backup they may offer to restore. They ignore other extensions. Desktop and iOS do not list Pure's files either.
- **Category numbers.** Drive matches categories by number, and both apps used to count 1, 2, 3. Before each merge `CategoryReconciliation` compares Pure's categories with Drive's by number and creation time, then by title: a different category under the same number moves to a free one, a category with the same title joins Drive's. Favourites move in the same transaction; the default category, hidden categories, covers, folder orders and widgets follow through a journal (`PureCategoryReconciler`). New categories in Pure get numbers from 1,000,000 up (`PureCategoryIds`), so categories both apps create offline do not meet.
- **Repositories and extensions from the full app.** Without them a fresh Pure would show favourites it cannot open. On each Drive sync `PureSourceImport` adds JAR and Mihon repositories and packages Pure does not have. It never updates or removes one and never writes to the full app's part. What the user removed in Pure stays away: repositories through `RepositoryRemovalLog`, packages through `ExtensionRemovalLog` and a list of packages seen at earlier syncs, which is kept out of Android's backup because that restores preferences without the packages. Source switches are not taken over, so new sources start switched off like after any install.
- **Several Pure devices** share source switches the user changed, extension repositories and their removals through Pure's settings file, if settings sync is on. Extension packages are not copied between them; each device takes over the full app's.
- **Early Pure builds** uploaded under the full app's name. The application id identifies those files on restore, but the full app may still trim them.

### 4.4 Pure APK Native & Asset Slimming (`app/build.gradle`)

Because `pure` is manga-only (no AI/OCR/Translation/Super-Resolution, Video, Torrent, or Nostr runtimes), `app/build.gradle` strips unused native libraries, model/shader assets, and desktop packaging metadata exclusively from `variant.flavorName == 'pure'` while leaving `standard` 100% untouched:

- **Flavor-Scoped Native-Only Dependencies**:
  - `libs/tokenizer-native-0.38.0.aar` moved to `standardImplementation` (native-only AAR with empty `classes.jar`).
  - `libs/jlibtorrent-android-{arm,arm64,x86,x86_64}-2.0.12.9.jar` moved to `standardRuntimeOnly`.
- **Variant Packaging Exclusions (`variant.flavorName == 'pure'`)**:
  - Clears `variant.packaging.jniLibs.pickFirsts` for `pure` (AGP evaluates `pickFirsts` before `excludes`) so `libc++_shared.so` is excluded cleanly.
  - **Retained `.so` libraries (7 per ABI, 5.20 MiB compressed / 11.78 MiB uncompressed on `arm64-v8a`)**:
    `libimagedecoder.so`, `libconscrypt_jni.so`, `libarchive-jni.so`, `libavif_android.so`, `libzstd-kmp.so`, `libandroidx.graphics.path.so`, `libquickjs.so`.
    `readelf -d` across all 4 ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) verified none of these libraries declare `DT_NEEDED` on `libc++_shared.so`.
  - **Stripped `.so` libraries (17 per ABI on `arm64-v8a`)**:
    - AI / OCR / Translation / SR: `libonnxruntime.so`, `libonnxruntime4j_jni.so`, `libtranslate_jni.so`, `librealesrgan_ncnn.so`, `libmlkit_google_ocr_pipeline.so` (`libmlkit*.so`), `libdjl_tokenizer.so`, `liblanguage_id_l2c_jni.so`.
    - Video / Torrent / Nostr: `libjlibtorrent*.so`, `libavcodec.so`, `libavformat.so`, `libavutil.so`, `libswscale.so`, `libswresample.so`, `libass.so`, `libasskt.so`, `libmedia3ext.so`, `libmpv*.so`, `libsecp256k1*.so`.
    - C++ shared runtime: `libc++_shared.so`.
  - **Stripped Assets (`variant.androidResources.ignoreAssetsPatterns`, −3.46 MiB compressed / −4.96 MiB uncompressed)**:
    `!mlkit-google-ocr-models` (48 files), `!tflite_langid*` (1 file), `!shaders` (28 Anime4K & Media3 GLSL shader files).
  - **Stripped Packaging Resources (`variant.packaging.resources.excludes`, −0.75 MiB compressed / −2.63 MiB uncompressed)**:
    `com/sun/jna/**`, `nlp/**`, `native/lib/tokenizers.properties`, `native/lib/sentencepiece.properties`.

| `app-pure-arm64-v8a-debug.apk` Metric | Before | After | Delta |
| --- | --- | --- | --- |
| Clean compressed APK payload | 148.83 MiB (156,058,725 B) | **105.39 MiB** (110,511,672 B) | **−43.44 MiB (−29.2%)** |
| APK file size on disk | ~150 MiB clean (173.45 MiB incremental) | **105.91 MiB** (111,058,400 B) | **−44+ MiB** |
| Native `lib/arm64-v8a/` | 24 files · 44.35 MiB comp / 105.34 MiB uncomp | **6 files** · 5.13 MiB comp / 11.03 MiB uncomp | **−18 files · −39.22 MiB comp** |
| `assets/` | 82 files · 3.52 MiB comp / 5.13 MiB uncomp | **5 files** · 0.06 MiB comp / 0.17 MiB uncomp | **−77 files · −3.46 MiB comp** |
| `com/sun/jna/**`, `nlp/**`, `native/` | 17 files · 0.75 MiB comp / 2.63 MiB uncomp | **0 files** | **−17 files · −0.75 MiB comp** |

#### Release pass: languages, keep rules and unreachable code

Measured on the signed `app-pure-arm64-v8a-release.apk` (same debug certificate and v2 signature on both sides):

| Metric | Before | After | Delta |
| --- | --- | --- | --- |
| APK file | 39,950,714 B | **22,816,039 B** | **−17,134,675 B (−42.9%)** |
| `resources.arsc` (stored) | 17,984,776 B | 3,823,772 B | −14,161,004 B |
| `classes*.dex` uncompressed | 34,901,408 B | 27,591,428 B | −7,309,980 B |
| `classes*.dex` compressed | 15,226,815 B | 12,448,212 B | −2,778,603 B |

- **Languages**: `pureLocaleFilters` in `app/build.gradle` (variant `localeFilters`, so library translations are filtered
  too) keeps default English plus `ar`, `de`, `es`, `fr`, `in`, `it`, `ja`, `ko`, `pt-rBR` (with `pt`), `ru`, `tr`, `vi`,
  `zh`, `zh-rCN` and `zh-rTW`. This step alone took the APK to 26,421,910 B. Almost every translation in the repository
  is 82–86% complete (Simplified Chinese 98%), so completeness does not separate them; the list was chosen by audience.
  The sources stay in `res/values-*` for `standard`. `src/pure/res/xml/locales_config.xml` offers the same languages in
  the system and in-app pickers (`PureLocalesTest` compares the two lists). A removed system language falls back to the
  next system language or English; a stored choice that is no longer offered shows its base language or "follow system".
- **ML Kit** (`com.google.mlkit`, `com.google.android.datatransport`) is excluded from the Pure runtime classpath. Its own
  keep rules held the whole text pipeline although the native libraries were already gone. Shared code still compiles
  against it, and R8 fails the build on a missing class if Pure ever reaches that code again.
- **Unreachable features** return early behind `EditionProfile.isPure` (a `const`; in `standard` the compiler drops the
  guard, leaving at most a `nop` or an equivalent boolean branch): JSON/Legado/TVBox/LNReader, Aniyomi, IReader, Tsundoku and Cloudstream repositories, page translation, super
  resolution, model downloads and the novel/video download paths. The details page no longer offers its ML Kit
  translate action, which could not work without the stripped libraries.
- **Settings pages** that `PureSettingsPolicy` blocks are dropped with `-assumenosideeffects` rules in
  `proguard-rules-pure.pro`, because guards inside composables would change what the Compose compiler emits for `standard`.
  Allowing a page in the policy requires deleting its rule; `PureR8RulesTest` fails otherwise.
- **Narrowed keep rules**: `io.reactivex.**` (RxJava 2/3; Mihon's ABI is RxJava 1, `rx.**`), the host-only
  `org.skepsun.kototoro.core.parser.**`, `eu.kanade.tachiyomi.animesource.**` and `eu.kanade.tachiyomi.torrentutils.**`
  are no longer kept. All other extension ABI packages stay kept in full.
- **ABI check**: 244 Keiyoushi Mihon APKs, a UMA (Tsuki) JAR, a Kotatsu-Redo JAR and a kototoro-parsers JAR were linked
  against the old and new dex. No host class, method or field they reference went missing, and no public or protected
  member of the kept ABI packages disappeared.
- **QuickJS is kept**: Mihon extensions link against `app.cash.quickjs.QuickJs`, which delegates to quickjs-kt
  (`com.dokar.quickjs`, `libquickjs.so`, 375 KB compressed). The first slimming pass had dropped it, which broke such
  extensions; the tables above predate its return. With QuickJS and the sync work the APK is **23,373,462 B** (−41.5%).
- **Files**: `_venera_.js`, commons-codec phonetic tables, `ai/djl/**`, `cv/**`, `META-INF/native-image/**` and
  `log4j.properties`. License texts and the ruler font (`fonts/oxanium_digits.ttf`) stay.
- **Left in place**: `kotlin-reflect` internals (about 0.7 MB of dex; none of the sampled plugins use them, but Mihon ships
  the library) and epublib (reachable through local EPUB import). Sparse `resources.arsc` needs API 32, and
  `AndroidUiStrings` resolves names with `getIdentifier`, so resource names are not collapsed.

---

## 5. Four-Phase Rollout Plan

1. **Phase 1 — Foundation & HCT Monet Engine (Current)**:
   - Branch `feat/kototoro-pure` from `origin/devel`.
   - Design spec (`docs/design/kototoro-pure-edition.md`).
   - Gradle `edition` flavors (`standard` / `pure`), AGP 9 nightly selector fix, collision-free per-variant sync authorities/account types, `macrobenchmark` dimension strategy.
   - `material-kolor-core:6.1.0` in `:core-ui`, `UiEditionPolicy` + `LocalUiEditionPolicy`, `MaterialKolorScheme` + `PureSeedPalette` + `buildCoverTintedGradientColors` + JVM unit tests.
   - `EditionProfile` per flavor and `app/src/pure/AndroidManifest.xml`.
2. **Phase 2 — Theme Integration, Pure Source Filtering & 4-Tab Shell**:
   - Wire `EditionProfile.uiPolicy` into `KototoroTheme` (`LocalUiEditionPolicy`, locked MD3E 1.5, MaterialKolor HCT Monet scheme, zero `:backdrop` blur).
   - Restrict source discovery/repositories/extension UI to JAR + Mihon + Local Manga when `EditionProfile.isPure` is true.
   - Implement 4-tab navigation (`浏览/作品库/记录/设置`) + detached circular Search FAB + MD3E 1.5 `SplitButton` Continue Reading bar.
3. **Phase 3 — Single-Page 14-Item Settings, Cover-Adaptive Details & 4-Control Reader**:
   - Implement Pure single-page 14-item settings screen with seed palette & AMOLED controls.
   - Apply cover-adaptive HCT gradient tinting to manga details & hero headers.
   - Implement the simplified 4-control dark manga reader overlay.
4. **Phase 4 — Zero-Onboarding Empty States, Verification & Release Readiness**:
   - Replace setup wizard with zero-onboarding empty states on Pure first launch.
   - Verify parallel installation (`standardDebug` + `pureDebug`) on device/emulator, audit APK size/manifest/sync authorities, and finalize CI flavor tasks.
