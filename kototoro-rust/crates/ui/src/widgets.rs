//! Reusable Kototoro-style widgets: floating pill dock, poster grid card, circular buttons,
//! search pill, chips, progress bar, and thumbnail helpers.

use crate::icons::{self, Icon};
use crate::theme::{bold_font, regular_font, Palette};
use crate::{NavTab, UiAction};
use egui::{
    pos2, vec2, Align2, Color32, CornerRadius, Rect, Response, Sense, Stroke, StrokeKind, Ui,
};
use kototoro_manga::Manga;
use std::collections::HashMap;

pub fn circle_icon_button(
    ui: &mut Ui,
    icon: Icon,
    size: f32,
    bg: Color32,
    fg: Color32,
    border: Option<Color32>,
) -> Response {
    let (rect, resp) = ui.allocate_exact_size(vec2(size, size), Sense::click());
    if ui.is_rect_visible(rect) {
        let fill = if resp.is_pointer_button_down_on() {
            bg.gamma_multiply(0.85)
        } else {
            bg
        };
        ui.painter().circle_filled(rect.center(), size * 0.5, fill);
        if let Some(bc) = border {
            ui.painter()
                .circle_stroke(rect.center(), size * 0.5, Stroke::new(1.0_f32, bc));
        }
        icons::draw(ui.painter(), rect.center(), size * 0.46, icon, fg);
    }
    resp
}

pub fn pill_search_bar(ui: &mut Ui, text: &mut String, hint: &str, p: &Palette) -> bool {
    let mut submitted = false;
    egui::Frame::new()
        .fill(p.surface)
        .stroke(Stroke::new(1.0_f32, p.border))
        .corner_radius(CornerRadius::same(22))
        .inner_margin(egui::Margin::symmetric(12, 8))
        .show(ui, |ui| {
            ui.horizontal(|ui| {
                let (ir, _) = ui.allocate_exact_size(vec2(18.0, 18.0), Sense::hover());
                icons::draw(ui.painter(), ir.center(), 17.0, Icon::Search, p.text_muted);
                let avail =
                    (ui.available_width() - if text.is_empty() { 4.0 } else { 26.0 }).max(60.0);
                let resp = ui.add(
                    egui::TextEdit::singleline(text)
                        .hint_text(hint)
                        .frame(false)
                        .desired_width(avail),
                );
                if resp.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter)) {
                    submitted = true;
                }
                if !text.is_empty() {
                    let (cr, cresp) = ui.allocate_exact_size(vec2(18.0, 18.0), Sense::click());
                    icons::draw(ui.painter(), cr.center(), 15.0, Icon::Close, p.text_muted);
                    if cresp.clicked() {
                        text.clear();
                        submitted = true;
                    }
                }
            });
        });
    submitted
}

pub fn filter_chip(
    ui: &mut Ui,
    label: &str,
    active: bool,
    leading: Option<Icon>,
    p: &Palette,
) -> Response {
    let font = bold_font(12.5);
    let galley = ui.painter().layout_no_wrap(
        label.to_string(),
        font.clone(),
        if active { p.on_accent } else { p.text },
    );
    let icon_w = if leading.is_some() { 18.0 } else { 0.0 };
    let w = galley.size().x + icon_w + 26.0;
    let h = 34.0;
    let (rect, resp) = ui.allocate_exact_size(vec2(w, h), Sense::click());
    if ui.is_rect_visible(rect) {
        let (fill, fg, stroke) = if active {
            (p.accent, p.on_accent, Stroke::NONE)
        } else {
            (p.surface, p.text, Stroke::new(1.0_f32, p.border))
        };
        ui.painter().rect(
            rect,
            CornerRadius::same(17),
            fill,
            stroke,
            StrokeKind::Inside,
        );
        let mut tx = rect.left() + 13.0;
        if let Some(ic) = leading {
            icons::draw(ui.painter(), pos2(tx + 7.0, rect.center().y), 14.0, ic, fg);
            tx += icon_w;
        }
        ui.painter().text(
            pos2(tx, rect.center().y),
            Align2::LEFT_CENTER,
            label,
            font,
            fg,
        );
    }
    resp
}

pub fn cover_image(
    ui: &mut Ui,
    url: &str,
    textures: &HashMap<String, egui::TextureHandle>,
    p: &Palette,
    size: egui::Vec2,
    radius: u8,
    actions: &mut Vec<UiAction>,
) -> Rect {
    let (rect, _) = ui.allocate_exact_size(size, Sense::hover());
    paint_cover_in_rect(ui, rect, url, textures, p, radius, actions);
    rect
}

pub fn paint_cover_in_rect(
    ui: &mut Ui,
    rect: Rect,
    url: &str,
    textures: &HashMap<String, egui::TextureHandle>,
    p: &Palette,
    radius: u8,
    actions: &mut Vec<UiAction>,
) {
    if !url.is_empty() {
        if let Some(tex) = textures.get(url) {
            // Center-crop cover fill so every poster card has crisp uniform edges.
            let tex_sz = tex.size_vec2();
            let tex_aspect = tex_sz.x / tex_sz.y.max(1.0);
            let rect_aspect = rect.width() / rect.height().max(1.0);
            let uv = if tex_aspect > rect_aspect {
                let crop = (1.0 - rect_aspect / tex_aspect) * 0.5;
                Rect::from_min_max(pos2(crop, 0.0), pos2(1.0 - crop, 1.0))
            } else {
                let crop = (1.0 - tex_aspect / rect_aspect) * 0.5;
                Rect::from_min_max(pos2(0.0, crop), pos2(1.0, 1.0 - crop))
            };
            ui.painter()
                .rect_filled(rect, CornerRadius::same(radius), p.surface_high);
            ui.painter().add(egui::Shape::Rect(
                egui::epaint::RectShape::filled(rect, CornerRadius::same(radius), Color32::WHITE)
                    .with_texture(tex.id(), uv),
            ));
            ui.painter().rect_stroke(
                rect,
                CornerRadius::same(radius),
                Stroke::new(0.8_f32, Color32::from_black_alpha(30)),
                StrokeKind::Inside,
            );
            return;
        }
        actions.push(UiAction::RequestImage(url.to_string()));
    }
    ui.painter()
        .rect_filled(rect, CornerRadius::same(radius), p.surface_high);
    ui.painter().rect_stroke(
        rect,
        CornerRadius::same(radius),
        Stroke::new(0.8_f32, p.border),
        StrokeKind::Inside,
    );
    icons::draw(
        ui.painter(),
        rect.center(),
        rect.width().min(rect.height()) * 0.34,
        Icon::BookOpen,
        p.text_muted,
    );
}

/// Poster card matching Kototoro screenshot 1: rounded cover, bottom-left source icon badge,
/// bottom-right content-type pill, top-right rating pill, crisp 2-line title beneath.
pub fn poster_card(
    ui: &mut Ui,
    manga: &Manga,
    width: f32,
    textures: &HashMap<String, egui::TextureHandle>,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) -> Response {
    let cover_h = (width * 1.42).round();
    let title_h = 34.0;
    let total_h = cover_h + 6.0 + title_h;
    let (card_rect, resp) = ui.allocate_exact_size(vec2(width, total_h), Sense::click());

    if ui.is_rect_visible(card_rect) {
        let cover_rect = Rect::from_min_size(card_rect.min, vec2(width, cover_h));
        paint_cover_in_rect(
            ui,
            cover_rect,
            &manga.cover_url,
            textures,
            p,
            crate::theme::COVER_CORNER_RADIUS,
            actions,
        );

        // Subtle dark gradient along bottom edge so badges always pop.
        let grad_rect = Rect::from_min_max(
            pos2(cover_rect.left(), cover_rect.bottom() - 32.0),
            cover_rect.max,
        );
        ui.painter().rect_filled(
            grad_rect,
            CornerRadius {
                nw: 0,
                ne: 0,
                sw: 11,
                se: 11,
            },
            Color32::from_black_alpha(90),
        );

        // Top-right rating pill (e.g. ★ 8.6)
        if let Some(score) = manga.rating_display() {
            let pill_rect = Rect::from_min_size(
                pos2(cover_rect.right() - 44.0, cover_rect.top() + 5.0),
                vec2(39.0, 17.0),
            );
            ui.painter()
                .rect_filled(pill_rect, CornerRadius::same(8), p.badge_bg);
            icons::draw(
                ui.painter(),
                pos2(pill_rect.left() + 8.5, pill_rect.center().y),
                9.5,
                Icon::StarFilled,
                Color32::from_rgb(255, 214, 64),
            );
            ui.painter().text(
                pos2(pill_rect.left() + 15.5, pill_rect.center().y),
                Align2::LEFT_CENTER,
                score,
                bold_font(9.5),
                Color32::WHITE,
            );
        }

        // Bottom-left source icon badge (small dark circle, matching Screenshot 1)
        let src_center = pos2(cover_rect.left() + 14.0, cover_rect.bottom() - 14.0);
        ui.painter().circle_filled(src_center, 10.0, p.badge_bg);
        let src_icon = if manga.source == "local" {
            Icon::Device
        } else {
            Icon::Globe
        };
        icons::draw(ui.painter(), src_center, 11.5, src_icon, Color32::WHITE);

        // Bottom-right content-type pill ("MANGA" / "MANHWA" / "MANHUA")
        let badge_text = manga.content_type.badge();
        let bg = match manga.content_type {
            kototoro_manga::ContentType::Manhwa => Color32::from_rgb(125, 211, 252),
            kototoro_manga::ContentType::Manhua => Color32::from_rgb(134, 239, 172),
            _ => p.manga_pill,
        };
        let b_galley = ui.painter().layout_no_wrap(
            badge_text.to_string(),
            bold_font(7.8),
            Color32::from_rgb(20, 20, 24),
        );
        let bw = (b_galley.size().x + 8.0).min(width * 0.56);
        let b_rect = Rect::from_min_size(
            pos2(cover_rect.right() - bw - 4.0, cover_rect.bottom() - 18.0),
            vec2(bw, 13.0),
        );
        ui.painter().rect_filled(b_rect, CornerRadius::same(6), bg);
        ui.painter().text(
            b_rect.center(),
            Align2::CENTER_CENTER,
            badge_text,
            bold_font(7.6),
            Color32::from_rgb(20, 20, 24),
        );

        // 2-line title beneath poster
        let title_rect = Rect::from_min_size(
            pos2(card_rect.left() + 1.0, cover_rect.bottom() + 5.0),
            vec2(width - 2.0, title_h),
        );
        let mut job = egui::text::LayoutJob::single_section(
            manga.title.clone(),
            egui::TextFormat {
                font_id: bold_font(12.2),
                color: p.text,
                ..Default::default()
            },
        );
        job.wrap.max_width = title_rect.width();
        job.wrap.max_rows = 2;
        job.wrap.break_anywhere = false;
        let galley = ui.painter().layout_job(job);
        ui.painter().galley(title_rect.min, galley, p.text);
    }

    resp
}

pub fn progress_bar(ui: &mut Ui, fraction: f32, height: f32, p: &Palette) {
    let frac = fraction.clamp(0.0, 1.0);
    let (rect, _) =
        ui.allocate_exact_size(vec2(ui.available_width().max(40.0), height), Sense::hover());
    if ui.is_rect_visible(rect) {
        let r = CornerRadius::same((height * 0.5) as u8);
        ui.painter().rect_filled(rect, r, p.surface_high);
        if frac > 0.005 {
            let fill_w = (rect.width() * frac).max(height);
            let fill_rect = Rect::from_min_size(rect.min, vec2(fill_w, height));
            ui.painter().rect_filled(fill_rect, r, p.accent);
        }
    }
}

pub fn empty_state(ui: &mut Ui, icon: Icon, title: &str, subtitle: &str, p: &Palette) {
    ui.add_space(48.0);
    ui.vertical_centered(|ui| {
        let (ir, _) = ui.allocate_exact_size(vec2(52.0, 52.0), Sense::hover());
        ui.painter()
            .circle_filled(ir.center(), 26.0, p.surface_high);
        icons::draw(ui.painter(), ir.center(), 24.0, icon, p.text_muted);
        ui.add_space(10.0);
        ui.label(
            egui::RichText::new(title)
                .font(bold_font(17.0))
                .color(p.text),
        );
        ui.add_space(2.0);
        ui.label(
            egui::RichText::new(subtitle)
                .font(regular_font(13.0))
                .color(p.text_muted),
        );
    });
}

/// Floating pill bottom navigation dock matching original Kototoro `NavItem.kt` default 5 tabs.
pub fn floating_bottom_nav(
    ctx: &egui::Context,
    active_tab: NavTab,
    bottom_inset: f32,
    strings: &crate::i18n::Strings,
    p: &Palette,
    actions: &mut Vec<UiAction>,
) {
    let items = [
        (NavTab::Home, strings.home, Icon::Home),
        (NavTab::History, strings.history, Icon::History),
        (NavTab::Favorites, strings.favorites, Icon::HeartFilled),
        (NavTab::Explore, strings.explore, Icon::Explore),
        (NavTab::Feed, strings.feed, Icon::Feed),
    ];

    egui::Area::new(egui::Id::new("floating_bottom_nav"))
        .anchor(Align2::CENTER_BOTTOM, vec2(0.0, -(12.0 + bottom_inset)))
        .order(egui::Order::Foreground)
        .show(ctx, |ui| {
            let max_w = (ctx.screen_rect().width() - 28.0).clamp(280.0, 390.0);
            let h = 62.0;
            let (dock_rect, _) = ui.allocate_exact_size(vec2(max_w, h), Sense::hover());

            // Subtle drop shadow + floating pill background
            let shadow_rect = dock_rect.translate(vec2(0.0, 4.0));
            ui.painter().rect_filled(
                shadow_rect,
                CornerRadius::same(31),
                Color32::from_black_alpha(if p.is_dark { 145 } else { 28 }),
            );
            ui.painter().rect(
                dock_rect,
                CornerRadius::same(31),
                p.pill,
                Stroke::new(1.0_f32, p.border),
                StrokeKind::Inside,
            );

            let slot_w = dock_rect.width() / items.len() as f32;
            for (i, (tab, label, icon)) in items.iter().enumerate() {
                let is_active = active_tab == *tab;
                let slot_rect = Rect::from_min_size(
                    pos2(dock_rect.left() + i as f32 * slot_w, dock_rect.top()),
                    vec2(slot_w, h),
                );
                let resp = ui.interact(
                    slot_rect,
                    egui::Id::new(("nav_tab", *label)),
                    Sense::click(),
                );
                if is_active {
                    let pill = slot_rect.shrink2(vec2(5.0, 5.0));
                    ui.painter()
                        .rect_filled(pill, CornerRadius::same(26), p.accent_soft);
                }
                let fg = if is_active { p.accent } else { p.text_muted };
                let ic = if *tab == NavTab::Favorites && !is_active {
                    Icon::Heart
                } else {
                    *icon
                };
                icons::draw(
                    ui.painter(),
                    pos2(slot_rect.center().x, slot_rect.top() + 23.0),
                    21.0,
                    ic,
                    fg,
                );
                ui.painter().text(
                    pos2(slot_rect.center().x, slot_rect.bottom() - 15.0),
                    Align2::CENTER_CENTER,
                    label,
                    if is_active {
                        bold_font(10.8)
                    } else {
                        regular_font(10.5)
                    },
                    fg,
                );
                if resp.clicked() {
                    actions.push(UiAction::SwitchTab(*tab));
                }
            }
        });
}
