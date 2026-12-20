//! Offline chapter download storage, real cancellation flags, resume-from-disk, and disk usage management.

use anyhow::{Context, Result};
use kototoro_cache::dir_size;
use kototoro_database::Database;
use kototoro_manga::{
    is_supported_image_ext, natural_cmp, DownloadStatus, DownloadTask, MangaPage,
};
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

pub struct DownloadManager {
    root: PathBuf,
    db: Arc<Database>,
    cancels: Mutex<HashMap<(i64, i64), Arc<AtomicBool>>>,
}

impl DownloadManager {
    pub fn new(root: PathBuf, db: Arc<Database>) -> Result<Self> {
        fs::create_dir_all(&root)
            .with_context(|| format!("failed to create downloads dir {}", root.display()))?;
        Ok(Self {
            root,
            db,
            cancels: Mutex::new(HashMap::new()),
        })
    }

    pub fn root(&self) -> &Path {
        &self.root
    }

    pub fn chapter_dir(&self, source: &str, manga_id: i64, chapter_id: i64) -> PathBuf {
        let safe_source: String = source
            .chars()
            .map(|c| {
                if c.is_ascii_alphanumeric() || c == '-' || c == '_' {
                    c
                } else {
                    '_'
                }
            })
            .collect();
        self.root
            .join(safe_source)
            .join(manga_id.to_string())
            .join(chapter_id.to_string())
    }

    /// Registers a fresh cancellation flag for an active download task.
    pub fn register_cancel(&self, manga_id: i64, chapter_id: i64) -> Arc<AtomicBool> {
        let flag = Arc::new(AtomicBool::new(false));
        if let Ok(mut map) = self.cancels.lock() {
            if let Some(prev) = map.insert((manga_id, chapter_id), flag.clone()) {
                prev.store(true, Ordering::SeqCst);
            }
        }
        flag
    }

    pub fn clear_cancel(&self, manga_id: i64, chapter_id: i64) {
        if let Ok(mut map) = self.cancels.lock() {
            map.remove(&(manga_id, chapter_id));
        }
    }

    pub fn cancel_active(&self, manga_id: i64, chapter_id: i64) {
        if let Ok(map) = self.cancels.lock() {
            if let Some(flag) = map.get(&(manga_id, chapter_id)) {
                flag.store(true, Ordering::SeqCst);
            }
        }
    }

    pub fn has_page_on_disk(
        &self,
        source: &str,
        manga_id: i64,
        chapter_id: i64,
        page_index: usize,
    ) -> bool {
        let dir = self.chapter_dir(source, manga_id, chapter_id);
        let stem = format!("{:04}", page_index + 1);
        for ext in ["jpg", "png", "webp", "gif", "bmp"] {
            if dir.join(format!("{stem}.{ext}")).is_file() {
                return true;
            }
        }
        false
    }

    pub fn enqueue(
        &self,
        manga_id: i64,
        chapter_id: i64,
        manga_title: &str,
        chapter_title: &str,
        source: &str,
    ) -> Result<()> {
        self.db
            .enqueue_download(manga_id, chapter_id, manga_title, chapter_title, source)
    }

    pub fn pause(
        &self,
        manga_id: i64,
        chapter_id: i64,
        downloaded: usize,
        total: usize,
    ) -> Result<()> {
        self.cancel_active(manga_id, chapter_id);
        self.db.update_download_progress(
            manga_id,
            chapter_id,
            DownloadStatus::Paused,
            downloaded,
            total,
            None,
        )
    }

    pub fn resume_or_retry(
        &self,
        manga_id: i64,
        chapter_id: i64,
        downloaded: usize,
        total: usize,
    ) -> Result<()> {
        self.db.update_download_progress(
            manga_id,
            chapter_id,
            DownloadStatus::Queued,
            downloaded,
            total,
            None,
        )
    }

    pub fn save_page(
        &self,
        source: &str,
        manga_id: i64,
        chapter_id: i64,
        page_index: usize,
        ext: &str,
        bytes: &[u8],
    ) -> Result<PathBuf> {
        let dir = self.chapter_dir(source, manga_id, chapter_id);
        fs::create_dir_all(&dir)?;
        let safe_ext = match ext.to_ascii_lowercase().as_str() {
            "png" => "png",
            "webp" => "webp",
            "gif" => "gif",
            "bmp" => "bmp",
            _ => "jpg",
        };
        let path = dir.join(format!("{:04}.{safe_ext}", page_index + 1));
        let tmp = path.with_extension("part");
        fs::write(&tmp, bytes)?;
        fs::rename(&tmp, &path)?;
        Ok(path)
    }

    /// Returns offline pages sorted naturally if the chapter has been downloaded.
    pub fn offline_pages(&self, source: &str, manga_id: i64, chapter_id: i64) -> Vec<MangaPage> {
        let dir = self.chapter_dir(source, manga_id, chapter_id);
        let Ok(entries) = fs::read_dir(&dir) else {
            return Vec::new();
        };
        let mut files: Vec<String> = entries
            .flatten()
            .filter_map(|e| {
                let p = e.path();
                if p.is_file() {
                    let s = p.to_string_lossy().to_string();
                    if is_supported_image_ext(&s) {
                        return Some(s);
                    }
                }
                None
            })
            .collect();
        files.sort_by(|a, b| natural_cmp(a, b));
        files
            .into_iter()
            .enumerate()
            .map(|(index, path)| MangaPage {
                index,
                url: format!("file://{path}"),
                referer: None,
                source: source.to_string(),
            })
            .collect()
    }

    pub fn list(&self) -> Result<Vec<DownloadTask>> {
        self.db.list_downloads()
    }

    pub fn delete_chapter(&self, source: &str, manga_id: i64, chapter_id: i64) -> Result<()> {
        self.cancel_active(manga_id, chapter_id);
        let dir = self.chapter_dir(source, manga_id, chapter_id);
        if dir.exists() {
            fs::remove_dir_all(&dir)?;
        }
        self.db.delete_download(manga_id, chapter_id)
    }

    pub fn storage_bytes(&self) -> u64 {
        dir_size(&self.root)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn saves_cancels_resumes_lists_and_deletes_offline_pages() {
        let dir = tempfile::tempdir().unwrap();
        let db = Arc::new(Database::open_in_memory().unwrap());
        let dm = DownloadManager::new(dir.path().to_path_buf(), db).unwrap();

        dm.enqueue(10, 20, "Test Manga", "Ch 1", "mangadex")
            .unwrap();
        let flag = dm.register_cancel(10, 20);
        assert!(!flag.load(Ordering::SeqCst));

        dm.save_page("mangadex", 10, 20, 1, "png", b"page2")
            .unwrap();
        dm.save_page("mangadex", 10, 20, 0, "png", b"page1")
            .unwrap();
        assert!(dm.has_page_on_disk("mangadex", 10, 20, 0));
        assert!(!dm.has_page_on_disk("mangadex", 10, 20, 2));

        let pages = dm.offline_pages("mangadex", 10, 20);
        assert_eq!(pages.len(), 2);
        assert!(pages[0].url.ends_with("0001.png"));
        assert!(pages[1].url.ends_with("0002.png"));
        assert_eq!(dm.storage_bytes(), 10);

        dm.pause(10, 20, 2, 10).unwrap();
        assert!(flag.load(Ordering::SeqCst));
        assert_eq!(dm.list().unwrap()[0].status, DownloadStatus::Paused);
        dm.resume_or_retry(10, 20, 2, 10).unwrap();
        assert_eq!(dm.list().unwrap()[0].status, DownloadStatus::Queued);

        dm.delete_chapter("mangadex", 10, 20).unwrap();
        assert!(dm.offline_pages("mangadex", 10, 20).is_empty());
        assert!(dm.list().unwrap().is_empty());
    }
}
