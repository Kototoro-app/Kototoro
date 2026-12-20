//! Exact Kototoro Material 3 / Liquid-style color palettes, shapes, and embedded typography.

use egui::{
    Color32, CornerRadius, FontData, FontDefinitions, FontFamily, FontId, Margin, Stroke, Style,
    TextStyle, Visuals,
};
use kototoro_settings::{ReaderBackground, ThemeMode};

pub const FONT_BOLD: &str = "bold";

#[derive(Debug, Clone, Copy)]
pub struct Palette {
    pub is_dark: bool,
    pub bg: Color32,
    pub surface: Color32,
    pub surface_high: Color32,
    pub card: Color32,
    pub pill: Color32,
    pub accent: Color32,
    pub accent_soft: Color32,
    pub on_accent: Color32,
    pub text: Color32,
    pub text_muted: Color32,
    pub border: Color32,
    pub overlay: Color32,
    pub badge_bg: Color32,
    pub manga_pill: Color32,
    pub danger: Color32,
    pub success: Color32,
    pub warning: Color32,
}

impl Palette {
    /// Derived directly from Kototoro `app/src/main/res/values/colors.xml` & `values-night/colors.xml`.
    pub fn for_mode(mode: ThemeMode) -> Self {
        match mode {
            ThemeMode::Light => Self {
                is_dark: false,
                bg: Color32::from_rgb(245, 247, 251),
                surface: Color32::from_rgb(255, 255, 255),
                surface_high: Color32::from_rgb(236, 240, 246),
                card: Color32::from_rgb(255, 255, 255),
                pill: Color32::from_rgba_unmultiplied(255, 255, 255, 238),
                accent: Color32::from_rgb(0, 122, 255), // ios_primary #007AFF
                accent_soft: Color32::from_rgb(220, 238, 255), // ios_primaryContainer #DCEEFF
                on_accent: Color32::WHITE,
                text: Color32::from_rgb(18, 22, 30),
                text_muted: Color32::from_rgb(100, 110, 126),
                border: Color32::from_rgb(222, 227, 236),
                overlay: Color32::from_rgba_unmultiplied(255, 255, 255, 225),
                badge_bg: Color32::from_rgba_unmultiplied(15, 18, 26, 200),
                manga_pill: Color32::from_rgb(255, 198, 112),
                danger: Color32::from_rgb(220, 38, 38),
                success: Color32::from_rgb(22, 163, 74),
                warning: Color32::from_rgb(217, 119, 6),
            },
            ThemeMode::Dark => Self {
                is_dark: true,
                bg: Color32::from_rgb(18, 19, 24),
                surface: Color32::from_rgb(28, 30, 36),
                surface_high: Color32::from_rgb(38, 41, 50),
                card: Color32::from_rgb(26, 28, 34),
                pill: Color32::from_rgba_unmultiplied(32, 35, 44, 236),
                accent: Color32::from_rgb(10, 132, 255), // night ios_primary #0A84FF
                accent_soft: Color32::from_rgb(21, 58, 97), // night ios_primaryContainer #153A61
                on_accent: Color32::WHITE,
                text: Color32::from_rgb(240, 242, 248),
                text_muted: Color32::from_rgb(154, 161, 176),
                border: Color32::from_rgb(52, 56, 68),
                overlay: Color32::from_rgba_unmultiplied(18, 20, 26, 228),
                badge_bg: Color32::from_rgba_unmultiplied(0, 0, 0, 200),
                manga_pill: Color32::from_rgb(255, 198, 112),
                danger: Color32::from_rgb(248, 113, 113),
                success: Color32::from_rgb(74, 222, 128),
                warning: Color32::from_rgb(251, 191, 36),
            },
            ThemeMode::Amoled => Self {
                is_dark: true,
                bg: Color32::BLACK,                          // #000000
                surface: Color32::from_rgb(20, 20, 22),      // ~surface_amoled_container #1A1A1A
                surface_high: Color32::from_rgb(34, 34, 38), // #222222
                card: Color32::from_rgb(18, 18, 20),         // #121212
                pill: Color32::from_rgba_unmultiplied(24, 24, 28, 238),
                accent: Color32::from_rgb(10, 132, 255), // #0A84FF
                accent_soft: Color32::from_rgb(21, 58, 97), // #153A61
                on_accent: Color32::WHITE,
                text: Color32::from_rgb(245, 246, 250),
                text_muted: Color32::from_rgb(148, 152, 164),
                border: Color32::from_rgb(44, 44, 50),
                overlay: Color32::from_rgba_unmultiplied(10, 10, 12, 232),
                badge_bg: Color32::from_rgba_unmultiplied(0, 0, 0, 215),
                manga_pill: Color32::from_rgb(255, 198, 112),
                danger: Color32::from_rgb(248, 113, 113),
                success: Color32::from_rgb(74, 222, 128),
                warning: Color32::from_rgb(251, 191, 36),
            },
        }
    }
}

pub fn reader_bg_color(bg: ReaderBackground) -> Color32 {
    match bg {
        ReaderBackground::Black => Color32::BLACK,
        ReaderBackground::Dark => Color32::from_rgb(22, 22, 26),
        ReaderBackground::White => Color32::WHITE,
        ReaderBackground::Sepia => Color32::from_rgb(244, 236, 216),
    }
}

pub fn bold_family() -> FontFamily {
    FontFamily::Name(FONT_BOLD.into())
}

pub fn bold_font(size: f32) -> FontId {
    FontId::new(size, bold_family())
}

pub fn regular_font(size: f32) -> FontId {
    FontId::new(size, FontFamily::Proportional)
}

/// Installs crisp embedded Liberation Sans Regular & Bold fonts so mobile text matches Kototoro weights.
pub fn install_fonts(ctx: &egui::Context) {
    let mut fonts = FontDefinitions::default();
    fonts.font_data.insert(
        "liberation_regular".to_owned(),
        FontData::from_static(include_bytes!("../assets/LiberationSans-Regular.ttf")).into(),
    );
    fonts.font_data.insert(
        "liberation_bold".to_owned(),
        FontData::from_static(include_bytes!("../assets/LiberationSans-Bold.ttf")).into(),
    );
    fonts
        .families
        .entry(FontFamily::Proportional)
        .or_default()
        .insert(0, "liberation_regular".to_owned());
    fonts
        .families
        .entry(bold_family())
        .or_default()
        .push("liberation_bold".to_owned());
    // Also fallback bold -> regular for any missing glyphs.
    fonts
        .families
        .entry(bold_family())
        .or_default()
        .push("liberation_regular".to_owned());
    ctx.set_fonts(fonts);
}

pub fn apply_theme(ctx: &egui::Context, mode: ThemeMode) {
    let p = Palette::for_mode(mode);
    let mut visuals = if p.is_dark {
        Visuals::dark()
    } else {
        Visuals::light()
    };
    visuals.panel_fill = p.bg;
    visuals.window_fill = p.surface;
    visuals.extreme_bg_color = p.card;
    visuals.faint_bg_color = p.surface_high;
    visuals.override_text_color = Some(p.text);
    visuals.hyperlink_color = p.accent;
    visuals.selection.bg_fill = p.accent_soft;
    visuals.selection.stroke = Stroke::new(1.5_f32, p.accent);
    visuals.window_corner_radius = CornerRadius::same(24);
    visuals.window_stroke = Stroke::new(1.0_f32, p.border);
    visuals.menu_corner_radius = CornerRadius::same(18);
    visuals.popup_shadow = egui::epaint::Shadow {
        offset: [0, 6],
        blur: 18,
        spread: 0,
        color: Color32::from_black_alpha(if p.is_dark { 140 } else { 40 }),
    };

    visuals.widgets.noninteractive.bg_fill = p.surface;
    visuals.widgets.noninteractive.fg_stroke = Stroke::new(1.0_f32, p.text_muted);
    visuals.widgets.noninteractive.bg_stroke = Stroke::new(1.0_f32, p.border);
    visuals.widgets.noninteractive.corner_radius = CornerRadius::same(14);

    visuals.widgets.inactive.bg_fill = p.surface_high;
    visuals.widgets.inactive.fg_stroke = Stroke::new(1.0_f32, p.text);
    visuals.widgets.inactive.bg_stroke = Stroke::NONE;
    visuals.widgets.inactive.corner_radius = CornerRadius::same(20);

    visuals.widgets.hovered.bg_fill = p.accent_soft;
    visuals.widgets.hovered.fg_stroke = Stroke::new(1.0_f32, p.accent);
    visuals.widgets.hovered.corner_radius = CornerRadius::same(20);

    visuals.widgets.active.bg_fill = p.accent;
    visuals.widgets.active.fg_stroke = Stroke::new(1.0_f32, p.on_accent);
    visuals.widgets.active.corner_radius = CornerRadius::same(20);

    let mut style = Style {
        visuals,
        ..Default::default()
    };
    style
        .text_styles
        .insert(TextStyle::Heading, bold_font(24.0));
    style
        .text_styles
        .insert(TextStyle::Body, regular_font(14.5));
    style
        .text_styles
        .insert(TextStyle::Button, regular_font(13.5));
    style
        .text_styles
        .insert(TextStyle::Small, regular_font(11.5));
    style
        .text_styles
        .insert(TextStyle::Monospace, regular_font(12.5));
    style.spacing.item_spacing = egui::vec2(8.0, 8.0);
    style.spacing.button_padding = egui::vec2(14.0, 9.0);
    style.spacing.window_margin = Margin::same(16);
    style.spacing.interact_size = egui::vec2(40.0, 36.0);
    style.spacing.slider_width = 160.0;
    style.spacing.scroll = egui::style::ScrollStyle::floating();
    style.spacing.scroll.floating = true;
    style.spacing.scroll.bar_width = 4.0;
    ctx.set_style(style);
}
