import CryptoKit
import Foundation
import ImageIO
import UIKit
import XCTest

final class SourceImageFileTests: XCTestCase {
    func testLongPageTilePlacementScalesSourcePixelsAndClipsSamplingGutter() {
        let layout = SourceImageFile.tileLayout(
            logical: CGRect(x: 0, y: 2048, width: 2000, height: 2048),
            decoded: CGRect(x: 0, y: 2016, width: 2000, height: 2112),
            sourceSize: CGSize(width: 2000, height: 12000),
            displaySize: CGSize(width: 500, height: 3000)
        )
        XCTAssertEqual(layout.frame, CGRect(x: 0, y: 512, width: 500, height: 512))
        XCTAssertEqual(layout.decodedSize, CGSize(width: 500, height: 528))
        XCTAssertEqual(layout.decodedOffset, CGSize(width: 0, height: -8))
    }

    func testDecodeAndRejectTamperedArtifacts() throws {
        let files = FileManager.default
        let directory = files.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try files.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? files.removeItem(at: directory) }
        let png = Data(base64Encoded:
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+ip1sAAAAASUVORK5CYII="
        )!
        let hash = SHA256.hash(data: png).map { String(format: "%02x", $0) }.joined()
        let name = "\(hash).img"
        let file = directory.appendingPathComponent(name)
        try png.write(to: file)
        let decoded = try SourceImageFile.decode(directory: directory, relativePath: name,
                                                sha256: hash, byteSize: Int64(png.count))
        XCTAssertEqual(decoded.size.width, 1)
        XCTAssertEqual(decoded.size.height, 1)
        XCTAssertThrowsError(try SourceImageFile.decode(directory: directory, relativePath: "../\(name)",
                                                       sha256: hash, byteSize: Int64(png.count)))
        XCTAssertThrowsError(try SourceImageFile.decode(directory: directory, relativePath: name,
                                                       sha256: hash, byteSize: Int64(png.count + 1)))
        XCTAssertThrowsError(try SourceImageFile.decode(directory: directory, relativePath: name,
                                                       sha256: hash, byteSize: 64 * 1024 * 1024 + 1))
        let html = Data("<html>error</html>".utf8)
        let htmlHash = SHA256.hash(data: html).map { String(format: "%02x", $0) }.joined()
        try html.write(to: directory.appendingPathComponent("\(htmlHash).img"))
        XCTAssertThrowsError(try SourceImageFile.decode(directory: directory, relativePath: "\(htmlHash).img",
                                                       sha256: htmlHash, byteSize: Int64(html.count)))
        var tampered = png
        tampered[tampered.count - 1] ^= 1
        try tampered.write(to: file)
        XCTAssertThrowsError(try SourceImageFile.decode(directory: directory, relativePath: name,
                                                       sha256: hash, byteSize: Int64(png.count)))
        try files.removeItem(at: file)
        let outside = directory.appendingPathComponent("outside.png")
        try png.write(to: outside)
        try files.createSymbolicLink(at: file, withDestinationURL: outside)
        XCTAssertThrowsError(try SourceImageFile.decode(directory: directory, relativePath: name,
                                                       sha256: hash, byteSize: Int64(png.count)))
    }

    func testDimensionsRegionSplitAndPixelSampling() throws {
        let files = FileManager.default
        let directory = files.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try files.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? files.removeItem(at: directory) }

        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: 240, height: 120), format: format)
        let wideImage = renderer.image { context in
            UIColor.white.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 240, height: 120))
            UIColor.black.setFill()
            context.fill(CGRect(x: 24, y: 12, width: 192, height: 96))
        }
        let png = try XCTUnwrap(wideImage.pngData())
        let hash = SHA256.hash(data: png).map { String(format: "%02x", $0) }.joined()
        let name = "\(hash).img"
        try png.write(to: directory.appendingPathComponent(name))

        let dims = try SourceImageFile.dimensions(directory: directory, relativePath: name,
                                                  sha256: hash, byteSize: Int64(png.count))
        XCTAssertEqual(dims.width, 240)
        XCTAssertEqual(dims.height, 120)

        let region = try SourceImageFile.decodeRegion(
            directory: directory,
            relativePath: name,
            sha256: hash,
            byteSize: Int64(png.count),
            rect: CGRect(x: 20, y: 10, width: 100, height: 60),
            sampleSize: 2
        )
        XCTAssertEqual(Int(region.size.width), 50)
        XCTAssertEqual(Int(region.size.height), 30)

        let leftHalf = SourceImageFile.splitPage(wideImage, segment: 1)
        let rightHalf = SourceImageFile.splitPage(wideImage, segment: 2)
        XCTAssertEqual(Int(leftHalf.size.width), 120)
        XCTAssertEqual(Int(leftHalf.size.height), 120)
        XCTAssertEqual(Int(rightHalf.size.width), 120)
        XCTAssertEqual(Int(rightHalf.size.height), 120)

        let cropped = SourceImageFile.crop(wideImage, rect: CGRect(x: 24, y: 12, width: 192, height: 96))
        XCTAssertEqual(Int(cropped.size.width), 192)
        XCTAssertEqual(Int(cropped.size.height), 96)

        let sampled = try XCTUnwrap(SourceImageFile.samplePixels(wideImage, sampleSize: 2))
        XCTAssertEqual(sampled.width, 120)
        XCTAssertEqual(sampled.height, 60)
        XCTAssertEqual(sampled.pixels.first, -1)
        let centerPixel = sampled.pixels[30 * sampled.width + 60]
        XCTAssertEqual(UInt32(bitPattern: centerPixel) & 0x00FFFFFF, 0)
    }

    private static let webp = "UklGRjwAAABXRUJQVlA4IDAAAACwAgCdASoQABgAPxFysFAsJqSisAgBgCIJQAAPZAAA/uQBfnqI//87fJ352zhIAAA="
    private static let avif = """
    AAAAIGZ0eXBhdmlmAAAAAGF2aWZtaWYxbWlhZk1BMUIAAADrbWV0YQAAAAAAAAAhaGRscgAAAAAAAAAAcGljdAAAAAAAAAAAAAAAAAAAAAAO\
    cGl0bQAAAAAAAQAAAB5pbG9jAAAAAEQAAAEAAQAAAAEAAAETAAAAJgAAAChpaW5mAAAAAAABAAAAGmluZmUCAAAAAAEAAGF2MDFDb2xvcgAA\
    AABqaXBycAAAAEtpcGNvAAAAFGlzcGUAAAAAAAAAEAAAABgAAAAQcGl4aQAAAAADCAgIAAAADGF2MUOBAAwAAAAAE2NvbHJuY2x4AAEADQAG\
    gAAAABdpcG1hAAAAAAAAAAEAAQQBAoMEAAAALm1kYXQSAAoJGA0+7RAQ0GhAMhccR4eF3dNNNMLAAACqVTT+gqiEXcTo0g==
    """

    private func page(width: Int, height: Int, space: CGColorSpace, alpha: CGImageAlphaInfo) throws -> CGImage {
        let context = try XCTUnwrap(CGContext(data: nil, width: width, height: height, bitsPerComponent: 8,
                                              bytesPerRow: 0, space: space, bitmapInfo: alpha.rawValue))
        for band in stride(from: 0, to: height, by: 40) {
            context.setFillColor(gray: band % 80 == 0 ? 0.2 : 0.9, alpha: 1)
            context.fill(CGRect(x: 0, y: band, width: width, height: 40))
        }
        return try XCTUnwrap(context.makeImage())
    }

    private func encoded(_ image: CGImage, type: String) -> Data? {
        let data = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(data, type as CFString, 1, nil) else { return nil }
        CGImageDestinationAddImage(destination, image, nil)
        return CGImageDestinationFinalize(destination) ? data as Data : nil
    }

    func testFormatsAndLongStripsDecode() throws {
        let strip = try page(width: 400, height: 12_000, space: CGColorSpaceCreateDeviceRGB(), alpha: .noneSkipLast)
        var tried: [String] = []
        for type in ["public.png", "public.jpeg", "com.compuserve.gif", "com.microsoft.bmp", "public.tiff"] {
            guard let data = encoded(strip, type: type) else { continue }
            tried.append(type)
            let size = try SourceImageFile.dimensions(data: data)
            XCTAssertEqual(size.width, 400, type)
            XCTAssertEqual(size.height, 12_000, type)
            XCTAssertEqual(try SourceImageFile.decode(data: data, maxPixelSize: 6_000).size.height, 6_000, type)
        }
        XCTAssertTrue(tried.contains("public.png") && tried.contains("public.jpeg"), "\(tried)")
        let print = try page(width: 300, height: 400, space: CGColorSpaceCreateDeviceCMYK(), alpha: .none)
        let cmyk = try XCTUnwrap(encoded(print, type: "public.jpeg"))
        XCTAssertEqual(try SourceImageFile.decode(data: cmyk).size, CGSize(width: 300, height: 400))
        for file in [Self.webp, Self.avif] {
            let data = try XCTUnwrap(Data(base64Encoded: file))
            XCTAssertEqual(try SourceImageFile.decode(data: data).size, CGSize(width: 16, height: 24))
        }
    }

    func testFailuresSayWhatWentWrong() throws {
        func failure(_ data: Data) -> SourceImageError? {
            do { _ = try SourceImageFile.decode(data: data); return nil } catch { return error as? SourceImageError }
        }
        XCTAssertEqual(failure(Data("<html>error</html>".utf8)), .unsupportedFormat)
        let webp = try XCTUnwrap(Data(base64Encoded: Self.webp))
        XCTAssertEqual(failure(webp.prefix(40)), .damaged)
        XCTAssertNotEqual(SourceImageError.outOfMemory.localizedDescription,
                          SourceImageError.unsupportedFormat.localizedDescription)
    }

    func testMemoryIsJudgedByTheLimitAndByTheAddresses() {
        XCTAssertTrue(SourceImageFile.lacksMemory(for: 64 << 20, available: 32 << 20))
        XCTAssertFalse(SourceImageFile.lacksMemory(for: 32 << 20, available: 512 << 20))
        // Unknown on the simulator.
        XCTAssertFalse(SourceImageFile.lacksMemory(for: 32 << 20, available: 0))
        // More than any address space has.
        XCTAssertTrue(SourceImageFile.lacksMemory(for: 1 << 60, available: 0))
    }

    func testRunningOutOfMemoryFreesSomeThenSettlesForASmallerPicture() async throws {
        var released = 0
        var attempts: [Bool] = []
        let second = try await SourceImageFile.decodeFreeingMemory(release: { released += 1 }) { reduced -> String in
            attempts.append(reduced)
            if attempts.count == 1 { throw SourceImageError.outOfMemory }
            return "page"
        }
        XCTAssertEqual(second, "page")
        XCTAssertEqual(attempts, [false, false])
        XCTAssertEqual(released, 1)

        attempts = []
        let small = try await SourceImageFile.decodeFreeingMemory(release: { released += 1 }) { reduced -> String in
            attempts.append(reduced)
            if !reduced { throw SourceImageError.outOfMemory }
            return "small page"
        }
        XCTAssertEqual(small, "small page")
        XCTAssertEqual(attempts, [false, false, true])
        XCTAssertEqual(released, 2)

        // A damaged file is not tried again.
        attempts = []
        do {
            _ = try await SourceImageFile.decodeFreeingMemory(release: { released += 1 }) { reduced -> String in
                attempts.append(reduced)
                throw SourceImageError.damaged
            }
            XCTFail("a damaged file was decoded")
        } catch { XCTAssertEqual(error as? SourceImageError, .damaged) }
        XCTAssertEqual(attempts, [false])
        XCTAssertEqual(released, 2)
    }
}
