# BENCHMARKS.md — Measured Core Engine Performance

## Environment
- **Host:** Linux x86_64 VM (4 vCPU, 15 GiB RAM)
- **Toolchain:** `rustc 1.100.0`, `--release` (`opt-level = "s"`, `lto = "thin"`, `codegen-units = 1`)
- **Command:** `cargo run --release -p kototoro-app --example bench_core`
- **Important note:** These are **host Linux x86_64 baseline numbers**, NOT physical Realme Narzo 50A (ARM64 Helio G85 / Android 13) measurements.

## Measured Results (`bench_core.rs`)
| Workload | Result | Notes |
| :--- | ---: | :--- |
| `natural_cmp` sort (10,000 chapter/page entries) | **10.23 ms** | Pure Rust zero-alloc slice comparison |
| Bundled SQLite insert (1,000 favourites w/ upsert) | **82.50 ms** | `rusqlite 0.44` in-memory WAL |
| Bundled SQLite filtered query (`LIKE` + category + rating sort, 11 hits) | **0.648 ms** | Sub-millisecond library filtering |
| `MemoryCache` LRU (5,000 puts + 3,000 gets, 4 KB payload, 3,000 hits) | **19.79 ms** | `lru 0.18` byte-budgeted mutex cache |
| Image decode + `Triangle` downsample (1600×2400 → 683×1024) | **259.96 ms** | Worst-case 4.4 MB synthetic XOR-noise PNG (real MangaDex JPEG/WebP pages are much smaller) |

## Optimization Conclusion (C/C++ Trigger)
- Sorting, SQLite queries, and LRU caching are **already sub-20 ms** in Rust/bundled SQLite and need no optimization.
- Image decoding/resizing is the **only candidate** where native C/SIMD (`libjpeg-turbo`, `libwebp`, or `fast_image_resize` NEON) could provide measurable value — to be benchmarked directly on the Realme Narzo 50A (Android 13, `arm64-v8a`) with real manga JPEG/WebP samples before adding extra native dependencies.
