//! Pure manga reader state machine — geometry, spread resolution, navigation, and prefetching.
//!
//! Conceptually ported from Kototoro's platform-isolated `reader-core`.

use kototoro_manga::MangaPage;
use kototoro_settings::{ReaderBackground, ReaderMode};

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum NavigationEvent {
    None,
    NextChapter,
    PreviousChapter,
}

#[derive(Debug, Clone)]
pub struct ReaderState {
    pub manga_id: i64,
    pub manga_title: String,
    pub chapter_id: i64,
    pub chapter_title: String,
    pub pages: Vec<MangaPage>,
    pub current_page: usize,
    pub scroll_offset: f32,
    pub pending_scroll_to_page: Option<usize>,
    pub zoom: f32,
    pub pan_x: f32,
    pub pan_y: f32,
    pub mode: ReaderMode,
    pub background: ReaderBackground,
    pub chrome_visible: bool,
    pub options_open: bool,
    pub chapter_picker_open: bool,
    pub auto_next_chapter: bool,
}

impl ReaderState {
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        manga_id: i64,
        manga_title: String,
        chapter_id: i64,
        chapter_title: String,
        pages: Vec<MangaPage>,
        initial_page: usize,
        mode: ReaderMode,
        background: ReaderBackground,
        auto_next_chapter: bool,
    ) -> Self {
        let clamped = if pages.is_empty() {
            0
        } else {
            initial_page.min(pages.len() - 1)
        };
        Self {
            manga_id,
            manga_title,
            chapter_id,
            chapter_title,
            pages,
            current_page: clamped,
            scroll_offset: 0.0,
            pending_scroll_to_page: if clamped > 0 { Some(clamped) } else { None },
            zoom: 1.0,
            pan_x: 0.0,
            pan_y: 0.0,
            mode,
            background,
            chrome_visible: false,
            options_open: false,
            chapter_picker_open: false,
            auto_next_chapter,
        }
    }

    pub fn page_count(&self) -> usize {
        self.pages.len()
    }

    pub fn progress_percent(&self) -> f32 {
        if self.pages.is_empty() {
            return 0.0;
        }
        ((self.current_page + 1) as f32 / self.pages.len() as f32).clamp(0.0, 1.0)
    }

    pub fn is_completed(&self) -> bool {
        if self.pages.is_empty() {
            return false;
        }
        let max_visible = self
            .visible_spread()
            .into_iter()
            .max()
            .unwrap_or(self.current_page);
        let pct = (max_visible + 1) as f32 / self.pages.len() as f32;
        max_visible + 1 >= self.pages.len() || pct >= 0.92
    }

    /// Returns the page index(es) visible in the current spread.
    /// In double-page mode, page 0 (cover) is shown alone; subsequent pages pair up.
    pub fn visible_spread(&self) -> Vec<usize> {
        if self.pages.is_empty() {
            return Vec::new();
        }
        if !self.mode.is_double_page() {
            return vec![self.current_page];
        }
        if self.current_page == 0 {
            return vec![0];
        }
        let first = if self.current_page % 2 == 1 {
            self.current_page
        } else {
            self.current_page - 1
        };
        let second = first + 1;
        if second < self.pages.len() {
            if self.mode.is_rtl() {
                vec![second, first]
            } else {
                vec![first, second]
            }
        } else {
            vec![first]
        }
    }

    pub fn step_forward(&mut self) -> NavigationEvent {
        if self.pages.is_empty() {
            return NavigationEvent::None;
        }
        let step = if self.mode.is_double_page() && self.current_page > 0 {
            2
        } else {
            1
        };
        let next = self.current_page.saturating_add(step);
        if next < self.pages.len() {
            self.current_page = next;
            if self.mode.is_vertical() {
                self.pending_scroll_to_page = Some(next);
            }
            self.reset_pan();
            NavigationEvent::None
        } else if self.auto_next_chapter {
            NavigationEvent::NextChapter
        } else {
            self.current_page = self.pages.len() - 1;
            NavigationEvent::None
        }
    }

    pub fn step_backward(&mut self) -> NavigationEvent {
        if self.pages.is_empty() {
            return NavigationEvent::None;
        }
        if self.current_page == 0 {
            return NavigationEvent::PreviousChapter;
        }
        let step = if self.mode.is_double_page() && self.current_page > 1 {
            2
        } else {
            1
        };
        self.current_page = self.current_page.saturating_sub(step);
        if self.mode.is_vertical() {
            self.pending_scroll_to_page = Some(self.current_page);
        }
        self.reset_pan();
        NavigationEvent::None
    }

    pub fn jump_to(&mut self, index: usize) {
        if !self.pages.is_empty() {
            let target = index.min(self.pages.len() - 1);
            self.current_page = target;
            if self.mode.is_vertical() {
                self.pending_scroll_to_page = Some(target);
            }
            self.reset_pan();
        }
    }

    pub fn set_visible_page(&mut self, index: usize) {
        if !self.pages.is_empty() {
            self.current_page = index.min(self.pages.len() - 1);
        }
    }

    pub fn set_zoom(&mut self, zoom: f32) {
        self.zoom = zoom.clamp(1.0, 4.0);
        if self.zoom <= 1.01 {
            self.pan_x = 0.0;
            self.pan_y = 0.0;
        }
    }

    pub fn reset_pan(&mut self) {
        self.pan_x = 0.0;
        self.pan_y = 0.0;
    }

    pub fn toggle_chrome(&mut self) {
        self.chrome_visible = !self.chrome_visible;
        if !self.chrome_visible {
            self.options_open = false;
            self.chapter_picker_open = false;
        }
    }

    /// Ordered prefetch window prioritizing current page, then ahead, then behind.
    pub fn prefetch_window(&self, radius: usize) -> Vec<usize> {
        if self.pages.is_empty() {
            return Vec::new();
        }
        let mut out = Vec::with_capacity(radius * 2 + 1);
        out.push(self.current_page);
        for d in 1..=radius {
            if self.current_page + d < self.pages.len() {
                out.push(self.current_page + d);
            }
            if self.current_page >= d {
                out.push(self.current_page - d);
            }
        }
        out
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn pages(n: usize) -> Vec<MangaPage> {
        (0..n)
            .map(|i| MangaPage {
                index: i,
                url: format!("https://img/{i}.jpg"),
                referer: None,
                source: "test".into(),
            })
            .collect()
    }

    #[test]
    fn double_page_rtl_spreads_and_stepping() {
        let mut r = ReaderState::new(
            1,
            "Vagabond".into(),
            2,
            "Ch 1".into(),
            pages(5),
            0,
            ReaderMode::DoublePageRtl,
            ReaderBackground::Black,
            true,
        );
        assert_eq!(r.visible_spread(), vec![0]);
        assert_eq!(r.step_forward(), NavigationEvent::None);
        assert_eq!(r.current_page, 1);
        assert_eq!(r.visible_spread(), vec![2, 1]);
        assert_eq!(r.step_forward(), NavigationEvent::None);
        assert_eq!(r.visible_spread(), vec![4, 3]);
        assert!(r.is_completed());
        assert_eq!(r.step_forward(), NavigationEvent::NextChapter);
        assert_eq!(r.step_backward(), NavigationEvent::None);
        assert_eq!(r.current_page, 1);
    }

    #[test]
    fn prefetch_window_prioritizes_ahead() {
        let r = ReaderState::new(
            1,
            "T".into(),
            2,
            "Ch 1".into(),
            pages(10),
            3,
            ReaderMode::Webtoon,
            ReaderBackground::Black,
            false,
        );
        assert_eq!(r.prefetch_window(2), vec![3, 4, 2, 5, 1]);
    }

    #[test]
    fn progress_and_zoom_clamp() {
        let mut r = ReaderState::new(
            1,
            "T".into(),
            2,
            "Ch 1".into(),
            pages(4),
            1,
            ReaderMode::LeftToRight,
            ReaderBackground::White,
            false,
        );
        assert!((r.progress_percent() - 0.5).abs() < 1e-4);
        r.set_zoom(9.0);
        assert_eq!(r.zoom, 4.0);
        r.set_zoom(0.2);
        assert_eq!(r.zoom, 1.0);
    }
}
