//! Memory-safe image decoding and downsampling tuned for mid-range Android RAM budgets.

use anyhow::{Context, Result};
use image::imageops::FilterType;
use image::ImageReader;
use std::io::Cursor;

#[derive(Debug, Clone)]
pub struct DecodedImage {
    pub width: u32,
    pub height: u32,
    /// Tightly packed RGBA8 pixel data (`width * height * 4` bytes).
    pub rgba: Vec<u8>,
}

/// Inspects encoded image dimensions without allocating the full pixel buffer.
pub fn inspect_dimensions(bytes: &[u8]) -> Result<(u32, u32)> {
    let reader = ImageReader::new(Cursor::new(bytes))
        .with_guessed_format()
        .context("failed to guess image format")?;
    reader
        .into_dimensions()
        .context("failed to read image dimensions")
}

/// Decodes JPEG/PNG/WebP/GIF/BMP bytes into RGBA8, optionally downsampling so
/// the longest edge does not exceed `max_dimension`.
pub fn decode_image_bytes(bytes: &[u8], max_dimension: u32) -> Result<DecodedImage> {
    let img = ImageReader::new(Cursor::new(bytes))
        .with_guessed_format()
        .context("failed to guess image format")?
        .decode()
        .context("failed to decode image bytes")?;

    let (w, h) = (img.width(), img.height());
    let img = if max_dimension > 0 && (w > max_dimension || h > max_dimension) {
        // Use Triangle for fast mobile decoding while preserving manga line sharpness.
        img.resize(max_dimension, max_dimension, FilterType::Triangle)
    } else {
        img
    };

    let rgba = img.to_rgba8();
    let (width, height) = rgba.dimensions();
    Ok(DecodedImage {
        width,
        height,
        rgba: rgba.into_raw(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use image::{ImageFormat, Rgba, RgbaImage};

    fn make_png(w: u32, h: u32) -> Vec<u8> {
        let img = RgbaImage::from_pixel(w, h, Rgba([20, 40, 200, 255]));
        let mut buf = Vec::new();
        img.write_to(&mut Cursor::new(&mut buf), ImageFormat::Png)
            .unwrap();
        buf
    }

    #[test]
    fn inspects_and_downsamples_png() {
        let png = make_png(1200, 600);
        assert_eq!(inspect_dimensions(&png).unwrap(), (1200, 600));
        let decoded = decode_image_bytes(&png, 600).unwrap();
        assert_eq!(decoded.width, 600);
        assert_eq!(decoded.height, 300);
        assert_eq!(decoded.rgba.len(), 600 * 300 * 4);
    }
}
