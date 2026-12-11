import CryptoKit
import Foundation
import XCTest

final class ReaderDownloadStoreTests: XCTestCase {
    private let png = Data(base64Encoded:
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+ip1sAAAAASUVORK5CYII="
    )!

    func testDamagedOfflinePageIsRepairedAndItsReplacementSurvivesReopening() async throws {
        let root = try directory()
        defer { try? FileManager.default.removeItem(at: root) }
        let source = root.appendingPathComponent("source")
        try FileManager.default.createDirectory(at: source, withIntermediateDirectories: true)
        let original = ReaderDownloadStore.ImageRecord(path: String(repeating: "a", count: 64) + ".img",
                                                       hash: String(repeating: "a", count: 64), bytes: 3)
        let expected = ReaderDownloadStore.Manifest(pages: "opaque page context", images: [original])
        let store = ReaderDownloadStore()
        try await store.write(expected, in: root)
        try Data("bad".utf8).write(to: root.appendingPathComponent(original.path))
        let hash = SHA256.hash(data: png).map { String(format: "%02x", $0) }.joined()
        let replacement = ReaderDownloadStore.ImageRecord(path: "\(hash).img", hash: hash, bytes: Int64(png.count))
        try png.write(to: source.appendingPathComponent(replacement.path))
        let repaired = try await store.repairImage(in: root, index: 0, expected: expected,
                                                  replacement: replacement, sourceDirectory: source)
        XCTAssertTrue(repaired)
        let reopened = try await ReaderDownloadStore().read(in: root)
        XCTAssertEqual(reopened?.images, [replacement])
        XCTAssertEqual(reopened?.pages, expected.pages)
        XCTAssertEqual(try SourceImageFile.validatedData(directory: root, relativePath: replacement.path,
                                                        sha256: hash, byteSize: replacement.bytes), png)
    }

    func testRepairRejectsAChangedPageListWithoutOverwritingIt() async throws {
        let root = try directory()
        defer { try? FileManager.default.removeItem(at: root) }
        let record = ReaderDownloadStore.ImageRecord(path: String(repeating: "b", count: 64) + ".img",
                                                     hash: String(repeating: "b", count: 64), bytes: 1)
        let store = ReaderDownloadStore()
        let old = ReaderDownloadStore.Manifest(pages: "old page context", images: [record])
        let current = ReaderDownloadStore.Manifest(pages: "new page context", images: [record])
        try await store.write(current, in: root)
        let repaired = try await store.repairImage(in: root, index: 0, expected: old,
                                                  replacement: record, sourceDirectory: root)
        XCTAssertFalse(repaired)
        let preserved = try await store.read(in: root)
        XCTAssertEqual(preserved?.pages, current.pages)
    }

    func testInvalidManifestIsMarkedAndAValidDownloadClearsTheMarker() async throws {
        let root = try directory()
        defer { try? FileManager.default.removeItem(at: root) }
        try Data("broken JSON".utf8).write(to: root.appendingPathComponent("chapter.json"))
        let store = ReaderDownloadStore()
        do {
            _ = try await store.read(in: root)
            XCTFail("Invalid metadata must fail before the reader falls back to the source")
        } catch { XCTAssertTrue(ReaderDownloadStore.isKnownInvalid(in: root)) }
        try await store.write(.init(pages: "valid archive", images: []), in: root)
        XCTAssertFalse(ReaderDownloadStore.isKnownInvalid(in: root))
    }

    func testCachedManifestDetectsAnEqualLengthAtomicReplacement() async throws {
        let root = try directory()
        defer { try? FileManager.default.removeItem(at: root) }
        let store = ReaderDownloadStore()
        try await store.write(.init(pages: "AAAA", images: []), in: root)
        let first = try await store.read(in: root)
        XCTAssertEqual(first?.pages, "AAAA")
        try JSONEncoder().encode(ReaderDownloadStore.Manifest(pages: "BBBB", images: []))
            .write(to: root.appendingPathComponent("chapter.json"), options: .atomic)
        let replacement = try await store.read(in: root)
        XCTAssertEqual(replacement?.pages, "BBBB")
    }

    func testCompletedMangaCopyPublishesOnlyOrderedImagesAndPreservesUserEdits() async throws {
        let documents = try directory()
        defer { try? FileManager.default.removeItem(at: documents) }
        let source = documents.appendingPathComponent(String(repeating: "a", count: 64))
        try FileManager.default.createDirectory(at: source, withIntermediateDirectories: false)
        let hash = SHA256.hash(data: png).map { String(format: "%02x", $0) }.joined()
        let record = ReaderDownloadStore.ImageRecord(path: "\(hash).img", hash: hash, bytes: Int64(png.count))
        try png.write(to: source.appendingPathComponent(record.path))
        let store = ReaderDownloadStore()
        let manifest = ReaderDownloadStore.Manifest(pages: "private page context", images: [record, record])
        try await store.write(manifest, in: source)
        try Data("private request".utf8).write(to: source.appendingPathComponent("request.json"))

        let downloads = documents.appendingPathComponent("Downloads")
        XCTAssertFalse(FileManager.default.fileExists(atPath: downloads.path))
        try await store.publishMangaCopy(manifest, from: source, documents: documents,
                                         title: "../Story", chapter: "Chapter:1", staging: documents)
        let chapter = try XCTUnwrap(FileManager.default.contentsOfDirectory(
            at: downloads, includingPropertiesForKeys: nil
        ).first)
        XCTAssertEqual(chapter.lastPathComponent, "Story - Chapter 1 [aaaaaaaaaaaaaaaa]")
        let entries = try FileManager.default.contentsOfDirectory(atPath: chapter.path).sorted()
        XCTAssertEqual(entries, ["001.png", "002.png"])
        let first = chapter.appendingPathComponent("001.png")
        XCTAssertEqual(try Data(contentsOf: first), png)

        let edit = Data("user edit".utf8)
        try edit.write(to: first)
        try await store.publishMangaCopy(manifest, from: source, documents: documents,
                                         title: "../Story", chapter: "Chapter:1", staging: documents)
        XCTAssertEqual(try Data(contentsOf: first), edit)
        XCTAssertEqual(try Data(contentsOf: source.appendingPathComponent(record.path)), png)
    }

    func testFailedMangaCopyLeavesNoVisiblePartialOrStagingDirectory() async throws {
        let documents = try directory()
        defer { try? FileManager.default.removeItem(at: documents) }
        let source = documents.appendingPathComponent(String(repeating: "a", count: 64))
        try FileManager.default.createDirectory(at: source, withIntermediateDirectories: false)
        let hash = SHA256.hash(data: png).map { String(format: "%02x", $0) }.joined()
        let first = ReaderDownloadStore.ImageRecord(path: "\(hash).img", hash: hash, bytes: Int64(png.count))
        try png.write(to: source.appendingPathComponent(first.path))
        let missingHash = String(repeating: "b", count: 64)
        let missing = ReaderDownloadStore.ImageRecord(path: "\(missingHash).img", hash: missingHash, bytes: 1)
        let store = ReaderDownloadStore()
        let manifest = ReaderDownloadStore.Manifest(pages: "private page context", images: [first, missing])
        try await store.write(manifest, in: source)

        do {
            try await store.publishMangaCopy(manifest, from: source, documents: documents,
                                             title: "Story", chapter: "1", staging: documents)
            XCTFail("A missing page must fail the Files copy")
        } catch {
            let downloads = documents.appendingPathComponent("Downloads")
            XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: downloads.path), [])
            XCTAssertFalse(try FileManager.default.contentsOfDirectory(atPath: documents.path)
                .contains { $0.hasPrefix("manga-files-") })
            let offline = try await store.read(in: source)
            XCTAssertEqual(offline?.images, [first, missing])
            XCTAssertEqual(try Data(contentsOf: source.appendingPathComponent(first.path)), png)
        }
    }

    private func directory() throws -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }
}
