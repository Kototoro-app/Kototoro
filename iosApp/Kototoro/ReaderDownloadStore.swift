import Foundation
import ImageIO
import os
import UniformTypeIdentifiers

/// Serializes offline metadata I/O and repairs without putting whole-chapter JSON work on the UI actor.
actor ReaderDownloadStore {
    static let shared = ReaderDownloadStore()

    struct ImageRecord: Codable, Equatable, Sendable {
        let path: String
        let hash: String
        let bytes: Int64
    }

    struct Manifest: Codable, Sendable {
        let pages: String
        var images: [ImageRecord]
    }

    enum Failure: LocalizedError {
        case invalidManifest
        var errorDescription: String? { String(localized: "离线章节清单无法读取，可重新下载。") }
    }

    private struct Snapshot {
        let file: URL
        let size: Int
        let modified: Date?
        let inode: UInt64?
        let manifest: Manifest
    }

    private var cached: Snapshot?
    private static let maximumManifestBytes = 32 * 1024 * 1024
    private nonisolated static let invalidDirectories = OSAllocatedUnfairLock(initialState: Set<URL>())

    nonisolated static func isKnownInvalid(in directory: URL) -> Bool {
        invalidDirectories.withLock { $0.contains(directory.standardizedFileURL) }
    }

    func invalidate(_ directory: URL) {
        Self.invalidDirectories.withLock { _ = $0.insert(directory.standardizedFileURL) }
        if cached?.file.deletingLastPathComponent() == directory.standardizedFileURL { cached = nil }
    }

    func read(in directory: URL) throws -> Manifest? {
        try Task.checkCancellation()
        let file = directory.standardizedFileURL.appendingPathComponent("chapter.json")
        guard FileManager.default.fileExists(atPath: file.path) else { return nil }
        do {
            let values = try file.resourceValues(forKeys: [.fileSizeKey, .contentModificationDateKey,
                                                          .isRegularFileKey, .isSymbolicLinkKey])
            guard values.isRegularFile == true, values.isSymbolicLink != true,
                  let size = values.fileSize, size > 0, size <= Self.maximumManifestBytes else {
                throw Failure.invalidManifest
            }
            let attributes = try FileManager.default.attributesOfItem(atPath: file.path)
            let inode = (attributes[.systemFileNumber] as? NSNumber)?.uint64Value
            if let cached, cached.file == file, cached.size == size,
               cached.modified == values.contentModificationDate, cached.inode == inode {
                return cached.manifest
            }
            let manifest = try JSONDecoder().decode(Manifest.self, from: Data(contentsOf: file))
            try validate(manifest)
            cached = Snapshot(file: file, size: size, modified: values.contentModificationDate,
                              inode: inode, manifest: manifest)
            Self.invalidDirectories.withLock { _ = $0.remove(directory.standardizedFileURL) }
            return manifest
        } catch {
            invalidate(directory)
            throw error
        }
    }

    func write(_ manifest: Manifest, in directory: URL, name: String = "chapter.json") throws {
        try Task.checkCancellation()
        guard name == "chapter.json" || name == "partial.json" else { throw Failure.invalidManifest }
        try validate(manifest)
        let data = try JSONEncoder().encode(manifest)
        guard data.count <= Self.maximumManifestBytes else { throw Failure.invalidManifest }
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        try data.write(to: directory.appendingPathComponent(name), options: .atomic)
        cached = nil
        if name == "chapter.json" {
            Self.invalidDirectories.withLock { _ = $0.remove(directory.standardizedFileURL) }
        }
    }

    private static let log = Logger(subsystem: "org.skepsun.kototoro.ios", category: "MangaFiles")

    /// Publish only page images. The private manifest, request, queue and partial downloads
    /// stay in Application Support; Files copies are independent of the offline cache.
    func publishMangaCopy(_ manifest: Manifest, from directory: URL, documents: URL,
                          title: String, chapter: String, staging: URL = FileManager.default.temporaryDirectory) throws {
        try Task.checkCancellation()
        try validate(manifest)
        guard !manifest.images.isEmpty else { throw Failure.invalidManifest }
        let id = directory.lastPathComponent
        guard id.utf8.count == 64, id.allSatisfy({ "0123456789abcdef".contains($0) })
        else { throw Failure.invalidManifest }

        let files = FileManager.default
        let downloads = documents.appendingPathComponent("Downloads", isDirectory: true)
        if !files.fileExists(atPath: downloads.path) {
            try files.createDirectory(at: downloads, withIntermediateDirectories: false)
        }
        let root = try downloads.resourceValues(forKeys: [.isDirectoryKey, .isSymbolicLinkKey])
        guard root.isDirectory == true, root.isSymbolicLink != true else { throw Failure.invalidManifest }
        let label = [title, chapter].map(Self.filesName).filter { !$0.isEmpty }.joined(separator: " - ")
        let name = (label.isEmpty ? "Manga" : label) + " [" + String(id.prefix(16)) + "]"
        let target = downloads.appendingPathComponent(name, isDirectory: true)
        // Never overwrite a user's existing copy, even if they edited it in Files.
        guard !files.fileExists(atPath: target.path) else { return }

        let workspace = staging.appendingPathComponent("manga-files-" + UUID().uuidString, isDirectory: true)
        try files.createDirectory(at: workspace, withIntermediateDirectories: false)
        defer { try? files.removeItem(at: workspace) }
        let width = max(3, String(manifest.images.count).count)
        for (index, record) in manifest.images.enumerated() {
            try Task.checkCancellation()
            // The private directory is the only input; never read a user-edited Files copy.
            let data = try SourceImageFile.validatedData(directory: directory, relativePath: record.path,
                                                         sha256: record.hash, byteSize: record.bytes)
            guard let source = CGImageSourceCreateWithData(data as CFData, nil),
                  let type = CGImageSourceGetType(source),
                  let ext = UTType(type as String)?.preferredFilenameExtension,
                  !ext.isEmpty, ext.utf8.count <= 10,
                  ext.utf8.allSatisfy({ (48...57).contains($0) || (65...90).contains($0) || (97...122).contains($0) })
            else { throw Failure.invalidManifest }
            let page = String(index + 1)
            let filename = String(repeating: "0", count: width - page.count) + page + "." + ext
            try files.copyItem(at: directory.appendingPathComponent(record.path),
                               to: workspace.appendingPathComponent(filename))
        }
        try Task.checkCancellation()
        // A single move within the app container publishes the completed folder.
        try files.moveItem(at: workspace, to: target)
    }

    func publishMangaCopyIfAvailable(_ manifest: Manifest, from directory: URL, title: String, chapter: String) {
        do {
            let documents = try FileManager.default.url(for: .documentDirectory, in: .userDomainMask,
                                                        appropriateFor: nil, create: true)
            try publishMangaCopy(manifest, from: directory, documents: documents, title: title, chapter: chapter)
        } catch is CancellationError {
            // The original offline chapter is already committed.
        } catch {
            Self.log.error("Could not publish a completed manga copy: \(error.localizedDescription, privacy: .private)")
        }
    }

    private static func filesName(_ value: String) -> String {
        // Strip separators, control characters and boundary dots; cap worst-case UTF-8 length
        // for both labels plus the stable suffix (one Swift Character may have many scalars).
        let excluded = CharacterSet.controlCharacters
            .union(CharacterSet(charactersIn: "/\\:"))
        var safe = ""
        for scalar in value.unicodeScalars.prefix(26) {
            safe.unicodeScalars.append(excluded.contains(scalar) ? " " : scalar)
        }
        return safe.trimmingCharacters(in: .whitespacesAndNewlines.union(CharacterSet(charactersIn: ".")))
    }

    /// Verify and copy the replacement before publishing its record.
    /// A changed page list must never be repaired by index.
    func repairImage(in directory: URL, index: Int, expected: Manifest,
                     replacement: ImageRecord, sourceDirectory: URL) throws -> Bool {
        try Task.checkCancellation()
        guard var current = try read(in: directory), current.pages == expected.pages,
              current.images.indices.contains(index), expected.images.indices.contains(index),
              current.images[index] == expected.images[index] else { return false }
        let data = try SourceImageFile.validatedData(directory: sourceDirectory, relativePath: replacement.path,
                                                     sha256: replacement.hash, byteSize: replacement.bytes)
        try Task.checkCancellation()
        try data.write(to: directory.appendingPathComponent(replacement.path), options: .atomic)
        try Task.checkCancellation()
        current.images[index] = replacement
        try write(current, in: directory)
        return true
    }

    private func validate(_ manifest: Manifest) throws {
        guard !manifest.pages.isEmpty, manifest.images.allSatisfy({ record in
            record.hash.count == 64 && record.hash.allSatisfy { "0123456789abcdef".contains($0) } &&
                record.path == "\(record.hash).img" && record.bytes > 0 && record.bytes <= 64 * 1024 * 1024
        }) else { throw Failure.invalidManifest }
    }
}
