//! Authoritative Kototoro Material 3 color palettes, shapes, and typography.
//!
//! Extracted directly from:
//! - `app/src/main/res/values/colors_kotatsu.xml` (Light)
//! - `app/src/main/res/values-night/colors_kotatsu.xml` (Dark)
//! - `app/src/main/kotlin/org/skepsun/kototoro/core/ui/theme/KototoroTheme.kt` (`AmoledSurfaceColors`)
//! - `core-ui/src/commonMain/kotlin/org/skepsun/kototoro/core/ui/theme/SharedInterfaceStyleTokens.kt`
//! - `core-ui/src/commonMain/kotlin/org/skepsun/kototoro/core/ui/theme/KototoroTypography.kt`

use egui::{
    Color32, CornerRadius, FontData, FontDefinitions, FontFamily, FontId, Margin, Stroke, Style,
    TextStyle, Visuals,
};
use kototoro_settings::{ReaderBackground, ThemeMode};

pub const FONT_BOLD: &str = "bold";

/// Shared layout tokens matching `dimens.xml` and `SharedInterfaceStyleTokens.kt`.
pub const SCREEN_PADDING: f32 = 16.0;
pub const GRID_COLUMN_GAP: f32 = 8.0;
pub const GRID_ROW_GAP: f32 = 16.0;
pub const COVER_CORNER_RADIUS: u8 = 12;
pub const GROUP_CORNER_RADIUS: u8 = 28;
pub const CONTROL_CORNER_RADIUS: u8 = 20;
pub const TOP_BAR_BUTTON_SIZE: f32 = 44.0;
pub const READER_CONTROL_SIZE: f32 = 48.0;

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
    pub fn for_mode(mode: ThemeMode) -> Self {
        match mode {
            // Exact values from app/src/main/res/values/colors_kotatsu.xml
            ThemeMode::Light => Self {
                is_dark: false,
                bg: Color32::from_rgb(0xFE, 0xFB, 0xFF), // kototoro_background #FEFBFF
                surface: Color32::from_rgb(0xF5, 0xF3, 0xF7), // surfaceContainerLow #F5F3F7
                surface_high: Color32::from_rgb(0xE9, 0xE7, 0xEC), // surfaceContainerHigh #E9E7EC
                card: Color32::from_rgb(0xEF, 0xED, 0xF1), // surfaceContainer #EFEDF1
                pill: Color32::from_rgba_unmultiplied(0xFB, 0xF8, 0xFD, 240), // surface #FBF8FD
                accent: Color32::from_rgb(0x00, 0x59, 0xC8), // kototoro_primary #0059C8
                accent_soft: Color32::from_rgb(0xD9, 0xE2, 0xFF), // primaryContainer #D9E2FF
                on_accent: Color32::WHITE,
                text: Color32::from_rgb(0x1B, 0x1B, 0x1F), // onSurface #1B1B1F
                text_muted: Color32::from_rgb(0x44, 0x46, 0x4F), // onSurfaceVariant #44464F
                border: Color32::from_rgb(0xE1, 0xE2, 0xEC), // surfaceVariant #E1E2EC
                overlay: Color32::from_rgba_unmultiplied(0xFB, 0xF8, 0xFD, 232),
                badge_bg: Color32::from_rgba_unmultiplied(0x1B, 0x1B, 0x1F, 210),
                manga_pill: Color32::from_rgb(0xFF, 0xC6, 0x70),
                danger: Color32::from_rgb(0xBA, 0x1A, 0x1A),
                success: Color32::from_rgb(0x1B, 0x6E, 0x35),
                warning: Color32::from_rgb(0xA6, 0x5E, 0x00),
            },
            // Exact values from app/src/main/res/values-night/colors_kotatsu.xml
            ThemeMode::Dark => Self {
                is_dark: true,
                bg: Color32::from_rgb(0x1A, 0x1B, 0x1F), // kototoro_background #1A1B1F
                surface: Color32::from_rgb(0x1F, 0x1F, 0x23), // surfaceContainer #1F1F23
                surface_high: Color32::from_rgb(0x29, 0x2A, 0x2D), // surfaceContainerHigh #292A2D
                card: Color32::from_rgb(0x1F, 0x1F, 0x23), // surfaceContainer #1F1F23
                pill: Color32::from_rgba_unmultiplied(0x29, 0x2A, 0x2D, 240),
                accent: Color32::from_rgb(0xAB, 0xC7, 0xFF), // kototoro_primary #ABC7FF
                accent_soft: Color32::from_rgb(0x00, 0x45, 0x8F), // primaryContainer #00458F
                on_accent: Color32::from_rgb(0x00, 0x2F, 0x65), // onPrimary #002F65
                text: Color32::from_rgb(0xC7, 0xC6, 0xCA),   // onSurface #C7C6CA
                text_muted: Color32::from_rgb(0xC4, 0xC6, 0xD0), // onSurfaceVariant #C4C6D0
                border: Color32::from_rgb(0x34, 0x35, 0x38), // surfaceContainerHighest #343538
                overlay: Color32::from_rgba_unmultiplied(0x12, 0x13, 0x16, 232),
                badge_bg: Color32::from_rgba_unmultiplied(0x0D, 0x0E, 0x11, 215),
                manga_pill: Color32::from_rgb(0xFF, 0xC6, 0x70),
                danger: Color32::from_rgb(0xFF, 0xB4, 0xAB),
                success: Color32::from_rgb(0x8E, 0xD8, 0xA0),
                warning: Color32::from_rgb(0xFF, 0xC6, 0x70),
            },
            // Exact AmoledSurfaceColors from KototoroTheme.kt + dark primary tokens
            ThemeMode::Amoled => Self {
                is_dark: true,
                bg: Color32::BLACK,                                // #000000
                surface: Color32::from_rgb(0x1A, 0x1A, 0x1A),      // container #1A1A1A
                surface_high: Color32::from_rgb(0x22, 0x22, 0x22), // containerHigh #222222
                card: Color32::from_rgb(0x12, 0x12, 0x12),         // containerLow #121212
                pill: Color32::from_rgba_unmultiplied(0x22, 0x22, 0x22, 240),
                accent: Color32::from_rgb(0xAB, 0xC7, 0xFF), // kototoro_primary #ABC7FF
                accent_soft: Color32::from_rgb(0x00, 0x45, 0x8F), // primaryContainer #00458F
                on_accent: Color32::from_rgb(0x00, 0x2F, 0x65), // onPrimary #002F65
                text: Color32::from_rgb(0xE3, 0xE2, 0xE6),
                text_muted: Color32::from_rgb(0xB8, 0xBA, 0xC4),
                border: Color32::from_rgb(0x2A, 0x2A, 0x2A), // containerHighest #2A2A2A
                overlay: Color32::from_rgba_unmultiplied(0x00, 0x00, 0x00, 232),
                badge_bg: Color32::from_rgba_unmultiplied(0x00, 0x00, 0x00, 215),
                manga_pill: Color32::from_rgb(0xFF, 0xC6, 0x70),
                danger: Color32::from_rgb(0xFF, 0xB4, 0xAB),
                success: Color32::from_rgb(0x8E, 0xD8, 0xA0),
                warning: Color32::from_rgb(0xFF, 0xC6, 0x70),
            },
        }
    }
}

pub fn reader_bg_color(bg: ReaderBackground) -> Color32 {
    match bg {
        ReaderBackground::Black => Color32::BLACK,
        ReaderBackground::Dark => Color32::from_rgb(0x1A, 0x1B, 0x1F),
        ReaderBackground::White => Color32::WHITE,
        ReaderBackground::Sepia => Color32::from_rgb(0xF4, 0xEC, 0xD8),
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
    visuals.selection.stroke = Stroke::new(1.0_f32, p.accent);
    visuals.window_corner_radius = CornerRadius::same(GROUP_CORNER_RADIUS);
    visuals.window_stroke = Stroke::new(1.0_f32, p.border);
    visuals.menu_corner_radius = CornerRadius::same(20);
    visuals.popup_shadow = egui::epaint::Shadow {
        offset: [0, 4],
        blur: 14,
        spread: 0,
        color: Color32::from_black_alpha(if p.is_dark { 120 } else { 32 }),
    };

    visuals.widgets.noninteractive.bg_fill = p.surface;
    visuals.widgets.noninteractive.fg_stroke = Stroke::new(1.0_f32, p.text_muted);
    visuals.widgets.noninteractive.bg_stroke = Stroke::new(1.0_f32, p.border);
    visuals.widgets.noninteractive.corner_radius = CornerRadius::same(COVER_CORNER_RADIUS);

    visuals.widgets.inactive.bg_fill = p.surface_high;
    visuals.widgets.inactive.fg_stroke = Stroke::new(1.0_f32, p.text);
    visuals.widgets.inactive.bg_stroke = Stroke::NONE;
    visuals.widgets.inactive.corner_radius = CornerRadius::same(CONTROL_CORNER_RADIUS);

    visuals.widgets.hovered.bg_fill = p.accent_soft;
    visuals.widgets.hovered.fg_stroke = Stroke::new(1.0_f32, p.accent);
    visuals.widgets.hovered.corner_radius = CornerRadius::same(CONTROL_CORNER_RADIUS);

    visuals.widgets.active.bg_fill = p.accent;
    visuals.widgets.active.fg_stroke = Stroke::new(1.0_f32, p.on_accent);
    visuals.widgets.active.corner_radius = CornerRadius::same(CONTROL_CORNER_RADIUS);

    let mut style = Style {
        visuals,
        ..Default::default()
    };
    // Match KototoroTypography.kt (Material 3 scale)
    style
        .text_styles
        .insert(TextStyle::Heading, bold_font(24.0));
    style
        .text_styles
        .insert(TextStyle::Body, regular_font(14.0));
    style.text_styles.insert(TextStyle::Button, bold_font(14.0));
    style
        .text_styles
        .insert(TextStyle::Small, regular_font(12.0));
    style
        .text_styles
        .insert(TextStyle::Monospace, regular_font(12.0));
    style.spacing.item_spacing = egui::vec2(8.0, 8.0);
    style.spacing.button_padding = egui::vec2(14.0, 10.0);
    style.spacing.window_margin = Margin::same(16);
    style.spacing.interact_size = egui::vec2(44.0, 40.0);
    style.spacing.slider_width = 160.0;
    style.spacing.scroll = egui::style::ScrollStyle::floating();
    style.spacing.scroll.floating = true;
    style.spacing.scroll.bar_width = 4.0;
    ctx.set_style(style);
}
