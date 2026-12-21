//! Feed screen — restores original Kototoro's 5th bottom-nav destination (`R.id.nav_feed`).
//! Shows latest updates from Favorites and MangaDex, with one-tap refresh & open.

use crate::icons::Icon;
use crate::theme::{bold_font, regular_font, Palette, GRID_COLUMN_GAP, GRID_ROW_GAP};
use crate::widgets::{circle_icon_button, empty_state, poster_card};
use crate::{MoreSection, NavTab, UiAction, ViewModel};
use egui::{vec2, CornerRadius, Margin, Sense, Stroke};
use kototoro_manga::SortOrder;

pub fn render(
    ui: &mut egui::Ui,
    vm: &ViewModel<'_>,
    dock_reserve: f32,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    let s = crate::i18n::Strings::for_lang(&vm.settings.ui_language);

    ui.horizontal(|ui| {
        ui.label(
            egui::RichText::new(s.feed)
                .font(bold_font(26.0))
                .color(p.text),
        );
        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
            if circle_icon_button(ui, Icon::Settings, 40.0, p.surface, p.text, Some(p.border))
                .clicked()
            {
                actions.push(UiAction::OpenMoreSection(MoreSection::Menu));
                actions.push(UiAction::SwitchTab(NavTab::More));
            }
            if circle_icon_button(ui, Icon::Refresh, 40.0, p.surface, p.text, Some(p.border))
                .clicked()
            {
                actions.push(UiAction::BrowseDiscover {
                    source_id: "mangadex".to_string(),
                    sort: SortOrder::LatestUpdate,
                    tags: Vec::new(),
                    page: 0,
                    append: false,
                });
            }
        });
    });
    ui.add_space(10.0);

    egui::ScrollArea::vertical()
        .auto_shrink([false, false])
        .show(ui, |ui| {
            // Library updates section (favorites)
            if !vm.favourites.is_empty() {
                ui.label(
                    egui::RichText::new("From your library")
                        .font(bold_font(16.0))
                        .color(p.text),
                );
                ui.add_space(6.0);
                for manga in vm.favourites.iter().take(6) {
                    let resp = egui::Frame::new()
                        .fill(p.surface)
                        .stroke(Stroke::new(1.0_f32, p.border))
                        .corner_radius(CornerRadius::same(16))
                        .inner_margin(Margin::same(10))
                        .show(ui, |ui| {
                            ui.horizontal(|ui| {
                                crate::widgets::cover_image(
                                    ui,
                                    &manga.cover_url,
                                    vm.textures,
                                    p,
                                    vec2(48.0, 68.0),
                                    crate::theme::COVER_CORNER_RADIUS,
                                    actions,
                                );
                                ui.add_space(4.0);
                                ui.vertical(|ui| {
                                    ui.label(
                                        egui::RichText::new(&manga.title)
                                            .font(bold_font(14.5))
                                            .color(p.text),
                                    );
                                    ui.label(
                                        egui::RichText::new(format!(
                                            "{} · {}",
                                            manga.state.label(),
                                            manga.source
                                        ))
                                        .font(regular_font(12.0))
                                        .color(p.text_muted),
                                    );
                                });
                            });
                        })
                        .response
                        .interact(Sense::click());
                    if resp.clicked() {
                        actions.push(UiAction::OpenManga(manga.clone()));
                    }
                    ui.add_space(6.0);
                }
                ui.add_space(12.0);
            }

            // Latest updates poster grid
            ui.label(
                egui::RichText::new("Latest updates")
                    .font(bold_font(16.0))
                    .color(p.text),
            );
            ui.add_space(8.0);
            if vm.discover_results.is_empty() {
                empty_state(
                    ui,
                    Icon::Feed,
                    "No updates yet",
                    "Tap refresh to fetch latest manga chapter updates from MangaDex.",
                    p,
                );
            } else {
                let cols = vm.settings.grid_columns.clamp(2, 5);
                let card_w = ((ui.available_width() - GRID_COLUMN_GAP * (cols as f32 - 1.0))
                    / cols as f32)
                    .max(72.0);
                for row in vm.discover_results.chunks(cols) {
                    ui.horizontal_top(|ui| {
                        ui.spacing_mut().item_spacing.x = GRID_COLUMN_GAP;
                        for m in row {
                            if poster_card(ui, m, card_w, vm.textures, p, actions).clicked() {
                                actions.push(UiAction::OpenManga(m.clone()));
                            }
                        }
                    });
                    ui.add_space(GRID_ROW_GAP);
                }
            }

            ui.add_space(dock_reserve);
        });
}
