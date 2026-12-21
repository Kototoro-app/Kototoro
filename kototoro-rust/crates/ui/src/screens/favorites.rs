//! Favorites screen — modeled directly on Kototoro Screenshot 1:
//! Top title + pill search + filter/overflow pills, rounded category strip,
//! filter chip row, and 3/4-column vertical poster grid with badges.

use crate::icons::Icon;
use crate::theme::{bold_font, regular_font, Palette};
use crate::widgets::{circle_icon_button, empty_state, filter_chip, pill_search_bar, poster_card};
use crate::{UiAction, ViewModel};
use egui::{vec2, CornerRadius, Margin, Stroke};
use kototoro_manga::{LibrarySort, ReadingStatus};

pub fn render(
    ui: &mut egui::Ui,
    vm: &mut ViewModel<'_>,
    dock_reserve: f32,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    // Header matching Screenshot 1: "Favorites" + pill search bar + filter & overflow buttons
    ui.horizontal(|ui| {
        ui.label(
            egui::RichText::new("Favorites")
                .font(bold_font(23.0))
                .color(p.text),
        );
        ui.add_space(2.0);
        let search_w = (ui.available_width() - 88.0).max(90.0);
        ui.allocate_ui(vec2(search_w, 38.0), |ui| {
            if pill_search_bar(ui, vm.library_query, "Search...", p) {
                actions.push(UiAction::FilterLibrary);
            }
        });
        if circle_icon_button(ui, Icon::Plus, 36.0, p.surface, p.text, Some(p.border)).clicked() {
            *vm.add_category_open = true;
        }
        if circle_icon_button(ui, Icon::MoreVert, 36.0, p.surface, p.text, Some(p.border)).clicked()
        {
            *vm.fav_overflow_open = !*vm.fav_overflow_open;
        }
    });

    if *vm.fav_overflow_open {
        egui::Frame::new()
            .fill(p.surface)
            .stroke(Stroke::new(1.0_f32, p.border))
            .corner_radius(CornerRadius::same(16))
            .inner_margin(Margin::same(10))
            .show(ui, |ui| {
                ui.horizontal_wrapped(|ui| {
                    ui.label(
                        egui::RichText::new("Sort:")
                            .font(bold_font(12.0))
                            .color(p.text_muted),
                    );
                    for s in LibrarySort::all() {
                        if filter_chip(ui, s.label(), *vm.library_sort == *s, None, p).clicked() {
                            *vm.library_sort = *s;
                            actions.push(UiAction::FilterLibrary);
                        }
                    }
                    ui.separator();
                    ui.label(
                        egui::RichText::new("Grid:")
                            .font(bold_font(12.0))
                            .color(p.text_muted),
                    );
                    for cols in [2usize, 3, 4] {
                        if filter_chip(
                            ui,
                            &format!("{cols} col"),
                            vm.settings.grid_columns == cols,
                            None,
                            p,
                        )
                        .clicked()
                        {
                            vm.settings.grid_columns = cols;
                            actions.push(UiAction::SaveSettings(vm.settings.clone()));
                        }
                    }
                });
            });
    }

    ui.add_space(6.0);

    // Floating rounded Category Pill Strip matching Screenshot 1
    egui::Frame::new()
        .fill(p.surface)
        .stroke(Stroke::new(1.0_f32, p.border))
        .corner_radius(CornerRadius::same(22))
        .inner_margin(Margin::symmetric(8, 5))
        .show(ui, |ui| {
            egui::ScrollArea::horizontal()
                .id_salt("fav_category_tabs")
                .show(ui, |ui| {
                    ui.horizontal(|ui| {
                        let all_active = vm.selected_category.is_none();
                        if category_tab(
                            ui,
                            &format!("All favorites ({})", vm.all_favourites_count),
                            all_active,
                            p,
                        )
                        .clicked()
                        {
                            *vm.selected_category = None;
                            actions.push(UiAction::FilterLibrary);
                        }
                        for cat in vm.categories {
                            let active = *vm.selected_category == Some(cat.id);
                            if category_tab(
                                ui,
                                &format!("{} ({})", cat.title, cat.count),
                                active,
                                p,
                            )
                            .clicked()
                            {
                                *vm.selected_category = Some(cat.id);
                                actions.push(UiAction::FilterLibrary);
                            }
                        }
                    });
                });
        });

    ui.add_space(6.0);

    // Filter chip row matching Screenshot 1
    egui::ScrollArea::horizontal()
        .id_salt("fav_filter_chips")
        .show(ui, |ui| {
            ui.horizontal(|ui| {
                let on_dev = *vm.library_on_device_only;
                if filter_chip(
                    ui,
                    "On device",
                    on_dev,
                    if on_dev {
                        Some(Icon::Check)
                    } else {
                        Some(Icon::Device)
                    },
                    p,
                )
                .clicked()
                {
                    *vm.library_on_device_only = !*vm.library_on_device_only;
                    actions.push(UiAction::FilterLibrary);
                }

                for st in [
                    ReadingStatus::Reading,
                    ReadingStatus::PlanToRead,
                    ReadingStatus::Completed,
                    ReadingStatus::OnHold,
                ] {
                    let active = *vm.library_status_filter == Some(st);
                    if filter_chip(
                        ui,
                        st.label(),
                        active,
                        if active { Some(Icon::Check) } else { None },
                        p,
                    )
                    .clicked()
                    {
                        *vm.library_status_filter = if active { None } else { Some(st) };
                        actions.push(UiAction::FilterLibrary);
                    }
                }
            });
        });

    ui.add_space(8.0);

    // Poster Grid matching Screenshot 1
    egui::ScrollArea::vertical()
        .auto_shrink([false, false])
        .show(ui, |ui| {
            let q = vm.library_query.trim().to_ascii_lowercase();
            let filtered: Vec<_> = vm
                .favourites
                .iter()
                .filter(|m| q.is_empty() || m.title.to_ascii_lowercase().contains(&q))
                .collect();

            if filtered.is_empty() {
                empty_state(
                    ui,
                    Icon::Heart,
                    "No favorites here yet",
                    "Tap the heart button on any manga in Explore to build your shelf.",
                    p,
                );
                ui.add_space(dock_reserve);
                return;
            }

            let cols = vm.settings.grid_columns.clamp(2, 5);
            let gap = crate::theme::GRID_COLUMN_GAP;
            let card_w =
                ((ui.available_width() - gap * (cols as f32 - 1.0)) / cols as f32).max(72.0);
            for row in filtered.chunks(cols) {
                ui.horizontal_top(|ui| {
                    ui.spacing_mut().item_spacing.x = gap;
                    for m in row {
                        if poster_card(ui, m, card_w, vm.textures, p, actions).clicked() {
                            actions.push(UiAction::OpenManga((*m).clone()));
                        }
                    }
                });
                ui.add_space(crate::theme::GRID_ROW_GAP);
            }

            ui.add_space(dock_reserve);
        });
}

fn category_tab(ui: &mut egui::Ui, label: &str, active: bool, p: &Palette) -> egui::Response {
    let font = if active {
        bold_font(13.5)
    } else {
        regular_font(13.0)
    };
    let color = if active { p.accent } else { p.text_muted };
    let galley = ui
        .painter()
        .layout_no_wrap(label.to_string(), font.clone(), color);
    let (rect, resp) =
        ui.allocate_exact_size(vec2(galley.size().x + 20.0, 34.0), egui::Sense::click());
    if ui.is_rect_visible(rect) {
        ui.painter().text(
            rect.center(),
            egui::Align2::CENTER_CENTER,
            label,
            font,
            color,
        );
        if active {
            let line = egui::Rect::from_center_size(
                egui::pos2(rect.center().x, rect.bottom() - 2.0),
                vec2((galley.size().x * 0.72).max(20.0), 3.0),
            );
            ui.painter()
                .rect_filled(line, CornerRadius::same(2), p.accent);
        }
    }
    resp
}
