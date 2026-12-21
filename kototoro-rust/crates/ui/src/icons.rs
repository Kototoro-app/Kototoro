//! Crisp vector icons painted with `egui::Painter` — zero missing unicode glyphs on Android.

use egui::{pos2, vec2, Color32, CornerRadius, Painter, Pos2, Rect, Stroke, StrokeKind};
use std::f32::consts::TAU;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Icon {
    Home,
    History,
    Heart,
    HeartFilled,
    Explore,
    Feed,
    More,
    Search,
    Filter,
    Sort,
    Back,
    MoreVert,
    Share,
    Download,
    Bookmark,
    BookmarkFilled,
    Star,
    StarFilled,
    BookOpen,
    Grid,
    List,
    Check,
    SkipPrev,
    SkipNext,
    Pause,
    Play,
    Trash,
    ChevronRight,
    ChevronDown,
    Refresh,
    Plus,
    Close,
    Sliders,
    Info,
    Folder,
    Globe,
    BarChart,
    Settings,
    ArrowUpDown,
    Device,
}

pub fn draw(painter: &Painter, center: Pos2, size: f32, icon: Icon, color: Color32) {
    let r = size * 0.42;
    let sw = (size * 0.085).clamp(1.4, 2.4);
    let st = Stroke::new(sw, color);
    let p = |dx: f32, dy: f32| pos2(center.x + dx * r, center.y + dy * r);

    match icon {
        Icon::Home => {
            let roof = [p(-1.05, -0.05), p(0.0, -1.0), p(1.05, -0.05)];
            painter.line_segment([roof[0], roof[1]], st);
            painter.line_segment([roof[1], roof[2]], st);
            painter.line_segment([p(-0.78, -0.22), p(-0.78, 0.92)], st);
            painter.line_segment([p(0.78, -0.22), p(0.78, 0.92)], st);
            painter.line_segment([p(-0.78, 0.92), p(-0.26, 0.92)], st);
            painter.line_segment([p(0.26, 0.92), p(0.78, 0.92)], st);
            painter.line_segment([p(-0.26, 0.92), p(-0.26, 0.30)], st);
            painter.line_segment([p(0.26, 0.92), p(0.26, 0.30)], st);
            painter.line_segment([p(-0.26, 0.30), p(0.26, 0.30)], st);
        }
        Icon::History => {
            let pts: Vec<Pos2> = (0..=20)
                .map(|i| {
                    let a = -0.35 + (i as f32 / 20.0) * (TAU * 0.82);
                    pos2(center.x + a.cos() * r * 0.9, center.y + a.sin() * r * 0.9)
                })
                .collect();
            painter.add(egui::Shape::line(pts, st));
            // Arrow head
            painter.line_segment([p(-0.88, -0.58), p(-0.88, -0.05)], st);
            painter.line_segment([p(-0.88, -0.05), p(-0.38, -0.15)], st);
            // Clock hands
            painter.line_segment([p(0.0, 0.0), p(0.0, -0.48)], st);
            painter.line_segment([p(0.0, 0.0), p(0.36, 0.24)], st);
        }
        Icon::Heart | Icon::HeartFilled => {
            let mut pts = Vec::with_capacity(28);
            for i in 0..28 {
                let t = (i as f32 / 28.0) * TAU;
                let x = 16.0 * t.sin().powi(3) / 16.5;
                let y = -(13.0 * t.cos()
                    - 5.0 * (2.0 * t).cos()
                    - 2.0 * (3.0 * t).cos()
                    - (4.0 * t).cos())
                    / 16.5
                    + 0.08;
                pts.push(p(x, y));
            }
            if icon == Icon::HeartFilled {
                painter.add(egui::Shape::convex_polygon(
                    pts.clone(),
                    color,
                    Stroke::NONE,
                ));
                // Overlay smaller stroke for smoother edges
                painter.add(egui::Shape::closed_line(pts, Stroke::new(sw * 0.6, color)));
            } else {
                painter.add(egui::Shape::closed_line(pts, st));
            }
        }
        Icon::Explore => {
            painter.circle_stroke(center, r * 0.95, st);
            let diamond = vec![
                p(0.45, -0.45),
                p(0.14, 0.14),
                p(-0.45, 0.45),
                p(-0.14, -0.14),
            ];
            painter.add(egui::Shape::closed_line(diamond, st));
            painter.circle_filled(center, sw * 0.55, color);
        }
        Icon::Feed => {
            let origin = p(-0.72, 0.72);
            painter.circle_filled(origin, r * 0.22, color);
            for radius in [r * 0.85, r * 1.48] {
                let arc: Vec<Pos2> = (0..=14)
                    .map(|i| {
                        let a = -std::f32::consts::FRAC_PI_2
                            + (i as f32 / 14.0) * std::f32::consts::FRAC_PI_2;
                        pos2(origin.x + a.cos() * radius, origin.y + a.sin() * radius)
                    })
                    .collect();
                painter.add(egui::Shape::line(arc, st));
            }
        }
        Icon::More | Icon::Grid => {
            let s = r * 0.68;
            for (dx, dy) in [(-0.5, -0.5), (0.5, -0.5), (-0.5, 0.5), (0.5, 0.5)] {
                let rect = Rect::from_center_size(p(dx, dy), vec2(s, s));
                painter.rect_stroke(rect, CornerRadius::same(2), st, StrokeKind::Middle);
            }
        }
        Icon::Search => {
            painter.circle_stroke(p(-0.16, -0.16), r * 0.65, st);
            painter.line_segment(
                [p(0.32, 0.32), p(0.92, 0.92)],
                Stroke::new(sw * 1.15, color),
            );
        }
        Icon::Filter => {
            let top = p(-0.95, -0.78);
            let top_r = p(0.95, -0.78);
            let mid_r = p(0.22, 0.08);
            let bot_r = p(0.22, 0.92);
            let bot_l = p(-0.22, 0.68);
            let mid_l = p(-0.22, 0.08);
            painter.add(egui::Shape::closed_line(
                vec![top, top_r, mid_r, bot_r, bot_l, mid_l],
                st,
            ));
        }
        Icon::Sort | Icon::ArrowUpDown => {
            painter.line_segment([p(-0.85, -0.55), p(0.85, -0.55)], st);
            painter.line_segment([p(-0.85, 0.0), p(0.35, 0.0)], st);
            painter.line_segment([p(-0.85, 0.55), p(-0.1, 0.55)], st);
        }
        Icon::Back => {
            painter.line_segment([p(0.85, 0.0), p(-0.78, 0.0)], st);
            painter.line_segment([p(-0.12, -0.68), p(-0.82, 0.0)], st);
            painter.line_segment([p(-0.12, 0.68), p(-0.82, 0.0)], st);
        }
        Icon::MoreVert => {
            let dr = (sw * 0.85).max(1.8);
            for dy in [-0.68, 0.0, 0.68] {
                painter.circle_filled(p(0.0, dy), dr, color);
            }
        }
        Icon::Share => {
            let c1 = p(0.62, -0.62);
            let c2 = p(-0.62, 0.0);
            let c3 = p(0.62, 0.62);
            painter.line_segment([c2, c1], st);
            painter.line_segment([c2, c3], st);
            for c in [c1, c2, c3] {
                painter.circle_filled(c, r * 0.24, color);
            }
        }
        Icon::Download => {
            painter.line_segment([p(0.0, -0.82), p(0.0, 0.35)], st);
            painter.line_segment([p(-0.48, -0.1), p(0.0, 0.38)], st);
            painter.line_segment([p(0.48, -0.1), p(0.0, 0.38)], st);
            painter.line_segment([p(-0.8, 0.82), p(0.8, 0.82)], st);
        }
        Icon::Bookmark | Icon::BookmarkFilled => {
            let pts = vec![
                p(-0.62, -0.88),
                p(0.62, -0.88),
                p(0.62, 0.90),
                p(0.0, 0.42),
                p(-0.62, 0.90),
            ];
            if icon == Icon::BookmarkFilled {
                painter.add(egui::Shape::convex_polygon(
                    vec![p(-0.62, -0.88), p(0.62, -0.88), p(0.62, 0.90), p(0.0, 0.42)],
                    color,
                    Stroke::NONE,
                ));
                painter.add(egui::Shape::convex_polygon(
                    vec![p(-0.62, -0.88), p(0.0, 0.42), p(-0.62, 0.90)],
                    color,
                    Stroke::NONE,
                ));
            } else {
                painter.add(egui::Shape::closed_line(pts, st));
            }
        }
        Icon::Star | Icon::StarFilled => {
            let mut pts = Vec::with_capacity(10);
            for i in 0..10 {
                let a = -std::f32::consts::FRAC_PI_2 + i as f32 * (TAU / 10.0);
                let rr = if i % 2 == 0 { 0.95 } else { 0.42 };
                pts.push(p(a.cos() * rr, a.sin() * rr));
            }
            if icon == Icon::StarFilled {
                for i in 0..5 {
                    let prev = pts[(i * 2 + 9) % 10];
                    let tip = pts[i * 2];
                    let next = pts[(i * 2 + 1) % 10];
                    painter.add(egui::Shape::convex_polygon(
                        vec![center, prev, tip, next],
                        color,
                        Stroke::NONE,
                    ));
                }
            } else {
                painter.add(egui::Shape::closed_line(pts, st));
            }
        }
        Icon::BookOpen => {
            painter.line_segment([p(0.0, -0.58), p(0.0, 0.78)], st);
            painter.add(egui::Shape::closed_line(
                vec![p(0.0, -0.58), p(-0.92, -0.78), p(-0.92, 0.56), p(0.0, 0.78)],
                st,
            ));
            painter.add(egui::Shape::closed_line(
                vec![p(0.0, -0.58), p(0.92, -0.78), p(0.92, 0.56), p(0.0, 0.78)],
                st,
            ));
        }
        Icon::List => {
            for dy in [-0.55, 0.0, 0.55] {
                painter.circle_filled(p(-0.78, dy), sw * 0.75, color);
                painter.line_segment([p(-0.36, dy), p(0.88, dy)], st);
            }
        }
        Icon::Check => {
            painter.line_segment(
                [p(-0.78, 0.06), p(-0.22, 0.62)],
                Stroke::new(sw * 1.15, color),
            );
            painter.line_segment(
                [p(-0.22, 0.62), p(0.82, -0.58)],
                Stroke::new(sw * 1.15, color),
            );
        }
        Icon::SkipPrev => {
            painter.line_segment([p(-0.62, -0.72), p(-0.62, 0.72)], st);
            painter.add(egui::Shape::closed_line(
                vec![p(0.62, -0.70), p(-0.28, 0.0), p(0.62, 0.70)],
                st,
            ));
        }
        Icon::SkipNext => {
            painter.line_segment([p(0.62, -0.72), p(0.62, 0.72)], st);
            painter.add(egui::Shape::closed_line(
                vec![p(-0.62, -0.70), p(0.28, 0.0), p(-0.62, 0.70)],
                st,
            ));
        }
        Icon::Pause => {
            painter.line_segment(
                [p(-0.36, -0.68), p(-0.36, 0.68)],
                Stroke::new(sw * 1.4, color),
            );
            painter.line_segment(
                [p(0.36, -0.68), p(0.36, 0.68)],
                Stroke::new(sw * 1.4, color),
            );
        }
        Icon::Play => {
            painter.add(egui::Shape::convex_polygon(
                vec![p(-0.5, -0.72), p(0.75, 0.0), p(-0.5, 0.72)],
                color,
                Stroke::NONE,
            ));
        }
        Icon::Trash => {
            painter.line_segment([p(-0.82, -0.52), p(0.82, -0.52)], st);
            painter.line_segment([p(-0.32, -0.82), p(0.32, -0.82)], st);
            painter.add(egui::Shape::closed_line(
                vec![
                    p(-0.62, -0.52),
                    p(0.62, -0.52),
                    p(0.50, 0.85),
                    p(-0.50, 0.85),
                ],
                st,
            ));
        }
        Icon::ChevronRight => {
            painter.line_segment([p(-0.28, -0.6), p(0.36, 0.0)], st);
            painter.line_segment([p(0.36, 0.0), p(-0.28, 0.6)], st);
        }
        Icon::ChevronDown => {
            painter.line_segment([p(-0.6, -0.25), p(0.0, 0.38)], st);
            painter.line_segment([p(0.0, 0.38), p(0.6, -0.25)], st);
        }
        Icon::Refresh => {
            let pts: Vec<Pos2> = (0..=18)
                .map(|i| {
                    let a = 0.35 + (i as f32 / 18.0) * (TAU * 0.78);
                    pos2(center.x + a.cos() * r * 0.85, center.y + a.sin() * r * 0.85)
                })
                .collect();
            painter.add(egui::Shape::line(pts, st));
            painter.line_segment([p(0.45, -0.78), p(0.82, -0.28)], st);
            painter.line_segment([p(0.82, -0.28), p(0.28, -0.22)], st);
        }
        Icon::Plus => {
            painter.line_segment([p(-0.72, 0.0), p(0.72, 0.0)], st);
            painter.line_segment([p(0.0, -0.72), p(0.0, 0.72)], st);
        }
        Icon::Close => {
            painter.line_segment([p(-0.62, -0.62), p(0.62, 0.62)], st);
            painter.line_segment([p(0.62, -0.62), p(-0.62, 0.62)], st);
        }
        Icon::Sliders => {
            for (dy, cx) in [(-0.56, -0.28), (0.0, 0.32), (0.56, -0.1)] {
                painter.line_segment([p(-0.88, dy), p(0.88, dy)], st);
                painter.circle_filled(p(cx, dy), r * 0.24, color);
            }
        }
        Icon::Info => {
            painter.circle_stroke(center, r * 0.9, st);
            painter.circle_filled(p(0.0, -0.38), sw * 0.7, color);
            painter.line_segment([p(0.0, -0.05), p(0.0, 0.48)], st);
        }
        Icon::Folder => {
            painter.add(egui::Shape::closed_line(
                vec![
                    p(-0.9, -0.65),
                    p(-0.18, -0.65),
                    p(0.06, -0.36),
                    p(0.9, -0.36),
                    p(0.9, 0.72),
                    p(-0.9, 0.72),
                ],
                st,
            ));
        }
        Icon::Globe => {
            painter.circle_stroke(center, r * 0.9, st);
            painter.line_segment([p(-0.9, 0.0), p(0.9, 0.0)], st);
            painter.line_segment([p(0.0, -0.9), p(0.0, 0.9)], st);
        }
        Icon::BarChart => {
            painter.line_segment([p(-0.6, 0.8), p(-0.6, 0.05)], Stroke::new(sw * 1.5, color));
            painter.line_segment([p(0.0, 0.8), p(0.0, -0.72)], Stroke::new(sw * 1.5, color));
            painter.line_segment([p(0.6, 0.8), p(0.6, -0.25)], Stroke::new(sw * 1.5, color));
        }
        Icon::Settings => {
            painter.circle_stroke(center, r * 0.36, st);
            painter.circle_stroke(center, r * 0.72, st);
            for i in 0..6 {
                let a = i as f32 * (TAU / 6.0);
                painter.line_segment(
                    [
                        p(a.cos() * 0.72, a.sin() * 0.72),
                        p(a.cos() * 0.98, a.sin() * 0.98),
                    ],
                    st,
                );
            }
        }
        Icon::Device => {
            let rect = Rect::from_center_size(center, vec2(r * 1.35, r * 1.75));
            painter.rect_stroke(rect, CornerRadius::same(3), st, StrokeKind::Middle);
            painter.line_segment([p(-0.35, -0.3), p(-0.35, -0.05)], st);
            painter.line_segment([p(0.0, -0.3), p(0.0, -0.05)], st);
            painter.line_segment([p(0.35, -0.3), p(0.35, -0.05)], st);
        }
    }
}
