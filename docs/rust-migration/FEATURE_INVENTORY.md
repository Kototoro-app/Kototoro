# FEATURE_INVENTORY.md — KEEP / REMOVE / REWRITE Matrix

Categorization derived from actual inspection of `Kototoro-app/Kototoro` at commit `f0b4d546853d7f0c0471dfbef51e6ded76e05852` (v2.7.4).

## KEEP / REWRITE (Pure Rust — Manga, Manhwa, Manhua, Webtoons, Comics)

| Feature | Upstream Location | Rust Target Crate | Notes |
| :--- | :--- | :--- | :--- |
| Manga / Manhwa / Manhua / Webtoon / Comic models | `parser-api`, `core-domain` | `crates/manga` | Drop `NOVEL`, `HENTAI_NOVEL`, `VIDEO`, `HENTAI_VIDEO` variants |
| Manga metadata (title, alt_title, rating, nsfw, state, authors, tags, description, cover) | `core-db/MangaEntity.kt` | `crates/manga`, `crates/database` | Preserve exact SQLite column names where compatible |
| Chapter listings & natural sorting | `core-db/ChapterEntity.kt`, `core-local/LocalFormats.kt` | `crates/manga`, `crates/database` | Includes `NaturalOrder` alphanumeric comparator |
| Library, Favorites, Categories, Folders, Pinning | `core-db/FavouriteEntity.kt`, `core-library` | `crates/database`, `crates/ui` | Drop unused media Spaces for non-manga types |
| Reading History & Reading Progress (`page`, `scroll`, `percent`, `furthest_chapter_id`) | `core-db/HistoryEntity.kt` | `crates/database`, `crates/reader` | Drop `parent_chapter_id` EPUB comment semantics |
| Bookmarks | `core-db/BookmarkEntity.kt` | `crates/database` | Page-level manga bookmarks |
| Manga Source Abstraction & Discovery / Browse / Search | `core-source`, `parser-api` | `crates/sources`, `crates/network`, `crates/parser` | Async HTTP/JSON + HTML scraping traits |
| MangaDex Public API v5 source | Source ecosystem | `crates/sources` | Native Rust REST client (real API, no fake data) |
| Local Manga / CBZ / ZIP / Folder Reader | `core-local` | `crates/sources`, `crates/downloads` | Supports JPG, PNG, WebP, GIF, BMP + `ComicInfo.xml` |
| HTML Parsing Helpers | `parser-api`, `jsoup` usage | `crates/parser` | `scraper` / CSS selector extraction + HTML cleanup |
| Manga Reader (Vertical, Webtoon, LTR, RTL, Single, Double-page) | `reader-core` | `crates/reader`, `crates/ui` | Preloading window, progress snapshot, zoom/pan |
| Image Decoding, Caching & Texture Management | `reader-core/image`, Coil | `crates/image_engine`, `crates/cache` | Bounded LRU memory + disk cache for 4 GB RAM devices |
| Download Manager (queue, pause, resume, retry, offline reading, progress) | `app` WorkManager downloads | `crates/downloads` | Persistent SQLite/file queue + offline chapter layout |
| Application Settings (AMOLED theme, reader defaults, cache limit, downloads dir) | `app` preferences | `crates/settings` | JSON/SQLite persisted settings |
| Minimal Android Native Activity & Lifecycle | `app` | `crates/android` | `android-activity` (`native-activity`), minimal manifest |

## REMOVE (Unrelated to Manga & Comics — Eliminated Completely)

| Feature / Module | Upstream Location | Reason |
| :--- | :--- | :--- |
| Video streaming & ExoPlayer/Media3/FFmpeg/libass | `app`, `desktop-player`, `libs.versions.toml` | Video/anime out of scope |
| Anime4K / NCNN / RealCUGAN super-resolution | `app` native/assets | Heavy GPU/CPU video feature |
| Danmaku overlay engine | `bytedance-danmaku-render-engine` | Video streaming feature |
| DLNA casting & LAN pairing | `native-lan-pairing`, `CHANGE_WIFI_MULTICAST_STATE` | Non-manga feature |
| Light novels, web novels, EPUB, TXT reader | `reader-novel`, `epublib`, `EpubChapterMappingEntity`, `NovelMarkingEntity` | Novel/EPUB out of scope |
| TVBox / Apple CMS video sources | `source-tvbox` | Video out of scope |
| CloudStream3 plugins & NewPipeExtractor | `cloudstream-*`, `newpipe-extractor` | Video/YouTube out of scope |
| Legado novel sources | `source-legado` | Novel out of scope |
| Local OCR & ML translation (MLKit, PaddleOCR, ONNX, OpenCV, DJL) | `app`, `libs.versions.toml` | Huge binary bloat (>100 MB), outside core rewrite scope |
| Nostr community indexer & secp256k1 | `community-indexer`, `core-net` | Social/community feature out of scope |
| Telegram backup bot & Google Play Services Auth | `app`, `gmsAuth` | Unnecessary external account integrations |
| Liquid-glass backdrop shaders | `backdrop` | Unnecessary GPU overhead on Mali-G52 |
| Desktop / iOS / macOS KMP modules | `desktop-*`, `ios*`, `mihon-*` | Android `arm64-v8a` primary target |
| DEX converter & JVM extension APK loader | `dex-convert`, `parser-host`, `source-host` | Requires JVM/ART runtime; excluded from pure-Rust app |
| ACRA, LeakCanary, CameraX, ZXing | `libs.versions.toml` | Unused non-manga/debug libraries |
