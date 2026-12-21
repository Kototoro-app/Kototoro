//! Persisted user settings for Kototoro Rust.

use anyhow::{Context, Result};
use serde::{Deserialize, Serialize};
use std::fs;
use std::path::Path;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "snake_case")]
pub enum ThemeMode {
    Light,
    Dark,
    #[default]
    Amoled,
}

impl ThemeMode {
    pub fn all() -> &'static [Self] {
        &[Self::Light, Self::Dark, Self::Amoled]
    }

    pub fn label(self) -> &'static str {
        match self {
            Self::Light => "Light",
            Self::Dark => "Dark",
            Self::Amoled => "AMOLED",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "snake_case")]
pub enum ReaderBackground {
    #[default]
    Black,
    Dark,
    White,
    Sepia,
}

impl ReaderBackground {
    pub fn all() -> &'static [Self] {
        &[Self::Black, Self::Dark, Self::White, Self::Sepia]
    }

    pub fn label(self) -> &'static str {
        match self {
            Self::Black => "Black",
            Self::Dark => "Dark",
            Self::White => "White",
            Self::Sepia => "Sepia",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "snake_case")]
pub enum ReaderMode {
    #[default]
    Webtoon,
    Vertical,
    LeftToRight,
    RightToLeft,
    DoublePageLtr,
    DoublePageRtl,
}

impl ReaderMode {
    pub fn all() -> &'static [ReaderMode] {
        &[
            Self::Webtoon,
            Self::Vertical,
            Self::LeftToRight,
            Self::RightToLeft,
            Self::DoublePageLtr,
            Self::DoublePageRtl,
        ]
    }

    pub fn label(self) -> &'static str {
        match self {
            Self::Webtoon => "Webtoon",
            Self::Vertical => "Vertical",
            Self::LeftToRight => "Single LTR",
            Self::RightToLeft => "Single RTL",
            Self::DoublePageLtr => "Double LTR",
            Self::DoublePageRtl => "Double RTL",
        }
    }

    pub fn is_vertical(self) -> bool {
        matches!(self, Self::Webtoon | Self::Vertical)
    }

    pub fn is_rtl(self) -> bool {
        matches!(self, Self::RightToLeft | Self::DoublePageRtl)
    }

    pub fn is_double_page(self) -> bool {
        matches!(self, Self::DoublePageLtr | Self::DoublePageRtl)
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct AppSettings {
    pub theme_mode: ThemeMode,
    pub amoled_pure_black: bool,
    pub grid_columns: usize,
    pub default_reader_mode: ReaderMode,
    pub reader_background: ReaderBackground,
    pub preload_pages: usize,
    pub disk_cache_limit_mb: u64,
    pub memory_cache_limit_mb: usize,
    pub auto_next_chapter: bool,
    pub keep_screen_on: bool,
    pub show_progress_bar: bool,
    pub show_page_badge: bool,
    pub hide_nsfw: bool,
    pub preferred_language: String,
    pub max_image_dimension: u32,
    /// Top inset (dp) reserved for Android status bar / punch-hole cutout.
    pub safe_top_inset_dp: u16,
    /// Bottom inset (dp) reserved for Android gesture / 3-button nav bar.
    pub safe_bottom_inset_dp: u16,
    /// Optional custom local manga folder path (empty = app internal `local_manga`).
    pub local_manga_dir: String,
    /// Optional user-configured MangaDex data-saver mode toggle.
    pub data_saver: bool,
    /// App UI locale code ("en", "hi", "es", "fr", "ja", "zh", "ru", "pt-br").
    pub ui_language: String,
}

impl Default for AppSettings {
    fn default() -> Self {
        let is_android = cfg!(target_os = "android");
        Self {
            theme_mode: ThemeMode::Amoled,
            amoled_pure_black: true,
            grid_columns: 3,
            default_reader_mode: ReaderMode::Webtoon,
            reader_background: ReaderBackground::Black,
            preload_pages: 4,
            disk_cache_limit_mb: 256,
            memory_cache_limit_mb: 64,
            auto_next_chapter: true,
            keep_screen_on: true,
            show_progress_bar: true,
            show_page_badge: true,
            hide_nsfw: true,
            preferred_language: "en".to_string(),
            max_image_dimension: 2048,
            safe_top_inset_dp: if is_android { 30 } else { 0 },
            safe_bottom_inset_dp: if is_android { 18 } else { 0 },
            local_manga_dir: String::new(),
            data_saver: true,
            ui_language: "en".to_string(),
        }
    }
}

impl AppSettings {
    pub fn load_or_default(path: &Path) -> Self {
        match fs::read_to_string(path) {
            Ok(raw) => serde_json::from_str::<Self>(&raw)
                .unwrap_or_default()
                .sanitized(),
            Err(_) => Self::default(),
        }
    }

    pub fn save(&self, path: &Path) -> Result<()> {
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent)
                .with_context(|| format!("failed to create settings dir {}", parent.display()))?;
        }
        let sanitized = self.clone().sanitized();
        let json = serde_json::to_string_pretty(&sanitized)?;
        let tmp = path.with_extension("json.tmp");
        fs::write(&tmp, json)
            .with_context(|| format!("failed to write temp settings {}", tmp.display()))?;
        fs::rename(&tmp, path)
            .with_context(|| format!("failed to commit settings {}", path.display()))?;
        Ok(())
    }

    pub fn sanitized(mut self) -> Self {
        self.grid_columns = self.grid_columns.clamp(2, 5);
        self.preload_pages = self.preload_pages.clamp(1, 16);
        self.disk_cache_limit_mb = self.disk_cache_limit_mb.clamp(32, 4096);
        self.memory_cache_limit_mb = self.memory_cache_limit_mb.clamp(16, 512);
        self.max_image_dimension = self.max_image_dimension.clamp(512, 4096);
        self.safe_top_inset_dp = self.safe_top_inset_dp.clamp(0, 96);
        self.safe_bottom_inset_dp = self.safe_bottom_inset_dp.clamp(0, 96);
        self.amoled_pure_black = self.theme_mode == ThemeMode::Amoled;
        if self.preferred_language.trim().is_empty() {
            self.preferred_language = "en".to_string();
        }
        self
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roundtrip_and_sanitize_settings() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("settings.json");

        let s = AppSettings {
            theme_mode: ThemeMode::Light,
            grid_columns: 9,
            default_reader_mode: ReaderMode::RightToLeft,
            reader_background: ReaderBackground::Sepia,
            preload_pages: 99,
            max_image_dimension: 128,
            safe_top_inset_dp: 200,
            ..Default::default()
        };
        s.save(&path).unwrap();

        let loaded = AppSettings::load_or_default(&path);
        assert_eq!(loaded.theme_mode, ThemeMode::Light);
        assert!(!loaded.amoled_pure_black);
        assert_eq!(loaded.grid_columns, 5);
        assert_eq!(loaded.default_reader_mode, ReaderMode::RightToLeft);
        assert_eq!(loaded.reader_background, ReaderBackground::Sepia);
        assert_eq!(loaded.preload_pages, 16);
        assert_eq!(loaded.max_image_dimension, 512);
        assert_eq!(loaded.safe_top_inset_dp, 96);
    }

    #[test]
    fn missing_file_returns_defaults() {
        let dir = tempfile::tempdir().unwrap();
        let loaded = AppSettings::load_or_default(&dir.path().join("nonexistent.json"));
        assert_eq!(loaded, AppSettings::default());
    }
}
