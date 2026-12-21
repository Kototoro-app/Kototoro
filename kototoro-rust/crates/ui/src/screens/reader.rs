//! Full-screen Manga Reader — modeled directly on Kototoro Screenshot 3:
//! Edge-to-edge canvas, customizable background (Black/Dark/White/Sepia),
//! real scroll-offset page tracking, smart prefetch window, floating top bar
//! (Back circle + Title/Chapter pill + Options circle), floating bottom scrubber
//! (`|<` slider `>|`), options bottom sheet, and quick chapter jump picker.

use crate::icons::Icon;
use crate::theme::{bold_font, reader_bg_color, regular_font, Palette};
use crate::widgets::{circle_icon_button, filter_chip};
use crate::{UiAction, ViewModel};
use egui::{vec2, Align2, Color32, CornerRadius, Margin, Sense, Stroke};
use kototoro_reader::ReaderState;
use kototoro_settings::{ReaderBackground, ReaderMode};

pub fn render(
    ctx: &egui::Context,
    reader: &ReaderState,
    vm: &ViewModel<'_>,
    p: &Palette,
    top_inset: f32,
    bottom_inset: f32,
    actions: &mut Vec<UiAction>,
) {
    let canvas_bg = reader_bg_color(reader.background);
    let hud_is_dark = !matches!(
        reader.background,
        ReaderBackground::White | ReaderBackground::Sepia
    );
    let hud_fg = if hud_is_dark {
        Color32::WHITE
    } else {
        Color32::from_rgb(20, 22, 28)
    };
    let hud_muted = if hud_is_dark {
        Color32::from_rgb(180, 184, 198)
    } else {
        Color32::from_rgb(90, 96, 110)
    };
    let hud_bg = if hud_is_dark {
        Color32::from_rgba_unmultiplied(18, 18, 22, 232)
    } else {
        Color32::from_rgba_unmultiplied(255, 255, 255, 236)
    };

    // Only request images inside the bounded prefetch window (NOT all 100 pages at once!).
    for idx in reader.prefetch_window(vm.settings.preload_pages) {
        if let Some(page) = reader.pages.get(idx) {
            if !vm.textures.contains_key(&page.url) {
                actions.push(UiAction::RequestImage(page.url.clone()));
            }
        }
    }

    egui::CentralPanel::default()
        .frame(
            egui::Frame::new()
                .fill(canvas_bg)
                .inner_margin(Margin::ZERO),
        )
        .show(ctx, |ui| {
            let avail = ui.available_size();

            if reader.mode.is_vertical() {
                let mut scroll = egui::ScrollArea::vertical()
                    .id_salt(("reader_vertical", reader.chapter_id))
                    .auto_shrink([false, false])
                    .drag_to_scroll(true);

                // Compute estimated cumulative page heights for scroll jump & visible-page tracking.
                let page_w = (avail.x * reader.zoom).max(100.0);
                let mut heights: Vec<f32> = Vec::with_capacity(reader.pages.len());
                let mut cum_y: Vec<f32> = Vec::with_capacity(reader.pages.len());
                let mut running = 0.0_f32;
                let gap = if reader.mode == ReaderMode::Vertical {
                    8.0
                } else {
                    0.0
                };
                for page in &reader.pages {
                    cum_y.push(running);
                    let h = if let Some(tex) = vm.textures.get(&page.url) {
                        let sz = tex.size_vec2();
                        page_w * (sz.y / sz.x.max(1.0))
                    } else {
                        page_w * 1.42
                    };
                    heights.push(h);
                    running += h + gap;
                }

                if let Some(target_idx) = reader.pending_scroll_to_page {
                    if let Some(&y) = cum_y.get(target_idx) {
                        scroll = scroll.vertical_scroll_offset(y);
                    }
                }

                let output = scroll.show(ui, |ui| {
                    ui.spacing_mut().item_spacing = vec2(0.0, gap);
                    for (i, page) in reader.pages.iter().enumerate() {
                        let h = heights[i];
                        if let Some(tex) = vm.textures.get(&page.url) {
                            let resp = ui.add(
                                egui::Image::new(tex)
                                    .fit_to_exact_size(vec2(page_w, h))
                                    .sense(Sense::click()),
                            );
                            if resp.clicked() {
                                actions.push(UiAction::ReaderToggleChrome);
                            }
                        } else {
                            let (rect, resp) =
                                ui.allocate_exact_size(vec2(page_w, h), Sense::click());
                            ui.painter().rect_filled(
                                rect,
                                CornerRadius::ZERO,
                                if hud_is_dark {
                                    Color32::from_rgb(16, 16, 20)
                                } else {
                                    Color32::from_rgb(238, 240, 244)
                                },
                            );
                            ui.painter().text(
                                rect.center(),
                                Align2::CENTER_CENTER,
                                format!("Page {}", page.index + 1),
                                bold_font(14.0),
                                hud_muted,
                            );
                            if resp.clicked() {
                                actions.push(UiAction::ReaderToggleChrome);
                            }
                        }
                    }
                    ui.add_space(bottom_inset + 40.0);
                });

                // Track currently visible page automatically while scrolling!
                if reader.pending_scroll_to_page.is_none() && !cum_y.is_empty() {
                    let mid_y = output.state.offset.y + avail.y * 0.35;
                    let mut visible = 0usize;
                    for (i, &y) in cum_y.iter().enumerate() {
                        if y <= mid_y {
                            visible = i;
                        } else {
                            break;
                        }
                    }
                    if visible != reader.current_page {
                        actions.push(UiAction::ReaderVisiblePageChanged(visible));
                    }
                } else {
                    actions.push(UiAction::ReaderVisiblePageChanged(reader.current_page));
                }
            } else {
                // Single-Page / Double-Page LTR/RTL Mode
                let spread = reader.visible_spread();
                let resp = ui
                    .centered_and_justified(|ui| {
                        ui.horizontal_centered(|ui| {
                            let per_w = (avail.x / spread.len().max(1) as f32) * reader.zoom;
                            for idx in &spread {
                                if let Some(page) = reader.pages.get(*idx) {
                                    if let Some(tex) = vm.textures.get(&page.url) {
                                        let size = fit_size(
                                            tex.size_vec2(),
                                            vec2(per_w, avail.y * reader.zoom),
                                        );
                                        ui.add(egui::Image::new(tex).fit_to_exact_size(size));
                                    } else {
                                        ui.label(
                                            egui::RichText::new(format!(
                                                "Loading page {}...",
                                                idx + 1
                                            ))
                                            .color(hud_muted),
                                        );
                                    }
                                }
                            }
                        });
                    })
                    .response
                    .interact(Sense::click());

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

    // Subtle floating page counter badge when chrome is hidden
    if !reader.chrome_visible && vm.settings.show_page_badge {
        egui::Area::new(egui::Id::new("reader_page_badge"))
            .anchor(Align2::RIGHT_BOTTOM, vec2(-12.0, -(12.0 + bottom_inset)))
            .order(egui::Order::Foreground)
            .show(ctx, |ui| {
                egui::Frame::new()
                    .fill(Color32::from_black_alpha(150))
                    .corner_radius(CornerRadius::same(12))
                    .inner_margin(Margin::symmetric(10, 4))
                    .show(ui, |ui| {
                        ui.label(
                            egui::RichText::new(format!(
                                "{} / {}",
                                reader.current_page + 1,
                                reader.page_count()
                            ))
                            .font(bold_font(11.5))
                            .color(Color32::WHITE),
                        );
                    });
            });
    }

    if !reader.chrome_visible {
        return;
    }

    // Floating Top Bar matching Screenshot 3: Back circle + Title/Chapter pill + More circle
    egui::Area::new(egui::Id::new("reader_top_hud"))
        .anchor(Align2::CENTER_TOP, vec2(0.0, top_inset + 8.0))
        .order(egui::Order::Foreground)
        .show(ctx, |ui| {
            let w = (ctx.screen_rect().width() - 28.0).max(200.0);
            ui.allocate_ui(vec2(w, 48.0), |ui| {
                ui.horizontal(|ui| {
                    if circle_icon_button(
                        ui,
                        Icon::Back,
                        crate::theme::READER_CONTROL_SIZE,
                        hud_bg,
                        hud_fg,
                        Some(p.border),
                    )
                    .clicked()
                    {
                        actions.push(UiAction::CloseReader);
                    }
                    ui.add_space(4.0);
                    let pill_w = (ui.available_width() - 50.0).max(110.0);
                    let pill_resp = egui::Frame::new()
                        .fill(hud_bg)
                        .stroke(Stroke::new(1.0_f32, p.border))
                        .corner_radius(CornerRadius::same(22))
                        .inner_margin(Margin::symmetric(14, 6))
                        .show(ui, |ui| {
                            ui.set_min_width(pill_w - 28.0);
                            ui.vertical_centered(|ui| {
                                ui.label(
                                    egui::RichText::new(&reader.manga_title)
                                        .font(bold_font(13.0))
                                        .color(hud_fg),
                                );
                                ui.label(
                                    egui::RichText::new(&reader.chapter_title)
                                        .font(regular_font(11.0))
                                        .color(hud_muted),
                                );
                            });
                        })
                        .response
                        .interact(Sense::click());
                    if pill_resp.clicked() {
                        actions.push(UiAction::ReaderToggleChapterPicker);
                    }
                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                        if circle_icon_button(
                            ui,
                            Icon::Sliders,
                            crate::theme::READER_CONTROL_SIZE,
                            hud_bg,
                            hud_fg,
                            Some(p.border),
                        )
                        .clicked()
                        {
                            actions.push(UiAction::ReaderToggleOptions);
                        }
                    });
                });
            });
        });

    // Floating Bottom Scrubber Pill matching Screenshot 3: |< slider >|
    egui::Area::new(egui::Id::new("reader_bottom_hud"))
        .anchor(Align2::CENTER_BOTTOM, vec2(0.0, -(14.0 + bottom_inset)))
        .order(egui::Order::Foreground)
        .show(ctx, |ui| {
            let w = (ctx.screen_rect().width() - 32.0).clamp(240.0, 420.0);
            egui::Frame::new()
                .fill(hud_bg)
                .stroke(Stroke::new(1.0_f32, p.border))
                .corner_radius(CornerRadius::same(26))
                .inner_margin(Margin::symmetric(10, 6))
                .show(ui, |ui| {
                    ui.set_width(w - 20.0);
                    ui.horizontal(|ui| {
                        if circle_icon_button(
                            ui,
                            Icon::SkipPrev,
                            34.0,
                            Color32::TRANSPARENT,
                            hud_fg,
                            None,
                        )
                        .clicked()
                        {
                            actions.push(UiAction::ReaderStepBackward);
                        }
                        let total = reader.page_count().max(1);
                        let mut page_num = reader.current_page + 1;
                        let slider_w = (ui.available_width() - 92.0).max(80.0);
                        ui.spacing_mut().slider_width = slider_w;
                        if ui
                            .add(egui::Slider::new(&mut page_num, 1..=total).show_value(false))
                            .changed()
                        {
                            actions.push(UiAction::ReaderJumpTo(page_num - 1));
                        }
                        ui.label(
                            egui::RichText::new(format!(
                                "{}/{}",
                                reader.current_page + 1,
                                reader.page_count()
                            ))
                            .font(bold_font(12.0))
                            .color(hud_fg),
                        );
                        if circle_icon_button(
                            ui,
                            Icon::SkipNext,
                            34.0,
                            Color32::TRANSPARENT,
                            hud_fg,
                            None,
                        )
                        .clicked()
                        {
                            actions.push(UiAction::ReaderStepForward);
                        }
                    });
                });
        });

    // Reader Options Bottom Sheet
    if reader.options_open {
        egui::Area::new(egui::Id::new("reader_options_sheet"))
            .anchor(Align2::CENTER_BOTTOM, vec2(0.0, -(76.0 + bottom_inset)))
            .order(egui::Order::Foreground)
            .show(ctx, |ui| {
                let w = (ctx.screen_rect().width() - 28.0).clamp(260.0, 420.0);
                egui::Frame::new()
                    .fill(p.surface)
                    .stroke(Stroke::new(1.0_f32, p.border))
                    .corner_radius(CornerRadius::same(24))
                    .inner_margin(Margin::same(16))
                    .show(ui, |ui| {
                        ui.set_width(w - 32.0);
                        ui.horizontal(|ui| {
                            ui.label(
                                egui::RichText::new("Reader Options")
                                    .font(bold_font(16.0))
                                    .color(p.text),
                            );
                            ui.with_layout(
                                egui::Layout::right_to_left(egui::Align::Center),
                                |ui| {
                                    if circle_icon_button(
                                        ui,
                                        Icon::Bookmark,
                                        34.0,
                                        p.surface_high,
                                        p.accent,
                                        None,
                                    )
                                    .clicked()
                                    {
                                        actions.push(UiAction::ReaderToggleBookmark);
                                    }
                                    if circle_icon_button(
                                        ui,
                                        Icon::List,
                                        34.0,
                                        p.surface_high,
                                        p.text,
                                        None,
                                    )
                                    .clicked()
                                    {
                                        actions.push(UiAction::ReaderToggleChapterPicker);
                                    }
                                },
                            );
                        });
                        ui.add_space(6.0);
                        ui.label(
                            egui::RichText::new("Reading mode")
                                .font(bold_font(12.0))
                                .color(p.text_muted),
                        );
                        ui.horizontal_wrapped(|ui| {
                            for mode in ReaderMode::all() {
                                if filter_chip(ui, mode.label(), reader.mode == *mode, None, p)
                                    .clicked()
                                {
                                    actions.push(UiAction::ReaderSetMode(*mode));
                                }
                            }
                        });
                        ui.add_space(6.0);
                        ui.label(
                            egui::RichText::new("Background")
                                .font(bold_font(12.0))
                                .color(p.text_muted),
                        );
                        ui.horizontal_wrapped(|ui| {
                            for bg in ReaderBackground::all() {
                                if filter_chip(ui, bg.label(), reader.background == *bg, None, p)
                                    .clicked()
                                {
                                    actions.push(UiAction::ReaderSetBackground(*bg));
                                }
                            }
                        });
                        ui.add_space(6.0);
                        let mut zoom = reader.zoom;
                        ui.horizontal(|ui| {
                            ui.label(
                                egui::RichText::new(format!("Zoom: {:.0}%", zoom * 100.0))
                                    .font(bold_font(12.0))
                                    .color(p.text_muted),
                            );
                            if ui
                                .add(egui::Slider::new(&mut zoom, 1.0..=3.0).show_value(false))
                                .changed()
                            {
                                actions.push(UiAction::ReaderSetZoom(zoom));
                            }
                        });
                    });
            });
    }

    // Chapter Quick-Picker Sheet
    if reader.chapter_picker_open && !vm.chapters.is_empty() {
        egui::Area::new(egui::Id::new("reader_chapter_picker"))
            .anchor(Align2::CENTER_CENTER, vec2(0.0, 0.0))
            .order(egui::Order::Tooltip)
            .show(ctx, |ui| {
                let w = (ctx.screen_rect().width() - 40.0).clamp(240.0, 380.0);
                egui::Frame::new()
                    .fill(p.surface)
                    .stroke(Stroke::new(1.0_f32, p.border))
                    .corner_radius(CornerRadius::same(22))
                    .inner_margin(Margin::same(14))
                    .show(ui, |ui| {
                        ui.set_width(w - 28.0);
                        ui.horizontal(|ui| {
                            ui.label(
                                egui::RichText::new("Chapters")
                                    .font(bold_font(16.0))
                                    .color(p.text),
                            );
                            ui.with_layout(
                                egui::Layout::right_to_left(egui::Align::Center),
                                |ui| {
                                    if circle_icon_button(
                                        ui,
                                        Icon::Close,
                                        30.0,
                                        p.surface_high,
                                        p.text,
                                        None,
                                    )
                                    .clicked()
                                    {
                                        actions.push(UiAction::ReaderToggleChapterPicker);
                                    }
                                },
                            );
                        });
                        ui.add_space(6.0);
                        egui::ScrollArea::vertical()
                            .max_height(320.0)
                            .show(ui, |ui| {
                                for ch in vm.chapters {
                                    let active = ch.id == reader.chapter_id;
                                    if ui
                                        .add_sized(
                                            [ui.available_width(), 36.0],
                                            egui::Button::new(
                                                egui::RichText::new(&ch.title)
                                                    .font(if active {
                                                        bold_font(13.0)
                                                    } else {
                                                        regular_font(13.0)
                                                    })
                                                    .color(if active {
                                                        p.on_accent
                                                    } else {
                                                        p.text
                                                    }),
                                            )
                                            .fill(if active { p.accent } else { p.surface_high })
                                            .corner_radius(CornerRadius::same(12)),
                                        )
                                        .clicked()
                                    {
                                        actions.push(UiAction::ReaderOpenChapter(ch.clone()));
                                    }
                                }
                            });
                    });
            });
    }
}

fn fit_size(src: egui::Vec2, bounds: egui::Vec2) -> egui::Vec2 {
    if src.x <= 0.0 || src.y <= 0.0 {
        return bounds;
    }
    let scale = (bounds.x / src.x).min(bounds.y / src.y);
    vec2(src.x * scale, src.y * scale)
}
