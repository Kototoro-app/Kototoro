//! Pure manga domain models, sorting utilities, and image extension helpers.
//!
//! Strictly manga/manhwa/manhua/webtoon/comic types only.

use serde::{Deserialize, Serialize};
use std::cmp::Ordering;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum ContentType {
    #[default]
    Manga,
    Manhwa,
    Manhua,
    Webtoon,
    Comics,
    OneShot,
    Doujinshi,
    Other,
}

impl ContentType {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Manga => "MANGA",
            Self::Manhwa => "MANHWA",
            Self::Manhua => "MANHUA",
            Self::Webtoon => "WEBTOON",
            Self::Comics => "COMICS",
            Self::OneShot => "ONE_SHOT",
            Self::Doujinshi => "DOUJINSHI",
            Self::Other => "OTHER",
        }
    }

    pub fn badge(self) -> &'static str {
        match self {
            Self::Manga => "MANGA",
            Self::Manhwa => "MANHWA",
            Self::Manhua => "MANHUA",
            Self::Webtoon => "WEBTOON",
            Self::Comics => "COMICS",
            Self::OneShot => "1-SHOT",
            Self::Doujinshi => "DOUJIN",
            Self::Other => "COMIC",
        }
    }

    pub fn from_db(value: Option<&str>) -> Self {
        match value.unwrap_or("MANGA").to_ascii_uppercase().as_str() {
            "MANHWA" => Self::Manhwa,
            "MANHUA" => Self::Manhua,
            "WEBTOON" => Self::Webtoon,
            "COMICS" => Self::Comics,
            "ONE_SHOT" => Self::OneShot,
            "DOUJINSHI" => Self::Doujinshi,
            "MANGA" | "HENTAI_MANGA" => Self::Manga,
            _ => Self::Other,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum ContentRating {
    #[default]
    Safe,
    Suggestive,
    Adult,
}

impl ContentRating {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Safe => "SAFE",
            Self::Suggestive => "SUGGESTIVE",
            Self::Adult => "ADULT",
        }
    }

    pub fn from_db(value: Option<&str>) -> Self {
        match value.unwrap_or("SAFE").to_ascii_uppercase().as_str() {
            "SUGGESTIVE" => Self::Suggestive,
            "ADULT" | "EROTICA" | "PORNOGRAPHIC" => Self::Adult,
            _ => Self::Safe,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum MangaState {
    Ongoing,
    Finished,
    Abandoned,
    Paused,
    Upcoming,
    #[default]
    Unknown,
}

impl MangaState {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Ongoing => "ONGOING",
            Self::Finished => "FINISHED",
            Self::Abandoned => "ABANDONED",
            Self::Paused => "PAUSED",
            Self::Upcoming => "UPCOMING",
            Self::Unknown => "UNKNOWN",
        }
    }

    pub fn label(self) -> &'static str {
        match self {
            Self::Ongoing => "Ongoing",
            Self::Finished => "Completed",
            Self::Abandoned => "Cancelled",
            Self::Paused => "Hiatus",
            Self::Upcoming => "Upcoming",
            Self::Unknown => "Unknown",
        }
    }

    pub fn from_db(value: Option<&str>) -> Self {
        match value.unwrap_or("").to_ascii_uppercase().as_str() {
            "ONGOING" => Self::Ongoing,
            "FINISHED" | "COMPLETED" => Self::Finished,
            "ABANDONED" | "CANCELLED" => Self::Abandoned,
            "PAUSED" | "HIATUS" => Self::Paused,
            "UPCOMING" => Self::Upcoming,
            _ => Self::Unknown,
        }
    }
}

/// User-assigned reading status matching Kototoro's `MangaPrefsEntity.reading_status`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum ReadingStatus {
    #[default]
    None,
    Reading,
    PlanToRead,
    Completed,
    OnHold,
    Dropped,
}

impl ReadingStatus {
    pub fn all() -> &'static [Self] {
        &[
            Self::Reading,
            Self::PlanToRead,
            Self::Completed,
            Self::OnHold,
            Self::Dropped,
            Self::None,
        ]
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Self::None => "NONE",
            Self::Reading => "READING",
            Self::PlanToRead => "PLAN_TO_READ",
            Self::Completed => "COMPLETED",
            Self::OnHold => "ON_HOLD",
            Self::Dropped => "DROPPED",
        }
    }

    pub fn label(self) -> &'static str {
        match self {
            Self::None => "No status",
            Self::Reading => "Reading",
            Self::PlanToRead => "Read later",
            Self::Completed => "Completed",
            Self::OnHold => "On hold",
            Self::Dropped => "Dropped",
        }
    }

    pub fn from_db(value: Option<&str>) -> Self {
        match value.unwrap_or("NONE").to_ascii_uppercase().as_str() {
            "READING" => Self::Reading,
            "PLAN_TO_READ" | "PLANNED" => Self::PlanToRead,
            "COMPLETED" | "FINISHED" => Self::Completed,
            "ON_HOLD" | "PAUSED" => Self::OnHold,
            "DROPPED" => Self::Dropped,
            _ => Self::None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
pub enum SortOrder {
    #[default]
    Popularity,
    LatestUpdate,
    Alphabetical,
    Newest,
    Rating,
}

impl SortOrder {
    pub fn all() -> &'static [Self] {
        &[
            Self::Popularity,
            Self::LatestUpdate,
            Self::Rating,
            Self::Newest,
            Self::Alphabetical,
        ]
    }

    pub fn label(self) -> &'static str {
        match self {
            Self::Popularity => "Popular",
            Self::LatestUpdate => "Latest",
            Self::Rating => "Rating",
            Self::Newest => "Newest",
            Self::Alphabetical => "A-Z",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
pub enum LibrarySort {
    #[default]
    RecentlyUpdated,
    Alphabetical,
    Rating,
    RecentlyAdded,
}

impl LibrarySort {
    pub fn all() -> &'static [Self] {
        &[
            Self::RecentlyUpdated,
            Self::Alphabetical,
            Self::Rating,
            Self::RecentlyAdded,
        ]
    }

    pub fn label(self) -> &'static str {
        match self {
            Self::RecentlyUpdated => "Recent",
            Self::Alphabetical => "A-Z",
            Self::Rating => "Rating",
            Self::RecentlyAdded => "Added",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub struct Tag {
    pub id: i64,
    pub key: String,
    pub title: String,
    pub source: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Manga {
    pub id: i64,
    pub title: String,
    pub alt_titles: Vec<String>,
    pub url: String,
    pub public_url: String,
    /// Normalized [0.0..=1.0], or -1.0 if unknown.
    pub rating: f32,
    pub is_nsfw: bool,
    pub content_rating: ContentRating,
    pub cover_url: String,
    pub large_cover_url: Option<String>,
    pub state: MangaState,
    pub authors: Vec<String>,
    pub description: Option<String>,
    pub tags: Vec<Tag>,
    pub source: String,
    pub content_type: ContentType,
    pub source_data: Option<String>,
}

impl Manga {
    /// Formatted 0.0-10.0 score string (e.g. "8.6") if rating is available.
    pub fn rating_display(&self) -> Option<String> {
        if self.rating >= 0.0 {
            Some(format!("{:.1}", self.rating * 10.0))
        } else {
            None
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct MangaPrefs {
    pub manga_id: i64,
    pub reading_status: ReadingStatus,
    pub user_rating: f32,
    pub chapters_reversed: bool,
    pub reader_mode_override: Option<String>,
}

impl Default for MangaPrefs {
    fn default() -> Self {
        Self {
            manga_id: 0,
            reading_status: ReadingStatus::None,
            user_rating: 0.0,
            chapters_reversed: false,
            reader_mode_override: None,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Chapter {
    pub id: i64,
    pub manga_id: i64,
    pub title: String,
    pub number: f32,
    pub volume: i32,
    pub url: String,
    pub scanlator: Option<String>,
    pub upload_date: i64,
    pub branch: Option<String>,
    pub source: String,
    pub index: i32,
    pub source_data: Option<String>,
    #[serde(default)]
    pub pages_count: i32,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct MangaDetails {
    pub manga: Manga,
    pub chapters: Vec<Chapter>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct MangaPage {
    pub index: usize,
    pub url: String,
    pub referer: Option<String>,
    pub source: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct FavouriteCategory {
    pub id: i64,
    pub title: String,
    pub sort_key: i32,
    pub created_at: i64,
    #[serde(default)]
    pub count: usize,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct HistoryEntry {
    pub manga_id: i64,
    pub chapter_id: i64,
    pub furthest_chapter_id: i64,
    pub page: i32,
    pub scroll: f32,
    pub percent: f32,
    pub chapters_count: i32,
    pub created_at: i64,
    pub updated_at: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Bookmark {
    pub manga_id: i64,
    pub chapter_id: i64,
    pub page: i32,
    pub scroll: f32,
    pub image_url: String,
    pub created_at: i64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum DownloadStatus {
    #[default]
    Queued,
    Downloading,
    Paused,
    Completed,
    Failed,
}

impl DownloadStatus {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Queued => "QUEUED",
            Self::Downloading => "DOWNLOADING",
            Self::Paused => "PAUSED",
            Self::Completed => "COMPLETED",
            Self::Failed => "FAILED",
        }
    }

    pub fn label(self) -> &'static str {
        match self {
            Self::Queued => "Queued",
            Self::Downloading => "Downloading",
            Self::Paused => "Paused",
            Self::Completed => "Completed",
            Self::Failed => "Failed",
        }
    }

    pub fn from_db(value: &str) -> Self {
        match value {
            "DOWNLOADING" => Self::Downloading,
            "PAUSED" => Self::Paused,
            "COMPLETED" => Self::Completed,
            "FAILED" => Self::Failed,
            _ => Self::Queued,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DownloadTask {
    pub id: i64,
    pub manga_id: i64,
    pub chapter_id: i64,
    pub manga_title: String,
    pub chapter_title: String,
    pub source: String,
    pub status: DownloadStatus,
    pub downloaded_pages: usize,
    pub total_pages: usize,
    pub error: Option<String>,
    pub updated_at: i64,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ReadingStats {
    pub total_favourites: usize,
    pub reading_count: usize,
    pub completed_count: usize,
    pub plan_to_read_count: usize,
    pub history_count: usize,
    pub chapters_read: usize,
    pub bookmarks_count: usize,
    pub downloads_completed: usize,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ExploreQuery {
    pub source_id: String,
    pub query: String,
    pub sort: SortOrder,
    pub included_tags: Vec<String>,
    pub page: usize,
    pub hide_nsfw: bool,
    pub language: String,
}

/// Stable 64-bit FNV-1a ID hash for deterministic manga/chapter/tag IDs across sessions.
pub fn stable_id(input: &str) -> i64 {
    let mut hash: u64 = 0xcbf2_9ce4_8422_2325;
    for byte in input.as_bytes() {
        hash ^= *byte as u64;
        hash = hash.wrapping_mul(0x0100_0000_01b3);
    }
    (hash & 0x7fff_ffff_ffff_ffff) as i64
}

/// Natural alphanumeric comparator ("page2" < "page10"), ported from Kototoro `core-local/LocalFormats.kt`.
pub fn natural_cmp(a: &str, b: &str) -> Ordering {
    let ab = a.as_bytes();
    let bb = b.as_bytes();
    let (mut i, mut j) = (0usize, 0usize);

    while i < ab.len() && j < bb.len() {
        if ab[i].is_ascii_digit() && bb[j].is_ascii_digit() {
            let start_i = i;
            let start_j = j;
            while i < ab.len() && ab[i].is_ascii_digit() {
                i += 1;
            }
            while j < bb.len() && bb[j].is_ascii_digit() {
                j += 1;
            }
            let left = trim_leading_zeros(&ab[start_i..i]);
            let right = trim_leading_zeros(&bb[start_j..j]);
            match left.len().cmp(&right.len()) {
                Ordering::Equal => match left.cmp(right) {
                    Ordering::Equal => continue,
                    other => return other,
                },
                other => return other,
            }
        } else {
            let ca = ab[i].to_ascii_lowercase();
            let cb = bb[j].to_ascii_lowercase();
            match ca.cmp(&cb) {
                Ordering::Equal => {
                    i += 1;
                    j += 1;
                }
                other => return other,
            }
        }
    }
    (ab.len() - i).cmp(&(bb.len() - j))
}

fn trim_leading_zeros(bytes: &[u8]) -> &[u8] {
    let mut idx = 0;
    while idx < bytes.len() && bytes[idx] == b'0' {
        idx += 1;
    }
    &bytes[idx..]
}

pub fn file_extension(path: &str) -> String {
    let file_name = path.rsplit('/').next().unwrap_or(path);
    file_name
        .rsplit_once('.')
        .map(|(_, ext)| ext.to_ascii_lowercase())
        .unwrap_or_default()
}

pub fn is_supported_image_ext(path: &str) -> bool {
    matches!(
        file_extension(path).as_str(),
        "jpg" | "jpeg" | "png" | "webp" | "gif" | "bmp"
    )
}

pub fn is_junk_archive_entry(path: &str) -> bool {
    path.split('/')
        .any(|seg| seg.starts_with('.') || seg == "__MACOSX")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn natural_order_sorts_page_numbers() {
        let mut names = vec![
            "page10.jpg",
            "page2.jpg",
            "page1.jpg",
            "page03.jpg",
            "page20.jpg",
        ];
        names.sort_by(|a, b| natural_cmp(a, b));
        assert_eq!(
            names,
            vec![
                "page1.jpg",
                "page2.jpg",
                "page03.jpg",
                "page10.jpg",
                "page20.jpg"
            ]
        );
    }

    #[test]
    fn content_type_excludes_non_manga_variants() {
        assert_eq!(ContentType::from_db(Some("MANHWA")), ContentType::Manhwa);
        assert_eq!(ContentType::from_db(Some("WEBTOON")), ContentType::Webtoon);
        assert_eq!(ContentType::from_db(Some("VIDEO")), ContentType::Other);
        assert_eq!(ContentType::from_db(Some("NOVEL")), ContentType::Other);
    }

    #[test]
    fn reading_status_roundtrips() {
        assert_eq!(
            ReadingStatus::from_db(Some("READING")),
            ReadingStatus::Reading
        );
        assert_eq!(
            ReadingStatus::from_db(Some("PLAN_TO_READ")),
            ReadingStatus::PlanToRead
        );
        assert_eq!(
            ReadingStatus::from_db(Some("ON_HOLD")),
            ReadingStatus::OnHold
        );
        assert_eq!(
            ReadingStatus::from_db(Some("DROPPED")),
            ReadingStatus::Dropped
        );
        assert_eq!(ReadingStatus::from_db(None), ReadingStatus::None);
    }

    #[test]
    fn stable_id_is_deterministic_and_non_negative() {
        let a = stable_id("mangadex:abc-123");
        let b = stable_id("mangadex:abc-123");
        let c = stable_id("mangadex:xyz-999");
        assert_eq!(a, b);
        assert_ne!(a, c);
        assert!(a >= 0);
    }

    #[test]
    fn image_ext_and_junk_filters() {
        assert!(is_supported_image_ext("ch1/001.webp"));
        assert!(is_supported_image_ext("002.JPG"));
        assert!(!is_supported_image_ext("ComicInfo.xml"));
        assert!(!is_supported_image_ext("movie.mp4"));
        assert!(is_junk_archive_entry("__MACOSX/._001.jpg"));
        assert!(is_junk_archive_entry(".DS_Store"));
        assert!(!is_junk_archive_entry("chapter_1/001.png"));
    }
}
