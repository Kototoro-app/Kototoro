//! Genuine MangaDex public REST API v5 manga source with ratings, tags,
//! pagination, and external/unavailable chapter filtering.

use crate::MangaSource;
use anyhow::{Context, Result};
use async_trait::async_trait;
use chrono::DateTime;
use kototoro_manga::{
    stable_id, Chapter, ContentRating, ContentType, Manga, MangaPage, MangaState, SortOrder, Tag,
};
use kototoro_network::HttpClient;
use serde::Deserialize;
use std::collections::HashMap;
use url::Url;

pub const SOURCE_ID: &str = "mangadex";
const API_BASE: &str = "https://api.mangadex.org";
const UPLOADS_BASE: &str = "https://uploads.mangadex.org";

pub struct MangaDexSource {
    http: HttpClient,
}

impl MangaDexSource {
    pub fn new(http: HttpClient) -> Self {
        Self { http }
    }

    async fn fetch_ratings(&self, ids: &[String]) -> HashMap<String, f32> {
        if ids.is_empty() {
            return HashMap::new();
        }
        let Ok(mut url) = Url::parse(&format!("{API_BASE}/statistics/manga")) else {
            return HashMap::new();
        };
        {
            let mut qp = url.query_pairs_mut();
            for id in ids {
                qp.append_pair("manga[]", id);
            }
        }
        let Ok(resp) = self.http.get_json::<StatsResponse>(url.as_str()).await else {
            return HashMap::new();
        };
        resp.statistics
            .into_iter()
            .filter_map(|(id, stat)| {
                let score = stat.rating.bayesian.or(stat.rating.average)?;
                Some((id, (score / 10.0).clamp(0.0, 1.0)))
            })
            .collect()
    }
}

#[async_trait]
impl MangaSource for MangaDexSource {
    fn id(&self) -> &str {
        SOURCE_ID
    }

    fn name(&self) -> &str {
        "MangaDex"
    }

    fn lang(&self) -> &str {
        "multi"
    }

    async fn browse(
        &self,
        page: usize,
        sort: SortOrder,
        hide_nsfw: bool,
        tags: &[String],
    ) -> Result<Vec<Manga>> {
        let mut url = Url::parse(&format!("{API_BASE}/manga"))?;
        {
            let mut qp = url.query_pairs_mut();
            qp.append_pair("limit", "24")
                .append_pair("offset", &(page.saturating_mul(24)).to_string())
                .append_pair("includes[]", "cover_art")
                .append_pair("includes[]", "author")
                .append_pair("includes[]", "artist")
                .append_pair("hasAvailableChapters", "true");
            append_ratings(&mut qp, hide_nsfw);
            for t in tags {
                qp.append_pair("includedTags[]", t);
            }
            match sort {
                SortOrder::Popularity => qp.append_pair("order[followedCount]", "desc"),
                SortOrder::LatestUpdate => qp.append_pair("order[latestUploadedChapter]", "desc"),
                SortOrder::Alphabetical => qp.append_pair("order[title]", "asc"),
                SortOrder::Newest => qp.append_pair("order[createdAt]", "desc"),
                SortOrder::Rating => qp.append_pair("order[rating]", "desc"),
            };
        }
        let resp: ListResponse<MangaData> = self.http.get_json(url.as_str()).await?;
        let ids: Vec<String> = resp.data.iter().map(|d| d.id.clone()).collect();
        let ratings = self.fetch_ratings(&ids).await;
        Ok(parse_manga_list(&resp, &ratings))
    }

    async fn search(
        &self,
        query: &str,
        page: usize,
        hide_nsfw: bool,
        tags: &[String],
    ) -> Result<Vec<Manga>> {
        let mut url = Url::parse(&format!("{API_BASE}/manga"))?;
        {
            let mut qp = url.query_pairs_mut();
            qp.append_pair("title", query.trim())
                .append_pair("limit", "24")
                .append_pair("offset", &(page.saturating_mul(24)).to_string())
                .append_pair("includes[]", "cover_art")
                .append_pair("includes[]", "author")
                .append_pair("includes[]", "artist")
                .append_pair("order[relevance]", "desc");
            append_ratings(&mut qp, hide_nsfw);
            for t in tags {
                qp.append_pair("includedTags[]", t);
            }
        }
        let resp: ListResponse<MangaData> = self.http.get_json(url.as_str()).await?;
        let ids: Vec<String> = resp.data.iter().map(|d| d.id.clone()).collect();
        let ratings = self.fetch_ratings(&ids).await;
        Ok(parse_manga_list(&resp, &ratings))
    }

    async fn chapters(&self, manga: &Manga, lang: &str) -> Result<Vec<Chapter>> {
        let uuid = manga
            .source_data
            .as_deref()
            .unwrap_or(&manga.url)
            .trim_start_matches("/title/");

        let mut all = self.fetch_chapter_feed(uuid, lang).await?;
        // Fallback to all languages if preferred language has zero readable chapters.
        if all.is_empty() && !lang.trim().is_empty() && lang != "all" {
            all = self.fetch_chapter_feed(uuid, "all").await?;
        }
        Ok(parse_chapters(manga.id, &all))
    }

    async fn pages(&self, chapter: &Chapter, data_saver: bool) -> Result<Vec<MangaPage>> {
        let uuid = chapter.source_data.as_deref().unwrap_or(&chapter.url);
        let url = format!("{API_BASE}/at-home/server/{uuid}");
        let resp: AtHomeResponse = self
            .http
            .get_json(&url)
            .await
            .context("failed to resolve MangaDex at-home server")?;
        Ok(parse_at_home_pages(&resp, data_saver))
    }

    async fn available_tags(&self) -> Result<Vec<Tag>> {
        let url = format!("{API_BASE}/manga/tag");
        let resp: ListResponse<TagData> = self.http.get_json(&url).await?;
        let mut tags: Vec<Tag> = resp
            .data
            .into_iter()
            .filter(|t| {
                matches!(
                    t.attributes.group.as_deref(),
                    Some("genre") | Some("theme") | Some("format")
                )
            })
            .map(|t| Tag {
                id: stable_id(&format!("{SOURCE_ID}:tag:{}", t.id)),
                key: t.id,
                title: pick_lang(&t.attributes.name),
                source: SOURCE_ID.to_string(),
            })
            .filter(|t| !t.title.is_empty())
            .collect();
        tags.sort_by(|a, b| a.title.cmp(&b.title));
        Ok(tags)
    }
}

impl MangaDexSource {
    async fn fetch_chapter_feed(&self, uuid: &str, lang: &str) -> Result<Vec<ChapterData>> {
        let mut out = Vec::new();
        let mut offset = 0usize;
        let limit = 100usize;
        for _ in 0..5 {
            let mut url = Url::parse(&format!("{API_BASE}/manga/{uuid}/feed"))?;
            {
                let mut qp = url.query_pairs_mut();
                qp.append_pair("limit", &limit.to_string())
                    .append_pair("offset", &offset.to_string())
                    .append_pair("order[chapter]", "asc")
                    .append_pair("includes[]", "scanlation_group")
                    .append_pair("includeExternalUrl", "0");
                if !lang.trim().is_empty() && lang != "all" {
                    qp.append_pair("translatedLanguage[]", lang);
                }
            }
            let resp: ListResponse<ChapterData> = self.http.get_json(url.as_str()).await?;
            let count = resp.data.len();
            out.extend(resp.data);
            if count < limit {
                break;
            }
            offset += limit;
        }
        Ok(out)
    }
}

fn append_ratings(
    qp: &mut url::form_urlencoded::Serializer<'_, url::UrlQuery<'_>>,
    hide_nsfw: bool,
) {
    qp.append_pair("contentRating[]", "safe")
        .append_pair("contentRating[]", "suggestive");
    if !hide_nsfw {
        qp.append_pair("contentRating[]", "erotica")
            .append_pair("contentRating[]", "pornographic");
    }
}

#[derive(Debug, Deserialize)]
struct ListResponse<T> {
    data: Vec<T>,
}

#[derive(Debug, Deserialize)]
struct StatsResponse {
    #[serde(default)]
    statistics: HashMap<String, MangaStat>,
}

#[derive(Debug, Deserialize)]
struct MangaStat {
    #[serde(default)]
    rating: MangaRatingStat,
}

#[derive(Debug, Default, Deserialize)]
struct MangaRatingStat {
    average: Option<f32>,
    bayesian: Option<f32>,
}

#[derive(Debug, Deserialize)]
struct MangaData {
    id: String,
    attributes: MangaAttributes,
    #[serde(default)]
    relationships: Vec<Relationship>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct MangaAttributes {
    title: HashMap<String, String>,
    #[serde(default)]
    alt_titles: Vec<HashMap<String, String>>,
    #[serde(default)]
    description: HashMap<String, String>,
    status: Option<String>,
    content_rating: Option<String>,
    original_language: Option<String>,
    #[serde(default)]
    tags: Vec<TagData>,
}

#[derive(Debug, Deserialize)]
struct TagData {
    id: String,
    attributes: TagAttributes,
}

#[derive(Debug, Deserialize)]
struct TagAttributes {
    name: HashMap<String, String>,
    group: Option<String>,
}

#[derive(Debug, Deserialize)]
struct Relationship {
    #[serde(rename = "type")]
    rel_type: String,
    attributes: Option<RelationshipAttributes>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct RelationshipAttributes {
    file_name: Option<String>,
    name: Option<String>,
}

#[derive(Debug, Deserialize)]
struct ChapterData {
    id: String,
    attributes: ChapterAttributes,
    #[serde(default)]
    relationships: Vec<Relationship>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ChapterAttributes {
    volume: Option<String>,
    chapter: Option<String>,
    title: Option<String>,
    translated_language: Option<String>,
    publish_at: Option<String>,
    external_url: Option<String>,
    #[serde(default)]
    is_unavailable: bool,
    #[serde(default)]
    pages: i32,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct AtHomeResponse {
    base_url: String,
    chapter: AtHomeChapter,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct AtHomeChapter {
    hash: String,
    #[serde(default)]
    data_saver: Vec<String>,
    #[serde(default)]
    data: Vec<String>,
}

fn pick_lang(map: &HashMap<String, String>) -> String {
    map.get("en")
        .or_else(|| map.get("ja-ro"))
        .or_else(|| map.get("ja"))
        .or_else(|| map.values().next())
        .cloned()
        .unwrap_or_default()
}

fn parse_manga_list(resp: &ListResponse<MangaData>, ratings: &HashMap<String, f32>) -> Vec<Manga> {
    resp.data
        .iter()
        .map(|item| {
            let title = pick_lang(&item.attributes.title);
            let alt_titles = item
                .attributes
                .alt_titles
                .iter()
                .map(pick_lang)
                .filter(|s| !s.is_empty() && s != &title)
                .collect();
            let description = {
                let d = pick_lang(&item.attributes.description);
                if d.is_empty() {
                    None
                } else {
                    Some(d)
                }
            };
            let cover_file = item.relationships.iter().find_map(|r| {
                if r.rel_type == "cover_art" {
                    r.attributes.as_ref().and_then(|a| a.file_name.as_deref())
                } else {
                    None
                }
            });
            let cover_url = cover_file
                .map(|f| format!("{UPLOADS_BASE}/covers/{}/{f}.256.jpg", item.id))
                .unwrap_or_default();
            let large_cover_url =
                cover_file.map(|f| format!("{UPLOADS_BASE}/covers/{}/{f}", item.id));
            let mut authors: Vec<String> = Vec::new();
            for r in &item.relationships {
                if r.rel_type == "author" || r.rel_type == "artist" {
                    if let Some(name) = r.attributes.as_ref().and_then(|a| a.name.as_ref()) {
                        if !authors.contains(name) {
                            authors.push(name.clone());
                        }
                    }
                }
            }
            let tags: Vec<Tag> = item
                .attributes
                .tags
                .iter()
                .map(|t| Tag {
                    id: stable_id(&format!("{SOURCE_ID}:tag:{}", t.id)),
                    key: t.id.clone(),
                    title: pick_lang(&t.attributes.name),
                    source: SOURCE_ID.to_string(),
                })
                .collect();
            let content_rating = ContentRating::from_db(item.attributes.content_rating.as_deref());
            let content_type = match item.attributes.original_language.as_deref() {
                Some("ko") => ContentType::Manhwa,
                Some("zh") | Some("zh-hk") => ContentType::Manhua,
                _ => ContentType::Manga,
            };

            Manga {
                id: stable_id(&format!("{SOURCE_ID}:{}", item.id)),
                title,
                alt_titles,
                url: format!("/title/{}", item.id),
                public_url: format!("https://mangadex.org/title/{}", item.id),
                rating: ratings.get(&item.id).copied().unwrap_or(-1.0),
                is_nsfw: content_rating == ContentRating::Adult,
                content_rating,
                cover_url,
                large_cover_url,
                state: MangaState::from_db(item.attributes.status.as_deref()),
                authors,
                description,
                tags,
                source: SOURCE_ID.to_string(),
                content_type,
                source_data: Some(item.id.clone()),
            }
        })
        .collect()
}

fn parse_chapters(manga_id: i64, data: &[ChapterData]) -> Vec<Chapter> {
    data.iter()
        .filter(|ch| {
            ch.attributes.external_url.is_none()
                && !ch.attributes.is_unavailable
                && ch.attributes.pages > 0
        })
        .enumerate()
        .map(|(idx, ch)| {
            let number = ch
                .attributes
                .chapter
                .as_deref()
                .and_then(|s| s.parse::<f32>().ok())
                .unwrap_or(idx as f32 + 1.0);
            let volume = ch
                .attributes
                .volume
                .as_deref()
                .and_then(|s| s.parse::<i32>().ok())
                .unwrap_or(0);
            let title = match (&ch.attributes.chapter, &ch.attributes.title) {
                (Some(num), Some(t)) if !t.trim().is_empty() => format!("Ch. {num} - {}", t.trim()),
                (Some(num), _) => format!("Chapter {num}"),
                (_, Some(t)) if !t.trim().is_empty() => t.trim().to_string(),
                _ => format!("Chapter {}", idx + 1),
            };
            let scanlator = ch.relationships.iter().find_map(|r| {
                if r.rel_type == "scanlation_group" {
                    r.attributes.as_ref().and_then(|a| a.name.clone())
                } else {
                    None
                }
            });
            let upload_date = ch
                .attributes
                .publish_at
                .as_deref()
                .and_then(|s| DateTime::parse_from_rfc3339(s).ok())
                .map(|dt| dt.timestamp_millis())
                .unwrap_or(0);

            Chapter {
                id: stable_id(&format!("{SOURCE_ID}:ch:{}", ch.id)),
                manga_id,
                title,
                number,
                volume,
                url: format!("/chapter/{}", ch.id),
                scanlator,
                upload_date,
                branch: ch.attributes.translated_language.clone(),
                source: SOURCE_ID.to_string(),
                index: idx as i32,
                source_data: Some(ch.id.clone()),
                pages_count: ch.attributes.pages,
            }
        })
        .collect()
}

fn parse_at_home_pages(resp: &AtHomeResponse, data_saver: bool) -> Vec<MangaPage> {
    let (segment, files) = if data_saver && !resp.chapter.data_saver.is_empty() {
        ("data-saver", &resp.chapter.data_saver)
    } else if !resp.chapter.data.is_empty() {
        ("data", &resp.chapter.data)
    } else {
        ("data-saver", &resp.chapter.data_saver)
    };
    let base = resp.base_url.trim_end_matches('/');
    files
        .iter()
        .enumerate()
        .map(|(index, filename)| MangaPage {
            index,
            url: format!("{base}/{segment}/{}/{filename}", resp.chapter.hash),
            referer: Some("https://mangadex.org/".to_string()),
            source: SOURCE_ID.to_string(),
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_ratings_and_filters_external_chapters() {
        let manga_json = r#"{
          "data": [{
            "id": "11111111-2222-3333-4444-555555555555",
            "attributes": {
              "title": {"en": "Vagabond"},
              "altTitles": [{"ja": "バガボンド"}],
              "description": {"en": "Samurai classic."},
              "status": "hiatus",
              "contentRating": "safe",
              "originalLanguage": "ja",
              "tags": [{"id": "t1", "attributes": {"name": {"en": "Historical"}, "group": "genre"}}]
            },
            "relationships": [
              {"type": "cover_art", "attributes": {"fileName": "cover.jpg"}},
              {"type": "author", "attributes": {"name": "Takehiko Inoue"}},
              {"type": "artist", "attributes": {"name": "Takehiko Inoue"}}
            ]
          }]
        }"#;
        let parsed: ListResponse<MangaData> = serde_json::from_str(manga_json).unwrap();
        let mut ratings = HashMap::new();
        ratings.insert("11111111-2222-3333-4444-555555555555".to_string(), 0.92);
        let list = parse_manga_list(&parsed, &ratings);
        assert_eq!(list.len(), 1);
        assert_eq!(list[0].rating_display().as_deref(), Some("9.2"));
        assert_eq!(list[0].authors.len(), 1);

        let ch_json = r#"{
          "data": [
            {
              "id": "ch-good",
              "attributes": {"volume": "1", "chapter": "1", "title": "Shinmen", "translatedLanguage": "en", "pages": 17},
              "relationships": [{"type": "scanlation_group", "attributes": {"name": "TestGroup"}}]
            },
            {
              "id": "ch-ext",
              "attributes": {"volume": "1", "chapter": "2", "externalUrl": "https://external.example", "pages": 0},
              "relationships": []
            }
          ]
        }"#;
        let ch_resp: ListResponse<ChapterData> = serde_json::from_str(ch_json).unwrap();
        let chapters = parse_chapters(list[0].id, &ch_resp.data);
        assert_eq!(chapters.len(), 1);
        assert_eq!(chapters[0].pages_count, 17);
        assert_eq!(chapters[0].title, "Ch. 1 - Shinmen");

        let at_home = AtHomeResponse {
            base_url: "https://uploads.mangadex.org".into(),
            chapter: AtHomeChapter {
                hash: "abc123".into(),
                data_saver: vec!["1.jpg".into()],
                data: vec!["1-full.png".into()],
            },
        };
        assert!(parse_at_home_pages(&at_home, true)[0]
            .url
            .contains("/data-saver/"));
        assert!(parse_at_home_pages(&at_home, false)[0]
            .url
            .contains("/data/"));
    }
}
