import Foundation
import KototoroShared
import Observation

/// Observed property by property: a view redraws only when a value its body read changes, not on every update
/// check, progress report or records refresh the way `ObservableObject` redrew every subscriber.
@MainActor
@Observable
final class LibraryModel {
    /// The app's one library: the scene and the background sync share it, so the database is opened once.
    static let shared = LibraryModel()

    let trackingAccounts = TrackingAccountsModel()
    let googleDrive = GoogleDriveSyncModel()
    private(set) var categories: [IosCategory] = []
    private(set) var isLoading = true
    private(set) var error: String?
    private(set) var schemaVersion: Int32?
    /// Shared with the browse tab once the database is open; nil until then.
    private(set) var library: IosLibrary?
    private(set) var favourites: [IosLibraryEntry] = [] {
        didSet {
            favouriteIndex = LibraryCollectionIndex(entries: favourites, mediaKind: { $0.content.mediaKind },
                                                     categoryIDs: { $0.categoryIds.map(\.int32Value) })
            favouriteKeys = Set(favourites.map { ContentMarks.key($0.content) })
        }
    }
    /// Rebuilt only when favourites are replaced, not when a view, progress indicator or toolbar updates.
    private(set) var favouriteIndex = LibraryCollectionIndex<IosLibraryEntry>(
        mediaKind: { $0.content.mediaKind }, categoryIDs: { $0.categoryIds.map(\.int32Value) }
    )
    private(set) var favouriteKeys: Set<String> = []
    private(set) var history: [IosLibraryEntry] = []
    /// Last opened details per space, independent of the work offered for continued reading.
    private(set) var spaceArtwork: [String: IosSourceContent] = [:]
    private static let spaceArtworkKey = "space.artwork.ids"

    func recordSpaceVisit(_ content: IosSourceContent) {
        let content = content.withoutChapters
        spaceArtwork[content.mediaKind] = content
        spaceArtwork[""] = content
        var ids = UserDefaults.standard.dictionary(forKey: Self.spaceArtworkKey) as? [String: String] ?? [:]
        ids[content.mediaKind] = content.id
        ids[""] = content.id
        UserDefaults.standard.set(ids, forKey: Self.spaceArtworkKey)
    }

    private func restoreSpaceArtwork() async {
        guard let library else { return }
        let ids = UserDefaults.standard.dictionary(forKey: Self.spaceArtworkKey) as? [String: String] ?? [:]
        for (kind, id) in ids where spaceArtwork[kind] == nil {
            if let content = try? await library.storedContent(id: id), spaceArtwork[kind] == nil {
                spaceArtwork[kind] = content
            }
        }
    }

    private(set) var updates: [IosUpdate] = [] {
        didSet {
            var counts: [String: Int] = [:]
            for update in updates { counts[ContentMarks.key(update.content)] = Int(update.newChapters) }
            updateChapterCounts = counts
        }
    }
    private(set) var updateChapterCounts: [String: Int] = [:]
    private(set) var unseenUpdates: [IosSourceContent] = []
    /// The records tab counts unseen works, as Android does; chapter counters belong to each work.
    var unreadUpdatesCount: Int {
        unseenUpdates.filter { !AdultContentFilter.hides($0, in: .feed) }.count
    }
    private(set) var isCheckingUpdates = false
    /// The running check's counts (Android's checking notification); nil before the first report and when idle.
    private(set) var updateProgress: IosUpdateProgress?
    private(set) var updateSummary: String?
    private(set) var recordsRevision = 0
    /// Bumped after a backup or sync merge, which may also change source switches, pins and order.
    private(set) var mergeRevision = 0
    private(set) var missingSources: [IosMissingSource] = []

    func refreshMissingSources(installed: [String]) async {
        guard let library else { return }
        do {
            let result = try await library.recovery.missing(installedSources: installed)
            if missingSources != result {
                missingSources = result
            }
        }
        catch { self.error = error.localizedDescription }
    }

    /// Opens the database once; a background launch syncs through it without loading the UI's records.
    func open() throws {
        guard library == nil else { return }
        let directory = try FileManager.default.url(
            for: .applicationSupportDirectory,
            in: .userDomainMask,
            appropriateFor: nil,
            create: true
        ).appendingPathComponent("Kototoro", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        library = try IosLibrary(databasePath: directory.appendingPathComponent("library.db").path)
        library?.setMarkDuplicateChaptersRead(enabled: UserDefaults.standard.bool(forKey: "tracker_mark_duplicates_read"))
    }

    func load() async {
        isLoading = true
        error = nil
        defer { isLoading = false }
        do {
            try open()
            guard let library else { return }
            categories = try await library.categories()
            schemaVersion = library.schemaVersion
            try await refreshRecords()
            await restoreSpaceArtwork()
        } catch {
            self.error = error.localizedDescription
        }
    }

    func addCategory(_ title: String) async -> Bool {
        guard let library, !isLoading else { return false }
        isLoading = true
        error = nil
        defer { isLoading = false }
        do {
            try await library.addCategory(title: title)
            categories = try await library.categories()
            return true
        } catch {
            self.error = error.localizedDescription
            return false
        }
    }

    func renameCategory(_ id: Int32, to title: String) async -> Bool {
        await editCategories { try await $0.renameCategory(id: id, title: title) }
    }

    func removeCategory(_ id: Int32) async -> Bool {
        await editCategories { try await $0.removeCategory(id: id) }
    }

    /// Deletes the category and unfavourites its works everywhere, including their other categories.
    func removeCategoryWithWorks(_ id: Int32) async -> Bool {
        await editCategories { try await $0.removeCategoryWithWorks(id: id) }
    }

    func removeFavourites(_ contents: [IosSourceContent]) async -> Bool {
        guard !contents.isEmpty else { return true }
        return await editCategories { try await $0.removeFavourites(contents: contents) }
    }

    func saveCategoryLayout(_ ordered: [IosCategory], visible: Set<Int32>) async -> Bool {
        await editCategories {
            try await $0.saveCategoryLayout(orderedIds: ordered.map { KotlinInt(value: $0.id) },
                                            visibleIds: visible.map { KotlinInt(value: $0) })
        }
    }

    private func editCategories(_ edit: (IosLibrary) async throws -> Void) async -> Bool {
        guard let library else { return false }
        error = nil
        do {
            try await edit(library)
            try await refreshRecords()
            return true
        } catch {
            self.error = error.localizedDescription
            return false
        }
    }

    func refresh() async {
        do { try await refreshRecords() }
        catch { self.error = error.localizedDescription }
    }

    /// Reloads everything a restore or sync merge can change, source settings included (see `mergeRevision`).
    func refreshAfterMerge() async {
        await refresh()
        mergeRevision += 1
    }

    private func refreshRecords() async throws {
        guard let library else { return }
        favourites = try await library.favourites()
        SpotlightLibraryIndex.sync(favourites: favourites)
        history = try await library.history()
        updates = try await library.updates()
        unseenUpdates = try await library.unseenUpdates()
        categories = try await library.categories()
        recordsRevision += 1
    }

    func setFavourite(_ content: IosSourceContent, favourite: Bool) async throws {
        guard let library else { throw CancellationError() }
        try await library.setFavourite(content: content, favourite: favourite)
        try await refreshRecords()
    }

    func updateCategories(_ contents: [IosSourceContent], changes: [Int32: Bool]) async throws {
        guard let library else { throw CancellationError() }
        try await library.updateCategories(contents: contents,
            included: changes.filter { $0.value }.keys.map { KotlinInt(value: $0) },
            excluded: changes.filter { !$0.value }.keys.map { KotlinInt(value: $0) })
        try await refreshRecords()
    }

    func removeHistory(_ content: IosSourceContent) async {
        do { try await library?.removeHistory(content: content); try await refreshRecords() }
        catch { self.error = error.localizedDescription }
    }

    /// Android's feed "mark all read": clears every unread update and new-chapter badge, keeping history.
    func markAllUpdatesRead() async {
        do { try await library?.markAllUpdatesRead(); try await refreshRecords() }
        catch { self.error = error.localizedDescription }
    }

    func markUpdateSeen(_ event: IosTimelineEvent) async throws {
        guard let library else { return }
        try await library.markUpdateSeen(event: event)
        unseenUpdates = try await library.unseenUpdates()
    }

    func checkUpdates(_ sources: IosSources) async {
        _ = await checkUpdatesReport(sources)
    }

    /// The check with its report, for the background refresh's notification; nil while one runs or on failure.
    func checkUpdatesReport(_ sources: IosSources, respectSchedule: Bool = false) async -> IosUpdateReport? {
        guard let library, !isCheckingUpdates else { return nil }
        isCheckingUpdates = true
        updateProgress = nil
        defer { isCheckingUpdates = false; updateProgress = nil }
        do {
            // A check the user asked for goes on in the background with the system's progress; the scheduled
            // refresh already runs in the system's background time and may not ask for more.
            let report = try await ContinuedWork.run("updates-check", title: String(localized: "正在检查更新"),
                                                     userInitiated: !respectSchedule) { work in
                let listener = MainThreadUpdateProgress { [weak self] progress in
                    guard let self, self.isCheckingUpdates else { return }
                    self.updateProgress = progress
                    work.progress(progress.checked, of: progress.total, subtitle: Self.updateCounts(progress))
                }
                return try await library.checkUpdates(sources: sources, respectSchedule: respectSchedule,
                                                      skipCompleted: UserDefaults.standard.bool(forKey: "tracker_skip_completed"),
                                                      listener: listener)
            }
            updateSummary = String(localized: "已检查 \(report.checked) 部，\(report.withUpdates) 部有更新，\(report.failed) 部失败")
            if report.skipped > 0 {
                updateSummary = (updateSummary ?? "") + String(localized: "，\(report.skipped) 部已跳过")
            }
            try await refreshRecords()
            return report
        } catch { self.error = error.localizedDescription; return nil }
    }

    /// Android's checking line: works checked so far, then new chapters, failures and skipped works.
    static func updateCounts(_ progress: IosUpdateProgress) -> String {
        String(localized: "\(progress.checked)/\(progress.total) · 新章节：\(progress.newChapters) · 失败：\(progress.failed) · 跳过：\(progress.skipped)")
    }

    func dismissUpdateSummary() { updateSummary = nil }
}
