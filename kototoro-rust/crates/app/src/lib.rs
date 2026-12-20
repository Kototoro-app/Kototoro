//! Application controller wiring Tokio, SQLite, sources, caches, downloads, reader, and UI.

use anyhow::Result;
use chrono::Utc;
use kototoro_cache::{DiskCache, MemoryCache};
use kototoro_database::Database;
use kototoro_downloads::DownloadManager;
use kototoro_image_engine::decode_image_bytes;
use kototoro_manga::{
    Bookmark, Chapter, DownloadStatus, DownloadTask, FavouriteCategory, HistoryEntry, LibrarySort,
    Manga, MangaPage, MangaPrefs, ReadingStats, ReadingStatus, SortOrder, Tag,
};
use kototoro_network::HttpClient;
use kototoro_reader::{NavigationEvent, ReaderState};
use kototoro_settings::AppSettings;
use kototoro_sources::local::read_zip_entry_bytes;
use kototoro_sources::{LocalSource, MangaDexSource, SourceRegistry};
use kototoro_ui::{
    apply_theme, install_fonts, render_app, ChapterFilter, DetailsTab, MoreSection, NavTab,
    UiAction, ViewModel,
};
use std::collections::{HashMap, HashSet, VecDeque};
use std::path::{Path, PathBuf};
use std::sync::atomic::Ordering;
use std::sync::{mpsc, Arc};
use std::time::{Duration, Instant};

const MAX_GPU_TEXTURES: usize = 96;

enum AppEvent {
    CatalogLoaded {
        append: bool,
        page: usize,
        result: Result<Vec<Manga>>,
    },
    TagsLoaded(Result<Vec<Tag>>),
    ChaptersLoaded {
        manga_id: i64,
        result: Result<Vec<Chapter>>,
    },
    PagesLoaded {
        manga: Box<Manga>,
        chapter: Box<Chapter>,
        initial_page: usize,
        result: Result<Vec<MangaPage>>,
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
    backup_path: PathBuf,
    backup_path_display: String,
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
    more_section: MoreSection,

    categories: Vec<FavouriteCategory>,
    selected_category: Option<i64>,
    library_query: String,
    library_status_filter: Option<ReadingStatus>,
    library_on_device_only: bool,
    library_sort: LibrarySort,
    favourites: Vec<Manga>,
    all_favourites_count: usize,
    history: Vec<(Manga, HistoryEntry)>,
    bookmarks: Vec<(Manga, Bookmark)>,
    stats: ReadingStats,

    source_list: Vec<(String, String)>,
    selected_source: String,
    discover_query: String,
    discover_sort: SortOrder,
    discover_tags: Vec<Tag>,
    selected_discover_tags: Vec<String>,
    discover_show_tags: bool,
    discover_results: Vec<Manga>,
    discover_loading: bool,
    discover_page: usize,
    discover_has_more: bool,
    initial_discover_started: bool,

    selected_manga: Option<Manga>,
    selected_is_fav: bool,
    selected_manga_categories: HashSet<i64>,
    selected_prefs: MangaPrefs,
    selected_tags: Vec<Tag>,
    details_tab: DetailsTab,
    details_desc_expanded: bool,
    details_chapter_filter: ChapterFilter,
    details_chapter_query: String,
    details_status_menu_open: bool,
    details_category_sheet_open: bool,
    chapters: Vec<Chapter>,
    read_chapters: HashSet<i64>,
    downloaded_chapters: HashSet<i64>,
    chapters_loading: bool,

    add_category_open: bool,
    new_category_name: String,
    fav_overflow_open: bool,

    reader: Option<ReaderState>,
    download_list: Vec<DownloadTask>,
    status_message: Option<String>,
    status_set_at: Option<Instant>,
    textures: HashMap<String, egui::TextureHandle>,
    texture_order: VecDeque<String>,
    inflight_images: HashSet<String>,
}

impl KototoroApp {
    pub fn new(data_dir: PathBuf, cc: &eframe::CreationContext<'_>) -> Result<Self> {
        std::fs::create_dir_all(&data_dir)?;
        let settings = AppSettings::load_or_default(&data_dir.join("settings.json"));
        install_fonts(&cc.egui_ctx);
        apply_theme(&cc.egui_ctx, settings.theme_mode);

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
        let local_root = resolve_local_dir(&data_dir, &settings.local_manga_dir);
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

        let backup_path = data_dir.join("kototoro_backup.json");
        let backup_path_display = backup_path.to_string_lossy().to_string();

        let (events_tx, events_rx) = mpsc::channel();
        let rt = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .build()?;

        let mut app = Self {
            rt,
            data_dir,
            backup_path,
            backup_path_display,
            db,
            settings,
            mem_cache,
            disk_cache,
            http,
            sources,
            downloads,
            events_tx,
            events_rx,
            tab: NavTab::Home,
            more_section: MoreSection::Menu,
            categories: Vec::new(),
            selected_category: None,
            library_query: String::new(),
            library_status_filter: None,
            library_on_device_only: false,
            library_sort: LibrarySort::RecentlyUpdated,
            favourites: Vec::new(),
            all_favourites_count: 0,
            history: Vec::new(),
            bookmarks: Vec::new(),
            stats: ReadingStats::default(),
            source_list,
            selected_source: "mangadex".to_string(),
            discover_query: String::new(),
            discover_sort: SortOrder::Popularity,
            discover_tags: Vec::new(),
            selected_discover_tags: Vec::new(),
            discover_show_tags: false,
            discover_results: Vec::new(),
            discover_loading: false,
            discover_page: 0,
            discover_has_more: false,
            initial_discover_started: false,
            selected_manga: None,
            selected_is_fav: false,
            selected_manga_categories: HashSet::new(),
            selected_prefs: MangaPrefs::default(),
            selected_tags: Vec::new(),
            details_tab: DetailsTab::Chapters,
            details_desc_expanded: false,
            details_chapter_filter: ChapterFilter::All,
            details_chapter_query: String::new(),
            details_status_menu_open: false,
            details_category_sheet_open: false,
            chapters: Vec::new(),
            read_chapters: HashSet::new(),
            downloaded_chapters: HashSet::new(),
            chapters_loading: false,
            add_category_open: false,
            new_category_name: String::new(),
            fav_overflow_open: false,
            reader: None,
            download_list: Vec::new(),
            status_message: None,
            status_set_at: None,
            textures: HashMap::new(),
            texture_order: VecDeque::new(),
            inflight_images: HashSet::new(),
        };
        app.refresh_library();
        app.refresh_downloads();
        Ok(app)
    }

    fn rebuild_sources(&mut self) {
        let local_root = resolve_local_dir(&self.data_dir, &self.settings.local_manga_dir);
        let _ = std::fs::create_dir_all(&local_root);
        self.sources = Arc::new(SourceRegistry::new(vec![
            Arc::new(MangaDexSource::new(self.http.clone())),
            Arc::new(LocalSource::new(local_root)),
        ]));
    }

    fn set_toast(&mut self, msg: impl Into<String>) {
        self.status_message = Some(msg.into());
        self.status_set_at = Some(Instant::now());
    }

    fn refresh_library(&mut self) {
        self.categories = self.db.list_categories().unwrap_or_default();
        self.favourites = self
            .db
            .list_favourites_filtered(
                self.selected_category,
                &self.library_query,
                self.library_status_filter,
                self.library_on_device_only,
                self.library_sort,
            )
            .unwrap_or_default();
        self.history = self.db.list_history(100).unwrap_or_default();
        self.bookmarks = self.db.list_bookmarks_with_manga().unwrap_or_default();
        self.stats = self.db.get_stats().unwrap_or_default();
        self.all_favourites_count = self.stats.total_favourites;
    }

    fn refresh_downloads(&mut self) {
        self.download_list = self.downloads.list().unwrap_or_default();
        if let Some(m) = &self.selected_manga {
            self.downloaded_chapters = self.db.completed_downloads_for(m.id).unwrap_or_default();
        }
    }

    fn start_initial_load(&mut self, ctx: &egui::Context) {
        if self.initial_discover_started {
            return;
        }
        self.initial_discover_started = true;
        self.trigger_browse(
            "mangadex".to_string(),
            SortOrder::Popularity,
            Vec::new(),
            0,
            false,
            ctx,
        );
        if let Some(src) = self.sources.get("mangadex") {
            let tx = self.events_tx.clone();
            let egui_ctx = ctx.clone();
            self.rt.spawn(async move {
                let res = src.available_tags().await;
                let _ = tx.send(AppEvent::TagsLoaded(res));
                egui_ctx.request_repaint();
            });
        }
    }

    fn trigger_browse(
        &mut self,
        source_id: String,
        sort: SortOrder,
        tags: Vec<String>,
        page: usize,
        append: bool,
        ctx: &egui::Context,
    ) {
        if let Some(src) = self.sources.get(&source_id) {
            self.discover_loading = true;
            let hide_nsfw = self.settings.hide_nsfw;
            let tx = self.events_tx.clone();
            let egui_ctx = ctx.clone();
            self.rt.spawn(async move {
                let res = src.browse(page, sort, hide_nsfw, &tags).await;
                let _ = tx.send(AppEvent::CatalogLoaded {
                    append,
                    page,
                    result: res,
                });
                egui_ctx.request_repaint();
            });
        }
    }

    fn trigger_search(
        &mut self,
        source_id: String,
        query: String,
        tags: Vec<String>,
        page: usize,
        append: bool,
        ctx: &egui::Context,
    ) {
        if let Some(src) = self.sources.get(&source_id) {
            self.discover_loading = true;
            let hide_nsfw = self.settings.hide_nsfw;
            let tx = self.events_tx.clone();
            let egui_ctx = ctx.clone();
            self.rt.spawn(async move {
                let res = src.search(&query, page, hide_nsfw, &tags).await;
                let _ = tx.send(AppEvent::CatalogLoaded {
                    append,
                    page,
                    result: res,
                });
                egui_ctx.request_repaint();
            });
        }
    }

    fn drain_events(&mut self, ctx: &egui::Context) {
        if let Some(at) = self.status_set_at {
            if at.elapsed() > Duration::from_secs(4) {
                self.status_message = None;
                self.status_set_at = None;
            }
        }

        while let Ok(ev) = self.events_rx.try_recv() {
            match ev {
                AppEvent::CatalogLoaded {
                    append,
                    page,
                    result,
                } => {
                    self.discover_loading = false;
                    match result {
                        Ok(list) => {
                            self.discover_has_more = list.len() >= 24;
                            self.discover_page = page;
                            if append {
                                self.discover_results.extend(list);
                            } else {
                                self.discover_results = list;
                            }
                        }
                        Err(e) => self.set_toast(format!("Source error: {e}")),
                    }
                }
                AppEvent::TagsLoaded(res) => {
                    if let Ok(tags) = res {
                        self.discover_tags = tags;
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
                            Err(e) => self.set_toast(format!("Chapters error: {e}")),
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
                            manga.title,
                            chapter.id,
                            chapter.title,
                            pages,
                            initial_page,
                            self.settings.default_reader_mode,
                            self.settings.reader_background,
                            self.settings.auto_next_chapter,
                        ));
                        self.persist_reader_history();
                    }
                    Ok(_) => self.set_toast("No readable pages found for this chapter."),
                    Err(e) => self.set_toast(format!("Page load error: {e}")),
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
                    self.textures.insert(url.clone(), handle);
                    self.texture_order.push_back(url);
                    while self.texture_order.len() > MAX_GPU_TEXTURES {
                        if let Some(old) = self.texture_order.pop_front() {
                            self.textures.remove(&old);
                        }
                    }
                }
                AppEvent::ImageFailed { url } => {
                    self.inflight_images.remove(&url);
                }
                AppEvent::Status(msg) => self.set_toast(msg),
                AppEvent::DownloadsChanged => self.refresh_downloads(),
            }
        }
    }

    fn persist_reader_history(&mut self) {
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
            if r.is_completed() {
                let _ = self.db.mark_chapter_read(r.manga_id, r.chapter_id, true);
                self.read_chapters.insert(r.chapter_id);
            }
        }
    }

    fn request_image(&mut self, url: String, ctx: &egui::Context) {
        if url.is_empty() || self.textures.contains_key(&url) || self.inflight_images.contains(&url)
        {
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

    fn spawn_chapter_download(&self, manga: Manga, chapter: Chapter, ctx: &egui::Context) {
        let _ = self.db.upsert_manga(&manga);
        let _ = self.downloads.enqueue(
            manga.id,
            chapter.id,
            &manga.title,
            &chapter.title,
            &chapter.source,
        );
        let Some(src) = self.sources.get(&chapter.source) else {
            return;
        };
        let dm = self.downloads.clone();
        let db = self.db.clone();
        let http = self.http.clone();
        let tx = self.events_tx.clone();
        let egui_ctx = ctx.clone();
        let data_saver = self.settings.data_saver;
        let manga_id = manga.id;
        let cancel = dm.register_cancel(manga_id, chapter.id);

        self.rt.spawn(async move {
            let pages = match src.pages(&chapter, data_saver).await {
                Ok(p) => p,
                Err(e) => {
                    let _ = db.update_download_progress(
                        manga_id,
                        chapter.id,
                        DownloadStatus::Failed,
                        0,
                        0,
                        Some(&e.to_string()),
                    );
                    dm.clear_cancel(manga_id, chapter.id);
                    let _ = tx.send(AppEvent::DownloadsChanged);
                    return;
                }
            };
            let total = pages.len();
            let mut completed_pages = 0usize;
            for (idx, page) in pages.iter().enumerate() {
                if cancel.load(Ordering::SeqCst) {
                    let _ = db.update_download_progress(
                        manga_id,
                        chapter.id,
                        DownloadStatus::Paused,
                        completed_pages,
                        total,
                        None,
                    );
                    dm.clear_cancel(manga_id, chapter.id);
                    let _ = tx.send(AppEvent::DownloadsChanged);
                    return;
                }
                if dm.has_page_on_disk(&chapter.source, manga_id, chapter.id, idx) {
                    completed_pages += 1;
                    continue;
                }
                let _ = db.update_download_progress(
                    manga_id,
                    chapter.id,
                    DownloadStatus::Downloading,
                    completed_pages,
                    total,
                    None,
                );
                let _ = tx.send(AppEvent::DownloadsChanged);

                match http.get_bytes(&page.url, page.referer.as_deref()).await {
                    Ok(bytes) => {
                        let ext = page.url.rsplit('.').next().unwrap_or("jpg");
                        if dm
                            .save_page(&chapter.source, manga_id, chapter.id, idx, ext, &bytes)
                            .is_ok()
                        {
                            completed_pages += 1;
                        }
                    }
                    Err(e) => {
                        let _ = db.update_download_progress(
                            manga_id,
                            chapter.id,
                            DownloadStatus::Failed,
                            completed_pages,
                            total,
                            Some(&e.to_string()),
                        );
                        dm.clear_cancel(manga_id, chapter.id);
                        let _ = tx.send(AppEvent::DownloadsChanged);
                        return;
                    }
                }
            }
            let _ = db.update_download_progress(
                manga_id,
                chapter.id,
                DownloadStatus::Completed,
                completed_pages,
                total,
                None,
            );
            dm.clear_cancel(manga_id, chapter.id);
            let _ = tx.send(AppEvent::DownloadsChanged);
            let _ = tx.send(AppEvent::Status(format!("Downloaded {}", chapter.title)));
            egui_ctx.request_repaint();
        });
    }

    fn open_manga_details(&mut self, manga: Manga, force_refresh: bool, ctx: &egui::Context) {
        let _ = self.db.upsert_manga(&manga);
        let is_fav = self.db.is_favourite(manga.id).unwrap_or(false);
        let cats = self.db.get_manga_categories(manga.id).unwrap_or_default();
        let prefs = self.db.get_prefs(manga.id).unwrap_or(MangaPrefs {
            manga_id: manga.id,
            ..Default::default()
        });
        let cached_tags = self.db.get_manga_tags(manga.id).unwrap_or_default();
        let cached_chapters = self.db.get_chapters(manga.id).unwrap_or_default();
        let read_chapters = self.db.get_read_chapters(manga.id).unwrap_or_default();
        let downloaded_chapters = self
            .db
            .completed_downloads_for(manga.id)
            .unwrap_or_default();

        let src = self.sources.get(&manga.source);
        let manga_id = manga.id;
        let lang = self.settings.preferred_language.clone();

        self.selected_manga = Some(manga.clone());
        self.selected_is_fav = is_fav;
        self.selected_manga_categories = cats;
        self.selected_prefs = prefs;
        self.selected_tags = cached_tags;
        self.chapters = cached_chapters;
        self.read_chapters = read_chapters;
        self.downloaded_chapters = downloaded_chapters;
        self.details_desc_expanded = false;
        self.details_status_menu_open = false;
        self.details_category_sheet_open = false;
        self.details_chapter_query.clear();

        if let Some(source) = src {
            self.chapters_loading = force_refresh || self.chapters.is_empty();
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

    fn handle_back_key(&mut self, ctx: &egui::Context) {
        if self.reader.is_some() {
            if let Some(r) = &mut self.reader {
                if r.chapter_picker_open {
                    r.chapter_picker_open = false;
                    return;
                }
                if r.options_open {
                    r.options_open = false;
                    return;
                }
            }
            self.handle_actions(vec![UiAction::CloseReader], ctx);
        } else if self.selected_manga.is_some() {
            self.selected_manga = None;
            self.refresh_library();
        } else if self.tab == NavTab::More && self.more_section != MoreSection::Menu {
            self.more_section = MoreSection::Menu;
        } else if self.tab != NavTab::Home {
            self.tab = NavTab::Home;
        }
    }

    fn handle_actions(&mut self, actions: Vec<UiAction>, ctx: &egui::Context) {
        for action in actions {
            match action {
                UiAction::SwitchTab(t) => {
                    self.tab = t;
                    self.selected_manga = None;
                    self.fav_overflow_open = false;
                    if matches!(t, NavTab::Home | NavTab::Favorites | NavTab::History) {
                        self.refresh_library();
                    } else if t == NavTab::More {
                        self.refresh_downloads();
                        self.refresh_library();
                    }
                }
                UiAction::OpenMoreSection(sec) => {
                    self.more_section = sec;
                    self.refresh_downloads();
                    self.refresh_library();
                }
                UiAction::OpenManga(manga) => {
                    self.open_manga_details(manga, false, ctx);
                }
                UiAction::BackFromDetails => {
                    self.selected_manga = None;
                    self.refresh_library();
                }
                UiAction::RefreshDetails => {
                    if let Some(m) = self.selected_manga.clone() {
                        self.open_manga_details(m, true, ctx);
                    }
                }
                UiAction::ToggleFavourite(manga) => {
                    if self.selected_is_fav {
                        let _ = self.db.remove_all_favourites_for(manga.id);
                        self.selected_is_fav = false;
                        self.selected_manga_categories.clear();
                        self.set_toast("Removed from Favorites");
                    } else {
                        let cat = self.categories.first().map(|c| c.id).unwrap_or(1);
                        let _ = self.db.add_favourite(&manga, cat);
                        self.selected_is_fav = true;
                        self.selected_manga_categories.insert(cat);
                        self.set_toast("Added to Favorites");
                    }
                    self.refresh_library();
                }
                UiAction::ToggleMangaCategory { manga, category_id } => {
                    if self.selected_manga_categories.contains(&category_id) {
                        let _ = self.db.remove_favourite(manga.id, category_id);
                        self.selected_manga_categories.remove(&category_id);
                    } else {
                        let _ = self.db.add_favourite(&manga, category_id);
                        self.selected_manga_categories.insert(category_id);
                    }
                    self.selected_is_fav = !self.selected_manga_categories.is_empty();
                    self.refresh_library();
                }
                UiAction::CreateCategory(name) => match self.db.create_category(&name) {
                    Ok(_) => {
                        self.set_toast(format!("Created category '{name}'"));
                        self.refresh_library();
                    }
                    Err(e) => self.set_toast(format!("Failed: {e}")),
                },
                UiAction::DeleteCategory(cid) => {
                    let _ = self.db.delete_category(cid);
                    if self.selected_category == Some(cid) {
                        self.selected_category = None;
                    }
                    self.refresh_library();
                }
                UiAction::SetReadingStatus { manga, status } => {
                    self.selected_prefs.reading_status = status;
                    self.selected_prefs.manga_id = manga.id;
                    let _ = self.db.set_prefs(&manga, &self.selected_prefs);
                    self.set_toast(format!("Status: {}", status.label()));
                    self.refresh_library();
                }
                UiAction::ToggleChaptersReversed(manga) => {
                    self.selected_prefs.chapters_reversed = !self.selected_prefs.chapters_reversed;
                    self.selected_prefs.manga_id = manga.id;
                    let _ = self.db.set_prefs(&manga, &self.selected_prefs);
                }
                UiAction::MarkChapterRead {
                    manga_id,
                    chapter_id,
                    read,
                } => {
                    let _ = self.db.mark_chapter_read(manga_id, chapter_id, read);
                    if read {
                        self.read_chapters.insert(chapter_id);
                    } else {
                        self.read_chapters.remove(&chapter_id);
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
                            manga.title,
                            chapter.id,
                            chapter.title,
                            offline,
                            initial_page,
                            self.settings.default_reader_mode,
                            self.settings.reader_background,
                            self.settings.auto_next_chapter,
                        ));
                        self.persist_reader_history();
                        continue;
                    }
                    if let Some(source) = self.sources.get(&chapter.source) {
                        let tx = self.events_tx.clone();
                        let egui_ctx = ctx.clone();
                        let data_saver = self.settings.data_saver;
                        self.set_toast("Loading chapter pages...");
                        self.rt.spawn(async move {
                            let res = source.pages(&chapter, data_saver).await;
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
                UiAction::ResumeManga(manga) => {
                    let hist = self
                        .history
                        .iter()
                        .find(|(m, _)| m.id == manga.id)
                        .map(|(_, h)| h.clone());
                    let chapters = self.db.get_chapters(manga.id).unwrap_or_default();
                    if let (Some(h), Some(ch)) = (
                        hist,
                        chapters
                            .iter()
                            .find(|c| {
                                self.history
                                    .iter()
                                    .any(|(m, he)| m.id == manga.id && he.chapter_id == c.id)
                            })
                            .or_else(|| chapters.first())
                            .cloned(),
                    ) {
                        self.selected_manga = Some(manga.clone());
                        self.chapters = chapters;
                        self.handle_actions(
                            vec![UiAction::OpenChapter {
                                manga,
                                chapter: ch,
                                initial_page: h.page.max(0) as usize,
                            }],
                            ctx,
                        );
                    } else {
                        self.open_manga_details(manga, false, ctx);
                    }
                }
                UiAction::DownloadAllUnread { manga } => {
                    let to_dl: Vec<Chapter> = self
                        .chapters
                        .iter()
                        .filter(|c| {
                            !self.read_chapters.contains(&c.id)
                                && !self.downloaded_chapters.contains(&c.id)
                        })
                        .take(25)
                        .cloned()
                        .collect();
                    let count = to_dl.len();
                    for ch in to_dl {
                        self.spawn_chapter_download(manga.clone(), ch, ctx);
                    }
                    self.refresh_downloads();
                    self.set_toast(if count > 0 {
                        format!("Queued {count} unread chapter(s)")
                    } else {
                        "No unread chapters to download".into()
                    });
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
                UiAction::ReaderVisiblePageChanged(idx) => {
                    let mut changed = false;
                    if let Some(r) = &mut self.reader {
                        r.pending_scroll_to_page = None;
                        if r.current_page != idx {
                            r.set_visible_page(idx);
                            changed = true;
                        }
                    }
                    if changed {
                        self.persist_reader_history();
                    }
                }
                UiAction::ReaderSetMode(mode) => {
                    if let Some(r) = &mut self.reader {
                        r.mode = mode;
                    }
                }
                UiAction::ReaderSetBackground(bg) => {
                    if let Some(r) = &mut self.reader {
                        r.background = bg;
                    }
                }
                UiAction::ReaderSetZoom(z) => {
                    if let Some(r) = &mut self.reader {
                        r.set_zoom(z);
                    }
                }
                UiAction::ReaderToggleChrome => {
                    if let Some(r) = &mut self.reader {
                        r.toggle_chrome();
                    }
                }
                UiAction::ReaderToggleOptions => {
                    if let Some(r) = &mut self.reader {
                        r.options_open = !r.options_open;
                        if r.options_open {
                            r.chapter_picker_open = false;
                        }
                    }
                }
                UiAction::ReaderToggleChapterPicker => {
                    if let Some(r) = &mut self.reader {
                        r.chapter_picker_open = !r.chapter_picker_open;
                        if r.chapter_picker_open {
                            r.options_open = false;
                        }
                    }
                }
                UiAction::ReaderOpenChapter(ch) => {
                    if let Some(manga) = self.selected_manga.clone() {
                        self.handle_actions(
                            vec![UiAction::OpenChapter {
                                manga,
                                chapter: ch,
                                initial_page: 0,
                            }],
                            ctx,
                        );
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
                        self.set_toast(if added {
                            "Bookmark saved"
                        } else {
                            "Bookmark removed"
                        });
                        self.bookmarks = self.db.list_bookmarks_with_manga().unwrap_or_default();
                    }
                }
                UiAction::BrowseDiscover {
                    source_id,
                    sort,
                    tags,
                    page,
                    append,
                } => {
                    self.trigger_browse(source_id, sort, tags, page, append, ctx);
                }
                UiAction::SearchDiscover {
                    source_id,
                    query,
                    tags,
                    page,
                    append,
                } => {
                    self.trigger_search(source_id, query, tags, page, append, ctx);
                }
                UiAction::FilterLibrary => self.refresh_library(),
                UiAction::DeleteHistoryItem(manga_id) => {
                    let _ = self.db.delete_history_item(manga_id);
                    self.refresh_library();
                }
                UiAction::ClearHistory => {
                    let _ = self.db.clear_history();
                    self.refresh_library();
                    self.set_toast("Reading history cleared");
                }
                UiAction::DeleteBookmark {
                    manga_id,
                    chapter_id,
                    page,
                } => {
                    let _ = self.db.delete_bookmark(manga_id, chapter_id, page);
                    self.refresh_library();
                }
                UiAction::EnqueueDownload { manga, chapter } => {
                    self.spawn_chapter_download(manga, chapter, ctx);
                    self.refresh_downloads();
                    self.set_toast("Download started");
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
                    self.set_toast("Download paused");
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
                    // Re-spawn if manga + chapter metadata are in DB.
                    let chapters = self.db.get_chapters(manga_id).unwrap_or_default();
                    if let Some(ch) = chapters.into_iter().find(|c| c.id == chapter_id) {
                        if let Ok(Some(manga)) = self.db.get_manga(manga_id) {
                            self.spawn_chapter_download(manga, ch, ctx);
                        }
                    }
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
                    self.texture_order.clear();
                    self.set_toast("Image cache cleared");
                }
                UiAction::ExportBackup => match self.db.export_backup_json() {
                    Ok(json) => match std::fs::write(&self.backup_path, json) {
                        Ok(_) => {
                            self.set_toast(format!("Backup saved to {}", self.backup_path_display))
                        }
                        Err(e) => self.set_toast(format!("Backup write error: {e}")),
                    },
                    Err(e) => self.set_toast(format!("Backup export error: {e}")),
                },
                UiAction::ImportBackup => match std::fs::read_to_string(&self.backup_path) {
                    Ok(json) => match self.db.import_backup_json(&json) {
                        Ok(n) => {
                            self.refresh_library();
                            self.set_toast(format!("Restored {n} manga titles"));
                        }
                        Err(e) => self.set_toast(format!("Backup parse error: {e}")),
                    },
                    Err(_) => self.set_toast("No backup file found yet"),
                },
                UiAction::CopyToClipboard(text) => {
                    ctx.copy_text(text);
                    self.set_toast("Link copied");
                }
                UiAction::SaveSettings(s) => {
                    let theme_changed = s.theme_mode != self.settings.theme_mode;
                    let local_changed = s.local_manga_dir != self.settings.local_manga_dir;
                    self.settings = s.sanitized();
                    let _ = self.settings.save(&self.data_dir.join("settings.json"));
                    if theme_changed {
                        apply_theme(ctx, self.settings.theme_mode);
                    }
                    if local_changed {
                        self.rebuild_sources();
                    }
                }
                UiAction::RequestImage(url) => self.request_image(url, ctx),
                UiAction::DismissToast => {
                    self.status_message = None;
                    self.status_set_at = None;
                }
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
        } else {
            self.set_toast(if delta > 0 {
                "End of chapter list"
            } else {
                "Already at first chapter"
            });
        }
    }
}

fn resolve_local_dir(data_dir: &Path, custom: &str) -> PathBuf {
    let trimmed = custom.trim();
    if !trimmed.is_empty() {
        PathBuf::from(trimmed)
    } else {
        data_dir.join("local_manga")
    }
}

impl eframe::App for KototoroApp {
    fn update(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        self.start_initial_load(ctx);
        self.drain_events(ctx);

        // Handle Android Back / Escape navigation cleanly
        if ctx.input(|i| i.key_pressed(egui::Key::Escape)) {
            self.handle_back_key(ctx);
        }

        let mut actions = Vec::new();
        {
            let mut vm = ViewModel {
                tab: self.tab,
                more_section: self.more_section,
                categories: &self.categories,
                selected_category: &mut self.selected_category,
                library_query: &mut self.library_query,
                library_status_filter: &mut self.library_status_filter,
                library_on_device_only: &mut self.library_on_device_only,
                library_sort: &mut self.library_sort,
                favourites: &self.favourites,
                all_favourites_count: self.all_favourites_count,
                history: &self.history,
                bookmarks: &self.bookmarks,
                stats: &self.stats,
                sources: &self.source_list,
                selected_source: &mut self.selected_source,
                discover_query: &mut self.discover_query,
                discover_sort: &mut self.discover_sort,
                discover_tags: &self.discover_tags,
                selected_discover_tags: &mut self.selected_discover_tags,
                discover_show_tags: &mut self.discover_show_tags,
                discover_results: &self.discover_results,
                discover_loading: self.discover_loading,
                discover_page: self.discover_page,
                discover_has_more: self.discover_has_more,
                selected_manga: self.selected_manga.as_ref(),
                selected_is_fav: self.selected_is_fav,
                selected_manga_categories: &self.selected_manga_categories,
                selected_prefs: &self.selected_prefs,
                selected_tags: &self.selected_tags,
                details_tab: &mut self.details_tab,
                details_desc_expanded: &mut self.details_desc_expanded,
                details_chapter_filter: &mut self.details_chapter_filter,
                details_chapter_query: &mut self.details_chapter_query,
                details_status_menu_open: &mut self.details_status_menu_open,
                details_category_sheet_open: &mut self.details_category_sheet_open,
                chapters: &self.chapters,
                read_chapters: &self.read_chapters,
                downloaded_chapters: &self.downloaded_chapters,
                chapters_loading: self.chapters_loading,
                add_category_open: &mut self.add_category_open,
                new_category_name: &mut self.new_category_name,
                fav_overflow_open: &mut self.fav_overflow_open,
                reader: self.reader.as_ref(),
                downloads: &self.download_list,
                downloads_bytes: self.downloads.storage_bytes(),
                cache_bytes: self.disk_cache.total_bytes(),
                backup_path_display: &self.backup_path_display,
                settings: &mut self.settings,
                status_message: self.status_message.as_deref(),
                textures: &self.textures,
            };
            render_app(ctx, &mut vm, &mut actions);
        }

        if !actions.is_empty() {
            self.handle_actions(actions, ctx);
        }
    }
}
