//! Application controller wiring Tokio, SQLite, sources, caches, downloads, reader, and UI.

use anyhow::Result;
use chrono::Utc;
use kototoro_cache::{DiskCache, MemoryCache};
use kototoro_database::Database;
use kototoro_downloads::DownloadManager;
use kototoro_image_engine::decode_image_bytes;
use kototoro_manga::{Bookmark, Chapter, DownloadTask, HistoryEntry, Manga, SortOrder};
use kototoro_network::HttpClient;
use kototoro_reader::{NavigationEvent, ReaderState};
use kototoro_settings::AppSettings;
use kototoro_sources::local::read_zip_entry_bytes;
use kototoro_sources::{LocalSource, MangaDexSource, SourceRegistry};
use kototoro_ui::{apply_theme, render_app, LibrarySection, NavTab, UiAction, ViewModel};
use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::sync::{mpsc, Arc};
use std::time::Duration;

enum AppEvent {
    CatalogLoaded(Result<Vec<Manga>>),
    ChaptersLoaded {
        manga_id: i64,
        result: Result<Vec<Chapter>>,
    },
    PagesLoaded {
        manga: Box<Manga>,
        chapter: Box<Chapter>,
        initial_page: usize,
        result: Result<Vec<kototoro_manga::MangaPage>>,
    },
    ImageDecoded {
        url: String,
        width: u32,
        height: u32,
        rgba: Vec<u8>,
    },
    ImageFailed {
        url: String,
    },
    Status(String),
    DownloadsChanged,
}

pub struct KototoroApp {
    rt: tokio::runtime::Runtime,
    data_dir: PathBuf,
    db: Arc<Database>,
    settings: AppSettings,
    mem_cache: Arc<MemoryCache>,
    disk_cache: Arc<DiskCache>,
    http: HttpClient,
    sources: Arc<SourceRegistry>,
    downloads: Arc<DownloadManager>,
    events_tx: mpsc::Sender<AppEvent>,
    events_rx: mpsc::Receiver<AppEvent>,

    tab: NavTab,
    library_section: LibrarySection,
    library_query: String,
    favourites: Vec<Manga>,
    history: Vec<(Manga, HistoryEntry)>,
    bookmarks_count: usize,

    source_list: Vec<(String, String)>,
    selected_source: String,
    discover_query: String,
    discover_sort: SortOrder,
    discover_results: Vec<Manga>,
    discover_loading: bool,

    selected_manga: Option<Manga>,
    selected_is_fav: bool,
    chapters: Vec<Chapter>,
    chapters_loading: bool,

    reader: Option<ReaderState>,
    download_list: Vec<DownloadTask>,
    status_message: Option<String>,
    textures: HashMap<String, egui::TextureHandle>,
    inflight_images: HashSet<String>,
}

impl KototoroApp {
    pub fn new(data_dir: PathBuf, cc: &eframe::CreationContext<'_>) -> Result<Self> {
        std::fs::create_dir_all(&data_dir)?;
        let settings = AppSettings::load_or_default(&data_dir.join("settings.json"));
        apply_theme(&cc.egui_ctx, settings.amoled_pure_black);

        let db = Arc::new(Database::open(&data_dir.join("kototoro.db"))?);
        let mem_cache = Arc::new(MemoryCache::new(
            settings.memory_cache_limit_mb * 1024 * 1024,
        ));
        let disk_cache = Arc::new(DiskCache::new(
            data_dir.join("image_cache"),
            settings.disk_cache_limit_mb * 1024 * 1024,
        )?);
        let downloads = Arc::new(DownloadManager::new(
            data_dir.join("downloads"),
            db.clone(),
        )?);
        let http = HttpClient::new(Duration::from_secs(20))?;
        let local_root = data_dir.join("local_manga");
        let _ = std::fs::create_dir_all(&local_root);

        let sources = Arc::new(SourceRegistry::new(vec![
            Arc::new(MangaDexSource::new(http.clone())),
            Arc::new(LocalSource::new(local_root)),
        ]));
        let source_list: Vec<(String, String)> = sources
            .list()
            .iter()
            .map(|s| (s.id().to_string(), s.name().to_string()))
            .collect();

        let (events_tx, events_rx) = mpsc::channel();
        let rt = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .build()?;

        let mut app = Self {
            rt,
            data_dir,
            db,
            settings,
            mem_cache,
            disk_cache,
            http,
            sources,
            downloads,
            events_tx,
            events_rx,
            tab: NavTab::Library,
            library_section: LibrarySection::Favorites,
            library_query: String::new(),
            favourites: Vec::new(),
            history: Vec::new(),
            bookmarks_count: 0,
            source_list,
            selected_source: "mangadex".to_string(),
            discover_query: String::new(),
            discover_sort: SortOrder::Popularity,
            discover_results: Vec::new(),
            discover_loading: false,
            selected_manga: None,
            selected_is_fav: false,
            chapters: Vec::new(),
            chapters_loading: false,
            reader: None,
            download_list: Vec::new(),
            status_message: None,
            textures: HashMap::new(),
            inflight_images: HashSet::new(),
        };
        app.refresh_library();
        app.refresh_downloads();
        Ok(app)
    }

    fn refresh_library(&mut self) {
        self.favourites = self.db.list_favourites(None, "").unwrap_or_default();
        self.history = self.db.list_history(50).unwrap_or_default();
        self.bookmarks_count = self.db.list_bookmarks().map(|b| b.len()).unwrap_or(0);
    }

    fn refresh_downloads(&mut self) {
        self.download_list = self.downloads.list().unwrap_or_default();
    }

    fn drain_events(&mut self, ctx: &egui::Context) {
        while let Ok(ev) = self.events_rx.try_recv() {
            match ev {
                AppEvent::CatalogLoaded(res) => {
                    self.discover_loading = false;
                    match res {
                        Ok(list) => {
                            self.discover_results = list;
                            self.status_message = None;
                        }
                        Err(e) => self.status_message = Some(format!("Source error: {e}")),
                    }
                }
                AppEvent::ChaptersLoaded { manga_id, result } => {
                    if self.selected_manga.as_ref().map(|m| m.id) == Some(manga_id) {
                        self.chapters_loading = false;
                        match result {
                            Ok(ch) => {
                                let _ = self.db.upsert_chapters(manga_id, &ch);
                                self.chapters = ch;
                            }
                            Err(e) => self.status_message = Some(format!("Chapters error: {e}")),
                        }
                    }
                }
                AppEvent::PagesLoaded {
                    manga,
                    chapter,
                    initial_page,
                    result,
                } => match result {
                    Ok(pages) if !pages.is_empty() => {
                        let _ = self.db.upsert_manga(&manga);
                        self.reader = Some(ReaderState::new(
                            manga.id,
                            chapter.id,
                            chapter.title,
                            pages,
                            initial_page,
                            self.settings.default_reader_mode,
                            self.settings.auto_next_chapter,
                        ));
                        self.persist_reader_history();
                        self.status_message = None;
                    }
                    Ok(_) => self.status_message = Some("No pages found for chapter.".into()),
                    Err(e) => self.status_message = Some(format!("Page load error: {e}")),
                },
                AppEvent::ImageDecoded {
                    url,
                    width,
                    height,
                    rgba,
                } => {
                    self.inflight_images.remove(&url);
                    let img = egui::ColorImage::from_rgba_unmultiplied(
                        [width as usize, height as usize],
                        &rgba,
                    );
                    let handle = ctx.load_texture(url.clone(), img, egui::TextureOptions::LINEAR);
                    self.textures.insert(url, handle);
                }
                AppEvent::ImageFailed { url } => {
                    self.inflight_images.remove(&url);
                }
                AppEvent::Status(msg) => self.status_message = Some(msg),
                AppEvent::DownloadsChanged => self.refresh_downloads(),
            }
        }
    }

    fn persist_reader_history(&self) {
        if let Some(r) = &self.reader {
            let _ = self.db.record_history(&HistoryEntry {
                manga_id: r.manga_id,
                chapter_id: r.chapter_id,
                furthest_chapter_id: r.chapter_id,
                page: r.current_page as i32,
                scroll: r.scroll_offset,
                percent: r.progress_percent(),
                chapters_count: self.chapters.len() as i32,
                created_at: 0,
                updated_at: Utc::now().timestamp_millis(),
            });
        }
    }

    fn request_image(&mut self, url: String, ctx: &egui::Context) {
        if self.textures.contains_key(&url) || self.inflight_images.contains(&url) {
            return;
        }
        self.inflight_images.insert(url.clone());

        let tx = self.events_tx.clone();
        let mem = self.mem_cache.clone();
        let disk = self.disk_cache.clone();
        let http = self.http.clone();
        let max_dim = self.settings.max_image_dimension;
        let egui_ctx = ctx.clone();

        self.rt.spawn(async move {
            let bytes = if let Some(path) = url.strip_prefix("file://") {
                std::fs::read(path).ok()
            } else if let Some(rest) = url.strip_prefix("zip://") {
                rest.split_once('#')
                    .and_then(|(zp, entry)| read_zip_entry_bytes(Path::new(zp), entry).ok())
            } else if let Some(cached) = mem.get(&url) {
                Some(cached)
            } else if let Some(cached) = disk.get(&url) {
                mem.put(url.clone(), cached.clone());
                Some(cached)
            } else {
                let referer = if url.contains("mangadex") {
                    Some("https://mangadex.org/")
                } else {
                    None
                };
                match http.get_bytes(&url, referer).await {
                    Ok(b) => {
                        mem.put(url.clone(), b.clone());
                        let _ = disk.put(&url, &b);
                        Some(b)
                    }
                    Err(_) => None,
                }
            };

            let Some(raw) = bytes else {
                let _ = tx.send(AppEvent::ImageFailed { url });
                return;
            };

            let decoded = tokio::task::spawn_blocking(move || decode_image_bytes(&raw, max_dim))
                .await
                .ok()
                .and_then(Result::ok);

            if let Some(img) = decoded {
                let _ = tx.send(AppEvent::ImageDecoded {
                    url,
                    width: img.width,
                    height: img.height,
                    rgba: img.rgba,
                });
                egui_ctx.request_repaint();
            } else {
                let _ = tx.send(AppEvent::ImageFailed { url });
            }
        });
    }

    fn handle_actions(&mut self, actions: Vec<UiAction>, ctx: &egui::Context) {
        for action in actions {
            match action {
                UiAction::SwitchTab(t) => {
                    self.tab = t;
                    self.selected_manga = None;
                    if t == NavTab::Library {
                        self.refresh_library();
                    } else if t == NavTab::Downloads {
                        self.refresh_downloads();
                    }
                }
                UiAction::OpenManga(manga) => {
                    let is_fav = self.db.is_favourite(manga.id).unwrap_or(false);
                    let cached_chapters = self.db.get_chapters(manga.id).unwrap_or_default();
                    let src = self.sources.get(&manga.source);
                    let manga_id = manga.id;
                    let lang = self.settings.preferred_language.clone();
                    self.selected_manga = Some(manga.clone());
                    self.selected_is_fav = is_fav;
                    self.chapters = cached_chapters;
                    if let Some(source) = src {
                        self.chapters_loading = self.chapters.is_empty();
                        let tx = self.events_tx.clone();
                        let egui_ctx = ctx.clone();
                        self.rt.spawn(async move {
                            let res = source.chapters(&manga, &lang).await;
                            let _ = tx.send(AppEvent::ChaptersLoaded {
                                manga_id,
                                result: res,
                            });
                            egui_ctx.request_repaint();
                        });
                    }
                }
                UiAction::BackFromDetails => {
                    self.selected_manga = None;
                    self.refresh_library();
                }
                UiAction::ToggleFavourite(manga) => {
                    if self.selected_is_fav {
                        let _ = self.db.remove_favourite(manga.id, 1);
                        self.selected_is_fav = false;
                    } else {
                        let _ = self.db.add_favourite(&manga, 1);
                        self.selected_is_fav = true;
                    }
                    self.refresh_library();
                }
                UiAction::OpenChapter {
                    manga,
                    chapter,
                    initial_page,
                } => {
                    let offline =
                        self.downloads
                            .offline_pages(&chapter.source, manga.id, chapter.id);
                    if !offline.is_empty() {
                        let _ = self.db.upsert_manga(&manga);
                        self.reader = Some(ReaderState::new(
                            manga.id,
                            chapter.id,
                            chapter.title,
                            offline,
                            initial_page,
                            self.settings.default_reader_mode,
                            self.settings.auto_next_chapter,
                        ));
                        self.persist_reader_history();
                        continue;
                    }
                    if let Some(source) = self.sources.get(&chapter.source) {
                        let tx = self.events_tx.clone();
                        let egui_ctx = ctx.clone();
                        self.status_message = Some("Loading chapter pages…".into());
                        self.rt.spawn(async move {
                            let res = source.pages(&chapter).await;
                            let _ = tx.send(AppEvent::PagesLoaded {
                                manga: Box::new(manga),
                                chapter: Box::new(chapter),
                                initial_page,
                                result: res,
                            });
                            egui_ctx.request_repaint();
                        });
                    }
                }
                UiAction::CloseReader => {
                    self.persist_reader_history();
                    self.reader = None;
                    self.refresh_library();
                }
                UiAction::ReaderStepForward => {
                    let mut nav = NavigationEvent::None;
                    if let Some(r) = &mut self.reader {
                        nav = r.step_forward();
                    }
                    self.persist_reader_history();
                    if nav == NavigationEvent::NextChapter {
                        self.open_adjacent_chapter(1, ctx);
                    }
                }
                UiAction::ReaderStepBackward => {
                    let mut nav = NavigationEvent::None;
                    if let Some(r) = &mut self.reader {
                        nav = r.step_backward();
                    }
                    self.persist_reader_history();
                    if nav == NavigationEvent::PreviousChapter {
                        self.open_adjacent_chapter(-1, ctx);
                    }
                }
                UiAction::ReaderJumpTo(idx) => {
                    if let Some(r) = &mut self.reader {
                        r.jump_to(idx);
                    }
                    self.persist_reader_history();
                }
                UiAction::ReaderSetMode(mode) => {
                    if let Some(r) = &mut self.reader {
                        r.mode = mode;
                    }
                }
                UiAction::ReaderToggleChrome => {
                    if let Some(r) = &mut self.reader {
                        r.toggle_chrome();
                    }
                }
                UiAction::ReaderToggleBookmark => {
                    if let Some(r) = &self.reader {
                        let image_url = r
                            .pages
                            .get(r.current_page)
                            .map(|p| p.url.clone())
                            .unwrap_or_default();
                        let added = self
                            .db
                            .toggle_bookmark(&Bookmark {
                                manga_id: r.manga_id,
                                chapter_id: r.chapter_id,
                                page: r.current_page as i32,
                                scroll: r.scroll_offset,
                                image_url,
                                created_at: Utc::now().timestamp_millis(),
                            })
                            .unwrap_or(false);
                        self.status_message = Some(if added {
                            "Bookmark saved".into()
                        } else {
                            "Bookmark removed".into()
                        });
                    }
                }
                UiAction::BrowseDiscover { source_id, sort } => {
                    if let Some(src) = self.sources.get(&source_id) {
                        self.discover_loading = true;
                        let hide_nsfw = self.settings.hide_nsfw;
                        let tx = self.events_tx.clone();
                        let egui_ctx = ctx.clone();
                        self.rt.spawn(async move {
                            let res = src.browse(0, sort, hide_nsfw).await;
                            let _ = tx.send(AppEvent::CatalogLoaded(res));
                            egui_ctx.request_repaint();
                        });
                    }
                }
                UiAction::SearchDiscover {
                    source_id, query, ..
                } => {
                    if let Some(src) = self.sources.get(&source_id) {
                        self.discover_loading = true;
                        let hide_nsfw = self.settings.hide_nsfw;
                        let tx = self.events_tx.clone();
                        let egui_ctx = ctx.clone();
                        self.rt.spawn(async move {
                            let res = src.search(&query, 0, hide_nsfw).await;
                            let _ = tx.send(AppEvent::CatalogLoaded(res));
                            egui_ctx.request_repaint();
                        });
                    }
                }
                UiAction::EnqueueDownload { manga, chapter } => {
                    let _ = self.db.upsert_manga(&manga);
                    let _ = self.downloads.enqueue(
                        manga.id,
                        chapter.id,
                        &manga.title,
                        &chapter.title,
                        &chapter.source,
                    );
                    self.refresh_downloads();
                    if let Some(src) = self.sources.get(&chapter.source) {
                        let dm = self.downloads.clone();
                        let db = self.db.clone();
                        let http = self.http.clone();
                        let tx = self.events_tx.clone();
                        let egui_ctx = ctx.clone();
                        let manga_id = manga.id;
                        self.rt.spawn(async move {
                            let pages = match src.pages(&chapter).await {
                                Ok(p) => p,
                                Err(e) => {
                                    let _ = db.update_download_progress(
                                        manga_id,
                                        chapter.id,
                                        kototoro_manga::DownloadStatus::Failed,
                                        0,
                                        0,
                                        Some(&e.to_string()),
                                    );
                                    let _ = tx.send(AppEvent::DownloadsChanged);
                                    return;
                                }
                            };
                            let total = pages.len();
                            for (idx, page) in pages.iter().enumerate() {
                                let _ = db.update_download_progress(
                                    manga_id,
                                    chapter.id,
                                    kototoro_manga::DownloadStatus::Downloading,
                                    idx,
                                    total,
                                    None,
                                );
                                let _ = tx.send(AppEvent::DownloadsChanged);
                                if let Ok(bytes) =
                                    http.get_bytes(&page.url, page.referer.as_deref()).await
                                {
                                    let ext = page.url.rsplit('.').next().unwrap_or("jpg");
                                    let _ = dm.save_page(
                                        &chapter.source,
                                        manga_id,
                                        chapter.id,
                                        idx,
                                        ext,
                                        &bytes,
                                    );
                                }
                            }
                            let _ = db.update_download_progress(
                                manga_id,
                                chapter.id,
                                kototoro_manga::DownloadStatus::Completed,
                                total,
                                total,
                                None,
                            );
                            let _ = tx.send(AppEvent::DownloadsChanged);
                            let _ = tx.send(AppEvent::Status("Download completed".into()));
                            egui_ctx.request_repaint();
                        });
                    }
                }
                UiAction::PauseDownload {
                    manga_id,
                    chapter_id,
                    downloaded,
                    total,
                } => {
                    let _ = self
                        .downloads
                        .pause(manga_id, chapter_id, downloaded, total);
                    self.refresh_downloads();
                }
                UiAction::ResumeDownload {
                    manga_id,
                    chapter_id,
                    downloaded,
                    total,
                } => {
                    let _ = self
                        .downloads
                        .resume_or_retry(manga_id, chapter_id, downloaded, total);
                    self.refresh_downloads();
                }
                UiAction::DeleteDownload {
                    source,
                    manga_id,
                    chapter_id,
                } => {
                    let _ = self.downloads.delete_chapter(&source, manga_id, chapter_id);
                    self.refresh_downloads();
                }
                UiAction::ClearCache => {
                    self.mem_cache.clear();
                    let _ = self.disk_cache.clear();
                    self.textures.clear();
                    self.status_message = Some("Image cache cleared.".into());
                }
                UiAction::SaveSettings(s) => {
                    let amoled_changed = s.amoled_pure_black != self.settings.amoled_pure_black;
                    self.settings = s.sanitized();
                    let _ = self.settings.save(&self.data_dir.join("settings.json"));
                    if amoled_changed {
                        apply_theme(ctx, self.settings.amoled_pure_black);
                    }
                }
                UiAction::RequestImage(url) => self.request_image(url, ctx),
            }
        }
    }

    fn open_adjacent_chapter(&mut self, delta: isize, ctx: &egui::Context) {
        let Some(r) = &self.reader else { return };
        let Some(manga) = self.selected_manga.clone() else {
            return;
        };
        let Some(pos) = self.chapters.iter().position(|c| c.id == r.chapter_id) else {
            return;
        };
        let next_pos = pos as isize + delta;
        if next_pos >= 0 && (next_pos as usize) < self.chapters.len() {
            let chapter = self.chapters[next_pos as usize].clone();
            self.handle_actions(
                vec![UiAction::OpenChapter {
                    manga,
                    chapter,
                    initial_page: 0,
                }],
                ctx,
            );
        }
    }
}

impl eframe::App for KototoroApp {
    fn update(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        self.drain_events(ctx);

        let mut actions = Vec::new();
        {
            let mut vm = ViewModel {
                tab: self.tab,
                library_section: &mut self.library_section,
                library_query: &mut self.library_query,
                favourites: &self.favourites,
                history: &self.history,
                bookmarks_count: self.bookmarks_count,
                sources: &self.source_list,
                selected_source: &mut self.selected_source,
                discover_query: &mut self.discover_query,
                discover_sort: &mut self.discover_sort,
                discover_results: &self.discover_results,
                discover_loading: self.discover_loading,
                selected_manga: self.selected_manga.as_ref(),
                selected_is_fav: self.selected_is_fav,
                chapters: &self.chapters,
                chapters_loading: self.chapters_loading,
                reader: self.reader.as_ref(),
                downloads: &self.download_list,
                downloads_bytes: self.downloads.storage_bytes(),
                cache_bytes: self.disk_cache.total_bytes(),
                settings: &mut self.settings,
                status_message: self.status_message.as_deref(),
                textures: &self.textures,
            };
            render_app(ctx, &mut vm, &mut actions);
        }

        if let Some(r) = &self.reader {
            for idx in r.prefetch_window(self.settings.preload_pages) {
                if let Some(page) = r.pages.get(idx) {
                    actions.push(UiAction::RequestImage(page.url.clone()));
                }
            }
        }

        if !actions.is_empty() {
            self.handle_actions(actions, ctx);
        }
    }
}
