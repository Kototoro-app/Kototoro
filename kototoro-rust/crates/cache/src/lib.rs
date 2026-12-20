//! Bounded LRU memory and disk caches for manga covers and decoded page bytes.

use anyhow::{Context, Result};
use lru::LruCache;
use std::fs;
use std::num::NonZeroUsize;
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::SystemTime;

/// Deterministic hex key for cache filenames (no filesystem-unsafe characters).
pub fn cache_key(input: &str) -> String {
    let mut h1: u64 = 0xcbf2_9ce4_8422_2325;
    let mut h2: u64 = 0x8422_2325_cbf2_9ce4;
    for (i, b) in input.as_bytes().iter().enumerate() {
        h1 ^= *b as u64;
        h1 = h1.wrapping_mul(0x0100_0000_01b3);
        h2 ^= (*b as u64).wrapping_add(i as u64);
        h2 = h2.wrapping_mul(0x0000_0100_0000_01b3);
    }
    format!("{h1:016x}{h2:016x}")
}

/// Thread-safe byte-budgeted in-memory LRU cache.
pub struct MemoryCache {
    max_bytes: usize,
    inner: Mutex<MemoryCacheInner>,
}

struct MemoryCacheInner {
    entries: LruCache<String, Vec<u8>>,
    used_bytes: usize,
}

impl MemoryCache {
    pub fn new(max_bytes: usize) -> Self {
        let cap = NonZeroUsize::new(4096).unwrap();
        Self {
            max_bytes,
            inner: Mutex::new(MemoryCacheInner {
                entries: LruCache::new(cap),
                used_bytes: 0,
            }),
        }
    }

    pub fn get(&self, key: &str) -> Option<Vec<u8>> {
        let mut inner = self.inner.lock().ok()?;
        inner.entries.get(key).cloned()
    }

    pub fn put(&self, key: String, bytes: Vec<u8>) {
        if bytes.len() > self.max_bytes {
            return;
        }
        let Ok(mut inner) = self.inner.lock() else {
            return;
        };
        if let Some(prev) = inner.entries.pop(&key) {
            inner.used_bytes = inner.used_bytes.saturating_sub(prev.len());
        }
        while inner.used_bytes + bytes.len() > self.max_bytes {
            if let Some((_, evicted)) = inner.entries.pop_lru() {
                inner.used_bytes = inner.used_bytes.saturating_sub(evicted.len());
            } else {
                break;
            }
        }
        inner.used_bytes += bytes.len();
        inner.entries.put(key, bytes);
    }

    pub fn used_bytes(&self) -> usize {
        self.inner.lock().map(|i| i.used_bytes).unwrap_or(0)
    }

    pub fn clear(&self) {
        if let Ok(mut inner) = self.inner.lock() {
            inner.entries.clear();
            inner.used_bytes = 0;
        }
    }
}

/// Byte-budgeted disk cache storing raw encoded image bytes by hashed key.
pub struct DiskCache {
    root: PathBuf,
    max_bytes: u64,
}

impl DiskCache {
    pub fn new(root: PathBuf, max_bytes: u64) -> Result<Self> {
        fs::create_dir_all(&root)
            .with_context(|| format!("failed to create cache dir {}", root.display()))?;
        Ok(Self { root, max_bytes })
    }

    pub fn path_for(&self, url: &str) -> PathBuf {
        self.root.join(cache_key(url))
    }

    pub fn get(&self, url: &str) -> Option<Vec<u8>> {
        let path = self.path_for(url);
        fs::read(&path).ok()
    }

    pub fn put(&self, url: &str, bytes: &[u8]) -> Result<()> {
        let path = self.path_for(url);
        let tmp = path.with_extension("tmp");
        fs::write(&tmp, bytes)?;
        fs::rename(&tmp, &path)?;
        self.evict_if_needed()?;
        Ok(())
    }

    pub fn total_bytes(&self) -> u64 {
        dir_size(&self.root)
    }

    pub fn clear(&self) -> Result<()> {
        if self.root.exists() {
            for entry in fs::read_dir(&self.root)? {
                let entry = entry?;
                if entry.path().is_file() {
                    let _ = fs::remove_file(entry.path());
                }
            }
        }
        Ok(())
    }

    pub fn evict_if_needed(&self) -> Result<()> {
        let mut files: Vec<(PathBuf, u64, SystemTime)> = Vec::new();
        let mut total = 0u64;
        for entry in fs::read_dir(&self.root)? {
            let entry = entry?;
            let path = entry.path();
            if !path.is_file() {
                continue;
            }
            let meta = entry.metadata()?;
            let len = meta.len();
            let modified = meta.modified().unwrap_or(SystemTime::UNIX_EPOCH);
            total = total.saturating_add(len);
            files.push((path, len, modified));
        }
        if total <= self.max_bytes {
            return Ok(());
        }
        files.sort_by_key(|(_, _, t)| *t);
        for (path, len, _) in files {
            if total <= self.max_bytes {
                break;
            }
            if fs::remove_file(&path).is_ok() {
                total = total.saturating_sub(len);
            }
        }
        Ok(())
    }
}

pub fn dir_size(path: &Path) -> u64 {
    let mut total = 0u64;
    let Ok(entries) = fs::read_dir(path) else {
        return 0;
    };
    for entry in entries.flatten() {
        let p = entry.path();
        if p.is_file() {
            total = total.saturating_add(entry.metadata().map(|m| m.len()).unwrap_or(0));
        } else if p.is_dir() {
            total = total.saturating_add(dir_size(&p));
        }
    }
    total
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn memory_cache_evicts_lru_within_budget() {
        let cache = MemoryCache::new(10);
        cache.put("a".into(), vec![1; 4]);
        cache.put("b".into(), vec![2; 4]);
        assert!(cache.get("a").is_some()); // touch "a" so "b" is LRU
        cache.put("c".into(), vec![3; 4]); // should evict "b"
        assert!(cache.get("a").is_some());
        assert!(cache.get("b").is_none());
        assert!(cache.get("c").is_some());
        assert_eq!(cache.used_bytes(), 8);
    }

    #[test]
    fn disk_cache_roundtrip_and_clear() {
        let dir = tempfile::tempdir().unwrap();
        let cache = DiskCache::new(dir.path().to_path_buf(), 1024).unwrap();
        cache.put("https://example.com/1.png", b"hello").unwrap();
        assert_eq!(cache.get("https://example.com/1.png").unwrap(), b"hello");
        assert_eq!(cache.total_bytes(), 5);
        cache.clear().unwrap();
        assert!(cache.get("https://example.com/1.png").is_none());
        assert_eq!(cache.total_bytes(), 0);
    }
}
