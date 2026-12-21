//! Explore screen — source switcher, pill search, sort chips, genre tags panel,
//! 3/4-column poster grid with real ratings, and pagination.

use crate::icons::Icon;
use crate::theme::{bold_font, regular_font, Palette};
use crate::widgets::{circle_icon_button, empty_state, filter_chip, pill_search_bar, poster_card};
use crate::{UiAction, ViewModel};
use egui::{vec2, CornerRadius, Margin, Stroke};
use kototoro_manga::SortOrder;

pub fn render(
    ui: &mut egui::Ui,
    vm: &mut ViewModel<'_>,
    dock_reserve: f32,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    // Top bar matching Kototoro style
    ui.horizontal(|ui| {
        ui.label(
            egui::RichText::new("Explore")
                .font(bold_font(23.0))
                .color(p.text),
        );
        ui.add_space(2.0);
        let sw = (ui.available_width() - 48.0).max(100.0);
        ui.allocate_ui(vec2(sw, 38.0), |ui| {
            if pill_search_bar(ui, vm.discover_query, "Search manga...", p) {
                let q = vm.discover_query.trim().to_string();
                if q.is_empty() {
                    actions.push(UiAction::BrowseDiscover {
                        source_id: vm.selected_source.clone(),
                        sort: *vm.discover_sort,
                        tags: vm.selected_discover_tags.clone(),
                        page: 0,
                        append: false,
                    });
                } else {
                    actions.push(UiAction::SearchDiscover {
                        source_id: vm.selected_source.clone(),
                        query: q,
                        tags: vm.selected_discover_tags.clone(),
                        page: 0,
                        append: false,
                    });
                }
            }
        });
        if circle_icon_button(
            ui,
            Icon::Filter,
            36.0,
            if *vm.discover_show_tags || !vm.selected_discover_tags.is_empty() {
                p.accent
            } else {
                p.surface
            },
            if *vm.discover_show_tags || !vm.selected_discover_tags.is_empty() {
                p.on_accent
            } else {
                p.text
            },
            Some(p.border),
        )
        .clicked()
        {
            *vm.discover_show_tags = !*vm.discover_show_tags;
        }
    });

    ui.add_space(6.0);

    // Source selector + Sort chips
    egui::ScrollArea::horizontal()
        .id_salt("explore_source_chips")
        .show(ui, |ui| {
            ui.horizontal(|ui| {
                for (id, name) in vm.sources {
                    let active = vm.selected_source == id;
                    let icon = if id == "local" {
                        Icon::Device
                    } else {
                        Icon::Globe
                    };
                    if filter_chip(ui, name, active, Some(icon), p).clicked() {
                        *vm.selected_source = id.clone();
                        vm.selected_discover_tags.clear();
                        actions.push(UiAction::BrowseDiscover {
                            source_id: id.clone(),
                            sort: *vm.discover_sort,
                            tags: Vec::new(),
                            page: 0,
                            append: false,
                        });
                    }
                }
                ui.separator();
                for sort in SortOrder::all() {
                    let active = *vm.discover_sort == *sort;
                    if filter_chip(ui, sort.label(), active, None, p).clicked() {
                        *vm.discover_sort = *sort;
                        actions.push(UiAction::BrowseDiscover {
                            source_id: vm.selected_source.clone(),
                            sort: *sort,
                            tags: vm.selected_discover_tags.clone(),
                            page: 0,
                            append: false,
                        });
                    }
                }
            });
        });

    // Expandable Genre / Tag filter sheet
    if *vm.discover_show_tags && !vm.discover_tags.is_empty() {
        ui.add_space(4.0);
        egui::Frame::new()
            .fill(p.surface)
            .stroke(Stroke::new(1.0_f32, p.border))
            .corner_radius(CornerRadius::same(16))
            .inner_margin(Margin::same(10))
            .show(ui, |ui| {
                ui.horizontal(|ui| {
                    ui.label(
                        egui::RichText::new("Genres & Tags")
                            .font(bold_font(12.5))
                            .color(p.text),
                    );
                    if !vm.selected_discover_tags.is_empty() && ui.button("Clear").clicked() {
                        vm.selected_discover_tags.clear();
                    }
                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                        if ui
                            .add(
                                egui::Button::new(
                                    egui::RichText::new("Apply")
                                        .font(bold_font(12.0))
                                        .color(p.on_accent),
                                )
                                .fill(p.accent),
                            )
                            .clicked()
                        {
                            *vm.discover_show_tags = false;
                            let q = vm.discover_query.trim().to_string();
                            if q.is_empty() {
                                actions.push(UiAction::BrowseDiscover {
                                    source_id: vm.selected_source.clone(),
                                    sort: *vm.discover_sort,
                                    tags: vm.selected_discover_tags.clone(),
                                    page: 0,
                                    append: false,
                                });
                            } else {
                                actions.push(UiAction::SearchDiscover {
                                    source_id: vm.selected_source.clone(),
                                    query: q,
                                    tags: vm.selected_discover_tags.clone(),
                                    page: 0,
                                    append: false,
                                });
                            }
                        }
                    });
                });
                ui.add_space(4.0);
                egui::ScrollArea::vertical()
                    .id_salt("explore_tags_scroll")
                    .max_height(150.0)
                    .show(ui, |ui| {
                        ui.horizontal_wrapped(|ui| {
                            for tag in vm.discover_tags {
                                let selected = vm.selected_discover_tags.contains(&tag.key);
                                if filter_chip(ui, &tag.title, selected, None, p).clicked() {
                                    if selected {
                                        vm.selected_discover_tags.retain(|k| k != &tag.key);
                                    } else {
                                        vm.selected_discover_tags.push(tag.key.clone());
                                    }
                                }
                            }
                        });
                    });
            });
    }

    ui.add_space(8.0);

    egui::ScrollArea::vertical()
        .auto_shrink([false, false])
        .show(ui, |ui| {
            if vm.discover_loading && vm.discover_results.is_empty() {
                ui.add_space(48.0);
                ui.vertical_centered(|ui| {
                    ui.spinner();
                    ui.add_space(8.0);
                    ui.label(
                        egui::RichText::new("Loading catalog...")
                            .font(regular_font(13.5))
                            .color(p.text_muted),
                    );
                });
                ui.add_space(dock_reserve);
                return;
            }

            if vm.discover_results.is_empty() {
                empty_state(
                    ui,
                    Icon::Explore,
                    "No titles found",
                    "Try another query, clear genre filters, or tap a source above.",
                    p,
                );
                ui.add_space(dock_reserve);
                return;
            }

            let cols = vm.settings.grid_columns.clamp(2, 5);
            let gap = crate::theme::GRID_COLUMN_GAP;
            let card_w =
                ((ui.available_width() - gap * (cols as f32 - 1.0)) / cols as f32).max(72.0);
            for row in vm.discover_results.chunks(cols) {
                ui.horizontal_top(|ui| {
                    ui.spacing_mut().item_spacing.x = gap;
                    for m in row {
                        if poster_card(ui, m, card_w, vm.textures, p, actions).clicked() {
                            actions.push(UiAction::OpenManga(m.clone()));
                        }
                    }
                });
                ui.add_space(crate::theme::GRID_ROW_GAP);
            }

            if vm.discover_has_more {
                ui.add_space(6.0);
                ui.vertical_centered(|ui| {
                    if vm.discover_loading {
                        ui.spinner();
                    } else if ui
                        .add(
                            egui::Button::new(
                                egui::RichText::new("Load more")
                                    .font(bold_font(13.5))
                                    .color(p.text),
                            )
                            .fill(p.surface)
                            .stroke(Stroke::new(1.0_f32, p.border))
                            .corner_radius(CornerRadius::same(20))
                            .min_size(vec2(180.0, 42.0)),
                        )
                        .clicked()
                    {
                        let next_page = vm.discover_page + 1;
                        let q = vm.discover_query.trim().to_string();
                        if q.is_empty() {
                            actions.push(UiAction::BrowseDiscover {
                                source_id: vm.selected_source.clone(),
                                sort: *vm.discover_sort,
                                tags: vm.selected_discover_tags.clone(),
                                page: next_page,
                                append: true,
                            });
                        } else {
                            actions.push(UiAction::SearchDiscover {
                                source_id: vm.selected_source.clone(),
                                query: q,
                                tags: vm.selected_discover_tags.clone(),
                                page: next_page,
                                append: true,
                            });
                        }
                    }
                });
            }

            ui.add_space(dock_reserve);
        });
}
