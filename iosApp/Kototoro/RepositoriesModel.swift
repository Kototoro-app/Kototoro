import UIKit
import Combine
import Observation
import CryptoKit
import Foundation
import KototoroShared

private struct ManagementResult: Decodable { let managementVersion: Int; let installed: [InstalledExtension] }

struct BatchInstallResult: Identifiable {
    let id: String
    let title: String
    let error: String?
}

struct BatchUpdateProgress: Equatable {
    let completed: Int
    let total: Int
    let currentTitle: String
    let failedCount: Int
}

enum RepositoryImportResult {
    case saved(kind: String, repositoryKey: String?, packageIDs: [String])
    case directJar(URL)
    // TVBox imports can enable sites and fetch child repositories; detection must never do that on its own.
    case confirmVideo(URL)
    case chooseKind(URL)
}

/// Observed property by property: a status line or a progress step redraws only the views that show it.
@MainActor
@Observable
final class RepositoriesModel {
    /// The app's one extension manager, like `LibraryModel.shared` and `SourcesModel.shared`: built once, not each
    /// time the scene's root view is initialized.
    static let shared = RepositoriesModel()

    private(set) var saved: [IosRepository] = []
    private(set) var catalogs: [String: IosRepositoryCatalog] = [:] { didSet { rebuildRows() } }
    private(set) var repositoryErrors: [String: String] = [:]
    private(set) var isRefreshing = false
    private(set) var activeID: String? { didSet { rebuildRows() } }
    private(set) var error: String?
    private(set) var status: String?
    private(set) var busy = false
    private(set) var installed: [InstalledExtension] = [] { didSet { rebuildRows() } }
    private(set) var rows: [ExtensionSummary] = []
    private(set) var updatesCount: Int = 0
    private(set) var batchProgress: BatchUpdateProgress?
    private(set) var batchResults: [BatchInstallResult] = []
    private(set) var availableLanguages: [String] = []
    private(set) var repositoryRows: [String: [ExtensionSummary]] = [:]
    private(set) var siteIndex = InstalledSiteIndex()
    // Plumbing that no view reads.
    @ObservationIgnored private var store: IosRepositories?
    @ObservationIgnored private weak var sources: SourcesModel?
    @ObservationIgnored private var displayMetadata = RepositoriesModel.readDisplayMetadata()
    @ObservationIgnored private var hasInstalledSnapshot = false
    @ObservationIgnored private var batchCancelled = false
    private static let lastCheckKey = "extensions.lastCheckTimestamp"
    private static let checkInterval: TimeInterval = 12 * 3600

    nonisolated static func key(_ repository: IosRepository) -> String { repository.kind + ":" + repository.url }
    nonisolated static func key(_ catalog: IosRepositoryCatalog) -> String { catalog.kind + ":" + catalog.url }

    /// A downloaded catalog with its extensions already read out of Kotlin, both produced off the main actor.
    private struct ParsedCatalog {
        /// The `catalogs` key the entries were built for: the saved repository's key on refresh, which can differ
        /// from the catalog's own normalized key, else the catalog's.
        let key: String
        let catalog: IosRepositoryCatalog
        let entries: [CatalogExtension]
    }

    /// Swift copies of each catalog's extensions, by repository key. Reading them from Kotlin bridges every string
    /// and list of every extension, so it happens once per download instead of on every row rebuild.
    private var catalogEntries: [String: [CatalogExtension]] = [:]

    /// Number of extensions a saved repository lists, without bridging its Kotlin rows.
    func extensionCount(_ repository: IosRepository) -> Int? {
        let key = Self.key(repository)
        guard let catalog = catalogs[key] else { return nil }
        return catalogEntries[key]?.count ?? catalog.extensions.count
    }

    /// Stores a fetched catalog; the entries are set first because `catalogs` rebuilds the rows.
    private func adopt(_ parsed: ParsedCatalog) {
        catalogEntries[parsed.key] = parsed.entries
        catalogs[parsed.key] = parsed.catalog
    }

    /// [key] becomes each entry's `repositoryID`, which installation looks up in `catalogs`.
    private nonisolated static func entries(of catalog: IosRepositoryCatalog, key: String) -> [CatalogExtension] {
        let isCuratedSiteIconCatalog = MarketRecommendationEvidence.isOwnedParserIndex(
            ecosystem: catalog.kind, packageName: "org.skepsun.kototoro.parsers", repositoryID: key)
        return catalog.extensions.map { item in
            CatalogExtension(packageName: item.id, ecosystem: catalog.kind, title: item.title,
                             version: item.version, versionCode: item.versionCode, languages: item.languages,
                             sourceNames: item.sourceNames, isAdult: item.isAdult,
                             repositoryID: key, repositoryTitle: catalog.title,
                             iconURL: Self.resourceURL(item.iconUrl, catalog: catalog),
                             sourceKeys: item.sourceKeys(kind: catalog.kind),
                             sites: item.catalogSources(kind: catalog.kind).map {
                                MarketSiteMetadata(title: $0.name, locale: $0.locale, homeURL: $0.homeUrl,
                                                   runtimeKey: $0.runtimeKey, contentType: $0.contentType,
                                                   iconURL: MarketIconLink.resolve($0.iconUrl, homepage: $0.homeUrl,
                                                       repositoryBase: catalog.resourceBaseUrl,
                                                       allowSiteOrigin: isCuratedSiteIconCatalog &&
                                                           item.id == "org.skepsun.kototoro.parsers"))
                             })
        }
    }

    private func rebuildRows() {
        var entries: [CatalogExtension] = []
        var byRepository: [String: [ExtensionSummary]] = [:]
        for (key, catalog) in catalogs {
            let available = catalogEntries[key] ?? Self.entries(of: catalog, key: key)
            entries += available
            byRepository[key] = ExtensionIndex.summaries(installed: installed, available: available,
                                                        activeID: activeID, metadata: displayMetadata)
                .filter { $0.available != nil }
        }
        siteIndex = InstalledSiteIndex(installed: installed, entries: entries)
        repositoryRows = byRepository
        rows = ExtensionIndex.summaries(installed: installed, available: entries,
                                        activeID: activeID, metadata: displayMetadata)
        updatesCount = rows.filter { $0.state == .update }.count
        var langCodes = Set(rows.flatMap(\.languages))
        langCodes.remove("multi")
        langCodes.remove("")
        if rows.contains(where: \.isMultilingual) { langCodes.insert("all") }
        let preferred = ["zh", "en", "ja", "ko", "all"]
        availableLanguages = preferred.filter(langCodes.contains) + langCodes.subtracting(preferred).sorted {
            ExtensionLanguage.title($0).localizedStandardCompare(ExtensionLanguage.title($1)) == .orderedAscending
        }
        let next = Dictionary(uniqueKeysWithValues: rows.filter { $0.installed != nil }.map { row in
            (row.id, ExtensionDisplayMetadata(title: row.title, languages: row.languages,
                                               sourceNames: row.sourceNames, iconURL: row.iconURL))
        })
        if hasInstalledSnapshot && next != displayMetadata {
            displayMetadata = next
            if let file = try? Self.displayMetadataFile(), let data = try? JSONEncoder().encode(next) {
                try? data.write(to: file, options: .atomic)
            }
        }
    }

    private static func displayMetadataFile() throws -> URL {
        let directory = try NativeSourceTransport.dataDirectory
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        return directory.appendingPathComponent("extension-display.json")
    }
    private static func readDisplayMetadata() -> [String: ExtensionDisplayMetadata] {
        guard let file = try? displayMetadataFile(), let data = try? Data(contentsOf: file) else { return [:] }
        return (try? JSONDecoder().decode([String: ExtensionDisplayMetadata].self, from: data)) ?? [:]
    }

    private nonisolated static func resourceURL(_ path: String, catalog: IosRepositoryCatalog) -> URL? {
        guard !path.isEmpty, let url = URL(string: catalog.resolve(path: path)),
              ["http", "https"].contains(url.scheme ?? "") else { return nil }
        return url
    }

    func attach(library: IosLibrary?, sources: SourcesModel) { if let library { store = IosRepositories(library: library) }; self.sources = sources }
    func reportError(_ message: String) { error = message }
    /// A request cancelled because its view went away (navigation, a repeated link) is not a failure to show.
    private func report(_ error: Error) {
        if !Self.isCancellation(error) { self.error = error.localizedDescription }
    }
    private static func isCancellation(_ error: Error) -> Bool {
        error is CancellationError || (error as? URLError)?.code == .cancelled
    }
    func clearMessage() { error = nil; status = nil }
    func load(preserveMessage: Bool = false) async {
        guard !isRefreshing, !busy else { return }
        isRefreshing = true
        defer { isRefreshing = false }
        if !preserveMessage { error = nil }
        do {
            saved = try await store?.saved() ?? []
            if NativeSourceTransport.isAvailable { try await manage(["managementVersion": 1, "operation": "list"]) }
        } catch { report(error) }
        // Fetch repository catalogs concurrently in parallel rather than sequentially; download, decoding and the
        // Swift copies of the rows all run off the main actor, which only stores the results.
        let store = self.store
        await withTaskGroup(of: (IosRepository, Result<ParsedCatalog, Error>).self) { group in
            for repository in saved {
                group.addTask {
                    do {
                        guard let store else { throw CancellationError() }
                        let link = try RepositoryLink.parse(repository.url, defaultKind: repository.kind)
                        let fetched = try await Self.fetchCatalog(link, store: store,
                                                                  key: Self.key(repository))
                        return (repository, .success(fetched))
                    } catch {
                        return (repository, .failure(error))
                    }
                }
            }
            for await (repository, result) in group {
                let key = Self.key(repository)
                switch result {
                case .success(let fetched):
                    do {
                        guard let store = self.store else { break }
                        try await store.save(catalog: fetched.catalog, fingerprint: self.fingerprint(fetched.catalog))
                        self.adopt(fetched)
                        self.repositoryErrors[key] = nil
                    } catch {
                        self.repositoryErrors[key] = error.localizedDescription
                    }
                case .failure(let error):
                    if !Self.isCancellation(error) {
                        self.repositoryErrors[key] = error.localizedDescription
                    }
                }
            }
        }
        if let updatedSaved = try? await store?.saved() { saved = updatedSaved }
    }
    /// The 仓库 tab's 检查更新: fetches every repository, then replaces the last action's message (an earlier
    /// “已添加…” would otherwise stay as if it were the result) with what the check found.
    func checkForUpdates() async {
        guard !isRefreshing, !busy else { return }
        status = nil
        await load()
        guard error == nil else { return }
        let checked = saved.count
        let failed = saved.reduce(0) { repositoryErrors[Self.key($1)] == nil ? $0 : $0 + 1 }
        let updates = rows.reduce(0) { $1.state == .update ? $0 + 1 : $0 }
        status = if failed > 0 {
            String(localized: "已检查 \(checked) 个仓库，\(failed) 个无法刷新")
        } else if updates > 0 {
            String(localized: "已检查 \(checked) 个仓库，\(updates) 个扩展可更新")
        } else {
            String(localized: "已检查 \(checked) 个仓库，扩展均为最新")
        }
    }

    /// [title] names an Apple CMS site; TVBox configurations carry their own site names.
    func importLink(_ text: String, kind: String, title: String = "") async -> RepositoryImportResult? {
        guard !busy else { return nil }
        busy = true; error = nil; status = nil
        defer { busy = false }
        do {
            var text = text
            if RepositoryLink.resolvesCloudstreamShortcode(text, kind: kind) {
                text = try await Self.resolveCloudstreamShortcode(text)
            } else if kind == RepositoryLink.automatic, RepositoryLink.isCloudstreamShortcode(text) {
                // Not an address; it may be a Cloudstream shortcode, which is only resolved once the type says so.
                throw CloudstreamShortcodeHint()
            }
            let link = try RepositoryLink.parse(text, defaultKind: kind)
            if link.url.pathExtension.lowercased() == "jar", link.kind != "TVBOX" {
                return .directJar(link.url)
            }
            if link.kind == RepositoryLink.automatic, store?.isCmsEndpoint(url: link.url.absoluteString) == true {
                return .confirmVideo(link.url)
            }
            if link.kind == "TVBOX" {
                status = try await sources?.importSource(url: link.url.absoluteString,
                                                         title: title.trimmingCharacters(in: .whitespacesAndNewlines))
                return status == nil ? nil : .saved(kind: link.kind, repositoryKey: nil, packageIDs: [])
            }
            let parsed: ParsedCatalog
            do {
                parsed = try await fetch(link)
            } catch RepositoryDetectionError.ambiguous {
                return .chooseKind(link.url)
            } catch RepositoryDetectionError.video {
                return .confirmVideo(link.url)
            }
            let fetched = parsed.catalog
            guard let store else { throw CancellationError() }
            try Task.checkCancellation()
            let key = parsed.key
            let wasAlreadySaved = try await store.saved().contains { Self.key($0) == key }
            try await store.save(catalog: fetched, fingerprint: fingerprint(fetched))
            adopt(parsed)
            repositoryErrors[key] = nil
            saved = try await store.saved()
            status = String(localized: "已添加 \(fetched.title)，共 \(parsed.entries.count) 个扩展")
            let candidates = (repositoryRows[key] ?? []).filter {
                $0.installed == nil && $0.available?.sites.isEmpty == true
            }
            let shouldOfferInstall = !wasAlreadySaved && fetched.kind == "JAR" &&
                !NativeSourceTransport.isFixtureRuntime && parsed.entries.allSatisfy { $0.sourceNames.isEmpty }
            return .saved(kind: fetched.kind, repositoryKey: key, packageIDs: shouldOfferInstall ? candidates.map(\.id) : [])
        } catch {
            report(error)
            return nil
        }
    }

    func installDirectJar(_ url: URL) async {
        guard !busy, !NativeSourceTransport.isFixtureRuntime else { return }
        busy = true
        do {
            status = String(localized: "正在下载 \(url.lastPathComponent)…")
            let (temporary, response) = try await URLSession.shared.download(from: GitHubMirror.rewrite(url))
            defer { try? FileManager.default.removeItem(at: temporary) }
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                throw InstallDownloadError(url: url, statusCode: (response as? HTTPURLResponse)?.statusCode)
            }
            let size = try temporary.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
            guard size > 0 && size <= 128 * 1024 * 1024 else { throw URLError(.dataLengthExceedsMaximum) }
            let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            defer { try? FileManager.default.removeItem(at: folder) }
            let file = folder.appendingPathComponent(url.lastPathComponent)
            try FileManager.default.moveItem(at: temporary, to: file)
            busy = false
            await installFile(file)
        } catch {
            busy = false
            report(error)
        }
    }

    func open(_ repository: IosRepository) async {
        guard !busy, !isRefreshing else { return }
        clearMessage()
        isRefreshing = true
        defer { isRefreshing = false }
        await refresh(repository)
    }
    private func refresh(_ repository: IosRepository) async {
        let key = Self.key(repository)
        do {
            guard let store else { throw CancellationError() }
            let fetched = try await fetch(RepositoryLink.parse(repository.url, defaultKind: repository.kind), key: key)
            try await store.save(catalog: fetched.catalog, fingerprint: fingerprint(fetched.catalog))
            adopt(fetched)
            repositoryErrors[key] = nil
            saved = try await store.saved()
        } catch let error where !Self.isCancellation(error) { repositoryErrors[key] = error.localizedDescription }
        catch {}
    }
    func remove(_ repository: IosRepository) async {
        guard !busy, !isRefreshing else { return }
        busy = true; error = nil; status = String(localized: "正在移除仓库…")
        defer { busy = false }
        do {
            try await store?.remove(repository: repository)
            saved = try await store?.saved() ?? []
            catalogEntries[Self.key(repository)] = nil
            catalogs[Self.key(repository)] = nil
            repositoryErrors[Self.key(repository)] = nil
            status = String(localized: "已移除 \(repository.title)")
        }
        catch { report(error) }
    }
    func install(_ row: ExtensionSummary) async {
        guard row.permitsInstallation,
              let candidate = row.available, let catalog = catalogs[candidate.repositoryID],
              let item = catalog.extensions.first(where: { $0.id == row.packageName }) else { return }
        await install(item, catalog: catalog)
    }
    private func performInstall(_ extensionItem: IosExtension, catalog: IosRepositoryCatalog) async throws {
        guard let url = Self.resourceURL(extensionItem.url, catalog: catalog) else { throw URLError(.badURL) }
        status = String(localized: "正在下载 \(extensionItem.title)…")
        // URLSession downloads to disk; do not buffer large APKs on the UI thread. GitHub downloads go through the
        // chosen mirror (Android's `github_mirror`).
        let (temp, response) = try await URLSession.shared.download(from: GitHubMirror.rewrite(url))
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            let code = (response as? HTTPURLResponse)?.statusCode
            throw InstallDownloadError(url: url, statusCode: code)
        }
        let size = try temp.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
        guard size > 0 && size <= 128 * 1024 * 1024 else { throw URLError(.dataLengthExceedsMaximum) }
        let incoming = try NativeSourceTransport.dataDirectory.appendingPathComponent("incoming", isDirectory: true)
        try FileManager.default.createDirectory(at: incoming, withIntermediateDirectories: true)
        let file = incoming.appendingPathComponent(UUID().uuidString + ".archive")
        try FileManager.default.moveItem(at: temp, to: file)
        defer { try? FileManager.default.removeItem(at: file) }
        let hash = try await Task.detached { () throws -> String in
            SHA256.hash(data: try Data(contentsOf: file, options: .mappedIfSafe)).map { String(format: "%02x", $0) }.joined()
        }.value
        if let expected = extensionItem.artifactSha256, expected.lowercased() != hash {
            throw RepositoryArtifactMismatch()
        }
        // Android builds (APK or DEX-only plugin JAR) are converted to JVM bytecode on the device by the
        // interpreter-only embedded JVM: large parser plugins take minutes, so say so and keep the app awake.
        let megabytes = max(1, size / 1_048_576)
        status = size > 1_048_576
            ? String(localized: "正在转换并安装 \(extensionItem.title)（\(megabytes) MB，请保持应用在前台）…")
            : String(localized: "正在转换、校验并安装 \(extensionItem.title)…")
        try await manage(["managementVersion": 1, "operation": "install", "path": file.path,
                          "sha256": hash, "packageName": extensionItem.id, "versionCode": extensionItem.versionCode,
                          "ecosystem": catalog.kind])
    }

    private func install(_ extensionItem: IosExtension, catalog: IosRepositoryCatalog) async {
        guard !NativeSourceTransport.isFixtureRuntime else {
            error = NativeSourceTransport.fixtureInstallationMessage
            return
        }
        guard !busy else { return }
        busy = true; error = nil
        activeID = InstalledExtension.identity(ecosystem: catalog.kind, package: extensionItem.id)
        defer { busy = false; activeID = nil }
        do {
            // Long conversions keep running when the user switches away.
            try await ContinuedWork.run("extension-install", title: String(localized: "正在安装扩展"),
                                        subtitle: extensionItem.title) { _ in
                try await performInstall(extensionItem, catalog: catalog)
            }
            try await sources?.runtime?.sourcesChanged(); await sources?.load()
            status = String(localized: "\(extensionItem.title) 已安装")
        } catch { report(error) }
    }

    func cancelBatchUpdate() {
        batchCancelled = true
    }

    /// Updates the rows with [ids], the ones the list shows under its filters, or every update when nil: the button
    /// sits beside the filtered count, so it must not install updates that the filters hide. The rows are this
    /// model's current ones, so a refresh between drawing the list and the tap installs what is offered now.
    func updateAll(_ ids: Set<String>? = nil) async {
        await installBatch(rows.filter { row in
            row.state == .update && row.permitsInstallation && (ids?.contains(row.id) ?? true)
        },
                           operation: String(localized: "更新"),
                           progressTitle: String(localized: "正在更新扩展"))
    }

    /// One serialized pipeline owns installation, status, cancellation and per-package retry evidence.
    func installMissing(_ requested: [ExtensionSummary]) async {
        await installBatch(requested, operation: String(localized: "安装"), progressTitle: String(localized: "正在安装扩展"))
    }

    private func installBatch(_ requested: [ExtensionSummary], operation: String, progressTitle: String) async {
        guard !busy && !isRefreshing && batchProgress == nil else { return }
        var seen = Set<String>()
        let pending = requested.filter { $0.permitsInstallation && seen.insert($0.id).inserted }
        guard !pending.isEmpty else { return }
        guard !NativeSourceTransport.isFixtureRuntime else {
            error = NativeSourceTransport.fixtureInstallationMessage
            return
        }
        guard NativeSourceTransport.isAvailable else {
            error = String(localized: "当前构建未包含扩展运行时，无法安装扩展")
            return
        }
        busy = true
        error = nil
        batchCancelled = false
        batchResults = []
        defer { busy = false; activeID = nil; batchProgress = nil }
        await ContinuedWork.run("extension-batch", title: progressTitle,
                                subtitle: pending[0].title) { work in
            // The system's stop button ends the batch after the package in progress, like the in-app stop.
            work.onStop = { [weak self] in self?.batchCancelled = true }
            for row in pending {
                if batchCancelled || Task.isCancelled { break }
                batchProgress = BatchUpdateProgress(completed: batchResults.count, total: pending.count,
                    currentTitle: row.title, failedCount: batchResults.filter { $0.error != nil }.count)
                work.progress(batchResults.count, of: pending.count,
                              subtitle: "\(batchResults.count + 1)/\(pending.count) · \(row.title)")
                activeID = row.id
                do {
                    guard let candidate = row.available, let catalog = catalogs[candidate.repositoryID],
                          let item = catalog.extensions.first(where: { $0.id == row.packageName }) else {
                        throw URLError(.resourceUnavailable)
                    }
                    try await performInstall(item, catalog: catalog)
                    batchResults.append(BatchInstallResult(id: row.id, title: row.title, error: nil))
                } catch {
                    batchResults.append(BatchInstallResult(id: row.id, title: row.title,
                                                          error: error.localizedDescription))
                }
            }
        }
        // Re-enumerate even after a partial failure; an installed package alone does not prove source availability.
        do {
            try await manage(["managementVersion": 1, "operation": "list"])
            try await sources?.runtime?.sourcesChanged()
        }
        catch { report(error) }
        await sources?.load()
        let succeeded = batchResults.filter { $0.error == nil }.count
        let failed = batchResults.count - succeeded
        let counts = String(localized: "\(succeeded) 个成功，\(failed) 个失败，\(pending.count - batchResults.count) 个未处理")
        status = batchCancelled || Task.isCancelled ? String(localized: "已停止：\(counts)")
            : String(localized: "\(operation)完成：\(counts)")
        UINotificationFeedbackGenerator().notificationOccurred(failed > 0 ? .warning : .success)
    }

    func checkForUpdates(force: Bool = false) async -> Int {
        guard !isRefreshing && !busy else { return updatesCount }
        let now = Date().timeIntervalSince1970
        let last = UserDefaults.standard.double(forKey: Self.lastCheckKey)
        if !force && last > 0 && (now - last) < Self.checkInterval {
            return updatesCount
        }
        await load()
        UserDefaults.standard.set(now, forKey: Self.lastCheckKey)
        return updatesCount
    }
    func installFile(_ url: URL) async {
        guard !NativeSourceTransport.isFixtureRuntime else {
            error = NativeSourceTransport.fixtureInstallationMessage
            return
        }
        guard !busy else { return }
        busy = true; error = nil
        defer { busy = false }
        do {
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            let size = try url.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
            guard size > 0 && size <= 128 * 1024 * 1024 else { throw URLError(.dataLengthExceedsMaximum) }
            let incoming = try NativeSourceTransport.dataDirectory.appendingPathComponent("incoming", isDirectory: true)
            try FileManager.default.createDirectory(at: incoming, withIntermediateDirectories: true)
            let file = incoming.appendingPathComponent(UUID().uuidString + ".archive")
            try FileManager.default.copyItem(at: url, to: file)
            defer { try? FileManager.default.removeItem(at: file) }
            let hash = try await Task.detached { () throws -> String in
                SHA256.hash(data: try Data(contentsOf: file, options: .mappedIfSafe)).map { String(format: "%02x", $0) }.joined()
            }.value
            let stem = url.deletingPathExtension().lastPathComponent
                .replacingOccurrences(of: "[^A-Za-z0-9_.-]", with: "_", options: .regularExpression)
            let fallbackName = stem.isEmpty ? "local.plugin" : String(stem.prefix(200))
            status = String(localized: "正在转换、校验并安装 \(url.lastPathComponent)…")
            try await ContinuedWork.run("extension-install", title: String(localized: "正在安装扩展"),
                                        subtitle: url.lastPathComponent) { _ in
                try await manage(["managementVersion": 1, "operation": "install", "path": file.path,
                                  "sha256": hash, "packageName": fallbackName, "versionCode": 0, "ecosystem": ""])
            }
            try await sources?.runtime?.sourcesChanged(); await sources?.load()
            status = String(localized: "\(url.lastPathComponent) 已安装")
        } catch { report(error) }
    }
    func uninstall(_ item: InstalledExtension) async {
        guard !busy, !item.bundled else { return }
        busy = true; error = nil; activeID = item.id
        status = String(localized: "正在卸载扩展…")
        defer { busy = false; activeID = nil }
        do {
            try await manage(["managementVersion": 1, "operation": "uninstall",
                              "packageName": item.packageName, "ecosystem": item.ecosystem])
            try await sources?.runtime?.sourcesChanged(); await sources?.load()
            status = String(localized: "已卸载扩展")
        } catch { report(error) }
    }
    private func manage(_ request: [String: Any]) async throws {
        guard let runtime = sources?.runtime else { throw CancellationError() }
        let json = String(decoding: try JSONSerialization.data(withJSONObject: request), as: UTF8.self)
        let reply = try await runtime.manage(requestJson: json)
        let result = try JSONDecoder().decode(ManagementResult.self, from: Data(reply.utf8))
        guard result.managementVersion == 1 else { throw URLError(.cannotParseResponse) }
        hasInstalledSnapshot = true
        installed = result.installed
        SourceIconStore.shared.artifactsChanged(result.installed, prepare: request["operation"] as? String != "list")
    }

    /// Downloads and decodes [link] off the main actor. [key] is the `catalogs` key the result will be stored under
    /// (the saved repository's on refresh); a new import keys it by the catalog itself.
    private func fetch(_ link: RepositoryLink, key: String? = nil) async throws -> ParsedCatalog {
        guard let store else { throw CancellationError() }
        return try await Self.fetchCatalog(link, store: store, key: key)
    }

    /// Nonisolated, so the downloads, the copy into Kotlin, the decoding and the Swift copies of the rows never run
    /// on the main actor; only the caller's storing of the result does. The Kotlin calls here are synchronous and
    /// touch no shared state, which Kotlin/Native allows from any thread.
    private nonisolated static func fetchCatalog(_ link: RepositoryLink, store: IosRepositories,
                                                 key: String?) async throws -> ParsedCatalog {
        let catalog = try await decodeCatalog(link, store: store)
        try Task.checkCancellation()
        let key = key ?? Self.key(catalog)
        return ParsedCatalog(key: key, catalog: catalog, entries: entries(of: catalog, key: key))
    }

    private nonisolated static func decodeCatalog(_ link: RepositoryLink,
                                                  store: IosRepositories) async throws -> IosRepositoryCatalog {
        let path = link.url.pathComponents.filter { $0 != "/" }
        let automatic = link.kind == RepositoryLink.automatic
        if (link.kind == "JAR" || automatic) && link.url.host == "github.com" && path.count == 2 {
            guard path.allSatisfy({ !$0.isEmpty && $0.range(of: #"^[A-Za-z0-9_.-]+$"#, options: .regularExpression) != nil }),
                  let api = URL(string: "https://api.github.com/repos/\(path[0])/\(path[1])/releases/latest") else {
                throw URLError(.badURL)
            }
            let (bytes, _) = try await indexData(api)
            do {
                return try store.release(json: String(decoding: bytes, as: UTF8.self), url: link.url.absoluteString)
            } catch where automatic {
                throw RepositoryDetectionError.ambiguous
            }
        }
        let candidates = link.indexCandidates
        var last: Error = URLError(.fileDoesNotExist)
        var sawAmbiguousIndex = false
        for url in candidates {
            let bytes: Data, actual: URL
            do {
                (bytes, actual) = try await indexData(url)
            } catch let error as RepositoryHTTPError where error.status == 404 {
                last = error
                continue
            }
            try Task.checkCancellation()
            do {
                let normalizedUrl = Self.normalizeRepoURL(actual.absoluteString)
                // One download, including externally referenced lists; only the shared decoder decides the type.
                let resultFromIndex: IosRepositoryCatalog
                do {
                    resultFromIndex = try store.decode(bytes: store.bytesOf(data: bytes),
                                                       protobuf: url.pathExtension.lowercased() == "pb",
                                                       url: normalizedUrl, kind: link.kind)
                } catch where automatic {
                    throw RepositoryDetectionError.ambiguous
                }
                if automatic && resultFromIndex.kind == "TVBOX" { throw RepositoryDetectionError.video }
                var result = resultFromIndex
                if let external = result.externalList {
                    guard let target = URL(string: external, relativeTo: actual)?.absoluteURL else { throw URLError(.badURL) }
                    let (list, listURL) = try await indexData(target)
                    try Task.checkCancellation()
                    do {
                        result = try store.external(catalog: result, bytes: store.bytesOf(data: list),
                                                    protobuf: target.pathExtension.lowercased() == "pb",
                                                    url: listURL.absoluteString)
                    } catch where automatic {
                        throw RepositoryDetectionError.ambiguous
                    }
                }
                // A Cloudstream repo.json names its plugin lists; each adds its plugins to the catalog.
                for list in result.pluginLists {
                    guard let target = URL(string: list, relativeTo: actual)?.absoluteURL else { throw URLError(.badURL) }
                    let (data, listURL) = try await indexData(target)
                    try Task.checkCancellation()
                    result = try store.cloudstreamList(catalog: result, bytes: store.bytesOf(data: data),
                                                       url: listURL.absoluteString)
                }
                if automatic && (result.kind == RepositoryLink.automatic || result.extensions.isEmpty) {
                    throw RepositoryDetectionError.ambiguous
                }
                return result
            } catch RepositoryDetectionError.ambiguous {
                // Some hosts return a placeholder with HTTP 200 for missing files. Only move to the
                // next known candidate on inconclusive data, not on a transport or child-list error.
                sawAmbiguousIndex = true
            }
        }
        if sawAmbiguousIndex { throw RepositoryDetectionError.ambiguous }
        throw last
    }
    /// The repository address behind a Cloudstream shortcode: the official app's shorteners answer with a redirect,
    /// read here without following it (cutt.ly first, then Cloudstream's own).
    nonisolated static func resolveCloudstreamShortcode(_ code: String) async throws -> String {
        let trimmed = code.trimmingCharacters(in: .whitespacesAndNewlines)
        let session = URLSession(configuration: .ephemeral, delegate: RedirectBlocker(), delegateQueue: nil)
        defer { session.finishTasksAndInvalidate() }
        for base in ["https://cutt.ly/", "https://l.cloudstream.cf/"] {
            guard let url = URL(string: base + trimmed) else { continue }
            var request = URLRequest(url: url); request.timeoutInterval = 20
            guard let (_, response) = try? await session.data(for: request),
                  let location = (response as? HTTPURLResponse)?.value(forHTTPHeaderField: "Location"),
                  let target = URL(string: location), ["https", "http"].contains(target.scheme?.lowercased() ?? ""),
                  !location.hasPrefix("https://cutt.ly/404"),
                  location.trimmingCharacters(in: CharacterSet(charactersIn: "/")) != "https://cutt.ly" else { continue }
            return RepositoryLink.cloudstreamAddress(location) ?? location
        }
        throw CloudstreamShortcodeError()
    }

    private nonisolated static func indexData(_ url: URL) async throws -> (Data, URL) {
        guard ["https", "http"].contains(url.scheme ?? ""), url.user == nil, url.password == nil else { throw URLError(.badURL) }
        var request = URLRequest(url: url); request.timeoutInterval = 30
        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
        guard (200..<300).contains(http.statusCode) else { throw RepositoryHTTPError(status: http.statusCode) }
        guard data.count <= 20 * 1024 * 1024, let actual = response.url else { throw URLError(.dataLengthExceedsMaximum) }
        return (data, actual)
    }
    nonisolated static func normalizeRepoURL(_ urlString: String) -> String {
        var clean = urlString.trimmingCharacters(in: .whitespacesAndNewlines)
        for suffix in ["/index.min.json", "/index.json", "/index.pb", "/repo.json", "/plugins.json"] {
            if clean.hasSuffix(suffix) {
                clean = String(clean.dropLast(suffix.count))
            }
        }
        while clean.hasSuffix("/") && clean.count > 8 {
            clean = String(clean.dropLast())
        }
        return clean
    }
    private func fingerprint(_ catalog: IosRepositoryCatalog) -> String {
        let normUrl = Self.normalizeRepoURL(catalog.url)
        let key = catalog.signingKey.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if key.count == 64 && key.allSatisfy({ $0.isHexDigit }) {
            return key
        }
        let fallbackKey = key.isEmpty ? normUrl : key
        return SHA256.hash(data: Data(fallbackKey.utf8))
            .map { String(format: "%02x", $0) }.joined()
    }
}
private enum RepositoryDetectionError: Error { case ambiguous, video }

private struct CloudstreamShortcodeError: LocalizedError {
    var errorDescription: String? { String(localized: "找不到这个 Cloudstream 仓库短代码") }
}

private struct CloudstreamShortcodeHint: LocalizedError {
    var errorDescription: String? {
        String(localized: "这不是仓库地址。如果是 Cloudstream 仓库短代码，请先把类型选为 Cloudstream。")
    }
}

/// Leaves redirects unanswered, so a shortener's `Location` can be read.
private final class RedirectBlocker: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest) async -> URLRequest? { nil }
}

private struct RepositoryHTTPError: LocalizedError {
    let status: Int
    var errorDescription: String? { String(localized: "仓库返回 HTTP \(status)") }
}


/// A non-2xx download keeps the URL and status visible instead of the opaque NSURLErrorDomain -1011.
struct InstallDownloadError: LocalizedError {
    let url: URL
    let statusCode: Int?
    var errorDescription: String? {
        let code = statusCode.map(String.init) ?? "?"
        return String(localized: "下载失败（HTTP \(code)）：\(url.absoluteString)")
    }
}


private struct RepositoryArtifactMismatch: LocalizedError {
    var errorDescription: String? { String(localized: "插件文件与仓库清单不一致。请刷新仓库后重试。") }
}
