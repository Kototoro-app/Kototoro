//! Reproducible release-mode benchmark harness for core Kototoro Rust subsystems.
//! Run with: `cargo run --release -p kototoro-app --example bench_core`

use kototoro_cache::MemoryCache;
use kototoro_database::Database;
use kototoro_image_engine::decode_image_bytes;
use kototoro_manga::{
    natural_cmp, ContentRating, ContentType, LibrarySort, Manga, MangaState, ReadingStatus,
};
use std::io::Cursor;
use std::time::Instant;

fn make_sample_manga(i: i64) -> Manga {
    Manga {
        id: i,
        title: format!("Sample Manga Title #{i:04}"),
        alt_titles: Vec::new(),
        url: format!("/manga/{i}"),
        public_url: format!("https://example.org/manga/{i}"),
        rating: ((i % 100) as f32) / 100.0,
        is_nsfw: false,
        content_rating: ContentRating::Safe,
        cover_url: String::new(),
        large_cover_url: None,
        state: MangaState::Ongoing,
        authors: vec!["Author Name".into()],
        description: Some("Benchmark fixture description.".into()),
        tags: Vec::new(),
        source: "mangadex".into(),
        content_type: ContentType::Manga,
        source_data: None,
    }
}

fn main() {
    // 1. Natural alphanumeric page sorting (10,000 filenames)
    let mut names: Vec<String> = (0..10_000)
        .rev()
        .map(|i| format!("ch{}/page_{i}.webp", i % 50))
        .collect();
    let t0 = Instant::now();
    names.sort_by(|a, b| natural_cmp(a, b));
    let sort_ms = t0.elapsed().as_secs_f64() * 1000.0;
    println!("natural_cmp sort (10,000 entries): {sort_ms:.2} ms");

    // 2. SQLite bundled insert + filtered query (1,000 manga rows)
    let db = Database::open_in_memory().expect("db");
    let t1 = Instant::now();
    for i in 1..=1_000 {
        let m = make_sample_manga(i);
        db.add_favourite(&m, 1).expect("fav");
    }
    let insert_ms = t1.elapsed().as_secs_f64() * 1000.0;
    let t2 = Instant::now();
    let found = db
        .list_favourites_filtered(
            Some(1),
            "042",
            None::<ReadingStatus>,
            false,
            LibrarySort::Rating,
        )
        .expect("query");
    let query_ms = t2.elapsed().as_secs_f64() * 1000.0;
    println!(
        "sqlite insert 1,000 favs: {insert_ms:.2} ms | filtered query ({} hits): {query_ms:.3} ms",
        found.len()
    );

    // 3. Bounded LRU MemoryCache throughput (5,000 puts + 5,000 gets)
    let cache = MemoryCache::new(16 * 1024 * 1024);
    let payload = vec![0xABu8; 4096];
    let t3 = Instant::now();
    for i in 0..5_000 {
        cache.put(format!("k{i}"), payload.clone());
    }
    let mut hits = 0usize;
    for i in 2_000..5_000 {
        if cache.get(&format!("k{i}")).is_some() {
            hits += 1;
        }
    }
    let cache_ms = t3.elapsed().as_secs_f64() * 1000.0;
    println!("memory_cache (5k put + 3k get, 4KB payload, {hits} hits): {cache_ms:.2} ms");

    // 4. Image decode + Triangle downsample (1600x2400 -> max 1024px)
    let img = image::RgbaImage::from_fn(1600, 2400, |x, y| {
        image::Rgba([(x % 255) as u8, (y % 255) as u8, ((x ^ y) % 255) as u8, 255])
    });
    let mut png_bytes = Vec::new();
    img.write_to(&mut Cursor::new(&mut png_bytes), image::ImageFormat::Png)
        .expect("encode png");
    let t4 = Instant::now();
    let decoded = decode_image_bytes(&png_bytes, 1024).expect("decode");
    let decode_ms = t4.elapsed().as_secs_f64() * 1000.0;
    println!(
        "image decode+downsample PNG (1600x2400 -> {}x{}): {decode_ms:.2} ms (input {:.1} KB)",
        decoded.width,
        decoded.height,
        png_bytes.len() as f64 / 1024.0
    );
}
