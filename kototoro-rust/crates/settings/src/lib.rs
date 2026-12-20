//! Persisted user settings for Kototoro Rust.

use anyhow::{Context, Result};
use serde::{Deserialize, Serialize};
use std::fs;
use std::path::Path;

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
            Self::Webtoon => "Webtoon (Seamless Vertical)",
            Self::Vertical => "Vertical Scroll",
            Self::LeftToRight => "Single Page (LTR)",
            Self::RightToLeft => "Single Page (RTL / Manga)",
            Self::DoublePageLtr => "Double Page (LTR)",
            Self::DoublePageRtl => "Double Page (RTL)",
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
    pub amoled_pure_black: bool,
    pub default_reader_mode: ReaderMode,
    pub preload_pages: usize,
    pub disk_cache_limit_mb: u64,
    pub memory_cache_limit_mb: usize,
    pub auto_next_chapter: bool,
    pub keep_screen_on: bool,
    pub show_progress_bar: bool,
    pub hide_nsfw: bool,
    pub preferred_language: String,
    pub max_image_dimension: u32,
}

impl Default for AppSettings {
    fn default() -> Self {
        Self {
            amoled_pure_black: true,
            default_reader_mode: ReaderMode::Webtoon,
            preload_pages: 4,
            disk_cache_limit_mb: 256,
            memory_cache_limit_mb: 64,
            auto_next_chapter: true,
            keep_screen_on: true,
            show_progress_bar: true,
            hide_nsfw: true,
            preferred_language: "en".to_string(),
            // Safe default for Realme Narzo 50A (4 GB RAM / Mali-G52 MC2)
            max_image_dimension: 2048,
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
        self.preload_pages = self.preload_pages.clamp(1, 16);
        self.disk_cache_limit_mb = self.disk_cache_limit_mb.clamp(32, 4096);
        self.memory_cache_limit_mb = self.memory_cache_limit_mb.clamp(16, 512);
        self.max_image_dimension = self.max_image_dimension.clamp(512, 4096);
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
            amoled_pure_black: false,
            default_reader_mode: ReaderMode::RightToLeft,
            preload_pages: 99,
            max_image_dimension: 128,
            ..Default::default()
        };
        s.save(&path).unwrap();

        let loaded = AppSettings::load_or_default(&path);
        assert!(!loaded.amoled_pure_black);
        assert_eq!(loaded.default_reader_mode, ReaderMode::RightToLeft);
        assert_eq!(loaded.preload_pages, 16);
        assert_eq!(loaded.max_image_dimension, 512);
    }

    #[test]
    fn missing_file_returns_defaults() {
        let dir = tempfile::tempdir().unwrap();
        let loaded = AppSettings::load_or_default(&dir.path().join("nonexistent.json"));
        assert_eq!(loaded, AppSettings::default());
    }
}
