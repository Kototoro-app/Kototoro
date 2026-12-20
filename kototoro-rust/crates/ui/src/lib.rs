//! AMOLED-friendly dark theme design tokens and reusable UI helpers for Kototoro Rust.

use egui::{Color32, CornerRadius, Margin, Stroke, Style, Visuals};
use kototoro_manga::{Chapter, DownloadStatus, DownloadTask, HistoryEntry, Manga, SortOrder};
use kototoro_reader::ReaderState;
use kototoro_settings::{AppSettings, ReaderMode};
use std::collections::HashMap;

pub struct Palette {
    pub bg: Color32,
    pub surface: Color32,
    pub card: Color32,
    pub accent: Color32,
    pub accent_soft: Color32,
    pub text: Color32,
    pub text_muted: Color32,
    pub border: Color32,
    pub danger: Color32,
    pub success: Color32,
}

impl Palette {
    pub fn for_theme(amoled: bool) -> Self {
        Self {
            bg: if amoled {
                Color32::BLACK
            } else {
                Color32::from_rgb(14, 14, 20)
            },
            surface: Color32::from_rgb(18, 18, 26),
            card: Color32::from_rgb(26, 26, 36),
            accent: Color32::from_rgb(139, 92, 246),
            accent_soft: Color32::from_rgb(56, 38, 102),
            text: Color32::from_rgb(244, 244, 248),
            text_muted: Color32::from_rgb(154, 154, 174),
            border: Color32::from_rgb(42, 42, 58),
            danger: Color32::from_rgb(239, 68, 68),
            success: Color32::from_rgb(34, 197, 94),
        }
    }
}

pub fn apply_theme(ctx: &egui::Context, amoled: bool) {
    let p = Palette::for_theme(amoled);
    let mut visuals = Visuals::dark();
    visuals.panel_fill = p.bg;
    visuals.window_fill = p.surface;
    visuals.extreme_bg_color = p.bg;
    visuals.override_text_color = Some(p.text);
    visuals.selection.bg_fill = p.accent_soft;
    visuals.selection.stroke = Stroke::new(1.0_f32, p.accent);
    visuals.widgets.noninteractive.bg_fill = p.surface;
    visuals.widgets.noninteractive.fg_stroke = Stroke::new(1.0_f32, p.text_muted);
    visuals.widgets.inactive.bg_fill = p.card;
    visuals.widgets.inactive.corner_radius = CornerRadius::same(10);
    visuals.widgets.hovered.bg_fill = p.accent_soft;
    visuals.widgets.hovered.corner_radius = CornerRadius::same(10);
    visuals.widgets.active.bg_fill = p.accent;
    visuals.widgets.active.corner_radius = CornerRadius::same(10);

    let mut style = Style {
        visuals,
        ..Default::default()
    };
    style.spacing.item_spacing = egui::vec2(10.0, 10.0);
    style.spacing.button_padding = egui::vec2(14.0, 10.0);
    style.spacing.window_margin = Margin::same(14);
    ctx.set_style(style);
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum NavTab {
    Library,
    Discover,
    Downloads,
    Settings,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LibrarySection {
    Favorites,
    History,
    Bookmarks,
}

#[derive(Debug, Clone)]
pub enum UiAction {
    SwitchTab(NavTab),
    OpenManga(Manga),
    BackFromDetails,
    ToggleFavourite(Manga),
    OpenChapter {
        manga: Manga,
        chapter: Chapter,
        initial_page: usize,
    },
    CloseReader,
    ReaderStepForward,
    ReaderStepBackward,
    ReaderJumpTo(usize),
    ReaderSetMode(ReaderMode),
    ReaderToggleChrome,
    ReaderToggleBookmark,
    SearchDiscover {
        source_id: String,
        query: String,
        sort: SortOrder,
    },
    BrowseDiscover {
        source_id: String,
        sort: SortOrder,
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
    SaveSettings(AppSettings),
    RequestImage(String),
}

pub struct ViewModel<'a> {
    pub tab: NavTab,
    pub library_section: &'a mut LibrarySection,
    pub library_query: &'a mut String,
    pub favourites: &'a [Manga],
    pub history: &'a [(Manga, HistoryEntry)],
    pub bookmarks_count: usize,
    pub sources: &'a [(String, String)],
    pub selected_source: &'a mut String,
    pub discover_query: &'a mut String,
    pub discover_sort: &'a mut SortOrder,
    pub discover_results: &'a [Manga],
    pub discover_loading: bool,
    pub selected_manga: Option<&'a Manga>,
    pub selected_is_fav: bool,
    pub chapters: &'a [Chapter],
    pub chapters_loading: bool,
    pub reader: Option<&'a ReaderState>,
    pub downloads: &'a [DownloadTask],
    pub downloads_bytes: u64,
    pub cache_bytes: u64,
    pub settings: &'a mut AppSettings,
    pub status_message: Option<&'a str>,
    pub textures: &'a HashMap<String, egui::TextureHandle>,
}

pub fn render_app(ctx: &egui::Context, vm: &mut ViewModel<'_>, actions: &mut Vec<UiAction>) {
    let p = Palette::for_theme(vm.settings.amoled_pure_black);

    if let Some(reader) = vm.reader {
        render_reader(ctx, reader, vm.textures, &p, actions);
        return;
    }

    // Bottom Navigation Bar
    egui::TopBottomPanel::bottom("nav_bar")
        .exact_height(62.0)
        .frame(
            egui::Frame::new()
                .fill(p.surface)
                .inner_margin(Margin::symmetric(8, 6)),
        )
        .show(ctx, |ui| {
            ui.columns(4, |cols| {
                let items = [
                    (NavTab::Library, "Library"),
                    (NavTab::Discover, "Discover"),
                    (NavTab::Downloads, "Downloads"),
                    (NavTab::Settings, "Settings"),
                ];
                for (i, (tab, label)) in items.iter().enumerate() {
                    let active = vm.tab == *tab;
                    let btn = egui::Button::new(
                        egui::RichText::new(*label)
                            .strong()
                            .size(14.0)
                            .color(if active { Color32::WHITE } else { p.text_muted }),
                    )
                    .fill(if active {
                        p.accent
                    } else {
                        Color32::TRANSPARENT
                    })
                    .corner_radius(CornerRadius::same(12));
                    if cols[i]
                        .add_sized([cols[i].available_width(), 44.0], btn)
                        .clicked()
                    {
                        actions.push(UiAction::SwitchTab(*tab));
                    }
                }
            });
        });

    egui::CentralPanel::default()
        .frame(egui::Frame::new().fill(p.bg).inner_margin(Margin::same(14)))
        .show(ctx, |ui| {
            if let Some(msg) = vm.status_message {
                egui::Frame::new()
                    .fill(p.card)
                    .corner_radius(CornerRadius::same(8))
                    .inner_margin(Margin::symmetric(12, 8))
                    .show(ui, |ui| {
                        ui.label(egui::RichText::new(msg).color(p.accent).size(13.0));
                    });
                ui.add_space(6.0);
            }

            if let Some(manga) = vm.selected_manga {
                render_details(
                    ui,
                    manga,
                    vm.selected_is_fav,
                    vm.chapters,
                    vm.chapters_loading,
                    vm.textures,
                    &p,
                    actions,
                );
                return;
            }

            match vm.tab {
                NavTab::Library => render_library(ui, vm, &p, actions),
                NavTab::Discover => render_discover(ui, vm, &p, actions),
                NavTab::Downloads => render_downloads(ui, vm, &p, actions),
                NavTab::Settings => render_settings(ui, vm, &p, actions),
            }
        });
}

fn render_library(
    ui: &mut egui::Ui,
    vm: &mut ViewModel<'_>,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    ui.heading(
        egui::RichText::new("Kototoro")
            .size(26.0)
            .strong()
            .color(p.text),
    );
    ui.label(
        egui::RichText::new("Manga · Manhwa · Manhua · Comics")
            .size(12.0)
            .color(p.text_muted),
    );
    ui.add_space(8.0);

    ui.horizontal(|ui| {
        for (sec, label) in [
            (
                LibrarySection::Favorites,
                format!("Favorites ({})", vm.favourites.len()),
            ),
            (
                LibrarySection::History,
                format!("History ({})", vm.history.len()),
            ),
            (
                LibrarySection::Bookmarks,
                format!("Bookmarks ({})", vm.bookmarks_count),
            ),
        ] {
            let active = *vm.library_section == sec;
            if ui
                .add(
                    egui::Button::new(egui::RichText::new(label).color(if active {
                        Color32::WHITE
                    } else {
                        p.text_muted
                    }))
                    .fill(if active { p.accent } else { p.card }),
                )
                .clicked()
            {
                *vm.library_section = sec;
            }
        }
    });

    ui.add_space(6.0);
    ui.add(
        egui::TextEdit::singleline(vm.library_query)
            .hint_text("Filter library…")
            .desired_width(f32::INFINITY),
    );
    ui.add_space(8.0);

    egui::ScrollArea::vertical().show(ui, |ui| match *vm.library_section {
        LibrarySection::Favorites => {
            let q = vm.library_query.trim().to_ascii_lowercase();
            let filtered: Vec<&Manga> = vm
                .favourites
                .iter()
                .filter(|m| q.is_empty() || m.title.to_ascii_lowercase().contains(&q))
                .collect();
            if filtered.is_empty() {
                empty_state(
                    ui,
                    "Your manga library is empty.",
                    "Open Discover to browse MangaDex or local CBZ archives.",
                    p,
                );
            } else {
                for m in filtered {
                    manga_card(ui, m, None, vm.textures, p, actions);
                }
            }
        }
        LibrarySection::History => {
            if vm.history.is_empty() {
                empty_state(
                    ui,
                    "No reading history yet.",
                    "Start reading any manga chapter to track progress.",
                    p,
                );
            } else {
                for (m, h) in vm.history {
                    let subtitle = format!("Page {} · {:.0}%", h.page + 1, h.percent * 100.0);
                    manga_card(ui, m, Some(&subtitle), vm.textures, p, actions);
                }
            }
        }
        LibrarySection::Bookmarks => {
            empty_state(
                ui,
                &format!("{} saved bookmark(s)", vm.bookmarks_count),
                "Bookmarks are toggled directly inside the manga reader.",
                p,
            );
        }
    });
}

fn render_discover(
    ui: &mut egui::Ui,
    vm: &mut ViewModel<'_>,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    ui.heading(
        egui::RichText::new("Discover")
            .size(24.0)
            .strong()
            .color(p.text),
    );
    ui.add_space(6.0);

    ui.horizontal_wrapped(|ui| {
        for (id, name) in vm.sources {
            let active = vm.selected_source == id;
            if ui
                .add(egui::Button::new(name.as_str()).fill(if active { p.accent } else { p.card }))
                .clicked()
            {
                *vm.selected_source = id.clone();
                actions.push(UiAction::BrowseDiscover {
                    source_id: id.clone(),
                    sort: *vm.discover_sort,
                });
            }
        }
    });

    ui.horizontal(|ui| {
        let te = ui.add(
            egui::TextEdit::singleline(vm.discover_query)
                .hint_text("Search manga title…")
                .desired_width((ui.available_width() - 96.0).max(120.0)),
        );
        let search_clicked = ui.button("Search").clicked();
        if search_clicked || (te.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter))) {
            let q = vm.discover_query.trim().to_string();
            if q.is_empty() {
                actions.push(UiAction::BrowseDiscover {
                    source_id: vm.selected_source.clone(),
                    sort: *vm.discover_sort,
                });
            } else {
                actions.push(UiAction::SearchDiscover {
                    source_id: vm.selected_source.clone(),
                    query: q,
                    sort: *vm.discover_sort,
                });
            }
        }
    });

    ui.horizontal(|ui| {
        for sort in [
            SortOrder::Popularity,
            SortOrder::LatestUpdate,
            SortOrder::Rating,
            SortOrder::Newest,
        ] {
            let active = *vm.discover_sort == sort;
            if ui
                .add(
                    egui::Button::new(egui::RichText::new(sort.label()).size(12.0))
                        .fill(if active { p.accent_soft } else { p.card }),
                )
                .clicked()
            {
                *vm.discover_sort = sort;
                actions.push(UiAction::BrowseDiscover {
                    source_id: vm.selected_source.clone(),
                    sort,
                });
            }
        }
    });

    ui.add_space(6.0);
    if vm.discover_loading {
        ui.spinner();
        ui.label("Loading catalog…");
        return;
    }

    egui::ScrollArea::vertical().show(ui, |ui| {
        if vm.discover_results.is_empty() {
            empty_state(
                ui,
                "Tap a source or Search to load manga.",
                "Supports MangaDex public API v5 and local CBZ archives.",
                p,
            );
        } else {
            for m in vm.discover_results {
                manga_card(ui, m, Some(m.state.label()), vm.textures, p, actions);
            }
        }
    });
}

#[allow(clippy::too_many_arguments)]
fn render_details(
    ui: &mut egui::Ui,
    manga: &Manga,
    is_fav: bool,
    chapters: &[Chapter],
    chapters_loading: bool,
    textures: &HashMap<String, egui::TextureHandle>,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    ui.horizontal(|ui| {
        if ui.button("← Back").clicked() {
            actions.push(UiAction::BackFromDetails);
        }
        let fav_label = if is_fav {
            "★ In Favorites"
        } else {
            "☆ Add to Favorites"
        };
        if ui
            .add(egui::Button::new(fav_label).fill(if is_fav { p.accent } else { p.card }))
            .clicked()
        {
            actions.push(UiAction::ToggleFavourite(manga.clone()));
        }
    });
    ui.add_space(8.0);

    egui::ScrollArea::vertical().show(ui, |ui| {
        ui.horizontal_top(|ui| {
            cover_box(
                ui,
                &manga.cover_url,
                textures,
                p,
                egui::vec2(96.0, 138.0),
                actions,
            );
            ui.vertical(|ui| {
                ui.label(
                    egui::RichText::new(&manga.title)
                        .size(20.0)
                        .strong()
                        .color(p.text),
                );
                if !manga.authors.is_empty() {
                    ui.label(egui::RichText::new(manga.authors.join(", ")).color(p.text_muted));
                }
                ui.label(
                    egui::RichText::new(format!(
                        "{} · {} · {}",
                        manga.content_type.as_str(),
                        manga.state.label(),
                        manga.source
                    ))
                    .size(12.0)
                    .color(p.accent),
                );
            });
        });

        if let Some(desc) = &manga.description {
            ui.add_space(8.0);
            ui.label(egui::RichText::new(desc).size(13.0).color(p.text_muted));
        }

        ui.add_space(12.0);
        ui.separator();
        ui.label(
            egui::RichText::new(format!("Chapters ({})", chapters.len()))
                .size(16.0)
                .strong(),
        );

        if chapters_loading {
            ui.spinner();
            ui.label("Loading chapters…");
            return;
        }

        for ch in chapters {
            egui::Frame::new()
                .fill(p.card)
                .corner_radius(CornerRadius::same(10))
                .inner_margin(Margin::symmetric(12, 10))
                .show(ui, |ui| {
                    ui.horizontal(|ui| {
                        ui.vertical(|ui| {
                            ui.label(egui::RichText::new(&ch.title).strong().color(p.text));
                            if let Some(sc) = &ch.scanlator {
                                ui.label(egui::RichText::new(sc).size(11.0).color(p.text_muted));
                            }
                        });
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            if ui.button("Read").clicked() {
                                actions.push(UiAction::OpenChapter {
                                    manga: manga.clone(),
                                    chapter: ch.clone(),
                                    initial_page: 0,
                                });
                            }
                            if ui.button("DL").clicked() {
                                actions.push(UiAction::EnqueueDownload {
                                    manga: manga.clone(),
                                    chapter: ch.clone(),
                                });
                            }
                        });
                    });
                });
            ui.add_space(4.0);
        }
    });
}

fn render_reader(
    ctx: &egui::Context,
    reader: &ReaderState,
    textures: &HashMap<String, egui::TextureHandle>,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    if reader.chrome_visible {
        egui::TopBottomPanel::top("reader_top")
            .frame(
                egui::Frame::new()
                    .fill(Color32::from_rgba_unmultiplied(0, 0, 0, 225))
                    .inner_margin(Margin::same(10)),
            )
            .show(ctx, |ui| {
                ui.horizontal(|ui| {
                    if ui.button("← Back").clicked() {
                        actions.push(UiAction::CloseReader);
                    }
                    ui.label(
                        egui::RichText::new(&reader.chapter_title)
                            .strong()
                            .color(p.text),
                    );
                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                        if ui.button("Bookmark").clicked() {
                            actions.push(UiAction::ReaderToggleBookmark);
                        }
                    });
                });
                ui.horizontal_wrapped(|ui| {
                    for mode in ReaderMode::all() {
                        let active = reader.mode == *mode;
                        if ui
                            .add(
                                egui::Button::new(egui::RichText::new(mode.label()).size(11.0))
                                    .fill(if active { p.accent } else { p.card }),
                            )
                            .clicked()
                        {
                            actions.push(UiAction::ReaderSetMode(*mode));
                        }
                    }
                });
            });

        egui::TopBottomPanel::bottom("reader_bottom")
            .frame(
                egui::Frame::new()
                    .fill(Color32::from_rgba_unmultiplied(0, 0, 0, 225))
                    .inner_margin(Margin::same(10)),
            )
            .show(ctx, |ui| {
                ui.horizontal(|ui| {
                    if ui.button("Prev").clicked() {
                        actions.push(UiAction::ReaderStepBackward);
                    }
                    let total = reader.page_count().max(1);
                    let mut page_num = reader.current_page + 1;
                    if ui
                        .add(egui::Slider::new(&mut page_num, 1..=total).show_value(false))
                        .changed()
                    {
                        actions.push(UiAction::ReaderJumpTo(page_num - 1));
                    }
                    ui.label(format!(
                        "{}/{}",
                        reader.current_page + 1,
                        reader.page_count()
                    ));
                    if ui.button("Next").clicked() {
                        actions.push(UiAction::ReaderStepForward);
                    }
                });
            });
    }

    egui::CentralPanel::default()
        .frame(
            egui::Frame::new()
                .fill(Color32::BLACK)
                .inner_margin(Margin::ZERO),
        )
        .show(ctx, |ui| {
            let avail = ui.available_size();
            if reader.mode.is_vertical() {
                egui::ScrollArea::vertical().show(ui, |ui| {
                    for page in &reader.pages {
                        if let Some(tex) = textures.get(&page.url) {
                            let aspect = tex.size_vec2().y / tex.size_vec2().x.max(1.0);
                            let w = avail.x * reader.zoom;
                            let h = w * aspect;
                            let resp = ui.add(
                                egui::Image::new(tex)
                                    .fit_to_exact_size(egui::vec2(w, h))
                                    .sense(egui::Sense::click()),
                            );
                            if resp.clicked() {
                                actions.push(UiAction::ReaderToggleChrome);
                            }
                        } else {
                            actions.push(UiAction::RequestImage(page.url.clone()));
                            let (rect, resp) = ui.allocate_exact_size(
                                egui::vec2(avail.x, 320.0),
                                egui::Sense::click(),
                            );
                            ui.painter().text(
                                rect.center(),
                                egui::Align2::CENTER_CENTER,
                                format!("Loading page {}…", page.index + 1),
                                egui::FontId::proportional(14.0),
                                p.text_muted,
                            );
                            if resp.clicked() {
                                actions.push(UiAction::ReaderToggleChrome);
                            }
                        }
                        if reader.mode == ReaderMode::Vertical {
                            ui.add_space(6.0);
                        }
                    }
                });
            } else {
                let spread = reader.visible_spread();
                let resp = ui
                    .centered_and_justified(|ui| {
                        ui.horizontal_centered(|ui| {
                            let per_w = (avail.x / spread.len().max(1) as f32) * reader.zoom;
                            for idx in &spread {
                                if let Some(page) = reader.pages.get(*idx) {
                                    if let Some(tex) = textures.get(&page.url) {
                                        let size =
                                            fit_size(tex.size_vec2(), egui::vec2(per_w, avail.y));
                                        ui.add(egui::Image::new(tex).fit_to_exact_size(size));
                                    } else {
                                        actions.push(UiAction::RequestImage(page.url.clone()));
                                        ui.label(format!("Loading page {}…", idx + 1));
                                    }
                                }
                            }
                        });
                    })
                    .response
                    .interact(egui::Sense::click());

                if resp.clicked() {
                    if let Some(pos) = resp.interact_pointer_pos() {
                        let ratio = pos.x / avail.x.max(1.0);
                        if ratio < 0.3 {
                            if reader.mode.is_rtl() {
                                actions.push(UiAction::ReaderStepForward);
                            } else {
                                actions.push(UiAction::ReaderStepBackward);
                            }
                        } else if ratio > 0.7 {
                            if reader.mode.is_rtl() {
                                actions.push(UiAction::ReaderStepBackward);
                            } else {
                                actions.push(UiAction::ReaderStepForward);
                            }
                        } else {
                            actions.push(UiAction::ReaderToggleChrome);
                        }
                    }
                }
            }
        });
}

fn render_downloads(
    ui: &mut egui::Ui,
    vm: &ViewModel<'_>,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    ui.heading(
        egui::RichText::new("Downloads")
            .size(24.0)
            .strong()
            .color(p.text),
    );
    ui.label(
        egui::RichText::new(format!(
            "Offline storage: {:.1} MB",
            vm.downloads_bytes as f64 / 1_048_576.0
        ))
        .size(12.0)
        .color(p.text_muted),
    );
    ui.add_space(8.0);

    egui::ScrollArea::vertical().show(ui, |ui| {
        if vm.downloads.is_empty() {
            empty_state(
                ui,
                "No downloads queued.",
                "Tap DL on any chapter to save it for offline reading.",
                p,
            );
            return;
        }
        for task in vm.downloads {
            egui::Frame::new()
                .fill(p.card)
                .corner_radius(CornerRadius::same(10))
                .inner_margin(Margin::same(12))
                .show(ui, |ui| {
                    ui.label(
                        egui::RichText::new(&task.manga_title)
                            .strong()
                            .color(p.text),
                    );
                    ui.label(
                        egui::RichText::new(&task.chapter_title)
                            .size(12.0)
                            .color(p.text_muted),
                    );
                    let frac = if task.total_pages > 0 {
                        task.downloaded_pages as f32 / task.total_pages as f32
                    } else {
                        0.0
                    };
                    ui.add(egui::ProgressBar::new(frac).text(format!(
                        "{:?} ({}/{})",
                        task.status, task.downloaded_pages, task.total_pages
                    )));
                    ui.horizontal(|ui| {
                        match task.status {
                            DownloadStatus::Downloading | DownloadStatus::Queued => {
                                if ui.button("Pause").clicked() {
                                    actions.push(UiAction::PauseDownload {
                                        manga_id: task.manga_id,
                                        chapter_id: task.chapter_id,
                                        downloaded: task.downloaded_pages,
                                        total: task.total_pages,
                                    });
                                }
                            }
                            DownloadStatus::Paused | DownloadStatus::Failed => {
                                if ui.button("Resume / Retry").clicked() {
                                    actions.push(UiAction::ResumeDownload {
                                        manga_id: task.manga_id,
                                        chapter_id: task.chapter_id,
                                        downloaded: task.downloaded_pages,
                                        total: task.total_pages,
                                    });
                                }
                            }
                            DownloadStatus::Completed => {
                                ui.label(
                                    egui::RichText::new("Ready offline")
                                        .color(p.success)
                                        .size(12.0),
                                );
                            }
                        }
                        if ui
                            .button(egui::RichText::new("Delete").color(p.danger))
                            .clicked()
                        {
                            actions.push(UiAction::DeleteDownload {
                                source: task.source.clone(),
                                manga_id: task.manga_id,
                                chapter_id: task.chapter_id,
                            });
                        }
                    });
                });
            ui.add_space(6.0);
        }
    });
}

fn render_settings(
    ui: &mut egui::Ui,
    vm: &mut ViewModel<'_>,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    ui.heading(
        egui::RichText::new("Settings")
            .size(24.0)
            .strong()
            .color(p.text),
    );
    ui.add_space(8.0);

    let mut changed = false;
    egui::ScrollArea::vertical().show(ui, |ui| {
        changed |= ui
            .checkbox(
                &mut vm.settings.amoled_pure_black,
                "AMOLED pure black background",
            )
            .changed();
        changed |= ui
            .checkbox(
                &mut vm.settings.auto_next_chapter,
                "Auto-advance to next chapter",
            )
            .changed();
        changed |= ui
            .checkbox(&mut vm.settings.hide_nsfw, "Hide adult / NSFW titles")
            .changed();
        changed |= ui
            .checkbox(
                &mut vm.settings.show_progress_bar,
                "Show reading progress bar",
            )
            .changed();

        ui.add_space(8.0);
        ui.label("Default Reader Mode");
        egui::ComboBox::from_id_salt("default_reader_mode")
            .selected_text(vm.settings.default_reader_mode.label())
            .show_ui(ui, |ui| {
                for mode in ReaderMode::all() {
                    if ui
                        .selectable_value(&mut vm.settings.default_reader_mode, *mode, mode.label())
                        .changed()
                    {
                        changed = true;
                    }
                }
            });

        ui.add_space(8.0);
        ui.label(format!(
            "Page preload radius: {}",
            vm.settings.preload_pages
        ));
        changed |= ui
            .add(egui::Slider::new(&mut vm.settings.preload_pages, 1..=12))
            .changed();

        ui.label(format!(
            "Max image dimension: {} px",
            vm.settings.max_image_dimension
        ));
        changed |= ui
            .add(egui::Slider::new(
                &mut vm.settings.max_image_dimension,
                1024..=4096,
            ))
            .changed();

        ui.add_space(10.0);
        ui.label(
            egui::RichText::new(format!(
                "Image cache: {:.1} MB",
                vm.cache_bytes as f64 / 1_048_576.0
            ))
            .color(p.text_muted),
        );
        if ui.button("Clear Image Cache").clicked() {
            actions.push(UiAction::ClearCache);
        }

        ui.add_space(16.0);
        ui.separator();
        ui.label(egui::RichText::new("Kototoro Rust v0.1.0 (Apache-2.0)").strong());
        ui.label(
            egui::RichText::new(
                "Pure Rust native manga & comic reader. Zero video, novel, or JVM bloat.",
            )
            .size(12.0)
            .color(p.text_muted),
        );
    });

    if changed {
        actions.push(UiAction::SaveSettings(vm.settings.clone()));
    }
}

fn manga_card(
    ui: &mut egui::Ui,
    manga: &Manga,
    subtitle: Option<&str>,
    textures: &HashMap<String, egui::TextureHandle>,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    let resp = egui::Frame::new()
        .fill(p.card)
        .corner_radius(CornerRadius::same(12))
        .inner_margin(Margin::same(10))
        .show(ui, |ui| {
            ui.horizontal(|ui| {
                cover_box(
                    ui,
                    &manga.cover_url,
                    textures,
                    p,
                    egui::vec2(56.0, 80.0),
                    actions,
                );
                ui.vertical(|ui| {
                    ui.label(
                        egui::RichText::new(&manga.title)
                            .strong()
                            .size(15.0)
                            .color(p.text),
                    );
                    if let Some(sub) = subtitle {
                        ui.label(egui::RichText::new(sub).size(12.0).color(p.accent));
                    }
                    ui.label(
                        egui::RichText::new(format!(
                            "{} · {}",
                            manga.content_type.as_str(),
                            manga.source
                        ))
                        .size(11.0)
                        .color(p.text_muted),
                    );
                });
            });
        })
        .response
        .interact(egui::Sense::click());
    if resp.clicked() {
        actions.push(UiAction::OpenManga(manga.clone()));
    }
    ui.add_space(6.0);
}

fn cover_box(
    ui: &mut egui::Ui,
    url: &str,
    textures: &HashMap<String, egui::TextureHandle>,
    p: &Palette,
    size: egui::Vec2,
    actions: &mut Vec<UiAction>,
) {
    if !url.is_empty() {
        if let Some(tex) = textures.get(url) {
            ui.add(
                egui::Image::new(tex)
                    .fit_to_exact_size(size)
                    .corner_radius(CornerRadius::same(8)),
            );
            return;
        }
        actions.push(UiAction::RequestImage(url.to_string()));
    }
    let (rect, _) = ui.allocate_exact_size(size, egui::Sense::hover());
    ui.painter()
        .rect_filled(rect, CornerRadius::same(8), p.surface);
}

fn empty_state(ui: &mut egui::Ui, title: &str, subtitle: &str, p: &Palette) {
    ui.add_space(36.0);
    ui.vertical_centered(|ui| {
        ui.label(egui::RichText::new(title).size(17.0).strong().color(p.text));
        ui.label(egui::RichText::new(subtitle).size(13.0).color(p.text_muted));
    });
}

fn fit_size(src: egui::Vec2, bounds: egui::Vec2) -> egui::Vec2 {
    if src.x <= 0.0 || src.y <= 0.0 {
        return bounds;
    }
    let scale = (bounds.x / src.x).min(bounds.y / src.y);
    egui::vec2(src.x * scale, src.y * scale)
}
