//! Manga Details screen modeled directly on Kototoro Screenshot 2:
//! tinted cover backdrop, floating circular Back and action pill, hero poster
//! with rating badge and title, source chips, circular Bookmark and blue Heart,
//! Reading Status pill, glassy 2-column Metadata Card with progress bar,
//! expandable Description, tappable Genre chips, Chapters/Bookmarks tabs with
//! search and filter, and floating bottom action bar with wide blue Continue pill.

use crate::icons::{self, Icon};
use crate::theme::{bold_font, regular_font, Palette};
use crate::widgets::{circle_icon_button, cover_image, filter_chip, pill_search_bar, progress_bar};
use crate::{ChapterFilter, DetailsTab, NavTab, UiAction, ViewModel};
use egui::{pos2, vec2, Align2, Color32, CornerRadius, Margin, Rect, Sense, Stroke, StrokeKind};
use kototoro_manga::{Manga, ReadingStatus};

pub fn render(
    ctx: &egui::Context,
    manga: &Manga,
    vm: &mut ViewModel<'_>,
    p: &Palette,
    top_inset: f32,
    bottom_inset: f32,
    actions: &mut Vec<UiAction>,
) {
    let total_ch = vm.chapters.len();
    let read_count = vm
        .chapters
        .iter()
        .filter(|c| vm.read_chapters.contains(&c.id))
        .count();
    let progress_frac = if total_ch > 0 {
        read_count as f32 / total_ch as f32
    } else {
        0.0
    };
    let next_chapter = vm
        .chapters
        .iter()
        .find(|c| !vm.read_chapters.contains(&c.id))
        .or_else(|| vm.chapters.first())
        .cloned();

    egui::CentralPanel::default()
        .frame(egui::Frame::new().fill(p.bg).inner_margin(Margin::ZERO))
        .show(ctx, |ui| {
            let screen_w = ui.available_width();

            // Tinted cover backdrop header fading seamlessly into background
            if let Some(tex) = vm.textures.get(&manga.cover_url) {
                let bg_h = 265.0 + top_inset;
                let bg_rect = Rect::from_min_size(ui.min_rect().min, vec2(screen_w, bg_h));
                ui.painter().add(egui::Shape::Rect(
                    egui::epaint::RectShape::filled(
                        bg_rect,
                        CornerRadius::ZERO,
                        Color32::from_white_alpha(if p.is_dark { 58 } else { 95 }),
                    )
                    .with_texture(tex.id(), Rect::from_min_max(pos2(0.0, 0.0), pos2(1.0, 0.7))),
                ));
                // Multi-band vertical fade into `p.bg`
                for step in 0..10 {
                    let t0 = step as f32 / 10.0;
                    let y0 = bg_rect.top() + bg_h * t0;
                    let alpha = (t0 * t0 * 255.0).round() as u8;
                    let band = Rect::from_min_max(
                        pos2(bg_rect.left(), y0),
                        pos2(bg_rect.right(), y0 + bg_h / 10.0 + 1.0),
                    );
                    ui.painter().rect_filled(
                        band,
                        CornerRadius::ZERO,
                        Color32::from_rgba_unmultiplied(p.bg.r(), p.bg.g(), p.bg.b(), alpha),
                    );
                }
            }

            egui::ScrollArea::vertical()
                .auto_shrink([false, false])
                .show(ui, |ui| {
                    ui.add_space(top_inset + 58.0);

                    egui::Frame::new()
                        .inner_margin(Margin::symmetric(16, 0))
                        .show(ui, |ui| {
                            // Hero Row matching Screenshot 2
                            ui.horizontal_top(|ui| {
                                let cover_sz = vec2(114.0, 162.0);
                                let cover_rect = cover_image(
                                    ui,
                                    &manga.cover_url,
                                    vm.textures,
                                    p,
                                    cover_sz,
                                    14,
                                    actions,
                                );
                                // Rating badge inside cover top-right
                                if let Some(score) = manga.rating_display() {
                                    let pill = Rect::from_min_size(
                                        pos2(cover_rect.right() - 48.0, cover_rect.top() + 7.0),
                                        vec2(42.0, 19.0),
                                    );
                                    ui.painter().rect_filled(
                                        pill,
                                        CornerRadius::same(9),
                                        p.badge_bg,
                                    );
                                    icons::draw(
                                        ui.painter(),
                                        pos2(pill.left() + 9.0, pill.center().y),
                                        10.0,
                                        Icon::StarFilled,
                                        Color32::from_rgb(255, 214, 64),
                                    );
                                    ui.painter().text(
                                        pos2(pill.left() + 17.0, pill.center().y),
                                        Align2::LEFT_CENTER,
                                        score,
                                        bold_font(10.0),
                                        Color32::WHITE,
                                    );
                                }
                                // Content type pill bottom-right
                                let bt = manga.content_type.badge();
                                let br = Rect::from_min_size(
                                    pos2(cover_rect.right() - 52.0, cover_rect.bottom() - 20.0),
                                    vec2(46.0, 15.0),
                                );
                                ui.painter()
                                    .rect_filled(br, CornerRadius::same(7), p.manga_pill);
                                ui.painter().text(
                                    br.center(),
                                    Align2::CENTER_CENTER,
                                    bt,
                                    bold_font(8.0),
                                    Color32::from_rgb(20, 20, 24),
                                );

                                ui.add_space(10.0);
                                ui.vertical(|ui| {
                                    ui.label(
                                        egui::RichText::new(&manga.title)
                                            .font(bold_font(20.5))
                                            .color(p.text),
                                    );
                                    ui.add_space(4.0);
                                    // Source pill chip
                                    egui::Frame::new()
                                        .fill(p.pill)
                                        .stroke(Stroke::new(1.0_f32, p.border))
                                        .corner_radius(CornerRadius::same(14))
                                        .inner_margin(Margin::symmetric(10, 4))
                                        .show(ui, |ui| {
                                            ui.horizontal(|ui| {
                                                let (ir, _) = ui.allocate_exact_size(
                                                    vec2(13.0, 13.0),
                                                    Sense::hover(),
                                                );
                                                icons::draw(
                                                    ui.painter(),
                                                    ir.center(),
                                                    12.0,
                                                    if manga.source == "local" {
                                                        Icon::Device
                                                    } else {
                                                        Icon::Globe
                                                    },
                                                    p.accent,
                                                );
                                                ui.label(
                                                    egui::RichText::new(
                                                        if manga.source == "local" {
                                                            "Local storage"
                                                        } else {
                                                            "MangaDex"
                                                        },
                                                    )
                                                    .font(bold_font(11.5))
                                                    .color(p.text),
                                                );
                                            });
                                        });
                                    ui.add_space(8.0);

                                    // Circular Category/Shelf button + Blue Heart + Reading Status pill
                                    ui.horizontal_wrapped(|ui| {
                                        if circle_icon_button(
                                            ui,
                                            Icon::Folder,
                                            38.0,
                                            p.pill,
                                            p.text,
                                            Some(p.border),
                                        )
                                        .clicked()
                                        {
                                            *vm.details_category_sheet_open =
                                                !*vm.details_category_sheet_open;
                                        }
                                        let fav_bg =
                                            if vm.selected_is_fav { p.accent } else { p.pill };
                                        let fav_fg = if vm.selected_is_fav {
                                            Color32::WHITE
                                        } else {
                                            p.text
                                        };
                                        if circle_icon_button(
                                            ui,
                                            if vm.selected_is_fav {
                                                Icon::HeartFilled
                                            } else {
                                                Icon::Heart
                                            },
                                            38.0,
                                            fav_bg,
                                            fav_fg,
                                            if vm.selected_is_fav {
                                                None
                                            } else {
                                                Some(p.border)
                                            },
                                        )
                                        .clicked()
                                        {
                                            actions.push(UiAction::ToggleFavourite(manga.clone()));
                                        }

                                        // Reading status pill button
                                        let status_label = if vm.selected_prefs.reading_status
                                            == ReadingStatus::None
                                        {
                                            "Status"
                                        } else {
                                            vm.selected_prefs.reading_status.label()
                                        };
                                        if ui
                                            .add(
                                                egui::Button::new(
                                                    egui::RichText::new(status_label)
                                                        .font(bold_font(12.0))
                                                        .color(p.text),
                                                )
                                                .fill(p.pill)
                                                .stroke(Stroke::new(1.0_f32, p.border))
                                                .corner_radius(CornerRadius::same(19))
                                                .min_size(vec2(0.0, 38.0)),
                                            )
                                            .clicked()
                                        {
                                            *vm.details_status_menu_open =
                                                !*vm.details_status_menu_open;
                                        }
                                    });
                                });
                            });

                            // Inline Reading Status Picker
                            if *vm.details_status_menu_open {
                                ui.add_space(6.0);
                                egui::Frame::new()
                                    .fill(p.surface)
                                    .stroke(Stroke::new(1.0_f32, p.border))
                                    .corner_radius(CornerRadius::same(18))
                                    .inner_margin(Margin::same(10))
                                    .show(ui, |ui| {
                                        ui.horizontal_wrapped(|ui| {
                                            for st in ReadingStatus::all() {
                                                let active =
                                                    vm.selected_prefs.reading_status == *st;
                                                if filter_chip(ui, st.label(), active, None, p)
                                                    .clicked()
                                                {
                                                    actions.push(UiAction::SetReadingStatus {
                                                        manga: manga.clone(),
                                                        status: *st,
                                                    });
                                                    *vm.details_status_menu_open = false;
                                                }
                                            }
                                        });
                                    });
                            }

                            // Inline Category Assignment Sheet
                            if *vm.details_category_sheet_open {
                                ui.add_space(6.0);
                                egui::Frame::new()
                                    .fill(p.surface)
                                    .stroke(Stroke::new(1.0_f32, p.border))
                                    .corner_radius(CornerRadius::same(18))
                                    .inner_margin(Margin::same(10))
                                    .show(ui, |ui| {
                                        ui.horizontal(|ui| {
                                            ui.label(
                                                egui::RichText::new("Shelf categories")
                                                    .font(bold_font(12.5))
                                                    .color(p.text),
                                            );
                                            if ui.button("+ New").clicked() {
                                                *vm.add_category_open = true;
                                            }
                                        });
                                        ui.add_space(4.0);
                                        ui.horizontal_wrapped(|ui| {
                                            for cat in vm.categories {
                                                let in_cat =
                                                    vm.selected_manga_categories.contains(&cat.id);
                                                if filter_chip(
                                                    ui,
                                                    &cat.title,
                                                    in_cat,
                                                    if in_cat { Some(Icon::Check) } else { None },
                                                    p,
                                                )
                                                .clicked()
                                                {
                                                    actions.push(UiAction::ToggleMangaCategory {
                                                        manga: manga.clone(),
                                                        category_id: cat.id,
                                                    });
                                                }
                                            }
                                        });
                                    });
                            }

                            ui.add_space(14.0);

                            // Glassy 2-Column Metadata Card matching Screenshot 2
                            egui::Frame::new()
                                .fill(p.surface)
                                .stroke(Stroke::new(1.0_f32, p.border))
                                .corner_radius(CornerRadius::same(20))
                                .inner_margin(Margin::same(14))
                                .show(ui, |ui| {
                                    ui.columns(2, |cols| {
                                        let author = if manga.authors.is_empty() {
                                            "Unknown author".to_string()
                                        } else {
                                            manga.authors.join(", ")
                                        };
                                        meta_row(&mut cols[0], Icon::Info, &author, p);
                                        meta_row(&mut cols[1], Icon::Play, manga.state.label(), p);
                                    });
                                    ui.add_space(4.0);
                                    ui.columns(2, |cols| {
                                        meta_row(
                                            &mut cols[0],
                                            Icon::Globe,
                                            &vm.settings.preferred_language.to_uppercase(),
                                            p,
                                        );
                                        meta_row(
                                            &mut cols[1],
                                            Icon::BookOpen,
                                            &format!("{read_count}/{total_ch} read"),
                                            p,
                                        );
                                    });
                                    ui.add_space(4.0);
                                    meta_row(
                                        ui,
                                        Icon::Download,
                                        &format!("{} downloaded", vm.downloaded_chapters.len()),
                                        p,
                                    );
                                    ui.add_space(8.0);
                                    ui.horizontal(|ui| {
                                        let bar_w = (ui.available_width() - 42.0).max(60.0);
                                        ui.allocate_ui(vec2(bar_w, 8.0), |ui| {
                                            progress_bar(ui, progress_frac, 6.0, p);
                                        });
                                        ui.label(
                                            egui::RichText::new(format!(
                                                "{:.0}%",
                                                progress_frac * 100.0
                                            ))
                                            .font(bold_font(11.5))
                                            .color(p.text_muted),
                                        );
                                    });
                                });

                            ui.add_space(10.0);

                            // Description Card matching Screenshot 2
                            if let Some(desc) = &manga.description {
                                let clean = desc.trim();
                                if !clean.is_empty() {
                                    let shown = if *vm.details_desc_expanded || clean.len() <= 240 {
                                        clean.to_string()
                                    } else {
                                        format!("{}...", &clean[..clean.floor_char_boundary(240)])
                                    };
                                    let resp = egui::Frame::new()
                                        .fill(p.surface)
                                        .stroke(Stroke::new(1.0_f32, p.border))
                                        .corner_radius(CornerRadius::same(20))
                                        .inner_margin(Margin::same(14))
                                        .show(ui, |ui| {
                                            ui.label(
                                                egui::RichText::new("Description")
                                                    .font(bold_font(14.5))
                                                    .color(p.text),
                                            );
                                            ui.add_space(4.0);
                                            ui.label(
                                                egui::RichText::new(shown)
                                                    .font(regular_font(13.0))
                                                    .color(p.text_muted),
                                            );
                                            if clean.len() > 240 {
                                                ui.label(
                                                    egui::RichText::new(
                                                        if *vm.details_desc_expanded {
                                                            "Show less"
                                                        } else {
                                                            "Read more"
                                                        },
                                                    )
                                                    .font(bold_font(11.5))
                                                    .color(p.accent),
                                                );
                                            }
                                        })
                                        .response
                                        .interact(Sense::click());
                                    if resp.clicked() && clean.len() > 240 {
                                        *vm.details_desc_expanded = !*vm.details_desc_expanded;
                                    }
                                    ui.add_space(10.0);
                                }
                            }

                            // Genre / Tag Chips matching Screenshot 2 (tappable!)
                            let display_tags = if !manga.tags.is_empty() {
                                &manga.tags
                            } else {
                                vm.selected_tags
                            };
                            if !display_tags.is_empty() {
                                ui.horizontal_wrapped(|ui| {
                                    for tag in display_tags {
                                        if ui
                                            .add(
                                                egui::Button::new(
                                                    egui::RichText::new(&tag.title)
                                                        .font(regular_font(12.0))
                                                        .color(p.text),
                                                )
                                                .fill(p.surface)
                                                .stroke(Stroke::new(1.0_f32, p.border))
                                                .corner_radius(CornerRadius::same(12)),
                                            )
                                            .clicked()
                                        {
                                            *vm.selected_source = tag.source.clone();
                                            *vm.selected_discover_tags = vec![tag.key.clone()];
                                            actions.push(UiAction::BackFromDetails);
                                            actions.push(UiAction::SwitchTab(NavTab::Explore));
                                            actions.push(UiAction::BrowseDiscover {
                                                source_id: tag.source.clone(),
                                                sort: *vm.discover_sort,
                                                tags: vec![tag.key.clone()],
                                                page: 0,
                                                append: false,
                                            });
                                        }
                                    }
                                });
                                ui.add_space(12.0);
                            }

                            // Chapters / Bookmarks Tabs
                            ui.horizontal(|ui| {
                                let ch_active = *vm.details_tab == DetailsTab::Chapters;
                                if filter_chip(
                                    ui,
                                    &format!("Chapters ({total_ch})"),
                                    ch_active,
                                    Some(Icon::List),
                                    p,
                                )
                                .clicked()
                                {
                                    *vm.details_tab = DetailsTab::Chapters;
                                }
                                let bm_count = vm
                                    .bookmarks
                                    .iter()
                                    .filter(|(m, _)| m.id == manga.id)
                                    .count();
                                let bm_active = *vm.details_tab == DetailsTab::Bookmarks;
                                if filter_chip(
                                    ui,
                                    &format!("Bookmarks ({bm_count})"),
                                    bm_active,
                                    Some(Icon::Bookmark),
                                    p,
                                )
                                .clicked()
                                {
                                    *vm.details_tab = DetailsTab::Bookmarks;
                                }
                                ui.with_layout(
                                    egui::Layout::right_to_left(egui::Align::Center),
                                    |ui| {
                                        if circle_icon_button(
                                            ui,
                                            Icon::Sort,
                                            34.0,
                                            if vm.selected_prefs.chapters_reversed {
                                                p.accent_soft
                                            } else {
                                                p.surface
                                            },
                                            if vm.selected_prefs.chapters_reversed {
                                                p.accent
                                            } else {
                                                p.text
                                            },
                                            Some(p.border),
                                        )
                                        .clicked()
                                        {
                                            actions.push(UiAction::ToggleChaptersReversed(
                                                manga.clone(),
                                            ));
                                        }
                                    },
                                );
                            });
                            ui.add_space(6.0);

                            match *vm.details_tab {
                                DetailsTab::Chapters => {
                                    ui.horizontal(|ui| {
                                        for (f, label) in [
                                            (ChapterFilter::All, "All"),
                                            (ChapterFilter::Unread, "Unread"),
                                            (ChapterFilter::Downloaded, "Saved"),
                                        ] {
                                            if filter_chip(
                                                ui,
                                                label,
                                                *vm.details_chapter_filter == f,
                                                None,
                                                p,
                                            )
                                            .clicked()
                                            {
                                                *vm.details_chapter_filter = f;
                                            }
                                        }
                                    });
                                    ui.add_space(4.0);
                                    pill_search_bar(
                                        ui,
                                        vm.details_chapter_query,
                                        "Filter chapters...",
                                        p,
                                    );
                                    ui.add_space(6.0);

                                    if vm.chapters_loading {
                                        ui.vertical_centered(|ui| {
                                            ui.spinner();
                                            ui.label("Loading chapters...");
                                        });
                                    } else if vm.chapters.is_empty() {
                                        ui.label(
                                            egui::RichText::new(
                                                "No readable chapters found for this title.",
                                            )
                                            .color(p.text_muted),
                                        );
                                    } else {
                                        let q =
                                            vm.details_chapter_query.trim().to_ascii_lowercase();
                                        let mut list: Vec<_> = vm
                                            .chapters
                                            .iter()
                                            .filter(|ch| {
                                                let match_q = q.is_empty()
                                                    || ch.title.to_ascii_lowercase().contains(&q);
                                                let match_f = match *vm.details_chapter_filter {
                                                    ChapterFilter::All => true,
                                                    ChapterFilter::Unread => {
                                                        !vm.read_chapters.contains(&ch.id)
                                                    }
                                                    ChapterFilter::Downloaded => {
                                                        vm.downloaded_chapters.contains(&ch.id)
                                                    }
                                                };
                                                match_q && match_f
                                            })
                                            .collect();
                                        if vm.selected_prefs.chapters_reversed {
                                            list.reverse();
                                        }

                                        for ch in list {
                                            let is_read = vm.read_chapters.contains(&ch.id);
                                            let is_dl = vm.downloaded_chapters.contains(&ch.id);
                                            let card_resp = egui::Frame::new()
                                                .fill(p.surface)
                                                .stroke(Stroke::new(1.0_f32, p.border))
                                                .corner_radius(CornerRadius::same(14))
                                                .inner_margin(Margin::symmetric(12, 10))
                                                .show(ui, |ui| {
                                                    ui.horizontal(|ui| {
                                                        ui.vertical(|ui| {
                                                            ui.label(
                                                                egui::RichText::new(&ch.title)
                                                                    .font(bold_font(13.8))
                                                                    .color(if is_read {
                                                                        p.text_muted
                                                                    } else {
                                                                        p.text
                                                                    }),
                                                            );
                                                            let mut meta = Vec::new();
                                                            if let Some(sc) = &ch.scanlator {
                                                                meta.push(sc.clone());
                                                            }
                                                            if ch.pages_count > 0 {
                                                                meta.push(format!(
                                                                    "{}p",
                                                                    ch.pages_count
                                                                ));
                                                            }
                                                            if let Some(lang) = &ch.branch {
                                                                meta.push(lang.to_uppercase());
                                                            }
                                                            if is_dl {
                                                                meta.push("Offline".into());
                                                            }
                                                            if !meta.is_empty() {
                                                                ui.label(
                                                                    egui::RichText::new(
                                                                        meta.join(" · "),
                                                                    )
                                                                    .font(regular_font(11.0))
                                                                    .color(if is_dl {
                                                                        p.success
                                                                    } else {
                                                                        p.text_muted
                                                                    }),
                                                                );
                                                            }
                                                        });
                                                        ui.with_layout(
                                                            egui::Layout::right_to_left(
                                                                egui::Align::Center,
                                                            ),
                                                            |ui| {
                                                                if circle_icon_button(
                                                                    ui,
                                                                    if is_dl {
                                                                        Icon::Check
                                                                    } else {
                                                                        Icon::Download
                                                                    },
                                                                    32.0,
                                                                    p.surface_high,
                                                                    if is_dl {
                                                                        p.success
                                                                    } else {
                                                                        p.text
                                                                    },
                                                                    None,
                                                                )
                                                                .clicked()
                                                                    && !is_dl
                                                                {
                                                                    actions.push(
                                                                        UiAction::EnqueueDownload {
                                                                            manga: manga.clone(),
                                                                            chapter: ch.clone(),
                                                                        },
                                                                    );
                                                                }
                                                                if circle_icon_button(
                                                                    ui,
                                                                    Icon::Check,
                                                                    32.0,
                                                                    if is_read {
                                                                        p.accent_soft
                                                                    } else {
                                                                        p.surface_high
                                                                    },
                                                                    if is_read {
                                                                        p.accent
                                                                    } else {
                                                                        p.text_muted
                                                                    },
                                                                    None,
                                                                )
                                                                .clicked()
                                                                {
                                                                    actions.push(
                                                                        UiAction::MarkChapterRead {
                                                                            manga_id: manga.id,
                                                                            chapter_id: ch.id,
                                                                            read: !is_read,
                                                                        },
                                                                    );
                                                                }
                                                            },
                                                        );
                                                    });
                                                })
                                                .response
                                                .interact(Sense::click());
                                            if card_resp.clicked() {
                                                actions.push(UiAction::OpenChapter {
                                                    manga: manga.clone(),
                                                    chapter: ch.clone(),
                                                    initial_page: 0,
                                                });
                                            }
                                            ui.add_space(4.0);
                                        }
                                    }
                                }
                                DetailsTab::Bookmarks => {
                                    let bms: Vec<_> = vm
                                        .bookmarks
                                        .iter()
                                        .filter(|(m, _)| m.id == manga.id)
                                        .collect();
                                    if bms.is_empty() {
                                        ui.label(
                                            egui::RichText::new(
                                                "No bookmarks saved for this manga yet.",
                                            )
                                            .color(p.text_muted),
                                        );
                                    } else {
                                        for (_, bm) in bms {
                                            egui::Frame::new()
                                                .fill(p.surface)
                                                .stroke(Stroke::new(1.0_f32, p.border))
                                                .corner_radius(CornerRadius::same(14))
                                                .inner_margin(Margin::same(10))
                                                .show(ui, |ui| {
                                                    ui.horizontal(|ui| {
                                                        cover_image(
                                                            ui,
                                                            &bm.image_url,
                                                            vm.textures,
                                                            p,
                                                            vec2(46.0, 64.0),
                                                            8,
                                                            actions,
                                                        );
                                                        ui.vertical(|ui| {
                                                            ui.label(
                                                                egui::RichText::new(format!(
                                                                    "Page {}",
                                                                    bm.page + 1
                                                                ))
                                                                .font(bold_font(14.0))
                                                                .color(p.text),
                                                            );
                                                            if ui.button("Jump to page").clicked() {
                                                                if let Some(ch) = vm
                                                                    .chapters
                                                                    .iter()
                                                                    .find(|c| c.id == bm.chapter_id)
                                                                {
                                                                    actions.push(
                                                                        UiAction::OpenChapter {
                                                                            manga: manga.clone(),
                                                                            chapter: ch.clone(),
                                                                            initial_page: bm
                                                                                .page
                                                                                .max(0)
                                                                                as usize,
                                                                        },
                                                                    );
                                                                }
                                                            }
                                                        });
                                                    });
                                                });
                                            ui.add_space(4.0);
                                        }
                                    }
                                }
                            }
                        });

                    ui.add_space(92.0 + bottom_inset);
                });
        });

    // Floating Top Navigation Buttons matching Screenshot 2
    egui::Area::new(egui::Id::new("details_top_bar"))
        .anchor(Align2::CENTER_TOP, vec2(0.0, top_inset + 8.0))
        .order(egui::Order::Foreground)
        .show(ctx, |ui| {
            let w = (ctx.screen_rect().width() - 28.0).max(200.0);
            ui.allocate_ui(vec2(w, 44.0), |ui| {
                ui.horizontal(|ui| {
                    if circle_icon_button(ui, Icon::Back, 42.0, p.pill, p.text, Some(p.border))
                        .clicked()
                    {
                        actions.push(UiAction::BackFromDetails);
                    }
                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                        egui::Frame::new()
                            .fill(p.pill)
                            .stroke(Stroke::new(1.0_f32, p.border))
                            .corner_radius(CornerRadius::same(22))
                            .inner_margin(Margin::symmetric(6, 4))
                            .show(ui, |ui| {
                                ui.horizontal(|ui| {
                                    if circle_icon_button(
                                        ui,
                                        Icon::Refresh,
                                        34.0,
                                        Color32::TRANSPARENT,
                                        p.text,
                                        None,
                                    )
                                    .clicked()
                                    {
                                        actions.push(UiAction::RefreshDetails);
                                    }
                                    if circle_icon_button(
                                        ui,
                                        Icon::Download,
                                        34.0,
                                        Color32::TRANSPARENT,
                                        p.text,
                                        None,
                                    )
                                    .clicked()
                                    {
                                        actions.push(UiAction::DownloadAllUnread {
                                            manga: manga.clone(),
                                        });
                                    }
                                    if circle_icon_button(
                                        ui,
                                        Icon::Share,
                                        34.0,
                                        Color32::TRANSPARENT,
                                        p.text,
                                        None,
                                    )
                                    .clicked()
                                    {
                                        actions.push(UiAction::CopyToClipboard(
                                            manga.public_url.clone(),
                                        ));
                                    }
                                });
                            });
                    });
                });
            });
        });

    // Floating Bottom Action Bar matching Screenshot 2
    egui::Area::new(egui::Id::new("details_bottom_bar"))
        .anchor(Align2::CENTER_BOTTOM, vec2(0.0, -(12.0 + bottom_inset)))
        .order(egui::Order::Foreground)
        .show(ctx, |ui| {
            let w = (ctx.screen_rect().width() - 28.0).clamp(260.0, 440.0);
            ui.allocate_ui(vec2(w, 54.0), |ui| {
                ui.horizontal(|ui| {
                    // Left icon pill
                    egui::Frame::new()
                        .fill(p.pill)
                        .stroke(Stroke::new(1.0_f32, p.border))
                        .corner_radius(CornerRadius::same(26))
                        .inner_margin(Margin::symmetric(6, 5))
                        .show(ui, |ui| {
                            ui.horizontal(|ui| {
                                if circle_icon_button(
                                    ui,
                                    Icon::List,
                                    38.0,
                                    if *vm.details_tab == DetailsTab::Chapters {
                                        p.accent_soft
                                    } else {
                                        Color32::TRANSPARENT
                                    },
                                    if *vm.details_tab == DetailsTab::Chapters {
                                        p.accent
                                    } else {
                                        p.text
                                    },
                                    None,
                                )
                                .clicked()
                                {
                                    *vm.details_tab = DetailsTab::Chapters;
                                }
                                if circle_icon_button(
                                    ui,
                                    Icon::Bookmark,
                                    38.0,
                                    if *vm.details_tab == DetailsTab::Bookmarks {
                                        p.accent_soft
                                    } else {
                                        Color32::TRANSPARENT
                                    },
                                    if *vm.details_tab == DetailsTab::Bookmarks {
                                        p.accent
                                    } else {
                                        p.text
                                    },
                                    None,
                                )
                                .clicked()
                                {
                                    *vm.details_tab = DetailsTab::Bookmarks;
                                }
                            });
                        });

                    ui.add_space(4.0);

                    // Wide Blue Primary Pill ("Continue" / "Start reading")
                    let cta_w = ui.available_width().max(120.0);
                    let cta_label = if read_count > 0 {
                        "Continue"
                    } else {
                        "Start reading"
                    };
                    let (cta_rect, cta_resp) =
                        ui.allocate_exact_size(vec2(cta_w, 50.0), Sense::click());
                    ui.painter().rect(
                        cta_rect,
                        CornerRadius::same(25),
                        p.accent,
                        Stroke::NONE,
                        StrokeKind::Inside,
                    );
                    icons::draw(
                        ui.painter(),
                        pos2(cta_rect.center().x - 42.0, cta_rect.center().y),
                        19.0,
                        Icon::BookOpen,
                        Color32::WHITE,
                    );
                    ui.painter().text(
                        pos2(cta_rect.center().x + 8.0, cta_rect.center().y),
                        Align2::CENTER_CENTER,
                        cta_label,
                        bold_font(15.0),
                        Color32::WHITE,
                    );
                    if cta_resp.clicked() {
                        if let Some(ch) = next_chapter {
                            actions.push(UiAction::OpenChapter {
                                manga: manga.clone(),
                                chapter: ch,
                                initial_page: 0,
                            });
                        }
                    }
                });
            });
        });
}

fn meta_row(ui: &mut egui::Ui, icon: Icon, text: &str, p: &Palette) {
    ui.horizontal(|ui| {
        let (ir, _) = ui.allocate_exact_size(vec2(16.0, 16.0), Sense::hover());
        icons::draw(ui.painter(), ir.center(), 14.5, icon, p.text_muted);
        ui.label(
            egui::RichText::new(text)
                .font(bold_font(12.5))
                .color(p.text),
        );
    });
}
