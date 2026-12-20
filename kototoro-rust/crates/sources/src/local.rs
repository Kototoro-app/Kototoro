//! Local CBZ/ZIP and folder manga source with ComicInfo.xml, cover extraction, and natural page sorting.

use crate::MangaSource;
use anyhow::Result;
use async_trait::async_trait;
use kototoro_manga::{
    is_junk_archive_entry, is_supported_image_ext, natural_cmp, stable_id, Chapter, ContentRating,
    ContentType, Manga, MangaPage, MangaState, SortOrder,
};
use kototoro_parser::parse_comic_info_xml;
use std::fs::{self, File};
use std::io::Read;
use std::path::{Path, PathBuf};
use zip::ZipArchive;

pub const SOURCE_ID: &str = "local";

pub struct LocalSource {
    root: PathBuf,
}

impl LocalSource {
    pub fn new(root: PathBuf) -> Self {
        Self { root }
    }

    pub fn scan_dir(&self, query: &str) -> Vec<Manga> {
        let Ok(entries) = fs::read_dir(&self.root) else {
            return Vec::new();
        };
        let q = query.trim().to_ascii_lowercase();
        let mut results = Vec::new();
        for entry in entries.flatten() {
            let path = entry.path();
            let Some(name) = path.file_stem().and_then(|s| s.to_str()) else {
                continue;
            };
            let is_cbz = is_archive(&path);
            if !(path.is_dir() || is_cbz) {
                continue;
            }
            if !q.is_empty() && !name.to_ascii_lowercase().contains(&q) {
                continue;
            }
            let mut title = name.to_string();
            let mut authors = Vec::new();
            let mut description = None;
            let cover_url = if is_cbz {
                if let Some(info) = read_comic_info_from_zip(&path) {
                    if let Some(series) = info.series.or(info.title) {
                        title = series;
                    }
                    if let Some(writer) = info.writer {
                        authors.push(writer);
                    }
                    description = info.summary;
                }
                list_zip_image_entries(&path)
                    .ok()
                    .and_then(|v| v.into_iter().next())
                    .map(|first| format!("zip://{}#{first}", path.display()))
                    .unwrap_or_default()
            } else {
                first_image_in_tree(&path)
                    .map(|p| format!("file://{}", p.display()))
                    .unwrap_or_default()
            };
            let path_str = path.to_string_lossy().to_string();
            results.push(Manga {
                id: stable_id(&format!("{SOURCE_ID}:{path_str}")),
                title,
                alt_titles: Vec::new(),
                url: path_str.clone(),
                public_url: format!("file://{path_str}"),
                rating: -1.0,
                is_nsfw: false,
                content_rating: ContentRating::Safe,
                cover_url,
                large_cover_url: None,
                state: MangaState::Unknown,
                authors,
                description,
                tags: Vec::new(),
                source: SOURCE_ID.to_string(),
                content_type: ContentType::Manga,
                source_data: Some(path_str),
            });
        }
        results.sort_by(|a, b| natural_cmp(&a.title, &b.title));
        results
    }
}

fn is_archive(path: &Path) -> bool {
    path.is_file()
        && path
            .extension()
            .and_then(|e| e.to_str())
            .map(|e| matches!(e.to_ascii_lowercase().as_str(), "cbz" | "zip"))
            .unwrap_or(false)
}

fn first_image_in_tree(dir: &Path) -> Option<PathBuf> {
    let mut entries: Vec<PathBuf> = fs::read_dir(dir)
        .ok()?
        .flatten()
        .map(|e| e.path())
        .collect();
    entries.sort_by(|a, b| natural_cmp(&a.to_string_lossy(), &b.to_string_lossy()));
    for p in entries {
        if p.is_file() && is_supported_image_ext(&p.to_string_lossy()) {
            return Some(p);
        }
        if p.is_dir() {
            if let Some(found) = first_image_in_tree(&p) {
                return Some(found);
            }
        }
    }
    None
}

#[async_trait]
impl MangaSource for LocalSource {
    fn id(&self) -> &str {
        SOURCE_ID
    }

    fn name(&self) -> &str {
        "Local Storage"
    }

    fn lang(&self) -> &str {
        "local"
    }

    fn is_local(&self) -> bool {
        true
    }

    async fn browse(
        &self,
        _page: usize,
        _sort: SortOrder,
        _hide_nsfw: bool,
        _tags: &[String],
    ) -> Result<Vec<Manga>> {
        Ok(self.scan_dir(""))
    }

    async fn search(
        &self,
        query: &str,
        _page: usize,
        _hide_nsfw: bool,
        _tags: &[String],
    ) -> Result<Vec<Manga>> {
        Ok(self.scan_dir(query))
    }

    async fn chapters(&self, manga: &Manga, _lang: &str) -> Result<Vec<Chapter>> {
        let path = Path::new(manga.source_data.as_deref().unwrap_or(&manga.url));
        if path.is_file() {
            let pages_count = list_zip_image_entries(path)
                .map(|v| v.len() as i32)
                .unwrap_or(0);
            return Ok(vec![Chapter {
                id: stable_id(&format!("{SOURCE_ID}:ch:{}", path.display())),
                manga_id: manga.id,
                title: manga.title.clone(),
                number: 1.0,
                volume: 0,
                url: path.to_string_lossy().to_string(),
                scanlator: Some("Local".into()),
                upload_date: 0,
                branch: None,
                source: SOURCE_ID.to_string(),
                index: 0,
                source_data: Some(path.to_string_lossy().to_string()),
                pages_count,
            }]);
        }

        let mut chapters = Vec::new();
        if let Ok(entries) = fs::read_dir(path) {
            let mut items: Vec<PathBuf> = entries.flatten().map(|e| e.path()).collect();
            items.sort_by(|a, b| natural_cmp(&a.to_string_lossy(), &b.to_string_lossy()));
            for (idx, item) in items.into_iter().enumerate() {
                if !(item.is_dir() || is_archive(&item)) {
                    continue;
                }
                let name = item
                    .file_stem()
                    .and_then(|s| s.to_str())
                    .unwrap_or("Chapter")
                    .to_string();
                let pages_count = if item.is_file() {
                    list_zip_image_entries(&item)
                        .map(|v| v.len() as i32)
                        .unwrap_or(0)
                } else {
                    fs::read_dir(&item)
                        .map(|rd| {
                            rd.flatten()
                                .filter(|e| {
                                    e.path().is_file()
                                        && is_supported_image_ext(&e.path().to_string_lossy())
                                })
                                .count() as i32
                        })
                        .unwrap_or(0)
                };
                let item_str = item.to_string_lossy().to_string();
                chapters.push(Chapter {
                    id: stable_id(&format!("{SOURCE_ID}:ch:{item_str}")),
                    manga_id: manga.id,
                    title: name,
                    number: (idx + 1) as f32,
                    volume: 0,
                    url: item_str.clone(),
                    scanlator: Some("Local".into()),
                    upload_date: 0,
                    branch: None,
                    source: SOURCE_ID.to_string(),
                    index: idx as i32,
                    source_data: Some(item_str),
                    pages_count,
                });
            }
        }
        Ok(chapters)
    }

    async fn pages(&self, chapter: &Chapter, _data_saver: bool) -> Result<Vec<MangaPage>> {
        let path = Path::new(chapter.source_data.as_deref().unwrap_or(&chapter.url));
        if path.is_file() {
            let entries = list_zip_image_entries(path)?;
            return Ok(entries
                .into_iter()
                .enumerate()
                .map(|(index, entry)| MangaPage {
                    index,
                    url: format!("zip://{}#{}", path.display(), entry),
                    referer: None,
                    source: SOURCE_ID.to_string(),
                })
                .collect());
        }

        let mut images = Vec::new();
        if let Ok(entries) = fs::read_dir(path) {
            for entry in entries.flatten() {
                let p = entry.path();
                if p.is_file() {
                    let s = p.to_string_lossy().to_string();
                    if is_supported_image_ext(&s) {
                        images.push(s);
                    }
                }
            }
        }
        images.sort_by(|a, b| natural_cmp(a, b));
        Ok(images
            .into_iter()
            .enumerate()
            .map(|(index, p)| MangaPage {
                index,
                url: format!("file://{p}"),
                referer: None,
                source: SOURCE_ID.to_string(),
            })
            .collect())
    }
}

pub fn list_zip_image_entries(zip_path: &Path) -> Result<Vec<String>> {
    let file = File::open(zip_path)?;
    let mut archive = ZipArchive::new(file)?;
    let mut names = Vec::new();
    for i in 0..archive.len() {
        let entry = archive.by_index(i)?;
        if entry.is_dir() {
            continue;
        }
        let name = entry.name()?.to_string();
        if !is_junk_archive_entry(&name) && is_supported_image_ext(&name) {
            names.push(name);
        }
    }
    names.sort_by(|a, b| natural_cmp(a, b));
    Ok(names)
}

pub fn read_zip_entry_bytes(zip_path: &Path, entry_name: &str) -> Result<Vec<u8>> {
    let file = File::open(zip_path)?;
    let mut archive = ZipArchive::new(file)?;
    let mut entry = archive.by_name(entry_name)?;
    let mut buf = Vec::new();
    entry.read_to_end(&mut buf)?;
    Ok(buf)
}

fn read_comic_info_from_zip(zip_path: &Path) -> Option<kototoro_parser::ComicInfo> {
    let file = File::open(zip_path).ok()?;
    let mut archive = ZipArchive::new(file).ok()?;
    for i in 0..archive.len() {
        let mut entry = archive.by_index(i).ok()?;
        let name = entry.name().ok()?.to_ascii_lowercase();
        if name == "comicinfo.xml" || name.ends_with("/comicinfo.xml") {
            let mut xml = String::new();
            entry.read_to_string(&mut xml).ok()?;
            return parse_comic_info_xml(&xml);
        }
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;
    use zip::write::SimpleFileOptions;

    #[test]
    fn reads_cbz_with_cover_comic_info_and_natural_page_order() {
        let dir = tempfile::tempdir().unwrap();
        let cbz = dir.path().join("akira_01.cbz");
        let file = File::create(&cbz).unwrap();
        let mut zw = zip::ZipWriter::new(file);
        let opts = SimpleFileOptions::default();

        zw.start_file("ComicInfo.xml", opts).unwrap();
        zw.write_all(
            b"<ComicInfo><Series>Akira</Series><Writer>Katsuhiro Otomo</Writer></ComicInfo>",
        )
        .unwrap();
        zw.start_file("page10.jpg", opts).unwrap();
        zw.write_all(b"p10").unwrap();
        zw.start_file("page2.jpg", opts).unwrap();
        zw.write_all(b"p2").unwrap();
        zw.start_file("__MACOSX/._page2.jpg", opts).unwrap();
        zw.write_all(b"junk").unwrap();
        zw.finish().unwrap();

        let src = LocalSource::new(dir.path().to_path_buf());
        let list = src.scan_dir("akira");
        assert_eq!(list.len(), 1);
        assert_eq!(list[0].title, "Akira");
        assert_eq!(list[0].authors, vec!["Katsuhiro Otomo"]);
        assert!(list[0].cover_url.ends_with("#page2.jpg"));

        let entries = list_zip_image_entries(&cbz).unwrap();
        assert_eq!(entries, vec!["page2.jpg", "page10.jpg"]);
        assert_eq!(read_zip_entry_bytes(&cbz, "page2.jpg").unwrap(), b"p2");
    }
}
