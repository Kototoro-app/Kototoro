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

    func testVisibleFolderIsTheOnlyStoredPageDataAndOfflineReadsResolveToIt() async throws {
        let sandbox = try directory()
        defer { try? FileManager.default.removeItem(at: sandbox) }
        let downloads = sandbox.appendingPathComponent("Downloads")
        let id = String(repeating: "a", count: 64)
        let source = sandbox.appendingPathComponent(id)
        try FileManager.default.createDirectory(at: source, withIntermediateDirectories: false)
        let hash = SHA256.hash(data: png).map { String(format: "%02x", $0) }.joined()
        let record = ReaderDownloadStore.ImageRecord(path: "\(hash).img", hash: hash, bytes: Int64(png.count))
        let original = source.appendingPathComponent(record.path)
        try png.write(to: original)
        let store = ReaderDownloadStore()
        let manifest = ReaderDownloadStore.Manifest(pages: "private context", images: [record, record])
        try await store.write(manifest, in: source, name: "partial.json")
        try Data("private request".utf8).write(to: source.appendingPathComponent("request.json"))

        try await store.finishVisibleManga(manifest, in: source, title: "../Story", chapter: "Chapter:1", root: downloads)
        let persisted = try await ReaderDownloadStore().read(in: source)
        let complete = try XCTUnwrap(persisted)
        let (folder, filename) = try complete.page(at: 0, in: source, root: downloads)
        XCTAssertEqual(folder.lastPathComponent, "Story - Chapter 1 [\(id)]")
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: folder.path).sorted(), ["001.png", "002.png"])
        XCTAssertFalse(FileManager.default.fileExists(atPath: original.path))
        XCTAssertFalse(FileManager.default.fileExists(atPath: source.appendingPathComponent("partial.json").path))
        XCTAssertEqual(try SourceImageFile.validatedData(directory: folder, relativePath: filename,
                                                        sha256: hash, byteSize: record.bytes), png)
        XCTAssertTrue(FileManager.default.fileExists(atPath: source.appendingPathComponent("request.json").path))

        let first = folder.appendingPathComponent(filename)
        try FileManager.default.removeItem(at: first)
        let missing = try await store.visiblePagesToRestore(in: source, manifest: complete, root: downloads)
        XCTAssertEqual(missing, [0])
        XCTAssertEqual(try complete.page(at: 1, in: source, root: downloads).1, "002.png")
        try png.write(to: original)
        try await store.restoreVisiblePage(at: 0, in: source, expected: complete, sourceDirectory: source,
                                           replacement: record, root: downloads)
        XCTAssertEqual(try Data(contentsOf: first), png)
        let repaired = try await store.visiblePagesToRestore(in: source, manifest: complete, root: downloads)
        XCTAssertEqual(repaired, [])

        let edited = Data(repeating: 0, count: png.count)
        try edited.write(to: first, options: .atomic)
        do {
            _ = try await store.visiblePagesToRestore(in: source, manifest: complete, root: downloads)
            XCTFail("A same-length edit must prevent reuse")
        } catch ReaderDownloadStore.Failure.visibleFolderConflict {}
        do {
            try await store.restoreVisiblePage(at: 0, in: source, expected: complete, sourceDirectory: source,
                                               replacement: record, root: downloads)
            XCTFail("Restoration must never overwrite a reappearing file")
        } catch ReaderDownloadStore.Failure.visibleFolderConflict {}
        XCTAssertEqual(try Data(contentsOf: first), edited)

        try FileManager.default.removeItem(at: folder)
        XCTAssertThrowsError(try complete.page(at: 0, in: source, root: downloads))
        let moved = try await store.visiblePagesToRestore(in: source, manifest: complete, root: downloads)
        XCTAssertNil(moved)
    }

    func testInterruptedPublicationDoesNotRemovePrivatePagesOrExposePartialChapter() async throws {
        let sandbox = try directory()
        defer { try? FileManager.default.removeItem(at: sandbox) }
        let downloads = sandbox.appendingPathComponent("Downloads")
        let source = sandbox.appendingPathComponent(String(repeating: "a", count: 64))
        try FileManager.default.createDirectory(at: source, withIntermediateDirectories: false)
        let hash = SHA256.hash(data: png).map { String(format: "%02x", $0) }.joined()
        let first = ReaderDownloadStore.ImageRecord(path: "\(hash).img", hash: hash, bytes: Int64(png.count))
        try png.write(to: source.appendingPathComponent(first.path))
        let missingHash = String(repeating: "b", count: 64)
        let missing = ReaderDownloadStore.ImageRecord(path: "\(missingHash).img", hash: missingHash, bytes: 1)
        let store = ReaderDownloadStore()
        let manifest = ReaderDownloadStore.Manifest(pages: "private page context", images: [first, missing])
        try await store.write(manifest, in: source, name: "partial.json")

        do {
            try await store.finishVisibleManga(manifest, in: source, title: "Story", chapter: "1", root: downloads)
            XCTFail("A missing page must prevent publishing the chapter")
        } catch {
            XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: downloads.path), [])
            XCTAssertFalse(FileManager.default.fileExists(atPath: source.appendingPathComponent(".visible-staging").path))
            let offline = try await store.read(in: source)
            XCTAssertNil(offline)
            XCTAssertTrue(FileManager.default.fileExists(atPath: source.appendingPathComponent("partial.json").path))
            XCTAssertEqual(try Data(contentsOf: source.appendingPathComponent(first.path)), png)
        }
    }

    private func directory() throws -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }
}
