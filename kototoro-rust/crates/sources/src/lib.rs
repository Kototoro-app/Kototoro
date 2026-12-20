//! Manga source abstraction, registry, MangaDex v5 REST client, and Local CBZ/folder source.

use anyhow::Result;
use async_trait::async_trait;
use kototoro_manga::{Chapter, Manga, MangaPage, SortOrder, Tag};
use std::sync::Arc;

pub mod local;
pub mod mangadex;

pub use local::LocalSource;
pub use mangadex::MangaDexSource;

#[async_trait]
pub trait MangaSource: Send + Sync {
    fn id(&self) -> &str;
    fn name(&self) -> &str;
    fn lang(&self) -> &str;
    fn is_local(&self) -> bool {
        false
    }

    async fn browse(
        &self,
        page: usize,
        sort: SortOrder,
        hide_nsfw: bool,
        tags: &[String],
    ) -> Result<Vec<Manga>>;
    async fn search(
        &self,
        query: &str,
        page: usize,
        hide_nsfw: bool,
        tags: &[String],
    ) -> Result<Vec<Manga>>;
    async fn chapters(&self, manga: &Manga, lang: &str) -> Result<Vec<Chapter>>;
    async fn pages(&self, chapter: &Chapter, data_saver: bool) -> Result<Vec<MangaPage>>;
    async fn available_tags(&self) -> Result<Vec<Tag>> {
        Ok(Vec::new())
    }
}

pub struct SourceRegistry {
    sources: Vec<Arc<dyn MangaSource>>,
}

impl SourceRegistry {
    pub fn new(sources: Vec<Arc<dyn MangaSource>>) -> Self {
        Self { sources }
    }

    pub fn list(&self) -> &[Arc<dyn MangaSource>] {
        &self.sources
    }

    pub fn get(&self, id: &str) -> Option<Arc<dyn MangaSource>> {
        self.sources.iter().find(|s| s.id() == id).cloned()
    }
}
