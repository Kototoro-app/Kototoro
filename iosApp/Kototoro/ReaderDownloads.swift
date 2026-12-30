import CryptoKit
import Foundation
import ImageIO
import KototoroShared
import UIKit

enum ReaderDownloads {
    private typealias ImageRecord = ReaderDownloadStore.ImageRecord
    private typealias Manifest = ReaderDownloadStore.Manifest
    static func directory(content: IosSourceContent, chapter: IosSourceChapter) throws -> URL {
        // A downloaded book's chapters live in the download they are listed from.
        let chapter = content.bookOf(chapter: chapter) ?? chapter
        let root = try NativeSourceTransport.dataDirectory.appendingPathComponent("downloads", isDirectory: true)
        let primary = root.appendingPathComponent(
            ReaderStorageMetadata.directoryID(contentID: content.id, chapterID: chapter.id),
            isDirectory: true
        )
        if FileManager.default.fileExists(atPath: primary.path) {
            return primary
        }
        for legacyID in content.legacyChapterIds(chapter: chapter) {
            let legacy = root.appendingPathComponent(
                ReaderStorageMetadata.directoryID(contentID: content.id, chapterID: legacyID),
                isDirectory: true
            )
            if FileManager.default.fileExists(atPath: legacy.path),
               ChapterOfflineValidator.legacyDirectoryMatches(
                   legacy,
                   chapterURL: chapter.url,
                   isSharedLegacyID: content.isSharedLegacyChapterId(legacyId: legacyID)
               ) {
                return legacy
            }
        }
        return primary
    }
    static func isDownloaded(content: IosSourceContent, chapter: IosSourceChapter) -> Bool {
        if content.mediaKind == "VIDEO" { return VideoDownloads.isDownloaded(content: content, chapter: chapter) }
        guard let dir = try? directory(content: content, chapter: chapter) else { return false }
        let manifest = content.mediaKind == "NOVEL" ? NovelDownloads.manifestName : DownloadManifests.chapter
        if content.mediaKind != "NOVEL" && ReaderDownloadStore.isKnownInvalid(in: dir) { return false }
        if FileManager.default.fileExists(atPath: dir.appendingPathComponent(VisibleMangaStorage.marker).path) {
            guard let publicFolder = try? VisibleMangaStorage.folder(for: dir),
                  VisibleMangaStorage.isDirectory(publicFolder) else { return false }
        }
        return FileManager.default.fileExists(atPath: dir.appendingPathComponent(manifest).path)
    }
    static func pages(runtime: IosSources, content: IosSourceContent, chapter: IosSourceChapter,
                      readerRequest: Bool = false) async throws -> [IosSourcePage] {
        let dir = try directory(content: content, chapter: chapter)
        do {
            if let manifest = try await ReaderDownloadStore.shared.read(in: dir) {
                let pages = try IosPageArchive().decode(json: manifest.pages)
                guard !pages.isEmpty, pages.count == manifest.images.count else {
                    throw ReaderDownloadStore.Failure.invalidManifest
                }
                if manifest.visiblePages == nil {
                    return pages
                }
                if let folder = try VisibleMangaStorage.folder(for: dir), VisibleMangaStorage.isDirectory(folder) {
                    // Missing pages fall back individually, including when the first page was removed in Files.
                    return pages
                }
            }
        } catch {
            try Task.checkCancellation()
            await ReaderDownloadStore.shared.invalidate(dir)
        }
        if readerRequest { return try await runtime.readerPages(chapter: chapter) }
        return try await runtime.pages(chapter: chapter)
    }
    static func loadedPage(runtime: IosSources, content: IosSourceContent, chapter: IosSourceChapter,
                           page: IosSourcePage, index: Int, cropMargins: Bool = false,
                           displayLimit: ReaderDisplayLimit? = nil) async throws -> ReaderLoadedPage {
        let dir = try directory(content: content, chapter: chapter)
        let manifest = try? await ReaderDownloadStore.shared.read(in: dir)
        try Task.checkCancellation()
        if let manifest, manifest.images.indices.contains(index) {
            let record = manifest.images[index]
            do {
                let (folder, filename) = try manifest.page(at: index, in: dir)
                return try await ReaderImageArtifact.load(directory: folder, relativePath: filename,
                                                         sha256: record.hash, byteSize: record.bytes,
                                                         cropMargins: cropMargins, displayLimit: displayLimit)
            } catch SourceImageError.outOfMemory {
                // The file is fine: fetching it again would need the network and the same memory.
                throw SourceImageError.outOfMemory
            } catch {
                try Task.checkCancellation()
                // Only this page is re-fetched; keep all other verified offline files and the original request context.
                let fetched = try await runtime.image(page: page)
                let loaded = try await fetched.loadedPage(cropMargins: cropMargins, displayLimit: displayLimit)
                let replacement = ImageRecord(path: fetched.relativePath, hash: fetched.sha256, bytes: fetched.byteSize)
                if try await ReaderDownloadStore.shared.repairImage(
                    in: dir, index: index, expected: manifest, replacement: replacement,
                    sourceDirectory: loaded.artifact.directory
                ) {
                    let artifact = loaded.artifact
                    return ReaderLoadedPage(image: loaded.image, artifact: ReaderImageArtifact(
                        directory: dir, relativePath: artifact.relativePath, sha256: artifact.sha256,
                        byteSize: artifact.byteSize, encodedWidth: artifact.encodedWidth,
                        encodedHeight: artifact.encodedHeight, tiled: artifact.tiled
                    ), limited: loaded.limited, reduced: loaded.reduced, sourceWidth: loaded.sourceWidth,
                       sourceHeight: loaded.sourceHeight)
                }
                return loaded
            }
        }
        return try await runtime.image(page: page).loadedPage(cropMargins: cropMargins, displayLimit: displayLimit)
    }
    /// The encoded size of a downloaded page from its file's header (see `ReaderImageArtifact.sourceSize`).
    static func sourceSize(content: IosSourceContent, chapter: IosSourceChapter, index: Int) async -> (width: Int, height: Int)? {
        guard let dir = try? directory(content: content, chapter: chapter),
              let manifest = try? await ReaderDownloadStore.shared.read(in: dir),
              manifest.images.indices.contains(index),
              let (folder, filename) = try? manifest.page(at: index, in: dir) else { return nil }
        return await ReaderImageArtifact.sourceSize(directory: folder, relativePath: filename)
    }

    static func image(runtime: IosSources, content: IosSourceContent, chapter: IosSourceChapter,
                      page: IosSourcePage, index: Int, cropMargins: Bool = false) async throws -> UIImage {
        try await loadedPage(runtime: runtime, content: content, chapter: chapter, page: page,
                             index: index, cropMargins: cropMargins).image
    }

    /// Thumbnails use the same page context and offline files without decoding a full reader bitmap.
    static func thumbnailImage(runtime: IosSources, content: IosSourceContent, chapter: IosSourceChapter,
                               page: IosSourcePage, index: Int) async throws -> UIImage {
        try await withReaderStorage {
            let dir = try directory(content: content, chapter: chapter)
            if let manifest = try? await ReaderDownloadStore.shared.read(in: dir), manifest.images.indices.contains(index) {
                let record = manifest.images[index]
                do {
                    let (folder, filename) = try manifest.page(at: index, in: dir)
                    return try await ReaderImageArtifact.thumbnailImage(directory: folder, relativePath: filename,
                                                                        sha256: record.hash, byteSize: record.bytes)
                } catch SourceImageError.outOfMemory {
                    throw SourceImageError.outOfMemory
                } catch {
                    try Task.checkCancellation()
                }
            }
            return try await runtime.image(page: page).thumbnailImage()
        }
    }
    @MainActor
    static func download(runtime: IosSources, content: IosSourceContent, chapter: IosSourceChapter,
                         progress: ReaderDownloadQueue.Progress = { _, _ in }) async throws {
        if content.mediaKind == "NOVEL" {
            try await NovelDownloads.download(runtime: runtime, content: content, chapter: chapter, progress: progress)
            return
        }
        let dir = try directory(content: content, chapter: chapter)
        let store = try NativeSourceTransport.dataDirectory.appendingPathComponent("images", isDirectory: true)
        let partial = dir.appendingPathComponent("partial.json")
        var saved: Manifest? = nil
        var legacy = false
        if let complete = try? await ReaderDownloadStore.shared.read(in: dir) {
            if complete.visiblePages == nil {
                legacy = true
                saved = complete
            } else if let missing = try await ReaderDownloadStore.shared.visiblePagesToRestore(in: dir,
                                                                                              manifest: complete) {
                if missing.isEmpty { return }
                let pages = try IosPageArchive().decode(json: complete.pages)
                guard pages.count == complete.images.count else { throw ReaderDownloadStore.Failure.invalidManifest }
                let available = pages.count - missing.count
                try await progress(available, pages.count)
                for (offset, index) in missing.enumerated() {
                    try Task.checkCancellation()
                    let delay = DownloadSettings.requestDelayMs
                    if delay > 0, offset > 0 { try await Task.sleep(for: .milliseconds(delay)) }
                    let artifact = try await DownloadSettings.withRetries {
                        try await runtime.image(page: pages[index])
                    }
                    let record = ImageRecord(path: artifact.relativePath, hash: artifact.sha256,
                                             bytes: artifact.byteSize)
                    try await ReaderDownloadStore.shared.restoreVisiblePage(
                        at: index, in: dir, expected: complete, sourceDirectory: store, replacement: record
                    )
                    try await progress(available + offset + 1, pages.count)
                }
                return
            }
        }
        if saved == nil, FileManager.default.fileExists(atPath: partial.path) {
            saved = try? JSONDecoder().decode(Manifest.self, from: Data(contentsOf: partial))
        }
        let pages: [IosSourcePage]
        if let checkpoint = saved, let restored = try? IosPageArchive().decode(json: checkpoint.pages),
           !restored.isEmpty, checkpoint.images.count <= restored.count {
            pages = restored
        } else {
            saved = nil
            pages = try await runtime.pages(chapter: chapter)
        }
        try Task.checkCancellation()
        guard !pages.isEmpty else { throw URLError(.zeroByteResource) }
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let archive = IosPageArchive().encode(pages: pages)
        if saved == nil {
            try await ReaderDownloadStore.shared.write(Manifest(pages: archive, images: []), in: dir, name: "partial.json")
        }
        var records: [ImageRecord] = []
        try await progress(0, pages.count)
        // Sequential requests bound decode and extension memory on the interpreter-backed JVM.
        for (index, page) in pages.enumerated() {
            try Task.checkCancellation()
            var record: ImageRecord?
            if let saved, saved.images.indices.contains(index) {
                let existing = saved.images[index]
                if (try? await ReaderImageArtifact.load(directory: dir, relativePath: existing.path,
                                                       sha256: existing.hash, byteSize: existing.bytes)) != nil {
                    record = existing
                }
            }
            try Task.checkCancellation()
            if record == nil {
                // Android's request delay and per-page attempts (shared limits).
                let delay = DownloadSettings.requestDelayMs
                if delay > 0, index > 0 { try await Task.sleep(for: .milliseconds(delay)) }
                let artifact = try await DownloadSettings.withRetries { try await runtime.image(page: page) }
                try Task.checkCancellation()
                _ = try await artifact.decodedImage()
                try Task.checkCancellation()
                let target = dir.appendingPathComponent(artifact.relativePath)
                // Atomic replacement also repairs an equal-length, corrupted previous download.
                try await Task.detached(priority: .utility) {
                    try Data(contentsOf: store.appendingPathComponent(artifact.relativePath))
                        .write(to: target, options: .atomic)
                }.value
                record = ImageRecord(path: artifact.relativePath, hash: artifact.sha256, bytes: artifact.byteSize)
            }
            guard let record else { throw URLError(.cannotDecodeContentData) }
            records.append(record)
            // Keep the saved suffix until it is revalidated, so another interruption does not lose its checkpoint.
            let checkpointRecords = records + (saved.map { Array($0.images.dropFirst(records.count)) } ?? [])
            try await ReaderDownloadStore.shared.write(Manifest(pages: archive, images: checkpointRecords),
                                                       in: dir, name: "partial.json")
            try Task.checkCancellation()
            try await progress(records.count, pages.count)
        }
        try Task.checkCancellation()
        let value = Manifest(pages: archive, images: records)
        if content.mediaKind == "MANGA", !legacy {
            try await ReaderDownloadStore.shared.finishVisibleManga(value, in: dir,
                                                                   title: content.title, chapter: chapter.title)
        } else {
            try await ReaderDownloadStore.shared.write(value, in: dir)
        }
    }
}

extension ReaderDownloadQueue {
    func isFinishing(content: IosSourceContent, chapter: IosSourceChapter) -> Bool {
        let chapter = content.bookOf(chapter: chapter) ?? chapter
        return isFinishing(ReaderDownloadRequest(source: content.sourceName, contentID: content.id, chapterID: chapter.id,
                                         title: "", chapterTitle: "", payload: "").id)
    }

    func attach(runtime: IosSources) {
        // Downloads go on in the background under the system's progress; see ContinuedWork.
        leaseFactory = { userInitiated, ended in
            let work = ContinuedWork.begin("downloads", title: String(localized: "正在下载"), userInitiated: userInitiated)
            work.onStop = { ended(false) }
            work.onTimeUp = { ended(true) }
            return ReaderDownloadLease(progress: { completed, total, subtitle in
                work.progress(completed, of: total, subtitle: subtitle)
            }, end: { work.end(succeeded: true) })
        }
        removesCompleted = { DownloadSettings.removesCompleted }
        // An episode's transfer belongs to the system; the user's pause or removal stops it there as well.
        onUserStop = { request in
            guard request.isVideo, let decoded = try? IosDownloadArchive().decode(json: request.payload),
                  let directory = try? VideoDownloads.directory(content: decoded.content, chapter: decoded.chapter)
            else { return }
            VideoTransfers.shared.cancel(directory: directory)
        }
        attach { request, progress in
            let decoded = try IosDownloadArchive().decode(json: request.payload)
            guard decoded.content.sourceName == request.source, decoded.content.id == request.contentID,
                  decoded.chapter.id == request.chapterID else { throw URLError(.cannotParseResponse) }
            try await withReaderStorage {
                let store = try ReaderStorageModel.downloadStore()
                try await store.record(request.storageMetadata)
                try await store.keep(payload: request.payload, for: request.storageMetadata)
                if request.isVideo {
                    try await VideoDownloads.download(runtime: runtime, content: decoded.content,
                                                      chapter: decoded.chapter, streamURL: request.streamURL,
                                                      leasedStream: request.leasedStream, progress: progress)
                } else {
                    try await ReaderDownloads.download(runtime: runtime, content: decoded.content,
                                                       chapter: decoded.chapter, progress: progress)
                }
            }
        }
    }

    func enqueue(content: IosSourceContent, chapters: [IosSourceChapter], streamURL: String? = nil,
                 leasedStream: VideoDownloadSelection? = nil) async throws {
        let codec = IosDownloadArchive()
        // A downloaded book's chapters download as the book, once.
        var seen = Set<String>()
        let chapters = chapters.map { content.bookOf(chapter: $0) ?? $0 }.filter { seen.insert($0.id).inserted }
        try await enqueue(chapters.map { chapter in
            ReaderDownloadRequest(source: content.sourceName, contentID: content.id, chapterID: chapter.id,
                                  title: content.title, chapterTitle: chapter.title,
                                  payload: try codec.encode(content: content, chapter: chapter),
                                  mediaKind: content.mediaKind, streamURL: streamURL, leasedStream: leasedStream)
        })
    }

    func entry(content: IosSourceContent, chapter: IosSourceChapter) -> ReaderDownloadEntry? {
        let chapter = content.bookOf(chapter: chapter) ?? chapter
        return entries.first {
            $0.request.source == content.sourceName && $0.request.contentID == content.id && $0.request.chapterID == chapter.id
        }
    }
}

/// Novel chapters offline: the shared chapter text (HTML, pictures and their headers) plus each picture as a file.
/// Text and finished pictures are kept as checkpoints, so pausing or a failed picture resumes where it stopped.
enum NovelDownloads {
    static let manifestName = DownloadManifests.novel
    private static let textName = "text.json"
    /// The chapter titles of a downloaded book (an EPUB), which then lists it by its chapters.
    private static let bookName = "book.json"
    private static let maximumImageBytes = 32 * 1024 * 1024

    private struct Manifest: Codable {
        /// Picture URL → file name in the chapter directory.
        let images: [String: String]
    }

    /// Reads the downloaded chapter and its local pictures off the main actor; a book's chapter gets its own text.
    static func offline(content: IosSourceContent, chapter: IosSourceChapter) async throws -> (IosChapterText, [String: URL])? {
        try Task.checkCancellation()
        return try await withReaderStorage {
            let task = Task.detached(priority: .userInitiated) {
                try Self.offlineSync(content: content, chapter: chapter)
            }
            return try await withTaskCancellationHandler {
                try await task.value
            } onCancel: {
                task.cancel()
            }
        }
    }

    private static func offlineSync(content: IosSourceContent, chapter: IosSourceChapter) throws -> (IosChapterText, [String: URL])? {
        try Task.checkCancellation()
        let dir = try ReaderDownloads.directory(content: content, chapter: chapter)
        let manifestFile = dir.appendingPathComponent(manifestName)
        guard FileManager.default.fileExists(atPath: manifestFile.path) else { return nil }
        let manifest = try JSONDecoder().decode(Manifest.self, from: Data(contentsOf: manifestFile))
        try Task.checkCancellation()
        var text = try IosChapterTextArchive().decode(json: String(decoding: Data(contentsOf: dir.appendingPathComponent(textName)),
                                                                   as: UTF8.self))
        try Task.checkCancellation()
        // A downloaded book's chapter reads its part of the book.
        let index = content.bookIndex(chapter: chapter)
        if index >= 0 {
            guard let section = text.section(index: index) else { return nil }
            text = section
        }
        try Task.checkCancellation()
        return (text, manifest.images.mapValues { dir.appendingPathComponent($0) })
    }

    @MainActor
    static func download(runtime: IosSources, content: IosSourceContent, chapter: IosSourceChapter,
                         progress: ReaderDownloadQueue.Progress) async throws {
        let dir = try ReaderDownloads.directory(content: content, chapter: chapter)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let textFile = dir.appendingPathComponent(textName)
        let archive = IosChapterTextArchive()
        let text: IosChapterText
        if let saved = try? Data(contentsOf: textFile),
           let restored = try? archive.decode(json: String(decoding: saved, as: UTF8.self)) {
            text = restored
        } else {
            guard let fetched = try await runtime.chapterText(chapter: chapter) else { throw URLError(.zeroByteResource) }
            try Task.checkCancellation()
            try Data(archive.encode(text: fetched).utf8).write(to: textFile, options: .atomic)
            text = fetched
        }
        // Pictures named in the text as well as those the source lists, each once.
        var urls: [String] = []
        for url in text.images + NovelBlock.blocks(from: text).compactMap({ block -> String? in
            if case .image(let url) = block { return url.absoluteString } else { return nil }
        }) where !urls.contains(url) { urls.append(url) }
        let total = urls.count + 1
        try await progress(1, total)
        var images: [String: String] = [:]
        for (index, address) in urls.enumerated() {
            try Task.checkCancellation()
            let name = "image-" + SHA256.hash(data: Data(address.utf8)).map { String(format: "%02x", $0) }.joined()
            let target = dir.appendingPathComponent(name)
            if !isValidImage(target) {
                guard let url = URL(string: address) else { throw URLError(.badURL) }
                let data = try await NovelImageData.load(url, headers: text.headers(imageUrl: address))
                try Task.checkCancellation()
                guard data.count <= maximumImageBytes,
                      CGImageSourceCreateWithData(data as CFData, nil).map({ CGImageSourceGetCount($0) > 0 }) == true
                else { throw URLError(.cannotDecodeContentData) }
                try await Task.detached(priority: .utility) { try data.write(to: target, options: .atomic) }.value
            }
            images[address] = name
            try await progress(index + 2, total)
        }
        try Task.checkCancellation()
        let book = dir.appendingPathComponent(bookName)
        if text.sections.isEmpty { try? FileManager.default.removeItem(at: book) }
        else { try JSONEncoder().encode(text.sections).write(to: book, options: .atomic) }
        try JSONEncoder().encode(Manifest(images: images)).write(to: dir.appendingPathComponent(manifestName), options: .atomic)
    }

    /// The work with each finished book download listed by its chapters, scanning off the main actor.
    static func listingBooks(_ content: IosSourceContent) async -> IosSourceContent {
        guard content.mediaKind == "NOVEL", !content.isLocal else { return content }
        let books: [String: [String]]
        do {
            books = try await withReaderStorage {
                let task = Task.detached(priority: .utility) {
                    try Self.scannedBooks(content)
                }
                return try await withTaskCancellationHandler {
                    try await task.value
                } onCancel: {
                    task.cancel()
                }
            }
        } catch {
            return content
        }
        return content.withBooks(books: books)
    }

    private static func scannedBooks(_ content: IosSourceContent) throws -> [String: [String]] {
        var books: [String: [String]] = [:]
        for chapter in content.sourceChapters {
            try Task.checkCancellation()
            guard let dir = try? ReaderDownloads.directory(content: content, chapter: chapter),
                  FileManager.default.fileExists(atPath: dir.appendingPathComponent(manifestName).path),
                  let data = try? Data(contentsOf: dir.appendingPathComponent(bookName)),
                  let titles = try? JSONDecoder().decode([String].self, from: data), !titles.isEmpty
            else { continue }
            books[chapter.id] = titles
        }
        try Task.checkCancellation()
        return books
    }

    private static func isValidImage(_ file: URL) -> Bool {
        guard let source = CGImageSourceCreateWithURL(file as CFURL, nil) else { return false }
        return CGImageSourceGetCount(source) > 0
    }
}

/// EPUB illustrations already live in the app's cache; remote resources retain their source headers.
enum NovelImageData {
    static func load(_ url: URL, headers: [String: String]) async throws -> Data {
        let limit = 32 * 1024 * 1024
        if url.isFileURL {
            return try await Task.detached(priority: .utility) {
                guard (try url.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0) <= limit else {
                    throw URLError(.dataLengthExceedsMaximum)
                }
                return try Data(contentsOf: url)
            }.value
        }
        var request = URLRequest(url: url, timeoutInterval: 60)
        headers.forEach { request.setValue($0.value, forHTTPHeaderField: $0.key) }
        let (data, response) = try await URLSession.shared.data(for: request)
        guard (response as? HTTPURLResponse).map({ (200..<300).contains($0.statusCode) }) ?? true,
              data.count <= limit else { throw URLError(.badServerResponse) }
        return data
    }
}

