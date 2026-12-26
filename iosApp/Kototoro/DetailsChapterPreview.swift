import Foundation
import Observation

/// Show a bounded window around the current chapter while preserving the user's ordering and branch filter.
enum DetailsChapterPreview {
    static func items<Element>(_ chapters: [Element], currentID: String?, id: (Element) -> String,
                               limit: Int = 5) -> ArraySlice<Element> {
        guard limit > 0 else { return chapters[0..<0] }
        let count = min(limit, chapters.count)
        let current = currentID.flatMap { target in chapters.firstIndex { id($0) == target } } ?? 0
        let start = min(max(0, current - count / 2), chapters.count - count)
        return chapters[start..<(start + count)]
    }
}

/// Offline state of one chapter row, resolved from a Swift value snapshot and unchecked without touching source types.
enum ChapterOfflineState: Equatable, Sendable {
    case downloaded
    case local
}

/// Everything the background offline check needs: only Swift strings and flags, safe to pass off the main actor.
struct ChapterOfflineCandidate: Equatable, Sendable {
    let chapterID: String
    /// The chapter whose directory holds the files: a downloaded book's own id for a grouped chapter.
    let directoryChapterID: String
    let isLocal: Bool
    let isBookChapter: Bool
    /// Legacy 32-bit extension chapter IDs checked when a download predates the SHA-256 chapter ID upgrade.
    let legacyDirectoryChapterIDs: [String]
    /// Chapter URL used to verify ownership of a legacy 32-bit directory via `request.json`.
    let chapterURL: String
    /// Legacy 32-bit IDs shared by more than one chapter in the same work (colliding TSIDs).
    let sharedLegacyDirectoryChapterIDs: Set<String>

    init(chapterID: String, directoryChapterID: String, isLocal: Bool, isBookChapter: Bool,
         legacyDirectoryChapterIDs: [String] = [], chapterURL: String = "",
         sharedLegacyDirectoryChapterIDs: Set<String> = []) {
        self.chapterID = chapterID
        self.directoryChapterID = directoryChapterID
        self.isLocal = isLocal
        self.isBookChapter = isBookChapter
        self.legacyDirectoryChapterIDs = legacyDirectoryChapterIDs
        self.chapterURL = chapterURL
        self.sharedLegacyDirectoryChapterIDs = sharedLegacyDirectoryChapterIDs
    }
}

/// Pure file/manifest validation matching `ReaderDownloads` and `VideoDownloads` without reading Kotlin objects.
enum ChapterOfflineValidator {
    private struct VideoSubtitle: Decodable {
        let lang: String
        let file: String
        let url: String
    }
    private struct VideoManifest: Decodable {
        let version: Int
        let file: String
        let kind: String
        let bytes: Int64
        let url: String
        let label: String?
        let quality: Int
        let subtitles: [VideoSubtitle]
    }

    static func directory(contentID: String, directoryChapterID: String, downloadsRoot: URL) -> URL {
        let id = ReaderStorageMetadata.directoryID(contentID: contentID, chapterID: directoryChapterID)
        return downloadsRoot.appendingPathComponent(id, isDirectory: true)
    }

    private struct StoredDownloadRequest: Decodable {
        struct Chapter: Decodable { let url: String }
        let chapter: Chapter
    }

    /// Confirms a legacy 32-bit chapter folder belongs to [chapterURL]. When `request.json` is present, its
    /// chapter URL decides ownership even when two chapters collided under the old 32-bit ID; when absent,
    /// legacy IDs shared by multiple listed chapters are skipped so neither chapter claims the other's files.
    static func legacyDirectoryMatches(_ dir: URL, chapterURL: String, isSharedLegacyID: Bool) -> Bool {
        let requestFile = dir.appendingPathComponent("request.json")
        if FileManager.default.fileExists(atPath: requestFile.path),
           let data = try? Data(contentsOf: requestFile),
           let decoded = try? JSONDecoder().decode(StoredDownloadRequest.self, from: data),
           !decoded.chapter.url.isEmpty {
            return !chapterURL.isEmpty && decoded.chapter.url == chapterURL
        }
        return !isSharedLegacyID
    }

    static func evaluate(_ candidate: ChapterOfflineCandidate, contentID: String, mediaKind: String,
                         downloadsRoot: URL) -> ChapterOfflineState? {
        // A book row carries the badge; its chapters stay unmarked, exactly like the synchronous rule.
        if candidate.isBookChapter { return nil }
        if candidate.isLocal { return .local }
        let primaryDir = directory(contentID: contentID, directoryChapterID: candidate.directoryChapterID,
                                   downloadsRoot: downloadsRoot)
        if isDownloadedDirectory(primaryDir, mediaKind: mediaKind) {
            return .downloaded
        }
        for legacyChapterID in candidate.legacyDirectoryChapterIDs {
            let dir = directory(contentID: contentID, directoryChapterID: legacyChapterID,
                                downloadsRoot: downloadsRoot)
            let isShared = candidate.sharedLegacyDirectoryChapterIDs.contains(legacyChapterID)
            if legacyDirectoryMatches(dir, chapterURL: candidate.chapterURL, isSharedLegacyID: isShared),
               isDownloadedDirectory(dir, mediaKind: mediaKind) {
                return .downloaded
            }
        }
        return nil
    }

    private static func isDownloadedDirectory(_ dir: URL, mediaKind: String) -> Bool {
        if mediaKind == "VIDEO" {
            let manifestFile = dir.appendingPathComponent(DownloadManifests.video)
            guard let data = try? Data(contentsOf: manifestFile),
                  let manifest = try? JSONDecoder().decode(VideoManifest.self, from: data),
                  manifest.version == 1, manifest.file.hasPrefix("video."),
                  FileManager.default.fileExists(atPath: dir.appendingPathComponent(manifest.file).path) else {
                return false
            }
            return true
        }
        let manifest = mediaKind == "NOVEL" ? DownloadManifests.novel : DownloadManifests.chapter
        if mediaKind != "NOVEL" && ReaderDownloadStore.isKnownInvalid(in: dir) { return false }
        if FileManager.default.fileExists(atPath: dir.appendingPathComponent(VisibleMangaStorage.marker).path) {
            guard let publicFolder = try? VisibleMangaStorage.folder(for: dir),
                  VisibleMangaStorage.isDirectory(publicFolder) else { return false }
        }
        return FileManager.default.fileExists(atPath: dir.appendingPathComponent(manifest).path)
    }

    static func evaluate(_ candidates: [ChapterOfflineCandidate], contentID: String, mediaKind: String,
                         downloadsRoot: URL) -> [String: ChapterOfflineState] {
        var result: [String: ChapterOfflineState] = [:]
        result.reserveCapacity(candidates.count)
        for candidate in candidates {
            if let state = evaluate(candidate, contentID: contentID, mediaKind: mediaKind, downloadsRoot: downloadsRoot) {
                result[candidate.chapterID] = state
            }
        }
        return result
    }
}

/// Offline marks of the rows on screen. A row asks as it appears; rows arriving together are checked in one batch off
/// the main actor, so a long directory is never scanned whole and a row's body only reads the published snapshot.
@MainActor
@Observable
final class ChapterOfflineIndex {
    struct Context: Equatable, Sendable {
        let contentID: String
        let mediaKind: String
        let downloadsRoot: URL
    }
    typealias Evaluate = @Sendable ([ChapterOfflineCandidate], Context) async -> [String: ChapterOfflineState]

    private(set) var states: [String: ChapterOfflineState] = [:]
    @ObservationIgnored private var context: Context?
    @ObservationIgnored private var requested: [String: ChapterOfflineCandidate] = [:]
    @ObservationIgnored private var visible = Set<String>()
    @ObservationIgnored private var checked = Set<String>()
    @ObservationIgnored private var pending = Set<String>()
    /// A check started before the last [refresh] must not publish: files or downloads may have changed since.
    @ObservationIgnored private var generation = 0
    @ObservationIgnored private var task: Task<Void, Never>?
    @ObservationIgnored private let evaluate: Evaluate

    init(evaluate: @escaping Evaluate = ChapterOfflineIndex.checkFiles) {
        self.evaluate = evaluate
    }

    nonisolated private static let checkFiles: Evaluate = { candidates, context in
        await Task.detached(priority: .userInitiated) {
            ChapterOfflineValidator.evaluate(candidates, contentID: context.contentID, mediaKind: context.mediaKind,
                                             downloadsRoot: context.downloadsRoot)
        }.value
    }

    func appeared(_ candidate: ChapterOfflineCandidate) {
        let id = candidate.chapterID
        visible.insert(id)
        if requested[id] != candidate {
            requested[id] = candidate
            checked.remove(id)
        }
        guard !checked.contains(id) else { return }
        pending.insert(id)
        schedule()
    }

    func disappeared(_ chapterID: String) {
        visible.remove(chapterID)
        pending.remove(chapterID)
    }

    /// Downloads, the listing or the files may have changed: rows on screen are checked again and keep their mark
    /// until the answer arrives; everything else is forgotten and checked when it next appears.
    func refresh(_ context: Context) {
        if self.context?.contentID != context.contentID { states = [:] }
        self.context = context
        generation += 1
        task?.cancel()
        task = nil
        checked = []
        requested = requested.filter { visible.contains($0.key) }
        let kept = states.filter { visible.contains($0.key) }
        if kept != states { states = kept }
        pending = visible
        schedule()
    }

    private func schedule() {
        guard task == nil, context != nil, !pending.isEmpty else { return }
        let token = generation
        task = Task { [weak self] in
            // Rows laid out in the same pass join one batch.
            await Task.yield()
            guard let self, token == self.generation, let context = self.context else { return }
            let batch = self.pending.compactMap { self.requested[$0] }
            self.pending = []
            // Every waiting row left the screen during the yield.
            guard !batch.isEmpty else { self.task = nil; return }
            let result = await self.evaluate(batch, context)
            guard token == self.generation else { return }
            var next = self.states
            for candidate in batch where self.requested[candidate.chapterID] == candidate {
                next[candidate.chapterID] = result[candidate.chapterID]
                self.checked.insert(candidate.chapterID)
            }
            if next != self.states { self.states = next }
            self.task = nil
            self.schedule()
        }
    }
}

/// Episode-number lookup built once per tracking update, keeping the first positive episode for a rounded number.
struct TrackingEpisodeNumberIndex<Episode> {
    private var byNumber: [Int: Episode] = [:]

    init() {}

    init<Number: BinaryFloatingPoint>(episodes: [Episode], number: (Episode) -> Number) {
        for episode in episodes {
            guard let key = Self.key(number(episode)) else { continue }
            if byNumber[key] == nil { byNumber[key] = episode }
        }
    }

    func match<Number: BinaryFloatingPoint>(number: Number) -> Episode? {
        guard let key = Self.key(number) else { return nil }
        return byNumber[key]
    }

    /// The positive rounded episode number; nil for NaN, infinities and values outside `Int`.
    private static func key<Number: BinaryFloatingPoint>(_ value: Number) -> Int? {
        guard value.isFinite, let key = Int(exactly: value.rounded()), key > 0 else { return nil }
        return key
    }
}
