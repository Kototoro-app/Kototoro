import CryptoKit
import Foundation
import ImageIO
import os
import UIKit

/// Why a page's file did not become a picture. ImageIO answers nil for all of these, which used to be shown as an
/// unknown format even when the device had only run out of memory.
enum SourceImageError: LocalizedError, Equatable {
    case unsupportedFormat, damaged, outOfMemory

    var errorDescription: String? {
        switch self {
        case .unsupportedFormat: String(localized: "无法解码此图片格式")
        case .damaged: String(localized: "图片文件已损坏或不完整")
        case .outOfMemory: String(localized: "内存不足，暂时无法打开这张图片。请稍后重试，或先关闭翻译。")
        }
    }
}

/// Decode only the immutable host artifact; networking and source interceptors stay in source-host.
enum SourceImageFile {
    struct TileLayout {
        let frame: CGRect
        let decodedSize: CGSize
        let decodedOffset: CGSize
    }

    /// Source-space tiles include a sampling gutter; clip it after scaling to the page's point-space placement.
    static func tileLayout(logical: CGRect, decoded: CGRect, sourceSize: CGSize, displaySize: CGSize) -> TileLayout {
        let scaleX = displaySize.width / max(1, sourceSize.width)
        let scaleY = displaySize.height / max(1, sourceSize.height)
        return TileLayout(
            frame: CGRect(x: logical.minX * scaleX, y: logical.minY * scaleY,
                          width: logical.width * scaleX, height: logical.height * scaleY),
            decodedSize: CGSize(width: decoded.width * scaleX, height: decoded.height * scaleY),
            decodedOffset: CGSize(width: (decoded.minX - logical.minX) * scaleX,
                                  height: (decoded.minY - logical.minY) * scaleY)
        )
    }

    static func decode(directory: URL, relativePath: String, sha256: String, byteSize: Int64,
                       maxPixelSize: Int = 4096) throws -> UIImage {
        try decode(data: validatedData(directory: directory, relativePath: relativePath, sha256: sha256,
                                       byteSize: byteSize), maxPixelSize: maxPixelSize)
    }

    static func createSource(data: Data) throws -> CGImageSource {
        let sourceOptions = [kCGImageSourceShouldCache: false] as CFDictionary
        guard let source = CGImageSourceCreateWithData(data as CFData, sourceOptions) else {
            throw lacksMemory(for: data.count) ? SourceImageError.outOfMemory : .damaged
        }
        return source
    }

    /// Decodes bytes already returned by [validatedData].
    static func decode(data: Data, maxPixelSize: Int = 4096) throws -> UIImage {
        let source = try createSource(data: data)
        return try decode(source: source, maxPixelSize: maxPixelSize)
    }

    /// Decodes a thumbnail directly from an existing [CGImageSource].
    static func decode(source: CGImageSource, maxPixelSize: Int = 4096) throws -> UIImage {
        guard let image = thumbnail(of: source, maxPixelSize: maxPixelSize) else { throw decodingError(of: source) }
        return UIImage(cgImage: image)
    }

    private static func thumbnail(of source: CGImageSource, maxPixelSize: Int) -> CGImage? {
        CGImageSourceCreateThumbnailAtIndex(source, 0, [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: max(1, maxPixelSize),
        ] as CFDictionary)
    }

    /// Why [source] was not decoded. ImageIO gives no reason, so memory is checked first: without it, ImageIO can fail
    /// on a file of any format.
    private static func decodingError(of source: CGImageSource) -> SourceImageError {
        let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any]
        let width = properties?[kCGImagePropertyPixelWidth] as? Int ?? 0
        let height = properties?[kCGImagePropertyPixelHeight] as? Int ?? 0
        let (pixels, overflow) = width.multipliedReportingOverflow(by: height)
        // The whole page and its scaled copy, four bytes a pixel.
        let bytes = overflow || pixels <= 0 || pixels > Int.max / 8 ? 32 << 20 : pixels * 8
        if lacksMemory(for: bytes) { return .outOfMemory }
        guard let type = CGImageSourceGetType(source),
              (CGImageSourceCopyTypeIdentifiers() as? [String])?.contains(type as String) == true
        else { return .unsupportedFormat }
        // A file that opens small is readable: only its size was too much.
        if CGImageSourceGetStatusAtIndex(source, 0) == .statusComplete, thumbnail(of: source, maxPixelSize: 64) != nil {
            return .outOfMemory
        }
        return .damaged
    }

    /// Whether [bytes] more cannot be had: the app is that close to its memory limit, or has no free run of addresses
    /// that long. The second is what makes an allocation fail on iOS; past the first, the system ends the app.
    static func lacksMemory(for bytes: Int, available: Int = os_proc_available_memory()) -> Bool {
        // Zero stands for unknown (the simulator).
        if available > 0, available < bytes { return true }
        guard let block = mmap(nil, max(1, bytes), PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANON, -1, 0),
              block != MAP_FAILED else { return true }
        munmap(block, max(1, bytes))
        return false
    }

    /// Runs [decode]. When memory runs out it has [release] free some and tries once more, then once with a smaller
    /// picture ([decode] is passed true): a page less sharp can still be read.
    static func decodeFreeingMemory<T>(release: () async throws -> Void,
                                       _ decode: (_ reduced: Bool) throws -> T) async throws -> T {
        do {
            return try autoreleasepool { try decode(false) }
        } catch SourceImageError.outOfMemory {}
        try await release()
        do {
            return try autoreleasepool { try decode(false) }
        } catch SourceImageError.outOfMemory {}
        return try autoreleasepool { try decode(true) }
    }

    static func dimensions(directory: URL, relativePath: String, sha256: String,
                           byteSize: Int64) throws -> (width: Int, height: Int) {
        try dimensions(data: validatedData(directory: directory, relativePath: relativePath, sha256: sha256,
                                           byteSize: byteSize))
    }

    /// Reads the size of bytes already returned by [validatedData].
    static func dimensions(data: Data) throws -> (width: Int, height: Int) {
        let source = try createSource(data: data)
        return try dimensions(source: source)
    }

    /// Reads dimensions directly from an existing [CGImageSource].
    static func dimensions(source: CGImageSource) throws -> (width: Int, height: Int) {
        if let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
           let width = properties[kCGImagePropertyPixelWidth] as? Int,
           let height = properties[kCGImagePropertyPixelHeight] as? Int,
           width > 0, height > 0 {
            let orientation = (properties[kCGImagePropertyOrientation] as? Int) ?? 1
            return (5...8).contains(orientation) ? (height, width) : (width, height)
        }
        let sourceOptions = [kCGImageSourceShouldCache: false] as CFDictionary
        guard let image = CGImageSourceCreateImageAtIndex(source, 0, sourceOptions),
              image.width > 0, image.height > 0 else {
            throw decodingError(of: source)
        }
        return (image.width, image.height)
    }

    static func decodeRegion(directory: URL, relativePath: String, sha256: String, byteSize: Int64,
                             rect: CGRect, sampleSize: Int = 1) throws -> UIImage {
        let data = try validatedData(directory: directory, relativePath: relativePath, sha256: sha256, byteSize: byteSize)
        let source = try createSource(data: data)
        let sourceOptions = [kCGImageSourceShouldCache: false] as CFDictionary
        guard let full = CGImageSourceCreateImageAtIndex(source, 0, sourceOptions) else {
            throw decodingError(of: source)
        }
        let region = rect.integral.intersection(CGRect(x: 0, y: 0, width: full.width, height: full.height))
        guard !region.isEmpty, let cropped = full.cropping(to: region) else {
            throw failure(String(localized: "页面区域越界"))
        }
        let sample = max(1, sampleSize)
        if sample == 1 { return UIImage(cgImage: cropped) }
        let targetWidth = max(1, Int(ceil(Double(cropped.width) / Double(sample))))
        let targetHeight = max(1, Int(ceil(Double(cropped.height) / Double(sample))))
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue
        guard let context = CGContext(data: nil, width: targetWidth, height: targetHeight,
                                      bitsPerComponent: 8, bytesPerRow: targetWidth * 4,
                                      space: colorSpace, bitmapInfo: bitmapInfo) else {
            return UIImage(cgImage: cropped)
        }
        context.interpolationQuality = .high
        context.draw(cropped, in: CGRect(x: 0, y: 0, width: targetWidth, height: targetHeight))
        guard let scaled = context.makeImage() else { return UIImage(cgImage: cropped) }
        return UIImage(cgImage: scaled)
    }

    /// [image] in a bitmap of its own (native 32-bit layout), or [image] itself when that cannot be made.
    static func ownBitmap(_ image: CGImage) -> CGImage {
        let bitmapInfo = CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue
        guard let context = CGContext(data: nil, width: image.width, height: image.height, bitsPerComponent: 8,
                                      bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: bitmapInfo)
        else { return image }
        context.interpolationQuality = .none
        context.draw(image, in: CGRect(x: 0, y: 0, width: image.width, height: image.height))
        return context.makeImage() ?? image
    }

    static func splitPage(_ image: UIImage, segment: Int) -> UIImage {
        guard (segment == 1 || segment == 2), let cgImage = image.cgImage, cgImage.width >= 2 else { return image }
        let halfWidth = cgImage.width / 2
        let x = segment == 1 ? 0 : (cgImage.width - halfWidth)
        guard let half = cgImage.cropping(to: CGRect(x: x, y: 0, width: halfWidth, height: cgImage.height)) else {
            return image
        }
        return UIImage(cgImage: half, scale: image.scale, orientation: image.imageOrientation)
    }

    static func samplePixels(_ image: UIImage, sampleSize: Int) -> (width: Int, height: Int, pixels: [Int32])? {
        guard let cgImage = image.cgImage, cgImage.width > 0, cgImage.height > 0 else { return nil }
        let sample = max(1, sampleSize)
        let width = max(1, cgImage.width / sample)
        let height = max(1, cgImage.height / sample)
        var pixels = [Int32](repeating: 0, count: width * height)
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue
        let drawn = pixels.withUnsafeMutableBytes { buffer -> Bool in
            guard let base = buffer.baseAddress,
                  let context = CGContext(data: base, width: width, height: height,
                                          bitsPerComponent: 8, bytesPerRow: width * 4,
                                          space: colorSpace, bitmapInfo: bitmapInfo) else { return false }
            context.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))
            return true
        }
        return drawn ? (width, height, pixels) : nil
    }

    static func crop(_ image: UIImage, rect: CGRect) -> UIImage {
        guard let cgImage = image.cgImage else { return image }
        let bounds = rect.integral.intersection(CGRect(x: 0, y: 0, width: cgImage.width, height: cgImage.height))
        guard !bounds.isEmpty, let cropped = cgImage.cropping(to: bounds) else { return image }
        return UIImage(cgImage: cropped, scale: image.scale, orientation: image.imageOrientation)
    }

    private static func isHex64(_ string: String) -> Bool {
        guard string.utf8.count == 64 else { return false }
        return string.utf8.allSatisfy { byte in
            (byte >= 0x30 && byte <= 0x39) || // '0'-'9'
            (byte >= 0x61 && byte <= 0x66)    // 'a'-'f'
        }
    }

    private static func hexDigest(data: Data) -> String {
        let digest = SHA256.hash(data: data)
        let hexDigits: [UInt8] = Array("0123456789abcdef".utf8)
        return String(unsafeUninitializedCapacity: 64) { buffer in
            var offset = 0
            for byte in digest {
                buffer[offset] = hexDigits[Int(byte >> 4)]
                buffer[offset + 1] = hexDigits[Int(byte & 0x0F)]
                offset += 2
            }
            return 64
        }
    }

    static func validatedData(directory: URL, relativePath: String, sha256: String, byteSize: Int64) throws -> Data {
        guard sha256.utf8.count == 64, isHex64(sha256),
              (relativePath == "\(sha256).img" || VisibleMangaStorage.validPage(relativePath)),
              byteSize > 0, byteSize <= 64 * 1024 * 1024 else {
            throw failure(String(localized: "图片记录无效"))
        }
        let file = directory.appendingPathComponent(relativePath)
        let attributes = try file.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey, .fileSizeKey])
        guard attributes.isRegularFile == true, attributes.isSymbolicLink != true,
              attributes.fileSize.map(Int64.init) == byteSize else { throw failure(String(localized: "图片文件缺失或长度不符")) }
        let data: Data
        if VisibleMangaStorage.validPage(relativePath) {
            // Files can edit its visible pages concurrently: do not mmap mutable files,
            // and do not read more than the expected bounded size even if one grows.
            let handle = try FileHandle(forReadingFrom: file)
            defer { try? handle.close() }
            data = try handle.read(upToCount: Int(byteSize) + 1) ?? Data()
        } else {
            do {
                data = try Data(contentsOf: file, options: .mappedIfSafe)
            } catch {
                if lacksMemory(for: Int(byteSize)) { throw SourceImageError.outOfMemory }
                throw error
            }
        }
        guard Int64(data.count) == byteSize,
              hexDigest(data: data) == sha256 else {
            throw failure(String(localized: "图片文件校验失败"))
        }
        return data
    }

    private static func failure(_ message: String) -> NSError {
        NSError(domain: "org.skepsun.kototoro.image", code: 1,
                userInfo: [NSLocalizedDescriptionKey: message])
    }
}
