//! More & Settings hub — Downloads Queue, Bookmarks, Statistics, Sources,
//! Appearance (Light/Dark/AMOLED + Grid + Safe-Area Insets), Reader Defaults,
//! Backup & Cache, and About.

use crate::icons::{self, Icon};
use crate::theme::{bold_font, regular_font, Palette};
use crate::widgets::{circle_icon_button, cover_image, empty_state, filter_chip, progress_bar};
use crate::{MoreSection, UiAction, ViewModel};
use egui::{vec2, CornerRadius, Margin, Sense, Stroke};
use kototoro_manga::DownloadStatus;
use kototoro_settings::{ReaderBackground, ReaderMode, ThemeMode};

pub fn render(
    ui: &mut egui::Ui,
    vm: &mut ViewModel<'_>,
    dock_reserve: f32,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    if vm.more_section != MoreSection::Menu {
        ui.horizontal(|ui| {
            if circle_icon_button(ui, Icon::Back, 38.0, p.surface, p.text, Some(p.border)).clicked()
            {
                actions.push(UiAction::OpenMoreSection(MoreSection::Menu));
            }
            let title = match vm.more_section {
                MoreSection::Downloads => "Downloads",
                MoreSection::Bookmarks => "Bookmarks",
                MoreSection::Stats => "Reading Statistics",
                MoreSection::Sources => "Sources & Storage",
                MoreSection::Appearance => "Appearance",
                MoreSection::ReaderDefaults => "Reader Defaults",
                MoreSection::BackupAndCache => "Backup & Cache",
                MoreSection::About => "About Kototoro Rust",
                MoreSection::Menu => "More",
            };
            ui.label(
                egui::RichText::new(title)
                    .font(bold_font(22.0))
                    .color(p.text),
            );
        });
        ui.add_space(10.0);
    } else {
        ui.label(
            egui::RichText::new("More")
                .font(bold_font(26.0))
                .color(p.text),
        );
        ui.add_space(8.0);
    }

    egui::ScrollArea::vertical()
        .auto_shrink([false, false])
        .show(ui, |ui| {
            match vm.more_section {
                MoreSection::Menu => render_menu(ui, vm, p, actions),
                MoreSection::Downloads => render_downloads(ui, vm, p, actions),
                MoreSection::Bookmarks => render_bookmarks(ui, vm, p, actions),
                MoreSection::Stats => render_stats(ui, vm, p),
                MoreSection::Sources => render_sources(ui, vm, p, actions),
                MoreSection::Appearance => render_appearance(ui, vm, p, actions),
                MoreSection::ReaderDefaults => render_reader_defaults(ui, vm, p, actions),
                MoreSection::BackupAndCache => render_backup_cache(ui, vm, p, actions),
                MoreSection::About => render_about(ui, p),
            }
            ui.add_space(dock_reserve);
        });
}

fn render_menu(ui: &mut egui::Ui, vm: &ViewModel<'_>, p: &Palette, actions: &mut Vec<UiAction>) {
    let entries = [
        (
            MoreSection::Downloads,
            Icon::Download,
            "Downloads",
            format!(
                "{} items · {:.1} MB",
                vm.downloads.len(),
                vm.downloads_bytes as f64 / 1_048_576.0
            ),
        ),
        (
            MoreSection::Bookmarks,
            Icon::Bookmark,
            "Bookmarks",
            format!("{} saved pages", vm.bookmarks.len()),
        ),
        (
            MoreSection::Stats,
            Icon::BarChart,
            "Statistics",
            format!("{} chapters read", vm.stats.chapters_read),
        ),
        (
            MoreSection::Sources,
            Icon::Globe,
            "Sources & Local Folder",
            "MangaDex API v5, Local CBZ/ZIP".into(),
        ),
        (
            MoreSection::Appearance,
            Icon::Sliders,
            "Appearance",
            format!(
                "{} theme · {} columns",
                vm.settings.theme_mode.label(),
                vm.settings.grid_columns
            ),
        ),
        (
            MoreSection::ReaderDefaults,
            Icon::BookOpen,
            "Reader Defaults",
            format!(
                "{} · {}",
                vm.settings.default_reader_mode.label(),
                vm.settings.reader_background.label()
            ),
        ),
        (
            MoreSection::BackupAndCache,
            Icon::Folder,
            "Backup & Cache",
            format!("Cache: {:.1} MB", vm.cache_bytes as f64 / 1_048_576.0),
        ),
        (
            MoreSection::About,
            Icon::Info,
            "About",
            "Kototoro Rust v0.2.0 (Apache-2.0)".into(),
        ),
    ];

    for (sec, icon, title, subtitle) in entries {
        let resp = egui::Frame::new()
            .fill(p.surface)
            .stroke(Stroke::new(1.0_f32, p.border))
            .corner_radius(CornerRadius::same(18))
            .inner_margin(Margin::symmetric(14, 12))
            .show(ui, |ui| {
                ui.horizontal(|ui| {
                    let (ir, _) = ui.allocate_exact_size(vec2(38.0, 38.0), Sense::hover());
                    ui.painter().circle_filled(ir.center(), 19.0, p.accent_soft);
                    icons::draw(ui.painter(), ir.center(), 18.0, icon, p.accent);
                    ui.add_space(4.0);
                    ui.vertical(|ui| {
                        ui.label(
                            egui::RichText::new(title)
                                .font(bold_font(15.0))
                                .color(p.text),
                        );
                        ui.label(
                            egui::RichText::new(subtitle)
                                .font(regular_font(12.0))
                                .color(p.text_muted),
                        );
                    });
                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                        let (cr, _) = ui.allocate_exact_size(vec2(18.0, 18.0), Sense::hover());
                        icons::draw(
                            ui.painter(),
                            cr.center(),
                            16.0,
                            Icon::ChevronRight,
                            p.text_muted,
                        );
                    });
                });
            })
            .response
            .interact(Sense::click());
        if resp.clicked() {
            actions.push(UiAction::OpenMoreSection(sec));
        }
        ui.add_space(6.0);
    }
}

fn render_downloads(
    ui: &mut egui::Ui,
    vm: &ViewModel<'_>,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    ui.label(
        egui::RichText::new(format!(
            "Offline storage used: {:.1} MB",
            vm.downloads_bytes as f64 / 1_048_576.0
        ))
        .font(regular_font(12.5))
        .color(p.text_muted),
    );
    ui.add_space(8.0);
    if vm.downloads.is_empty() {
        empty_state(
            ui,
            Icon::Download,
            "Download queue is empty",
            "Tap the download icon on any chapter for offline reading.",
            p,
        );
        return;
    }
    for task in vm.downloads {
        egui::Frame::new()
            .fill(p.surface)
            .stroke(Stroke::new(1.0_f32, p.border))
            .corner_radius(CornerRadius::same(16))
            .inner_margin(Margin::same(12))
            .show(ui, |ui| {
                ui.label(
                    egui::RichText::new(&task.manga_title)
                        .font(bold_font(14.5))
                        .color(p.text),
                );
                ui.label(
                    egui::RichText::new(&task.chapter_title)
                        .font(regular_font(12.0))
                        .color(p.text_muted),
                );
                ui.add_space(4.0);
                let frac = if task.total_pages > 0 {
                    task.downloaded_pages as f32 / task.total_pages as f32
                } else {
                    0.0
                };
                progress_bar(ui, frac, 6.0, p);
                ui.label(
                    egui::RichText::new(format!(
                        "{} · {}/{} pages",
                        task.status.label(),
                        task.downloaded_pages,
                        task.total_pages
                    ))
                    .font(regular_font(11.5))
                    .color(match task.status {
                        DownloadStatus::Completed => p.success,
                        DownloadStatus::Failed => p.danger,
                        _ => p.text_muted,
                    }),
                );
                if let Some(err) = &task.error {
                    ui.label(
                        egui::RichText::new(err)
                            .font(regular_font(11.0))
                            .color(p.danger),
                    );
                }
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
                            if ui.button("Resume").clicked() {
                                actions.push(UiAction::ResumeDownload {
                                    manga_id: task.manga_id,
                                    chapter_id: task.chapter_id,
                                    downloaded: task.downloaded_pages,
                                    total: task.total_pages,
                                });
                            }
                        }
                        DownloadStatus::Completed => {}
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
}

fn render_bookmarks(
    ui: &mut egui::Ui,
    vm: &ViewModel<'_>,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    if vm.bookmarks.is_empty() {
        empty_state(
            ui,
            Icon::Bookmark,
            "No bookmarks yet",
            "Bookmark any page inside the manga reader to jump back anytime.",
            p,
        );
        return;
    }
    for (manga, bm) in vm.bookmarks {
        egui::Frame::new()
            .fill(p.surface)
            .stroke(Stroke::new(1.0_f32, p.border))
            .corner_radius(CornerRadius::same(16))
            .inner_margin(Margin::same(10))
            .show(ui, |ui| {
                ui.horizontal(|ui| {
                    cover_image(
                        ui,
                        &bm.image_url,
                        vm.textures,
                        p,
                        vec2(54.0, 76.0),
                        10,
                        actions,
                    );
                    ui.vertical(|ui| {
                        ui.label(
                            egui::RichText::new(&manga.title)
                                .font(bold_font(14.5))
                                .color(p.text),
                        );
                        ui.label(
                            egui::RichText::new(format!("Page {}", bm.page + 1))
                                .font(regular_font(12.0))
                                .color(p.accent),
                        );
                        ui.horizontal(|ui| {
                            if ui.button("Open manga").clicked() {
                                actions.push(UiAction::OpenManga(manga.clone()));
                            }
                            if ui
                                .button(egui::RichText::new("Delete").color(p.danger))
                                .clicked()
                            {
                                actions.push(UiAction::DeleteBookmark {
                                    manga_id: bm.manga_id,
                                    chapter_id: bm.chapter_id,
                                    page: bm.page,
                                });
                            }
                        });
                    });
                });
            });
        ui.add_space(6.0);
    }
}

fn render_stats(ui: &mut egui::Ui, vm: &ViewModel<'_>, p: &Palette) {
    let cards = [
        ("Favorites", vm.stats.total_favourites.to_string()),
        ("Currently Reading", vm.stats.reading_count.to_string()),
        ("Completed Titles", vm.stats.completed_count.to_string()),
        ("Read Later", vm.stats.plan_to_read_count.to_string()),
        ("History Entries", vm.stats.history_count.to_string()),
        ("Chapters Read", vm.stats.chapters_read.to_string()),
        ("Saved Bookmarks", vm.stats.bookmarks_count.to_string()),
        (
            "Downloaded Chapters",
            vm.stats.downloads_completed.to_string(),
        ),
    ];
    for pair in cards.chunks(2) {
        ui.columns(2, |cols| {
            for (i, (label, val)) in pair.iter().enumerate() {
                egui::Frame::new()
                    .fill(p.surface)
                    .stroke(Stroke::new(1.0_f32, p.border))
                    .corner_radius(CornerRadius::same(18))
                    .inner_margin(Margin::same(14))
                    .show(&mut cols[i], |ui| {
                        ui.label(
                            egui::RichText::new(val)
                                .font(bold_font(26.0))
                                .color(p.accent),
                        );
                        ui.label(
                            egui::RichText::new(*label)
                                .font(regular_font(12.5))
                                .color(p.text_muted),
                        );
                    });
            }
        });
        ui.add_space(6.0);
    }
}

fn render_sources(
    ui: &mut egui::Ui,
    vm: &mut ViewModel<'_>,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    let mut changed = false;
    card(ui, p, |ui| {
        ui.label(
            egui::RichText::new("Active Sources")
                .font(bold_font(15.0))
                .color(p.text),
        );
        ui.label(
            egui::RichText::new("• MangaDex (Public REST API v5 — ratings, tags, chapters, pages)")
                .font(regular_font(13.0))
                .color(p.text_muted),
        );
        ui.label(
            egui::RichText::new("• Local Storage (CBZ, ZIP, and image folders with ComicInfo.xml)")
                .font(regular_font(13.0))
                .color(p.text_muted),
        );
    });
    ui.add_space(8.0);
    card(ui, p, |ui| {
        ui.label(
            egui::RichText::new("Preferred chapter language")
                .font(bold_font(14.0))
                .color(p.text),
        );
        ui.horizontal_wrapped(|ui| {
            for code in ["en", "ja", "es", "fr", "pt-br", "id", "ko", "zh", "all"] {
                if filter_chip(
                    ui,
                    &code.to_uppercase(),
                    vm.settings.preferred_language == code,
                    None,
                    p,
                )
                .clicked()
                {
                    vm.settings.preferred_language = code.to_string();
                    changed = true;
                }
            }
        });
        ui.add_space(6.0);
        changed |= ui
            .checkbox(&mut vm.settings.hide_nsfw, "Hide adult / NSFW titles")
            .changed();
        changed |= ui
            .checkbox(
                &mut vm.settings.data_saver,
                "MangaDex Data Saver (faster, lower RAM)",
            )
            .changed();
    });
    ui.add_space(8.0);
    card(ui, p, |ui| {
        ui.label(
            egui::RichText::new("Local Manga Folder (optional)")
                .font(bold_font(14.0))
                .color(p.text),
        );
        ui.label(
            egui::RichText::new("Leave blank to use app-internal storage.")
                .font(regular_font(12.0))
                .color(p.text_muted),
        );
        if ui
            .add(
                egui::TextEdit::singleline(&mut vm.settings.local_manga_dir)
                    .hint_text("/storage/emulated/0/Download/Manga")
                    .desired_width(f32::INFINITY),
            )
            .lost_focus()
        {
            changed = true;
        }
    });
    if changed {
        actions.push(UiAction::SaveSettings(vm.settings.clone()));
    }
}

fn render_appearance(
    ui: &mut egui::Ui,
    vm: &mut ViewModel<'_>,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    let mut changed = false;
    card(ui, p, |ui| {
        ui.label(
            egui::RichText::new("Theme")
                .font(bold_font(14.5))
                .color(p.text),
        );
        ui.horizontal(|ui| {
            for mode in ThemeMode::all() {
                if filter_chip(ui, mode.label(), vm.settings.theme_mode == *mode, None, p).clicked()
                {
                    vm.settings.theme_mode = *mode;
                    changed = true;
                }
            }
        });
        ui.add_space(8.0);
        ui.label(
            egui::RichText::new("Poster Grid Columns")
                .font(bold_font(14.5))
                .color(p.text),
        );
        ui.horizontal(|ui| {
            for c in [2usize, 3, 4, 5] {
                if filter_chip(ui, &format!("{c}"), vm.settings.grid_columns == c, None, p)
                    .clicked()
                {
                    vm.settings.grid_columns = c;
                    changed = true;
                }
            }
        });
        ui.add_space(8.0);
        ui.label(
            egui::RichText::new("App Language")
                .font(bold_font(14.5))
                .color(p.text),
        );
        ui.horizontal_wrapped(|ui| {
            for (code, label) in crate::i18n::SUPPORTED_UI_LANGUAGES {
                if filter_chip(ui, label, vm.settings.ui_language == *code, None, p).clicked() {
                    vm.settings.ui_language = (*code).to_string();
                    changed = true;
                }
            }
        });
    });
    ui.add_space(8.0);
    card(ui, p, |ui| {
        ui.label(
            egui::RichText::new("Display Safe-Area Insets")
                .font(bold_font(14.5))
                .color(p.text),
        );
        ui.label(
            egui::RichText::new("Adjust if status bar or gesture bar overlaps content.")
                .font(regular_font(12.0))
                .color(p.text_muted),
        );
        ui.add_space(4.0);
        ui.label(format!(
            "Top inset (status bar / cutout): {} dp",
            vm.settings.safe_top_inset_dp
        ));
        changed |= ui
            .add(egui::Slider::new(
                &mut vm.settings.safe_top_inset_dp,
                0..=64,
            ))
            .changed();
        ui.label(format!(
            "Bottom inset (navigation bar): {} dp",
            vm.settings.safe_bottom_inset_dp
        ));
        changed |= ui
            .add(egui::Slider::new(
                &mut vm.settings.safe_bottom_inset_dp,
                0..=64,
            ))
            .changed();
    });
    if changed {
        actions.push(UiAction::SaveSettings(vm.settings.clone()));
    }
}

fn render_reader_defaults(
    ui: &mut egui::Ui,
    vm: &mut ViewModel<'_>,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    let mut changed = false;
    card(ui, p, |ui| {
        ui.label(
            egui::RichText::new("Default Reading Mode")
                .font(bold_font(14.5))
                .color(p.text),
        );
        ui.horizontal_wrapped(|ui| {
            for mode in ReaderMode::all() {
                if filter_chip(
                    ui,
                    mode.label(),
                    vm.settings.default_reader_mode == *mode,
                    None,
                    p,
                )
                .clicked()
                {
                    vm.settings.default_reader_mode = *mode;
                    changed = true;
                }
            }
        });
        ui.add_space(8.0);
        ui.label(
            egui::RichText::new("Default Reader Background")
                .font(bold_font(14.5))
                .color(p.text),
        );
        ui.horizontal_wrapped(|ui| {
            for bg in ReaderBackground::all() {
                if filter_chip(
                    ui,
                    bg.label(),
                    vm.settings.reader_background == *bg,
                    None,
                    p,
                )
                .clicked()
                {
                    vm.settings.reader_background = *bg;
                    changed = true;
                }
            }
        });
    });
    ui.add_space(8.0);
    card(ui, p, |ui| {
        changed |= ui
            .checkbox(
                &mut vm.settings.auto_next_chapter,
                "Auto-advance to next chapter",
            )
            .changed();
        changed |= ui
            .checkbox(
                &mut vm.settings.show_page_badge,
                "Show page counter badge in reader",
            )
            .changed();
        changed |= ui
            .checkbox(
                &mut vm.settings.show_progress_bar,
                "Show reading progress bar",
            )
            .changed();
        ui.add_space(6.0);
        ui.label(format!(
            "Page preload radius: {}",
            vm.settings.preload_pages
        ));
        changed |= ui
            .add(egui::Slider::new(&mut vm.settings.preload_pages, 1..=12))
            .changed();
        ui.label(format!(
            "Max image decode dimension: {} px",
            vm.settings.max_image_dimension
        ));
        changed |= ui
            .add(egui::Slider::new(
                &mut vm.settings.max_image_dimension,
                1024..=4096,
            ))
            .changed();
    });
    if changed {
        actions.push(UiAction::SaveSettings(vm.settings.clone()));
    }
}

fn render_backup_cache(
    ui: &mut egui::Ui,
    vm: &ViewModel<'_>,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    card(ui, p, |ui| {
        ui.label(
            egui::RichText::new("Image Cache")
                .font(bold_font(14.5))
                .color(p.text),
        );
        ui.label(
            egui::RichText::new(format!(
                "Used: {:.1} MB / {} MB limit",
                vm.cache_bytes as f64 / 1_048_576.0,
                vm.settings.disk_cache_limit_mb
            ))
            .color(p.text_muted),
        );
        if ui.button("Clear Image Cache").clicked() {
            actions.push(UiAction::ClearCache);
        }
    });
    ui.add_space(8.0);
    card(ui, p, |ui| {
        ui.label(
            egui::RichText::new("Library Backup (JSON)")
                .font(bold_font(14.5))
                .color(p.text),
        );
        ui.label(
            egui::RichText::new(format!("Backup file: {}", vm.backup_path_display))
                .font(regular_font(11.5))
                .color(p.text_muted),
        );
        ui.horizontal(|ui| {
            if ui
                .add(
                    egui::Button::new(egui::RichText::new("Export Backup").color(p.on_accent))
                        .fill(p.accent),
                )
                .clicked()
            {
                actions.push(UiAction::ExportBackup);
            }
            if ui.button("Restore Backup").clicked() {
                actions.push(UiAction::ImportBackup);
            }
        });
    });
}

fn render_about(ui: &mut egui::Ui, p: &Palette) {
    card(ui, p, |ui| {
        ui.label(
            egui::RichText::new("Kototoro Rust v0.2.0")
                .font(bold_font(19.0))
                .color(p.text),
        );
        ui.label(egui::RichText::new("Pure-Rust Native Android Manga Reader").color(p.accent));
        ui.add_space(6.0);
        ui.label(
            egui::RichText::new("Dedicated strictly to manga, manhwa, manhua, webtoons, and comics. Zero Kotlin/Java app wrapper, zero video/novel/OCR/TVBox bloat.")
                .font(regular_font(13.0))
                .color(p.text_muted),
        );
        ui.add_space(6.0);
        ui.label(
            egui::RichText::new(
                "Engine: Rust + egui/glow (GLES 3.0) + Tokio + rustls + bundled SQLite",
            )
            .font(regular_font(12.0))
            .color(p.text_muted),
        );
        ui.label(
            egui::RichText::new(
                "License: Apache License 2.0 (based on Kototoro-app/Kototoro v2.7.4)",
            )
            .font(regular_font(12.0))
            .color(p.text_muted),
        );
    });
}

fn card(ui: &mut egui::Ui, p: &Palette, contents: impl FnOnce(&mut egui::Ui)) {
    egui::Frame::new()
        .fill(p.surface)
        .stroke(Stroke::new(1.0_f32, p.border))
        .corner_radius(CornerRadius::same(18))
        .inner_margin(Margin::same(14))
        .show(ui, contents);
}
