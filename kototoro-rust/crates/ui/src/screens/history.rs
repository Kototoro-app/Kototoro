//! History screen — date-grouped reading history with progress bars, resume button, and clear/delete.

use crate::icons::Icon;
use crate::theme::{bold_font, regular_font, Palette};
use crate::widgets::{circle_icon_button, cover_image, empty_state, progress_bar};
use crate::{UiAction, ViewModel};
use chrono::{Duration, Local, TimeZone, Utc};
use egui::{vec2, CornerRadius, Margin, Sense, Stroke};

pub fn render(
    ui: &mut egui::Ui,
    vm: &ViewModel<'_>,
    dock_reserve: f32,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    ui.horizontal(|ui| {
        ui.label(
            egui::RichText::new("History")
                .font(bold_font(26.0))
                .color(p.text),
        );
        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
            if !vm.history.is_empty()
                && circle_icon_button(ui, Icon::Trash, 38.0, p.surface, p.danger, Some(p.border))
                    .clicked()
            {
                actions.push(UiAction::ClearHistory);
            }
        });
    });
    ui.add_space(8.0);

    egui::ScrollArea::vertical()
        .auto_shrink([false, false])
        .show(ui, |ui| {
            if vm.history.is_empty() {
                empty_state(
                    ui,
                    Icon::History,
                    "No reading history yet",
                    "Any manga chapter you open will appear here for quick resume.",
                    p,
                );
                ui.add_space(dock_reserve);
                return;
            }

            let today = Local::now().date_naive();
            let yesterday = today - Duration::days(1);
            let mut last_group: Option<&'static str> = None;

            for (manga, entry) in vm.history {
                let dt = Utc
                    .timestamp_millis_opt(entry.updated_at)
                    .single()
                    .map(|d| d.with_timezone(&Local).date_naive());
                let group = match dt {
                    Some(d) if d == today => "Today",
                    Some(d) if d == yesterday => "Yesterday",
                    _ => "Earlier",
                };
                if last_group != Some(group) {
                    if last_group.is_some() {
                        ui.add_space(6.0);
                    }
                    ui.label(
                        egui::RichText::new(group)
                            .font(bold_font(13.0))
                            .color(p.accent),
                    );
                    ui.add_space(2.0);
                    last_group = Some(group);
                }

                let resp = egui::Frame::new()
                    .fill(p.surface)
                    .stroke(Stroke::new(1.0_f32, p.border))
                    .corner_radius(CornerRadius::same(16))
                    .inner_margin(Margin::same(10))
                    .show(ui, |ui| {
                        ui.horizontal(|ui| {
                            cover_image(
                                ui,
                                &manga.cover_url,
                                vm.textures,
                                p,
                                vec2(56.0, 80.0),
                                10,
                                actions,
                            );
                            ui.add_space(4.0);
                            ui.vertical(|ui| {
                                ui.label(
                                    egui::RichText::new(&manga.title)
                                        .font(bold_font(15.0))
                                        .color(p.text),
                                );
                                ui.label(
                                    egui::RichText::new(format!(
                                        "{} · Page {} · {:.0}%",
                                        manga.source,
                                        entry.page + 1,
                                        entry.percent * 100.0
                                    ))
                                    .font(regular_font(12.0))
                                    .color(p.text_muted),
                                );
                                ui.add_space(4.0);
                                progress_bar(ui, entry.percent, 5.0, p);
                                ui.add_space(4.0);
                                ui.horizontal(|ui| {
                                    if ui
                                        .add(
                                            egui::Button::new(
                                                egui::RichText::new("Continue")
                                                    .font(bold_font(12.0))
                                                    .color(p.on_accent),
                                            )
                                            .fill(p.accent)
                                            .corner_radius(CornerRadius::same(14)),
                                        )
                                        .clicked()
                                    {
                                        actions.push(UiAction::ResumeManga(manga.clone()));
                                    }
                                    if ui
                                        .add(
                                            egui::Button::new(
                                                egui::RichText::new("Remove")
                                                    .font(regular_font(12.0))
                                                    .color(p.danger),
                                            )
                                            .fill(egui::Color32::TRANSPARENT),
                                        )
                                        .clicked()
                                    {
                                        actions.push(UiAction::DeleteHistoryItem(manga.id));
                                    }
                                });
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

            ui.add_space(dock_reserve);
        });
}
