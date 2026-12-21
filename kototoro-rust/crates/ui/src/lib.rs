//! Faithful Kototoro-inspired pure-Rust Android UI (`egui`).
//!
//! Includes Home, History, Favorites (poster grid + categories + filters),
//! Explore (multi-source + tags + pagination), Details (hero backdrop +
//! metadata card + progress bar + chapters/bookmarks), Reader (floating
//! chrome + scrubber + options sheet), and More/Settings.

pub mod i18n;
pub mod icons;
pub mod screens;
pub mod theme;
pub mod widgets;

pub use theme::{apply_theme, install_fonts, reader_bg_color, Palette};

use egui::{vec2, Align2, CornerRadius, Margin, Stroke, StrokeKind};
use kototoro_manga::{
    Bookmark, Chapter, DownloadTask, FavouriteCategory, HistoryEntry, LibrarySort, Manga,
    MangaPrefs, ReadingStats, ReadingStatus, SortOrder, Tag,
};
use kototoro_reader::ReaderState;
use kototoro_settings::{AppSettings, ReaderBackground, ReaderMode, ThemeMode};
use std::collections::{HashMap, HashSet};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum NavTab {
    Home,
    History,
    Favorites,
    Explore,
    Feed,
    /// Secondary utility hub (Downloads, Bookmarks, Stats, Settings), opened from top bar.
    More,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MoreSection {
    Menu,
    Downloads,
    Bookmarks,
    Stats,
    Sources,
    Appearance,
    ReaderDefaults,
    BackupAndCache,
    About,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DetailsTab {
    Chapters,
    Bookmarks,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ChapterFilter {
    All,
    Unread,
    Downloaded,
}

#[derive(Debug, Clone)]
pub enum UiAction {
    SwitchTab(NavTab),
    OpenMoreSection(MoreSection),
    OpenManga(Manga),
    BackFromDetails,
    RefreshDetails,
    ToggleFavourite(Manga),
    ToggleMangaCategory {
        manga: Manga,
        category_id: i64,
    },
    CreateCategory(String),
    DeleteCategory(i64),
    SetReadingStatus {
        manga: Manga,
        status: ReadingStatus,
    },
    ToggleChaptersReversed(Manga),
    MarkChapterRead {
        manga_id: i64,
        chapter_id: i64,
        read: bool,
    },
    OpenChapter {
        manga: Manga,
        chapter: Chapter,
        initial_page: usize,
    },
    ResumeManga(Manga),
    DownloadAllUnread {
        manga: Manga,
    },
    CloseReader,
    ReaderStepForward,
    ReaderStepBackward,
    ReaderJumpTo(usize),
    ReaderVisiblePageChanged(usize),
    ReaderSetMode(ReaderMode),
    ReaderSetBackground(ReaderBackground),
    ReaderSetZoom(f32),
    ReaderToggleChrome,
    ReaderToggleOptions,
    ReaderToggleChapterPicker,
    ReaderToggleBookmark,
    ReaderOpenChapter(Chapter),
    BrowseDiscover {
        source_id: String,
        sort: SortOrder,
        tags: Vec<String>,
        page: usize,
        append: bool,
    },
    SearchDiscover {
        source_id: String,
        query: String,
        tags: Vec<String>,
        page: usize,
        append: bool,
    },
    FilterLibrary,
    DeleteHistoryItem(i64),
    ClearHistory,
    DeleteBookmark {
        manga_id: i64,
        chapter_id: i64,
        page: i32,
    },
    EnqueueDownload {
        manga: Manga,
        chapter: Chapter,
    },
    PauseDownload {
        manga_id: i64,
        chapter_id: i64,
        downloaded: usize,
        total: usize,
    },
    ResumeDownload {
        manga_id: i64,
        chapter_id: i64,
        downloaded: usize,
        total: usize,
    },
    DeleteDownload {
        source: String,
        manga_id: i64,
        chapter_id: i64,
    },
    ClearCache,
    ExportBackup,
    ImportBackup,
    CopyToClipboard(String),
    SaveSettings(AppSettings),
    RequestImage(String),
    DismissToast,
}

pub struct ViewModel<'a> {
    pub tab: NavTab,
    pub more_section: MoreSection,

    pub categories: &'a [FavouriteCategory],
    pub selected_category: &'a mut Option<i64>,
    pub library_query: &'a mut String,
    pub library_status_filter: &'a mut Option<ReadingStatus>,
    pub library_on_device_only: &'a mut bool,
    pub library_sort: &'a mut LibrarySort,
    pub favourites: &'a [Manga],
    pub all_favourites_count: usize,
    pub history: &'a [(Manga, HistoryEntry)],
    pub bookmarks: &'a [(Manga, Bookmark)],
    pub stats: &'a ReadingStats,

    pub sources: &'a [(String, String)],
    pub selected_source: &'a mut String,
    pub discover_query: &'a mut String,
    pub discover_sort: &'a mut SortOrder,
    pub discover_tags: &'a [Tag],
    pub selected_discover_tags: &'a mut Vec<String>,
    pub discover_show_tags: &'a mut bool,
    pub discover_results: &'a [Manga],
    pub discover_loading: bool,
    pub discover_page: usize,
    pub discover_has_more: bool,

    pub selected_manga: Option<&'a Manga>,
    pub selected_is_fav: bool,
    pub selected_manga_categories: &'a HashSet<i64>,
    pub selected_prefs: &'a MangaPrefs,
    pub selected_tags: &'a [Tag],
    pub details_tab: &'a mut DetailsTab,
    pub details_desc_expanded: &'a mut bool,
    pub details_chapter_filter: &'a mut ChapterFilter,
    pub details_chapter_query: &'a mut String,
    pub details_status_menu_open: &'a mut bool,
    pub details_category_sheet_open: &'a mut bool,
    pub chapters: &'a [Chapter],
    pub read_chapters: &'a HashSet<i64>,
    pub downloaded_chapters: &'a HashSet<i64>,
    pub chapters_loading: bool,

    pub add_category_open: &'a mut bool,
    pub new_category_name: &'a mut String,
    pub fav_overflow_open: &'a mut bool,

    pub reader: Option<&'a ReaderState>,
    pub downloads: &'a [DownloadTask],
    pub downloads_bytes: u64,
    pub cache_bytes: u64,
    pub backup_path_display: &'a str,
    pub settings: &'a mut AppSettings,
    pub status_message: Option<&'a str>,
    pub textures: &'a HashMap<String, egui::TextureHandle>,
}

pub fn render_app(ctx: &egui::Context, vm: &mut ViewModel<'_>, actions: &mut Vec<UiAction>) {
    let p = Palette::for_mode(vm.settings.theme_mode);
    let top_inset = vm.settings.safe_top_inset_dp as f32;
    let bottom_inset = vm.settings.safe_bottom_inset_dp as f32;

    if let Some(reader) = vm.reader {
        screens::reader::render(ctx, reader, vm, &p, top_inset, bottom_inset, actions);
        render_toast(ctx, vm.status_message, top_inset, &p, actions);
        return;
    }

    if let Some(manga) = vm.selected_manga {
        screens::details::render(ctx, manga, vm, &p, top_inset, bottom_inset, actions);
        render_toast(ctx, vm.status_message, top_inset, &p, actions);
        return;
    }

    // Main tabbed content with original 16dp horizontal padding (dimens.xml: screen_padding).
    egui::CentralPanel::default()
        .frame(egui::Frame::new().fill(p.bg).inner_margin(Margin {
            left: theme::SCREEN_PADDING as i8,
            right: theme::SCREEN_PADDING as i8,
            top: (top_inset + 8.0).round() as i8,
            bottom: 0,
        }))
        .show(ctx, |ui| {
            let dock_reserve = 88.0 + bottom_inset;
            match vm.tab {
                NavTab::Home => screens::home::render(ui, vm, dock_reserve, &p, actions),
                NavTab::History => screens::history::render(ui, vm, dock_reserve, &p, actions),
                NavTab::Favorites => screens::favorites::render(ui, vm, dock_reserve, &p, actions),
                NavTab::Explore => screens::explore::render(ui, vm, dock_reserve, &p, actions),
                NavTab::Feed => screens::feed::render(ui, vm, dock_reserve, &p, actions),
                NavTab::More => screens::more::render(ui, vm, dock_reserve, &p, actions),
            }
        });

    let strings = i18n::Strings::for_lang(&vm.settings.ui_language);
    widgets::floating_bottom_nav(ctx, vm.tab, bottom_inset, &strings, &p, actions);
    render_add_category_modal(ctx, vm, &p, actions);
    render_toast(ctx, vm.status_message, top_inset, &p, actions);
}

fn render_add_category_modal(
    ctx: &egui::Context,
    vm: &mut ViewModel<'_>,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    if !*vm.add_category_open {
        return;
    }
    egui::Window::new("New Category")
        .collapsible(false)
        .resizable(false)
        .anchor(Align2::CENTER_CENTER, vec2(0.0, 0.0))
        .fixed_size(vec2(
            (ctx.screen_rect().width() - 48.0).clamp(240.0, 340.0),
            120.0,
        ))
        .show(ctx, |ui| {
            ui.label("Create a shelf category in Favorites:");
            ui.add(
                egui::TextEdit::singleline(vm.new_category_name)
                    .hint_text("e.g. Action, Seinen, Favorites")
                    .desired_width(f32::INFINITY),
            );
            ui.add_space(6.0);
            ui.horizontal(|ui| {
                if ui
                    .add(
                        egui::Button::new(egui::RichText::new("Create").color(p.on_accent))
                            .fill(p.accent),
                    )
                    .clicked()
                {
                    let name = vm.new_category_name.trim().to_string();
                    if !name.is_empty() {
                        actions.push(UiAction::CreateCategory(name));
                        vm.new_category_name.clear();
                        *vm.add_category_open = false;
                    }
                }
                if ui.button("Cancel").clicked() {
                    *vm.add_category_open = false;
                }
            });
        });
}

fn render_toast(
    ctx: &egui::Context,
    msg: Option<&str>,
    top_inset: f32,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    let Some(text) = msg else {
        return;
    };
    egui::Area::new(egui::Id::new("toast_banner"))
        .anchor(Align2::CENTER_TOP, vec2(0.0, top_inset + 10.0))
        .order(egui::Order::Tooltip)
        .show(ctx, |ui| {
            let resp = egui::Frame::new()
                .fill(p.pill)
                .stroke(Stroke::new(1.0_f32, p.accent))
                .corner_radius(CornerRadius::same(20))
                .inner_margin(Margin::symmetric(14, 8))
                .show(ui, |ui| {
                    ui.horizontal(|ui| {
                        ui.label(egui::RichText::new(text).color(p.text).size(12.5));
                        let (cr, _) =
                            ui.allocate_exact_size(vec2(14.0, 14.0), egui::Sense::hover());
                        icons::draw(
                            ui.painter(),
                            cr.center(),
                            12.0,
                            icons::Icon::Close,
                            p.text_muted,
                        );
                    });
                })
                .response
                .interact(egui::Sense::click());
            if resp.clicked() {
                actions.push(UiAction::DismissToast);
            }
        });
}

#[allow(dead_code)]
pub fn section_card(ui: &mut egui::Ui, p: &Palette, add_contents: impl FnOnce(&mut egui::Ui)) {
    egui::Frame::new()
        .fill(p.surface)
        .stroke(Stroke::new(1.0_f32, p.border))
        .corner_radius(CornerRadius::same(18))
        .inner_margin(Margin::same(14))
        .show(ui, add_contents);
}

#[allow(dead_code)]
pub fn chip_stroke(p: &Palette) -> (Stroke, StrokeKind) {
    (Stroke::new(1.0_f32, p.border), StrokeKind::Inside)
}

#[allow(dead_code)]
pub fn theme_cycle_label(m: ThemeMode) -> &'static str {
    m.label()
}
