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
        // Only the private manifest records the public filenames; source context never goes into Documents.
        var visiblePages: [String]? = nil

        func page(at index: Int, in directory: URL, root: URL = VisibleMangaStorage.root) throws -> (URL, String) {
            guard let visiblePages else { return (directory, images[index].path) }
            let folder = try VisibleMangaStorage.folder(for: directory, root: root)
            guard let folder, VisibleMangaStorage.isDirectory(folder) else { throw Failure.invalidManifest }
            let filename = visiblePages[index]
            let values = try folder.appendingPathComponent(filename)
                .resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey])
            guard values.isRegularFile == true, values.isSymbolicLink != true else { throw Failure.invalidManifest }
            return (folder, filename)
        }
    }

    enum Failure: LocalizedError {
        case invalidManifest
        case visibleFolderConflict

        var errorDescription: String? {
            switch self {
            case .invalidManifest: String(localized: "离线章节清单无法读取，可重新下载。")
            case .visibleFolderConflict:
                String(localized: "下载文件与原记录不符。请在“文件”中移走本章文件夹后重新下载。")
            }
        }
    }

    private struct Snapshot {
        let file: URL
        let size: Int
        let modified: Date?
        let inode: UInt64?
        let manifest: Manifest
    }

    private var cached: Snapshot?
    static let maximumManifestBytes = 32 * 1024 * 1024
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
            try Self.validate(manifest)
            if manifest.visiblePages != nil, let folder = try VisibleMangaStorage.folder(for: directory),
               VisibleMangaStorage.isDirectory(folder),
               FileManager.default.fileExists(atPath: directory.appendingPathComponent("partial.json").path),
               (try? Self.missingVisiblePages(in: folder, manifest: manifest))?.isEmpty == true {
                Self.removePrivatePages(manifest, in: directory)
            }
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
        try Self.validate(manifest)
        let data = try JSONEncoder().encode(manifest)
        guard data.count <= Self.maximumManifestBytes else { throw Failure.invalidManifest }
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        try data.write(to: directory.appendingPathComponent(name), options: .atomic)
        cached = nil
        if name == "chapter.json" {
            Self.invalidDirectories.withLock { _ = $0.remove(directory.standardizedFileURL) }
        }
    }

    /// New manga downloads stage links to already-verified private pages, then make the
    /// completed folder canonical. Links share the bytes until the private names are removed.
    func finishVisibleManga(_ manifest: Manifest, in directory: URL, title: String, chapter: String,
                            root: URL = VisibleMangaStorage.root) throws {
        try Task.checkCancellation()
        try Self.validate(manifest)
        guard !manifest.images.isEmpty else { throw Failure.invalidManifest }

        let files = FileManager.default
        if !files.fileExists(atPath: root.path) {
            try files.createDirectory(at: root, withIntermediateDirectories: false)
        }
        guard VisibleMangaStorage.isDirectory(root) else { throw Failure.invalidManifest }
        let marker = directory.appendingPathComponent(VisibleMangaStorage.marker)
        let name: String
        if let previous = try VisibleMangaStorage.folder(for: directory, root: root) {
            name = previous.lastPathComponent
        } else {
            name = VisibleMangaStorage.name(title: title, chapter: chapter, id: directory.lastPathComponent)
            guard VisibleMangaStorage.valid(name, id: directory.lastPathComponent) else { throw Failure.invalidManifest }
            try Data(name.utf8).write(to: marker, options: .atomic)
        }
        let target = root.appendingPathComponent(name, isDirectory: true)
        let staging = directory.appendingPathComponent(".visible-staging", isDirectory: true)
        // Recover a canceled/killed job without accumulating temporary directories.
        if files.fileExists(atPath: staging.path) { try files.removeItem(at: staging) }
        try files.createDirectory(at: staging, withIntermediateDirectories: false)
        defer { try? files.removeItem(at: staging) }

        let width = max(3, String(manifest.images.count).count)
        var names: [String] = []
        for (index, record) in manifest.images.enumerated() {
            try Task.checkCancellation()
            let data = try SourceImageFile.validatedData(directory: directory, relativePath: record.path,
                                                         sha256: record.hash, byteSize: record.bytes)
            let source = try SourceImageFile.createSource(data: data)
            let ext = CGImageSourceGetType(source).flatMap { UTType($0 as String)?.preferredFilenameExtension } ?? "img"
            let page = String(index + 1)
            let filename = String(repeating: "0", count: width - page.count) + page + "." + ext
            guard VisibleMangaStorage.validPage(filename) else { throw Failure.invalidManifest }
            let original = directory.appendingPathComponent(record.path)
            let link = staging.appendingPathComponent(filename)
            do { try files.linkItem(at: original, to: link) }
            catch { try files.copyItem(at: original, to: link) } // Fallback only during publication.
            names.append(filename)
        }
        try Task.checkCancellation()
        if files.fileExists(atPath: target.path) {
            // A stop between publishing and saving the manifest is recoverable. An edited
            // folder is not overwritten or deleted; move the old folder in Files before retrying.
            var published = manifest
            published.visiblePages = names
            guard try Self.missingVisiblePages(in: target, manifest: published, rejectExtras: true).isEmpty else {
                throw Failure.visibleFolderConflict
            }
        } else {
            try files.moveItem(at: staging, to: target)
        }
        var complete = manifest
        complete.visiblePages = names
        try write(complete, in: directory)
        Self.removePrivatePages(complete, in: directory)
    }

    /// A missing chapter folder follows the regular download path. An existing one can be repaired in place.
    func visiblePagesToRestore(in directory: URL, manifest: Manifest,
                               root: URL = VisibleMangaStorage.root) throws -> [Int]? {
        try Task.checkCancellation()
        guard let folder = try VisibleMangaStorage.folder(for: directory, root: root),
              FileManager.default.fileExists(atPath: folder.path) else { return nil }
        return try Self.missingVisiblePages(in: folder, manifest: manifest)
    }

    private static func missingVisiblePages(in folder: URL, manifest: Manifest,
                                            rejectExtras: Bool = false) throws -> [Int] {
        guard VisibleMangaStorage.isDirectory(folder), let names = manifest.visiblePages else {
            throw Failure.visibleFolderConflict
        }
        let present = Set(try FileManager.default.contentsOfDirectory(atPath: folder.path))
        if rejectExtras, !present.isSubset(of: Set(names)) { throw Failure.visibleFolderConflict }
        var missing: [Int] = []
        for (index, filename) in names.enumerated() {
            try Task.checkCancellation()
            guard present.contains(filename) else {
                missing.append(index)
                continue
            }
            let record = manifest.images[index]
            do {
                _ = try SourceImageFile.validatedData(directory: folder, relativePath: filename,
                                                       sha256: record.hash, byteSize: record.bytes)
            } catch { throw Failure.visibleFolderConflict }
        }
        return missing
    }

    func restoreVisiblePage(at index: Int, in directory: URL, expected: Manifest, sourceDirectory: URL,
                            replacement: ImageRecord, root: URL = VisibleMangaStorage.root) throws {
        try Task.checkCancellation()
        guard let current = try read(in: directory), current.pages == expected.pages,
              current.images == expected.images, current.visiblePages == expected.visiblePages,
              let names = current.visiblePages, names.indices.contains(index),
              let folder = try VisibleMangaStorage.folder(for: directory, root: root),
              VisibleMangaStorage.isDirectory(folder), current.images[index] == replacement else {
            throw Failure.visibleFolderConflict
        }
        let data = try SourceImageFile.validatedData(directory: sourceDirectory, relativePath: replacement.path,
                                                     sha256: replacement.hash, byteSize: replacement.bytes)
        let staging = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: staging) }
        try data.write(to: staging, options: .atomic)
        try Task.checkCancellation()
        // An exclusive link publishes the verified bytes and fails if Files recreated the page.
        do {
            try FileManager.default.linkItem(at: staging, to: folder.appendingPathComponent(names[index]))
        } catch let error as CocoaError where error.code == .fileWriteFileExists {
            do {
                _ = try SourceImageFile.validatedData(directory: folder, relativePath: names[index],
                                                       sha256: replacement.hash, byteSize: replacement.bytes)
            } catch { throw Failure.visibleFolderConflict }
        }
    }

    static func validateVisibleRemoval(in folder: URL, manifest: Manifest) throws {
        try validate(manifest)
        guard manifest.visiblePages == nil else {
            _ = try missingVisiblePages(in: folder, manifest: manifest, rejectExtras: true)
            return
        }
        // The filenames were not recorded yet: each published page must still match the record its number names.
        for filename in try FileManager.default.contentsOfDirectory(atPath: folder.path) {
            guard VisibleMangaStorage.validPage(filename),
                  let number = Int(filename.prefix(while: { $0 != "." })),
                  manifest.images.indices.contains(number - 1) else { throw Failure.visibleFolderConflict }
            let record = manifest.images[number - 1]
            do {
                _ = try SourceImageFile.validatedData(directory: folder, relativePath: filename,
                                                      sha256: record.hash, byteSize: record.bytes)
            } catch { throw Failure.visibleFolderConflict }
        }
    }

    // Completes cleanup if the process stopped just after committing the new layout.
    private static func removePrivatePages(_ manifest: Manifest, in directory: URL) {
        let files = FileManager.default
        var complete = true
        for path in Set(manifest.images.map(\.path)) {
            let file = directory.appendingPathComponent(path)
            guard files.fileExists(atPath: file.path) else { continue }
            do { try files.removeItem(at: file) }
            catch { complete = false }
        }
        if complete { try? files.removeItem(at: directory.appendingPathComponent("partial.json")) }
    }

    /// Verify and copy the replacement before publishing its record.
    /// A changed page list must never be repaired by index.
    func repairImage(in directory: URL, index: Int, expected: Manifest,
                     replacement: ImageRecord, sourceDirectory: URL) throws -> Bool {
        try Task.checkCancellation()
        guard var current = try read(in: directory), current.visiblePages == nil, current.pages == expected.pages,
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

    private static func validate(_ manifest: Manifest) throws {
        guard !manifest.pages.isEmpty, manifest.images.allSatisfy({ record in
            record.hash.count == 64 && record.hash.allSatisfy { "0123456789abcdef".contains($0) } &&
                record.path == "\(record.hash).img" && record.bytes > 0 && record.bytes <= 64 * 1024 * 1024
        }) else { throw Failure.invalidManifest }
        if let visible = manifest.visiblePages {
            guard visible.count == manifest.images.count, Set(visible).count == visible.count,
                  visible.allSatisfy(VisibleMangaStorage.validPage) else { throw Failure.invalidManifest }
        }
    }
}

enum VisibleMangaStorage {
    static let marker = "manga-location"
    static var root: URL { URL.documentsDirectory.appendingPathComponent("Downloads", isDirectory: true) }

    static func isDirectory(_ url: URL) -> Bool {
        let values = try? url.resourceValues(forKeys: [.isDirectoryKey, .isSymbolicLinkKey])
        return values?.isDirectory == true && values?.isSymbolicLink != true
    }

    static func folder(for directory: URL, root: URL = VisibleMangaStorage.root) throws -> URL? {
        let index = directory.appendingPathComponent(marker)
        guard FileManager.default.fileExists(atPath: index.path) else { return nil }
        let values = try index.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey, .fileSizeKey])
        guard values.isRegularFile == true, values.isSymbolicLink != true, (1...255).contains(values.fileSize ?? 0)
        else { throw ReaderDownloadStore.Failure.invalidManifest }
        let name = try String(contentsOf: index, encoding: .utf8)
        guard valid(name, id: directory.lastPathComponent) else { throw ReaderDownloadStore.Failure.invalidManifest }
        return isDirectory(root) ? root.appendingPathComponent(name, isDirectory: true) : nil
    }

    static func valid(_ name: String, id: String) -> Bool {
        id.utf8.count == 64 && id.utf8.allSatisfy { (48...57).contains($0) || (97...102).contains($0) } &&
            (1...255).contains(name.utf8.count) && !name.hasPrefix(".") &&
            name.hasSuffix(" [" + id + "]") && name.unicodeScalars.allSatisfy { !excluded.contains($0) }
    }

    static func validPage(_ name: String) -> Bool {
        let pieces = name.utf8.split(separator: 46, omittingEmptySubsequences: false)
        guard pieces.count == 2, (3...10).contains(pieces[0].count), (1...10).contains(pieces[1].count) else { return false }
        return pieces[0].allSatisfy { (48...57).contains($0) } && pieces[1].allSatisfy {
            (48...57).contains($0) || (65...90).contains($0) || (97...122).contains($0)
        }
    }

    private static let excluded = CharacterSet.controlCharacters.union(CharacterSet(charactersIn: "/\\:"))

    static func name(title: String, chapter: String, id: String) -> String {
        let label = [title, chapter].map { value in
            var safe = ""
            for scalar in value.unicodeScalars.prefix(22) {
                safe.unicodeScalars.append(excluded.contains(scalar) ? " " : scalar)
            }
            return safe.trimmingCharacters(in: .whitespacesAndNewlines.union(CharacterSet(charactersIn: ".")))
        }.filter { !$0.isEmpty }.joined(separator: " - ")
        return (label.isEmpty ? "Manga" : label) + " [" + id + "]"
    }
}
