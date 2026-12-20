//! SQLite persistence layer aligned with Kototoro's manga-only schema.
//!
//! Preserves column semantics from `core-db` (`manga`, `chapters`, `tags`,
//! `manga_tags`, `favourite_categories`, `favourites`, `history`, `bookmarks`,
//! `manga_prefs`) and adds `chapter_read` and `downloads`.

use anyhow::{Context, Result};
use chrono::Utc;
use kototoro_manga::{
    Bookmark, Chapter, ContentRating, ContentType, DownloadStatus, DownloadTask, FavouriteCategory,
    HistoryEntry, LibrarySort, Manga, MangaPrefs, MangaState, ReadingStats, ReadingStatus, Tag,
};
use rusqlite::{params, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};
use std::path::Path;
use std::sync::Mutex;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BackupSnapshot {
    pub version: u32,
    pub exported_at: i64,
    pub categories: Vec<FavouriteCategory>,
    pub manga: Vec<Manga>,
    pub favourites: Vec<(i64, i64)>,
    pub prefs: Vec<MangaPrefs>,
    pub history: Vec<HistoryEntry>,
    pub bookmarks: Vec<Bookmark>,
    pub read_chapters: Vec<(i64, i64)>,
}

pub struct Database {
    conn: Mutex<Connection>,
}

impl Database {
    pub fn open(path: &Path) -> Result<Self> {
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent)
                .with_context(|| format!("failed to create db dir {}", parent.display()))?;
        }
        let conn = Connection::open(path)
            .with_context(|| format!("failed to open sqlite db {}", path.display()))?;
        let db = Self {
            conn: Mutex::new(conn),
        };
        db.init_schema()?;
        Ok(db)
    }

    pub fn open_in_memory() -> Result<Self> {
        let conn = Connection::open_in_memory()?;
        let db = Self {
            conn: Mutex::new(conn),
        };
        db.init_schema()?;
        Ok(db)
    }

    fn init_schema(&self) -> Result<()> {
        let conn = self.conn.lock().unwrap();
        conn.execute_batch(
            "PRAGMA foreign_keys = ON;
            PRAGMA journal_mode = WAL;

            CREATE TABLE IF NOT EXISTS manga (
                manga_id        INTEGER PRIMARY KEY,
                title           TEXT NOT NULL,
                alt_title       TEXT,
                url             TEXT NOT NULL,
                public_url      TEXT NOT NULL,
                rating          REAL NOT NULL DEFAULT -1.0,
                nsfw            INTEGER NOT NULL DEFAULT 0,
                content_rating  TEXT,
                cover_url       TEXT NOT NULL,
                large_cover_url TEXT,
                state           TEXT,
                author          TEXT,
                source          TEXT NOT NULL,
                description     TEXT,
                content_type    TEXT NOT NULL DEFAULT 'MANGA',
                source_data     TEXT
            );
            CREATE INDEX IF NOT EXISTS index_manga_content_type ON manga(content_type);
            CREATE INDEX IF NOT EXISTS index_manga_source ON manga(source);

            CREATE TABLE IF NOT EXISTS chapters (
                manga_id    INTEGER NOT NULL,
                chapter_id  INTEGER NOT NULL,
                name        TEXT NOT NULL,
                number      REAL NOT NULL DEFAULT 0,
                volume      INTEGER NOT NULL DEFAULT 0,
                url         TEXT NOT NULL,
                scanlator   TEXT,
                upload_date INTEGER NOT NULL DEFAULT 0,
                branch      TEXT,
                source      TEXT NOT NULL,
                idx         INTEGER NOT NULL DEFAULT 0,
                source_data TEXT,
                pages_count INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (manga_id, chapter_id),
                FOREIGN KEY (manga_id) REFERENCES manga(manga_id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS tags (
                tag_id  INTEGER PRIMARY KEY,
                title   TEXT NOT NULL,
                key     TEXT NOT NULL,
                source  TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS manga_tags (
                manga_id INTEGER NOT NULL,
                tag_id   INTEGER NOT NULL,
                PRIMARY KEY (manga_id, tag_id),
                FOREIGN KEY (manga_id) REFERENCES manga(manga_id) ON DELETE CASCADE,
                FOREIGN KEY (tag_id) REFERENCES tags(tag_id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS favourite_categories (
                category_id INTEGER PRIMARY KEY AUTOINCREMENT,
                title       TEXT NOT NULL,
                sort_key    INTEGER NOT NULL DEFAULT 0,
                created_at  INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS favourites (
                manga_id    INTEGER NOT NULL,
                category_id INTEGER NOT NULL,
                sort_key    INTEGER NOT NULL DEFAULT 0,
                pinned      INTEGER NOT NULL DEFAULT 0,
                created_at  INTEGER NOT NULL,
                updated_at  INTEGER NOT NULL,
                deleted_at  INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (manga_id, category_id),
                FOREIGN KEY (manga_id) REFERENCES manga(manga_id) ON DELETE CASCADE,
                FOREIGN KEY (category_id) REFERENCES favourite_categories(category_id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS manga_prefs (
                manga_id             INTEGER PRIMARY KEY,
                reading_status       TEXT NOT NULL DEFAULT 'NONE',
                user_rating          REAL NOT NULL DEFAULT 0.0,
                chapters_reversed    INTEGER NOT NULL DEFAULT 0,
                reader_mode_override TEXT,
                FOREIGN KEY (manga_id) REFERENCES manga(manga_id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS chapter_read (
                manga_id   INTEGER NOT NULL,
                chapter_id INTEGER NOT NULL,
                read_at    INTEGER NOT NULL,
                PRIMARY KEY (manga_id, chapter_id),
                FOREIGN KEY (manga_id) REFERENCES manga(manga_id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS history (
                manga_id            INTEGER PRIMARY KEY,
                created_at          INTEGER NOT NULL,
                updated_at          INTEGER NOT NULL,
                chapter_id          INTEGER NOT NULL,
                furthest_chapter_id INTEGER NOT NULL DEFAULT 0,
                page                INTEGER NOT NULL DEFAULT 0,
                scroll              REAL NOT NULL DEFAULT 0,
                percent             REAL NOT NULL DEFAULT 0,
                chapters            INTEGER NOT NULL DEFAULT 0,
                deleted_at          INTEGER NOT NULL DEFAULT 0,
                FOREIGN KEY (manga_id) REFERENCES manga(manga_id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS bookmarks (
                manga_id    INTEGER NOT NULL,
                chapter_id  INTEGER NOT NULL,
                page        INTEGER NOT NULL,
                scroll      REAL NOT NULL DEFAULT 0,
                image_url   TEXT NOT NULL,
                created_at  INTEGER NOT NULL,
                PRIMARY KEY (manga_id, chapter_id, page),
                FOREIGN KEY (manga_id) REFERENCES manga(manga_id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS downloads (
                id               INTEGER PRIMARY KEY AUTOINCREMENT,
                manga_id         INTEGER NOT NULL,
                chapter_id       INTEGER NOT NULL,
                manga_title      TEXT NOT NULL,
                chapter_title    TEXT NOT NULL,
                source           TEXT NOT NULL,
                status           TEXT NOT NULL DEFAULT 'QUEUED',
                downloaded_pages INTEGER NOT NULL DEFAULT 0,
                total_pages      INTEGER NOT NULL DEFAULT 0,
                error            TEXT,
                updated_at       INTEGER NOT NULL,
                UNIQUE (manga_id, chapter_id)
            );
            ",
        )?;

        // Safe migration for v0.1 databases lacking `chapters.pages_count`.
        let _ = conn.execute(
            "ALTER TABLE chapters ADD COLUMN pages_count INTEGER NOT NULL DEFAULT 0",
            [],
        );

        let now = Utc::now().timestamp_millis();
        conn.execute(
            "INSERT OR IGNORE INTO favourite_categories (category_id, title, sort_key, created_at)
             VALUES (1, 'Read later', 1, ?1)",
            params![now],
        )?;
        Ok(())
    }

    pub fn upsert_manga(&self, manga: &Manga) -> Result<()> {
        let conn = self.conn.lock().unwrap();
        upsert_manga_conn(&conn, manga)
    }

    pub fn get_manga(&self, manga_id: i64) -> Result<Option<Manga>> {
        let conn = self.conn.lock().unwrap();
        conn.query_row(
            "SELECT manga_id, title, alt_title, url, public_url, rating, nsfw, content_rating,
                    cover_url, large_cover_url, state, author, source, description, content_type, source_data
             FROM manga WHERE manga_id = ?1",
            params![manga_id],
            row_to_manga,
        )
        .optional()
        .map_err(Into::into)
    }

    pub fn upsert_chapters(&self, manga_id: i64, chapters: &[Chapter]) -> Result<()> {
        let mut conn = self.conn.lock().unwrap();
        let tx = conn.transaction()?;
        for ch in chapters {
            tx.execute(
                "INSERT INTO chapters (
                    manga_id, chapter_id, name, number, volume, url, scanlator,
                    upload_date, branch, source, idx, source_data, pages_count
                 ) VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13)
                 ON CONFLICT(manga_id, chapter_id) DO UPDATE SET
                    name=excluded.name, number=excluded.number, volume=excluded.volume,
                    url=excluded.url, scanlator=excluded.scanlator, upload_date=excluded.upload_date,
                    branch=excluded.branch, source=excluded.source, idx=excluded.idx,
                    source_data=excluded.source_data, pages_count=excluded.pages_count",
                params![
                    manga_id,
                    ch.id,
                    ch.title,
                    ch.number,
                    ch.volume,
                    ch.url,
                    ch.scanlator,
                    ch.upload_date,
                    ch.branch,
                    ch.source,
                    ch.index,
                    ch.source_data,
                    ch.pages_count,
                ],
            )?;
        }
        tx.commit()?;
        Ok(())
    }

    pub fn get_chapters(&self, manga_id: i64) -> Result<Vec<Chapter>> {
        let conn = self.conn.lock().unwrap();
        let mut stmt = conn.prepare(
            "SELECT chapter_id, manga_id, name, number, volume, url, scanlator,
                    upload_date, branch, source, idx, source_data, pages_count
             FROM chapters WHERE manga_id = ?1 ORDER BY idx ASC, number ASC",
        )?;
        let rows = stmt.query_map(params![manga_id], |r| {
            Ok(Chapter {
                id: r.get(0)?,
                manga_id: r.get(1)?,
                title: r.get(2)?,
                number: r.get(3)?,
                volume: r.get(4)?,
                url: r.get(5)?,
                scanlator: r.get(6)?,
                upload_date: r.get(7)?,
                branch: r.get(8)?,
                source: r.get(9)?,
                index: r.get(10)?,
                source_data: r.get(11)?,
                pages_count: r.get(12)?,
            })
        })?;
        rows.collect::<rusqlite::Result<Vec<_>>>()
            .map_err(Into::into)
    }

    pub fn get_manga_tags(&self, manga_id: i64) -> Result<Vec<Tag>> {
        let conn = self.conn.lock().unwrap();
        let mut stmt = conn.prepare(
            "SELECT t.tag_id, t.key, t.title, t.source
             FROM tags t
             INNER JOIN manga_tags mt ON mt.tag_id = t.tag_id
             WHERE mt.manga_id = ?1 ORDER BY t.title ASC",
        )?;
        let rows = stmt.query_map(params![manga_id], |r| {
            Ok(Tag {
                id: r.get(0)?,
                key: r.get(1)?,
                title: r.get(2)?,
                source: r.get(3)?,
            })
        })?;
        rows.collect::<rusqlite::Result<Vec<_>>>()
            .map_err(Into::into)
    }

    pub fn get_prefs(&self, manga_id: i64) -> Result<MangaPrefs> {
        let conn = self.conn.lock().unwrap();
        let prefs = conn
            .query_row(
                "SELECT manga_id, reading_status, user_rating, chapters_reversed, reader_mode_override
                 FROM manga_prefs WHERE manga_id = ?1",
                params![manga_id],
                |r| {
                    let st: String = r.get(1)?;
                    Ok(MangaPrefs {
                        manga_id: r.get(0)?,
                        reading_status: ReadingStatus::from_db(Some(&st)),
                        user_rating: r.get(2)?,
                        chapters_reversed: r.get::<_, i32>(3)? != 0,
                        reader_mode_override: r.get(4)?,
                    })
                },
            )
            .optional()?;
        Ok(prefs.unwrap_or(MangaPrefs {
            manga_id,
            ..Default::default()
        }))
    }

    pub fn set_prefs(&self, manga: &Manga, prefs: &MangaPrefs) -> Result<()> {
        let conn = self.conn.lock().unwrap();
        upsert_manga_conn(&conn, manga)?;
        conn.execute(
            "INSERT INTO manga_prefs (manga_id, reading_status, user_rating, chapters_reversed, reader_mode_override)
             VALUES (?1, ?2, ?3, ?4, ?5)
             ON CONFLICT(manga_id) DO UPDATE SET
                reading_status = excluded.reading_status,
                user_rating = excluded.user_rating,
                chapters_reversed = excluded.chapters_reversed,
                reader_mode_override = excluded.reader_mode_override",
            params![
                manga.id,
                prefs.reading_status.as_str(),
                prefs.user_rating,
                prefs.chapters_reversed as i32,
                prefs.reader_mode_override,
            ],
        )?;
        Ok(())
    }

    pub fn all_reading_statuses(&self) -> Result<HashMap<i64, ReadingStatus>> {
        let conn = self.conn.lock().unwrap();
        let mut stmt = conn.prepare("SELECT manga_id, reading_status FROM manga_prefs")?;
        let rows = stmt.query_map([], |r| {
            let id: i64 = r.get(0)?;
            let st: String = r.get(1)?;
            Ok((id, ReadingStatus::from_db(Some(&st))))
        })?;
        let mut map = HashMap::new();
        for row in rows.flatten() {
            map.insert(row.0, row.1);
        }
        Ok(map)
    }

    pub fn mark_chapter_read(&self, manga_id: i64, chapter_id: i64, read: bool) -> Result<()> {
        let conn = self.conn.lock().unwrap();
        if read {
            let now = Utc::now().timestamp_millis();
            conn.execute(
                "INSERT OR REPLACE INTO chapter_read (manga_id, chapter_id, read_at) VALUES (?1, ?2, ?3)",
                params![manga_id, chapter_id, now],
            )?;
        } else {
            conn.execute(
                "DELETE FROM chapter_read WHERE manga_id = ?1 AND chapter_id = ?2",
                params![manga_id, chapter_id],
            )?;
        }
        Ok(())
    }

    pub fn get_read_chapters(&self, manga_id: i64) -> Result<HashSet<i64>> {
        let conn = self.conn.lock().unwrap();
        let mut stmt = conn.prepare("SELECT chapter_id FROM chapter_read WHERE manga_id = ?1")?;
        let rows = stmt.query_map(params![manga_id], |r| r.get::<_, i64>(0))?;
        let mut set = HashSet::new();
        for r in rows.flatten() {
            set.insert(r);
        }
        Ok(set)
    }

    pub fn create_category(&self, title: &str) -> Result<i64> {
        let clean = title.trim();
        if clean.is_empty() {
            anyhow::bail!("category title cannot be empty");
        }
        let conn = self.conn.lock().unwrap();
        let max_sort: i32 = conn
            .query_row(
                "SELECT COALESCE(MAX(sort_key), 0) FROM favourite_categories",
                [],
                |r| r.get(0),
            )
            .unwrap_or(0);
        let now = Utc::now().timestamp_millis();
        conn.execute(
            "INSERT INTO favourite_categories (title, sort_key, created_at) VALUES (?1, ?2, ?3)",
            params![clean, max_sort + 1, now],
        )?;
        Ok(conn.last_insert_rowid())
    }

    pub fn rename_category(&self, category_id: i64, title: &str) -> Result<()> {
        let conn = self.conn.lock().unwrap();
        conn.execute(
            "UPDATE favourite_categories SET title = ?1 WHERE category_id = ?2",
            params![title.trim(), category_id],
        )?;
        Ok(())
    }

    pub fn delete_category(&self, category_id: i64) -> Result<()> {
        let conn = self.conn.lock().unwrap();
        conn.execute(
            "DELETE FROM favourite_categories WHERE category_id = ?1",
            params![category_id],
        )?;
        Ok(())
    }

    pub fn add_favourite(&self, manga: &Manga, category_id: i64) -> Result<()> {
        let conn = self.conn.lock().unwrap();
        upsert_manga_conn(&conn, manga)?;
        let now = Utc::now().timestamp_millis();
        conn.execute(
            "INSERT INTO favourites (manga_id, category_id, sort_key, pinned, created_at, updated_at, deleted_at)
             VALUES (?1, ?2, 0, 0, ?3, ?3, 0)
             ON CONFLICT(manga_id, category_id) DO UPDATE SET deleted_at = 0, updated_at = ?3",
            params![manga.id, category_id, now],
        )?;
        Ok(())
    }

    pub fn remove_favourite(&self, manga_id: i64, category_id: i64) -> Result<()> {
        let conn = self.conn.lock().unwrap();
        conn.execute(
            "DELETE FROM favourites WHERE manga_id = ?1 AND category_id = ?2",
            params![manga_id, category_id],
        )?;
        Ok(())
    }

    pub fn remove_all_favourites_for(&self, manga_id: i64) -> Result<()> {
        let conn = self.conn.lock().unwrap();
        conn.execute(
            "DELETE FROM favourites WHERE manga_id = ?1",
            params![manga_id],
        )?;
        Ok(())
    }

    pub fn is_favourite(&self, manga_id: i64) -> Result<bool> {
        let conn = self.conn.lock().unwrap();
        let found: Option<i64> = conn
            .query_row(
                "SELECT 1 FROM favourites WHERE manga_id = ?1 AND deleted_at = 0 LIMIT 1",
                params![manga_id],
                |r| r.get(0),
            )
            .optional()?;
        Ok(found.is_some())
    }

    pub fn get_manga_categories(&self, manga_id: i64) -> Result<HashSet<i64>> {
        let conn = self.conn.lock().unwrap();
        let mut stmt = conn
            .prepare("SELECT category_id FROM favourites WHERE manga_id = ?1 AND deleted_at = 0")?;
        let rows = stmt.query_map(params![manga_id], |r| r.get::<_, i64>(0))?;
        let mut set = HashSet::new();
        for r in rows.flatten() {
            set.insert(r);
        }
        Ok(set)
    }

    pub fn list_categories(&self) -> Result<Vec<FavouriteCategory>> {
        let conn = self.conn.lock().unwrap();
        let mut stmt = conn.prepare(
            "SELECT c.category_id, c.title, c.sort_key, c.created_at,
                    (SELECT COUNT(*) FROM favourites f WHERE f.category_id = c.category_id AND f.deleted_at = 0) AS cnt
             FROM favourite_categories c
             ORDER BY c.sort_key ASC, c.category_id ASC",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok(FavouriteCategory {
                id: r.get(0)?,
                title: r.get(1)?,
                sort_key: r.get(2)?,
                created_at: r.get(3)?,
                count: r.get::<_, i64>(4)?.max(0) as usize,
            })
        })?;
        rows.collect::<rusqlite::Result<Vec<_>>>()
            .map_err(Into::into)
    }

    pub fn list_favourites(&self, category_id: Option<i64>, query: &str) -> Result<Vec<Manga>> {
        self.list_favourites_filtered(
            category_id,
            query,
            None,
            false,
            LibrarySort::RecentlyUpdated,
        )
    }

    pub fn list_favourites_filtered(
        &self,
        category_id: Option<i64>,
        query: &str,
        status_filter: Option<ReadingStatus>,
        on_device_only: bool,
        sort: LibrarySort,
    ) -> Result<Vec<Manga>> {
        let conn = self.conn.lock().unwrap();
        let q = format!("%{}%", query.trim().to_ascii_lowercase());
        let order_sql = match sort {
            LibrarySort::RecentlyUpdated => "MAX(f.pinned) DESC, MAX(f.updated_at) DESC",
            LibrarySort::Alphabetical => "LOWER(m.title) ASC",
            LibrarySort::Rating => "m.rating DESC, LOWER(m.title) ASC",
            LibrarySort::RecentlyAdded => "MAX(f.created_at) DESC",
        };
        let cat_clause = if category_id.is_some() {
            "AND f.category_id = ?2"
        } else {
            ""
        };
        let status_clause = if status_filter.is_some() {
            "AND COALESCE(p.reading_status, 'NONE') = ?3"
        } else {
            ""
        };
        let device_clause = if on_device_only {
            "AND (m.source = 'local' OR EXISTS (SELECT 1 FROM downloads d WHERE d.manga_id = m.manga_id AND d.status = 'COMPLETED'))"
        } else {
            ""
        };

        let sql = format!(
            "SELECT m.manga_id, m.title, m.alt_title, m.url, m.public_url, m.rating,
                    m.nsfw, m.content_rating, m.cover_url, m.large_cover_url, m.state, m.author,
                    m.source, m.description, m.content_type, m.source_data
             FROM manga m
             INNER JOIN favourites f ON f.manga_id = m.manga_id
             LEFT JOIN manga_prefs p ON p.manga_id = m.manga_id
             WHERE f.deleted_at = 0 AND LOWER(m.title) LIKE ?1 {cat_clause} {status_clause} {device_clause}
             GROUP BY m.manga_id
             ORDER BY {order_sql}"
        );
        let mut stmt = conn.prepare(&sql)?;
        let items = match (category_id, status_filter) {
            (Some(cid), Some(st)) => stmt
                .query_map(params![q, cid, st.as_str()], row_to_manga)?
                .collect::<rusqlite::Result<Vec<_>>>()?,
            (Some(cid), None) => stmt
                .query_map(params![q, cid], row_to_manga)?
                .collect::<rusqlite::Result<Vec<_>>>()?,
            (None, Some(st)) => {
                // Rebind placeholder index when category is omitted
                let sql2 = sql.replace("?3", "?2");
                let mut stmt2 = conn.prepare(&sql2)?;
                let rows = stmt2
                    .query_map(params![q, st.as_str()], row_to_manga)?
                    .collect::<rusqlite::Result<Vec<_>>>()?;
                rows
            }
            (None, None) => stmt
                .query_map(params![q], row_to_manga)?
                .collect::<rusqlite::Result<Vec<_>>>()?,
        };
        Ok(items)
    }

    pub fn record_history(&self, entry: &HistoryEntry) -> Result<()> {
        let conn = self.conn.lock().unwrap();
        let now = Utc::now().timestamp_millis();
        conn.execute(
            "INSERT INTO history (
                manga_id, created_at, updated_at, chapter_id, furthest_chapter_id,
                page, scroll, percent, chapters, deleted_at
             ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, 0)
             ON CONFLICT(manga_id) DO UPDATE SET
                updated_at = ?3,
                chapter_id = excluded.chapter_id,
                furthest_chapter_id = MAX(history.furthest_chapter_id, excluded.furthest_chapter_id),
                page = excluded.page,
                scroll = excluded.scroll,
                percent = excluded.percent,
                chapters = excluded.chapters,
                deleted_at = 0",
            params![
                entry.manga_id,
                if entry.created_at > 0 {
                    entry.created_at
                } else {
                    now
                },
                now,
                entry.chapter_id,
                entry.furthest_chapter_id,
                entry.page,
                entry.scroll,
                entry.percent,
                entry.chapters_count,
            ],
        )?;
        Ok(())
    }

    pub fn delete_history_item(&self, manga_id: i64) -> Result<()> {
        let conn = self.conn.lock().unwrap();
        conn.execute("DELETE FROM history WHERE manga_id = ?1", params![manga_id])?;
        Ok(())
    }

    pub fn clear_history(&self) -> Result<()> {
        let conn = self.conn.lock().unwrap();
        conn.execute("DELETE FROM history", [])?;
        Ok(())
    }

    pub fn list_history(&self, limit: usize) -> Result<Vec<(Manga, HistoryEntry)>> {
        let conn = self.conn.lock().unwrap();
        let mut stmt = conn.prepare(
            "SELECT m.manga_id, m.title, m.alt_title, m.url, m.public_url, m.rating,
                    m.nsfw, m.content_rating, m.cover_url, m.large_cover_url, m.state, m.author,
                    m.source, m.description, m.content_type, m.source_data,
                    h.chapter_id, h.furthest_chapter_id, h.page, h.scroll, h.percent,
                    h.chapters, h.created_at, h.updated_at
             FROM history h
             INNER JOIN manga m ON m.manga_id = h.manga_id
             WHERE h.deleted_at = 0
             ORDER BY h.updated_at DESC
             LIMIT ?1",
        )?;
        let rows = stmt.query_map(params![limit as i64], |r| {
            let manga = row_to_manga(r)?;
            let history = HistoryEntry {
                manga_id: manga.id,
                chapter_id: r.get(16)?,
                furthest_chapter_id: r.get(17)?,
                page: r.get(18)?,
                scroll: r.get(19)?,
                percent: r.get(20)?,
                chapters_count: r.get(21)?,
                created_at: r.get(22)?,
                updated_at: r.get(23)?,
            };
            Ok((manga, history))
        })?;
        rows.collect::<rusqlite::Result<Vec<_>>>()
            .map_err(Into::into)
    }

    pub fn toggle_bookmark(&self, bm: &Bookmark) -> Result<bool> {
        let conn = self.conn.lock().unwrap();
        let exists: Option<i64> = conn
            .query_row(
                "SELECT 1 FROM bookmarks WHERE manga_id = ?1 AND chapter_id = ?2 AND page = ?3",
                params![bm.manga_id, bm.chapter_id, bm.page],
                |r| r.get(0),
            )
            .optional()?;
        if exists.is_some() {
            conn.execute(
                "DELETE FROM bookmarks WHERE manga_id = ?1 AND chapter_id = ?2 AND page = ?3",
                params![bm.manga_id, bm.chapter_id, bm.page],
            )?;
            Ok(false)
        } else {
            conn.execute(
                "INSERT INTO bookmarks (manga_id, chapter_id, page, scroll, image_url, created_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
                params![
                    bm.manga_id,
                    bm.chapter_id,
                    bm.page,
                    bm.scroll,
                    bm.image_url,
                    bm.created_at
                ],
            )?;
            Ok(true)
        }
    }

    pub fn list_bookmarks(&self) -> Result<Vec<Bookmark>> {
        let conn = self.conn.lock().unwrap();
        let mut stmt = conn.prepare(
            "SELECT manga_id, chapter_id, page, scroll, image_url, created_at
             FROM bookmarks ORDER BY created_at DESC",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok(Bookmark {
                manga_id: r.get(0)?,
                chapter_id: r.get(1)?,
                page: r.get(2)?,
                scroll: r.get(3)?,
                image_url: r.get(4)?,
                created_at: r.get(5)?,
            })
        })?;
        rows.collect::<rusqlite::Result<Vec<_>>>()
            .map_err(Into::into)
    }

    pub fn list_bookmarks_with_manga(&self) -> Result<Vec<(Manga, Bookmark)>> {
        let conn = self.conn.lock().unwrap();
        let mut stmt = conn.prepare(
            "SELECT m.manga_id, m.title, m.alt_title, m.url, m.public_url, m.rating,
                    m.nsfw, m.content_rating, m.cover_url, m.large_cover_url, m.state, m.author,
                    m.source, m.description, m.content_type, m.source_data,
                    b.chapter_id, b.page, b.scroll, b.image_url, b.created_at
             FROM bookmarks b
             INNER JOIN manga m ON m.manga_id = b.manga_id
             ORDER BY b.created_at DESC",
        )?;
        let rows = stmt.query_map([], |r| {
            let manga = row_to_manga(r)?;
            let bm = Bookmark {
                manga_id: manga.id,
                chapter_id: r.get(16)?,
                page: r.get(17)?,
                scroll: r.get(18)?,
                image_url: r.get(19)?,
                created_at: r.get(20)?,
            };
            Ok((manga, bm))
        })?;
        rows.collect::<rusqlite::Result<Vec<_>>>()
            .map_err(Into::into)
    }

    pub fn delete_bookmark(&self, manga_id: i64, chapter_id: i64, page: i32) -> Result<()> {
        let conn = self.conn.lock().unwrap();
        conn.execute(
            "DELETE FROM bookmarks WHERE manga_id = ?1 AND chapter_id = ?2 AND page = ?3",
            params![manga_id, chapter_id, page],
        )?;
        Ok(())
    }

    pub fn enqueue_download(
        &self,
        manga_id: i64,
        chapter_id: i64,
        manga_title: &str,
        chapter_title: &str,
        source: &str,
    ) -> Result<()> {
        let conn = self.conn.lock().unwrap();
        let now = Utc::now().timestamp_millis();
        conn.execute(
            "INSERT INTO downloads (
                manga_id, chapter_id, manga_title, chapter_title, source, status, updated_at
             ) VALUES (?1, ?2, ?3, ?4, ?5, 'QUEUED', ?6)
             ON CONFLICT(manga_id, chapter_id) DO UPDATE SET
                status = CASE WHEN downloads.status = 'COMPLETED' THEN 'COMPLETED' ELSE 'QUEUED' END,
                error = NULL,
                updated_at = ?6",
            params![manga_id, chapter_id, manga_title, chapter_title, source, now],
        )?;
        Ok(())
    }

    pub fn update_download_progress(
        &self,
        manga_id: i64,
        chapter_id: i64,
        status: DownloadStatus,
        downloaded: usize,
        total: usize,
        error: Option<&str>,
    ) -> Result<()> {
        let conn = self.conn.lock().unwrap();
        let now = Utc::now().timestamp_millis();
        conn.execute(
            "UPDATE downloads
             SET status = ?1, downloaded_pages = ?2, total_pages = ?3, error = ?4, updated_at = ?5
             WHERE manga_id = ?6 AND chapter_id = ?7",
            params![
                status.as_str(),
                downloaded as i64,
                total as i64,
                error,
                now,
                manga_id,
                chapter_id,
            ],
        )?;
        Ok(())
    }

    pub fn list_downloads(&self) -> Result<Vec<DownloadTask>> {
        let conn = self.conn.lock().unwrap();
        let mut stmt = conn.prepare(
            "SELECT id, manga_id, chapter_id, manga_title, chapter_title, source,
                    status, downloaded_pages, total_pages, error, updated_at
             FROM downloads ORDER BY updated_at DESC",
        )?;
        let rows = stmt.query_map([], |r| {
            let status_str: String = r.get(6)?;
            Ok(DownloadTask {
                id: r.get(0)?,
                manga_id: r.get(1)?,
                chapter_id: r.get(2)?,
                manga_title: r.get(3)?,
                chapter_title: r.get(4)?,
                source: r.get(5)?,
                status: DownloadStatus::from_db(&status_str),
                downloaded_pages: r.get::<_, i64>(7)?.max(0) as usize,
                total_pages: r.get::<_, i64>(8)?.max(0) as usize,
                error: r.get(9)?,
                updated_at: r.get(10)?,
            })
        })?;
        rows.collect::<rusqlite::Result<Vec<_>>>()
            .map_err(Into::into)
    }

    pub fn delete_download(&self, manga_id: i64, chapter_id: i64) -> Result<()> {
        let conn = self.conn.lock().unwrap();
        conn.execute(
            "DELETE FROM downloads WHERE manga_id = ?1 AND chapter_id = ?2",
            params![manga_id, chapter_id],
        )?;
        Ok(())
    }

    pub fn completed_downloads_for(&self, manga_id: i64) -> Result<HashSet<i64>> {
        let conn = self.conn.lock().unwrap();
        let mut stmt = conn.prepare(
            "SELECT chapter_id FROM downloads WHERE manga_id = ?1 AND status = 'COMPLETED'",
        )?;
        let rows = stmt.query_map(params![manga_id], |r| r.get::<_, i64>(0))?;
        let mut set = HashSet::new();
        for r in rows.flatten() {
            set.insert(r);
        }
        Ok(set)
    }

    pub fn get_stats(&self) -> Result<ReadingStats> {
        let conn = self.conn.lock().unwrap();
        let count = |sql: &str| -> usize {
            conn.query_row(sql, [], |r| r.get::<_, i64>(0))
                .unwrap_or(0)
                .max(0) as usize
        };
        Ok(ReadingStats {
            total_favourites: count(
                "SELECT COUNT(DISTINCT manga_id) FROM favourites WHERE deleted_at = 0",
            ),
            reading_count: count(
                "SELECT COUNT(*) FROM manga_prefs WHERE reading_status = 'READING'",
            ),
            completed_count: count(
                "SELECT COUNT(*) FROM manga_prefs WHERE reading_status = 'COMPLETED'",
            ),
            plan_to_read_count: count(
                "SELECT COUNT(*) FROM manga_prefs WHERE reading_status = 'PLAN_TO_READ'",
            ),
            history_count: count("SELECT COUNT(*) FROM history WHERE deleted_at = 0"),
            chapters_read: count("SELECT COUNT(*) FROM chapter_read"),
            bookmarks_count: count("SELECT COUNT(*) FROM bookmarks"),
            downloads_completed: count("SELECT COUNT(*) FROM downloads WHERE status = 'COMPLETED'"),
        })
    }

    pub fn export_backup_json(&self) -> Result<String> {
        let categories = self.list_categories()?;
        let conn = self.conn.lock().unwrap();

        let manga = conn
            .prepare(
                "SELECT manga_id, title, alt_title, url, public_url, rating, nsfw, content_rating,
                        cover_url, large_cover_url, state, author, source, description, content_type, source_data
                 FROM manga",
            )?
            .query_map([], row_to_manga)?
            .collect::<rusqlite::Result<Vec<_>>>()?;

        let favourites = conn
            .prepare("SELECT manga_id, category_id FROM favourites WHERE deleted_at = 0")?
            .query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?
            .collect::<rusqlite::Result<Vec<_>>>()?;

        let prefs = conn
            .prepare(
                "SELECT manga_id, reading_status, user_rating, chapters_reversed, reader_mode_override FROM manga_prefs",
            )?
            .query_map([], |r| {
                let st: String = r.get(1)?;
                Ok(MangaPrefs {
                    manga_id: r.get(0)?,
                    reading_status: ReadingStatus::from_db(Some(&st)),
                    user_rating: r.get(2)?,
                    chapters_reversed: r.get::<_, i32>(3)? != 0,
                    reader_mode_override: r.get(4)?,
                })
            })?
            .collect::<rusqlite::Result<Vec<_>>>()?;

        let history = conn
            .prepare(
                "SELECT manga_id, chapter_id, furthest_chapter_id, page, scroll, percent, chapters, created_at, updated_at
                 FROM history WHERE deleted_at = 0",
            )?
            .query_map([], |r| {
                Ok(HistoryEntry {
                    manga_id: r.get(0)?,
                    chapter_id: r.get(1)?,
                    furthest_chapter_id: r.get(2)?,
                    page: r.get(3)?,
                    scroll: r.get(4)?,
                    percent: r.get(5)?,
                    chapters_count: r.get(6)?,
                    created_at: r.get(7)?,
                    updated_at: r.get(8)?,
                })
            })?
            .collect::<rusqlite::Result<Vec<_>>>()?;

        let bookmarks = conn
            .prepare(
                "SELECT manga_id, chapter_id, page, scroll, image_url, created_at FROM bookmarks",
            )?
            .query_map([], |r| {
                Ok(Bookmark {
                    manga_id: r.get(0)?,
                    chapter_id: r.get(1)?,
                    page: r.get(2)?,
                    scroll: r.get(3)?,
                    image_url: r.get(4)?,
                    created_at: r.get(5)?,
                })
            })?
            .collect::<rusqlite::Result<Vec<_>>>()?;

        let read_chapters = conn
            .prepare("SELECT manga_id, chapter_id FROM chapter_read")?
            .query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?
            .collect::<rusqlite::Result<Vec<_>>>()?;

        let snapshot = BackupSnapshot {
            version: 1,
            exported_at: Utc::now().timestamp_millis(),
            categories,
            manga,
            favourites,
            prefs,
            history,
            bookmarks,
            read_chapters,
        };
        Ok(serde_json::to_string_pretty(&snapshot)?)
    }

    pub fn import_backup_json(&self, json: &str) -> Result<usize> {
        let snap: BackupSnapshot = serde_json::from_str(json)?;
        let mut conn = self.conn.lock().unwrap();
        let tx = conn.transaction()?;
        for c in &snap.categories {
            tx.execute(
                "INSERT OR IGNORE INTO favourite_categories (category_id, title, sort_key, created_at)
                 VALUES (?1, ?2, ?3, ?4)",
                params![c.id, c.title, c.sort_key, c.created_at],
            )?;
        }
        for m in &snap.manga {
            upsert_manga_conn(&tx, m)?;
        }
        let now = Utc::now().timestamp_millis();
        for (mid, cid) in &snap.favourites {
            tx.execute(
                "INSERT OR IGNORE INTO favourites (manga_id, category_id, sort_key, pinned, created_at, updated_at, deleted_at)
                 VALUES (?1, ?2, 0, 0, ?3, ?3, 0)",
                params![mid, cid, now],
            )?;
        }
        for p in &snap.prefs {
            tx.execute(
                "INSERT OR REPLACE INTO manga_prefs (manga_id, reading_status, user_rating, chapters_reversed, reader_mode_override)
                 VALUES (?1, ?2, ?3, ?4, ?5)",
                params![p.manga_id, p.reading_status.as_str(), p.user_rating, p.chapters_reversed as i32, p.reader_mode_override],
            )?;
        }
        for h in &snap.history {
            tx.execute(
                "INSERT OR REPLACE INTO history (manga_id, created_at, updated_at, chapter_id, furthest_chapter_id, page, scroll, percent, chapters, deleted_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, 0)",
                params![h.manga_id, h.created_at, h.updated_at, h.chapter_id, h.furthest_chapter_id, h.page, h.scroll, h.percent, h.chapters_count],
            )?;
        }
        for b in &snap.bookmarks {
            tx.execute(
                "INSERT OR IGNORE INTO bookmarks (manga_id, chapter_id, page, scroll, image_url, created_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
                params![b.manga_id, b.chapter_id, b.page, b.scroll, b.image_url, b.created_at],
            )?;
        }
        for (mid, chid) in &snap.read_chapters {
            tx.execute(
                "INSERT OR IGNORE INTO chapter_read (manga_id, chapter_id, read_at) VALUES (?1, ?2, ?3)",
                params![mid, chid, now],
            )?;
        }
        tx.commit()?;
        Ok(snap.manga.len())
    }
}

fn upsert_manga_conn(conn: &Connection, manga: &Manga) -> Result<()> {
    let alt = if manga.alt_titles.is_empty() {
        None
    } else {
        Some(manga.alt_titles.join(" | "))
    };
    let authors = if manga.authors.is_empty() {
        None
    } else {
        Some(manga.authors.join(", "))
    };
    conn.execute(
        "INSERT INTO manga (
            manga_id, title, alt_title, url, public_url, rating, nsfw, content_rating,
            cover_url, large_cover_url, state, author, source, description, content_type, source_data
         ) VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14,?15,?16)
         ON CONFLICT(manga_id) DO UPDATE SET
            title=excluded.title, alt_title=excluded.alt_title, url=excluded.url,
            public_url=excluded.public_url,
            rating=CASE WHEN excluded.rating >= 0 THEN excluded.rating ELSE manga.rating END,
            nsfw=excluded.nsfw,
            content_rating=excluded.content_rating,
            cover_url=CASE WHEN excluded.cover_url != '' THEN excluded.cover_url ELSE manga.cover_url END,
            large_cover_url=COALESCE(excluded.large_cover_url, manga.large_cover_url),
            state=excluded.state,
            author=COALESCE(excluded.author, manga.author),
            source=excluded.source,
            description=COALESCE(excluded.description, manga.description),
            content_type=excluded.content_type,
            source_data=COALESCE(excluded.source_data, manga.source_data)",
        params![
            manga.id,
            manga.title,
            alt,
            manga.url,
            manga.public_url,
            manga.rating,
            manga.is_nsfw as i32,
            manga.content_rating.as_str(),
            manga.cover_url,
            manga.large_cover_url,
            manga.state.as_str(),
            authors,
            manga.source,
            manga.description,
            manga.content_type.as_str(),
            manga.source_data,
        ],
    )?;
    for tag in &manga.tags {
        conn.execute(
            "INSERT OR IGNORE INTO tags (tag_id, title, key, source) VALUES (?1, ?2, ?3, ?4)",
            params![tag.id, tag.title, tag.key, tag.source],
        )?;
        conn.execute(
            "INSERT OR IGNORE INTO manga_tags (manga_id, tag_id) VALUES (?1, ?2)",
            params![manga.id, tag.id],
        )?;
    }
    Ok(())
}

fn row_to_manga(r: &rusqlite::Row<'_>) -> rusqlite::Result<Manga> {
    let alt: Option<String> = r.get(2)?;
    let content_rating: Option<String> = r.get(7)?;
    let state: Option<String> = r.get(10)?;
    let authors: Option<String> = r.get(11)?;
    let content_type: Option<String> = r.get(14)?;
    Ok(Manga {
        id: r.get(0)?,
        title: r.get(1)?,
        alt_titles: alt
            .map(|s| s.split(" | ").map(ToString::to_string).collect())
            .unwrap_or_default(),
        url: r.get(3)?,
        public_url: r.get(4)?,
        rating: r.get(5)?,
        is_nsfw: r.get::<_, i32>(6)? != 0,
        content_rating: ContentRating::from_db(content_rating.as_deref()),
        cover_url: r.get(8)?,
        large_cover_url: r.get(9)?,
        state: MangaState::from_db(state.as_deref()),
        authors: authors
            .map(|s| s.split(", ").map(ToString::to_string).collect())
            .unwrap_or_default(),
        source: r.get(12)?,
        description: r.get(13)?,
        content_type: ContentType::from_db(content_type.as_deref()),
        source_data: r.get(15)?,
        tags: Vec::<Tag>::new(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_manga() -> Manga {
        Manga {
            id: 42,
            title: "Vagabond".into(),
            alt_titles: vec!["バガボンド".into()],
            url: "/manga/42".into(),
            public_url: "https://example.org/manga/42".into(),
            rating: 0.95,
            is_nsfw: false,
            content_rating: ContentRating::Safe,
            cover_url: "https://example.org/cover.jpg".into(),
            large_cover_url: None,
            state: MangaState::Paused,
            authors: vec!["Takehiko Inoue".into()],
            description: Some("A samurai epic.".into()),
            tags: vec![Tag {
                id: 1,
                key: "seinen".into(),
                title: "Seinen".into(),
                source: "mangadex".into(),
            }],
            source: "mangadex".into(),
            content_type: ContentType::Manga,
            source_data: None,
        }
    }

    #[test]
    fn favourites_categories_prefs_history_bookmarks_stats_and_backup() {
        let db = Database::open_in_memory().unwrap();
        let manga = sample_manga();
        let cat_id = db.create_category("Action").unwrap();
        db.add_favourite(&manga, cat_id).unwrap();
        assert!(db.is_favourite(42).unwrap());
        assert_eq!(db.get_manga_tags(42).unwrap().len(), 1);

        let prefs = MangaPrefs {
            manga_id: 42,
            reading_status: ReadingStatus::Reading,
            user_rating: 9.0,
            chapters_reversed: true,
            reader_mode_override: None,
        };
        db.set_prefs(&manga, &prefs).unwrap();
        assert_eq!(
            db.get_prefs(42).unwrap().reading_status,
            ReadingStatus::Reading
        );
        assert_eq!(
            db.list_favourites_filtered(
                Some(cat_id),
                "vaga",
                Some(ReadingStatus::Reading),
                false,
                LibrarySort::Rating
            )
            .unwrap()
            .len(),
            1
        );
        assert_eq!(
            db.list_favourites_filtered(
                None,
                "",
                Some(ReadingStatus::Completed),
                false,
                LibrarySort::Alphabetical
            )
            .unwrap()
            .len(),
            0
        );

        let chapters = vec![Chapter {
            id: 100,
            manga_id: 42,
            title: "Chapter 1".into(),
            number: 1.0,
            volume: 1,
            url: "/ch/100".into(),
            scanlator: Some("Group A".into()),
            upload_date: 0,
            branch: None,
            source: "mangadex".into(),
            index: 0,
            source_data: None,
            pages_count: 24,
        }];
        db.upsert_chapters(42, &chapters).unwrap();
        db.mark_chapter_read(42, 100, true).unwrap();
        assert!(db.get_read_chapters(42).unwrap().contains(&100));

        db.record_history(&HistoryEntry {
            manga_id: 42,
            chapter_id: 100,
            furthest_chapter_id: 100,
            page: 7,
            scroll: 0.0,
            percent: 0.35,
            chapters_count: 1,
            created_at: 0,
            updated_at: 0,
        })
        .unwrap();

        let added = db
            .toggle_bookmark(&Bookmark {
                manga_id: 42,
                chapter_id: 100,
                page: 7,
                scroll: 0.0,
                image_url: "https://example.org/p7.jpg".into(),
                created_at: 123,
            })
            .unwrap();
        assert!(added);
        assert_eq!(db.list_bookmarks_with_manga().unwrap().len(), 1);

        let stats = db.get_stats().unwrap();
        assert_eq!(stats.total_favourites, 1);
        assert_eq!(stats.reading_count, 1);
        assert_eq!(stats.chapters_read, 1);
        assert_eq!(stats.bookmarks_count, 1);

        let json = db.export_backup_json().unwrap();
        let db2 = Database::open_in_memory().unwrap();
        let imported = db2.import_backup_json(&json).unwrap();
        assert_eq!(imported, 1);
        assert!(db2.is_favourite(42).unwrap());
        assert_eq!(
            db2.get_prefs(42).unwrap().reading_status,
            ReadingStatus::Reading
        );
        assert!(db2.get_read_chapters(42).unwrap().contains(&100));
    }
}
