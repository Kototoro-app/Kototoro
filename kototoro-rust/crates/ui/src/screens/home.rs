//! Home screen — Continue Reading hero card, Recently Read shelf, Favorites preview, and Stats strip.

use crate::icons::{self, Icon};
use crate::theme::{bold_font, regular_font, Palette};
use crate::widgets::{cover_image, poster_card, progress_bar};
use crate::{MoreSection, NavTab, UiAction, ViewModel};
use egui::{vec2, CornerRadius, Margin, Sense, Stroke};

pub fn render(
    ui: &mut egui::Ui,
    vm: &ViewModel<'_>,
    dock_reserve: f32,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    // Top Header
    ui.horizontal(|ui| {
        ui.vertical(|ui| {
            ui.label(
                egui::RichText::new("Kototoro")
                    .font(bold_font(26.0))
                    .color(p.text),
            );
            ui.label(
                egui::RichText::new("Manga · Manhwa · Manhua · Comics")
                    .font(regular_font(12.0))
                    .color(p.text_muted),
            );
        });
        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
            if crate::widgets::circle_icon_button(
                ui,
                Icon::Settings,
                crate::theme::TOP_BAR_BUTTON_SIZE,
                p.surface,
                p.text,
                Some(p.border),
            )
            .clicked()
            {
                actions.push(UiAction::OpenMoreSection(MoreSection::Menu));
                actions.push(UiAction::SwitchTab(NavTab::More));
            }
            if crate::widgets::circle_icon_button(
                ui,
                Icon::Search,
                crate::theme::TOP_BAR_BUTTON_SIZE,
                p.surface,
                p.text,
                Some(p.border),
            )
            .clicked()
            {
                actions.push(UiAction::SwitchTab(NavTab::Explore));
            }
            if crate::widgets::circle_icon_button(
                ui,
                Icon::Download,
                40.0,
                p.surface,
                p.text,
                Some(p.border),
            )
            .clicked()
            {
                actions.push(UiAction::OpenMoreSection(MoreSection::Downloads));
                actions.push(UiAction::SwitchTab(NavTab::More));
            }
        });
    });
    ui.add_space(10.0);

    egui::ScrollArea::vertical()
        .auto_shrink([false, false])
        .show(ui, |ui| {
            // Continue Reading Hero Card
            if let Some((latest, entry)) = vm.history.first() {
                egui::Frame::new()
                    .fill(p.surface)
                    .stroke(Stroke::new(1.0_f32, p.border))
                    .corner_radius(CornerRadius::same(22))
                    .inner_margin(Margin::same(14))
                    .show(ui, |ui| {
                        ui.horizontal_top(|ui| {
                            cover_image(ui, &latest.cover_url, vm.textures, p, vec2(78.0, 112.0), 12, actions);
                            ui.add_space(6.0);
                            ui.vertical(|ui| {
                                ui.label(
                                    egui::RichText::new("CONTINUE READING")
                                        .font(bold_font(10.5))
                                        .color(p.accent),
                                );
                                ui.label(
                                    egui::RichText::new(&latest.title)
                                        .font(bold_font(17.5))
                                        .color(p.text),
                                );
                                ui.label(
                                    egui::RichText::new(format!(
                                        "Page {} · {:.0}% complete",
                                        entry.page + 1,
                                        entry.percent * 100.0
                                    ))
                                    .font(regular_font(12.5))
                                    .color(p.text_muted),
                                );
                                ui.add_space(6.0);
                                progress_bar(ui, entry.percent, 6.0, p);
                                ui.add_space(8.0);
                                ui.horizontal(|ui| {
                                    if ui
                                        .add(
                                            egui::Button::new(
                                                egui::RichText::new("Resume")
                                                    .font(bold_font(13.0))
                                                    .color(p.on_accent),
                                            )
                                            .fill(p.accent)
                                            .corner_radius(CornerRadius::same(18)),
                                        )
                                        .clicked()
                                    {
                                        actions.push(UiAction::ResumeManga(latest.clone()));
                                    }
                                    if ui
                                        .add(
                                            egui::Button::new(
                                                egui::RichText::new("Details")
                                                    .font(bold_font(12.5))
                                                    .color(p.text),
                                            )
                                            .fill(p.surface_high)
                                            .corner_radius(CornerRadius::same(18)),
                                        )
                                        .clicked()
                                    {
                                        actions.push(UiAction::OpenManga(latest.clone()));
                                    }
                                });
                            });
                        });
                    });
                ui.add_space(12.0);
            } else {
                // Welcome Card when fresh install
                egui::Frame::new()
                    .fill(p.accent_soft)
                    .stroke(Stroke::new(1.0_f32, p.accent.gamma_multiply(0.35)))
                    .corner_radius(CornerRadius::same(22))
                    .inner_margin(Margin::same(18))
                    .show(ui, |ui| {
                        ui.label(
                            egui::RichText::new("Welcome to Kototoro Rust")
                                .font(bold_font(19.0))
                                .color(p.text),
                        );
                        ui.add_space(4.0);
                        ui.label(
                            egui::RichText::new(
                                "Fast, lightweight, manga-only native reader. Browse MangaDex or open your local CBZ/ZIP archives.",
                            )
                            .font(regular_font(13.0))
                            .color(p.text_muted),
                        );
                        ui.add_space(10.0);
                        ui.horizontal(|ui| {
                            if ui
                                .add(
                                    egui::Button::new(
                                        egui::RichText::new("Explore MangaDex")
                                            .font(bold_font(13.0))
                                            .color(p.on_accent),
                                    )
                                    .fill(p.accent)
                                    .corner_radius(CornerRadius::same(18)),
                                )
                                .clicked()
                            {
                                actions.push(UiAction::SwitchTab(NavTab::Explore));
                            }
                            if ui
                                .add(
                                    egui::Button::new(
                                        egui::RichText::new("Open Favorites")
                                            .font(bold_font(13.0))
                                            .color(p.text),
                                    )
                                    .fill(p.surface)
                                    .corner_radius(CornerRadius::same(18)),
                                )
                                .clicked()
                            {
                                actions.push(UiAction::SwitchTab(NavTab::Favorites));
                            }
                        });
                    });
                ui.add_space(12.0);
            }

            // Compact Stats Strip
            ui.columns(4, |cols| {
                let stats = [
                    ("Library", vm.stats.total_favourites.to_string(), Icon::HeartFilled),
                    ("Reading", vm.stats.reading_count.to_string(), Icon::BookOpen),
                    ("Chapters", vm.stats.chapters_read.to_string(), Icon::Check),
                    ("Saved", vm.stats.downloads_completed.to_string(), Icon::Download),
                ];
                for (i, (label, val, ic)) in stats.iter().enumerate() {
                    egui::Frame::new()
                        .fill(p.surface)
                        .stroke(Stroke::new(1.0_f32, p.border))
                        .corner_radius(CornerRadius::same(16))
                        .inner_margin(Margin::symmetric(8, 10))
                        .show(&mut cols[i], |ui| {
                            ui.vertical_centered(|ui| {
                                let (ir, _) = ui.allocate_exact_size(vec2(18.0, 18.0), Sense::hover());
                                icons::draw(ui.painter(), ir.center(), 16.0, *ic, p.accent);
                                ui.label(egui::RichText::new(val).font(bold_font(17.0)).color(p.text));
                                ui.label(egui::RichText::new(*label).font(regular_font(10.5)).color(p.text_muted));
                            });
                        });
                }
            });
            ui.add_space(14.0);

            // Recently Read Horizontal Shelf
            if vm.history.len() > 1 {
                section_header(ui, "Recently Read", "See all", p, || {
                    actions.push(UiAction::SwitchTab(NavTab::History));
                });
                egui::ScrollArea::horizontal()
                    .id_salt("home_recent_rail")
                    .show(ui, |ui| {
                        ui.horizontal(|ui| {
                            for (m, _) in vm.history.iter().take(10) {
                                if poster_card(ui, m, 106.0, vm.textures, p, actions).clicked() {
                                    actions.push(UiAction::OpenManga(m.clone()));
                                }
                            }
                        });
                    });
                ui.add_space(14.0);
            }

            // Favorites Preview Grid
            if !vm.favourites.is_empty() {
                section_header(ui, "Your Favorites", "Open", p, || {
                    actions.push(UiAction::SwitchTab(NavTab::Favorites));
                });
                let cols = vm.settings.grid_columns.clamp(2, 4);
                let gap = 8.0;
                let card_w = ((ui.available_width() - gap * (cols as f32 - 1.0)) / cols as f32).max(80.0);
                for row in vm.favourites.iter().take(cols * 2).collect::<Vec<_>>().chunks(cols) {
                    ui.horizontal_top(|ui| {
                        ui.spacing_mut().item_spacing.x = gap;
                        for m in row {
                            if poster_card(ui, m, card_w, vm.textures, p, actions).clicked() {
                                actions.push(UiAction::OpenManga((*m).clone()));
                            }
                        }
                    });
                    ui.add_space(6.0);
                }
            }

            // Discover Preview when available
            if !vm.discover_results.is_empty() {
                section_header(ui, "Trending on MangaDex", "Explore", p, || {
                    actions.push(UiAction::SwitchTab(NavTab::Explore));
                });
                egui::ScrollArea::horizontal()
                    .id_salt("home_discover_rail")
                    .show(ui, |ui| {
                        ui.horizontal(|ui| {
                            for m in vm.discover_results.iter().take(10) {
                                if poster_card(ui, m, 106.0, vm.textures, p, actions).clicked() {
                                    actions.push(UiAction::OpenManga(m.clone()));
                                }
                            }
                        });
                    });
            }

            ui.add_space(dock_reserve);
        });
}

fn section_header(
    ui: &mut egui::Ui,
    title: &str,
    action_label: &str,
    p: &Palette,
    on_click: impl FnOnce(),
) {
    ui.horizontal(|ui| {
        ui.label(
            egui::RichText::new(title)
                .font(bold_font(17.5))
                .color(p.text),
        );
        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
            if ui
                .add(
                    egui::Button::new(
                        egui::RichText::new(action_label)
                            .font(bold_font(12.0))
                            .color(p.accent),
                    )
                    .fill(egui::Color32::TRANSPARENT),
                )
                .clicked()
            {
                on_click();
            }
        });
    });
    ui.add_space(4.0);
}
