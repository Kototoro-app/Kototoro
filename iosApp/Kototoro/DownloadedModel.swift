import CryptoKit
import Foundation

/// A model that is downloaded in Settings and runs on the device.
struct DownloadedModel {
    enum Host: String, CaseIterable, Identifiable {
        case huggingFace = "Hugging Face"
        case modelScope = "ModelScope"

        var id: String { rawValue }
    }

    struct File {
        let name: String
        let size: Int64
        let sha256: String
        let huggingFace: String
        let modelScope: String

        func url(on host: Host) -> URL {
            URL(string: host == .huggingFace ? "https://huggingface.co/\(huggingFace)"
                : "https://www.modelscope.cn/models/\(modelScope)")!
        }
    }

    let id: String
    let name: String
    /// The folder in Application Support, which belongs to this model alone.
    let folder: String
    let files: [File]
    /// Pages that describe the parts of the model.
    let pages: [(title: String, url: URL)]

    var size: Int64 { files.reduce(0) { $0 + $1.size } }

    var directory: URL {
        URL.applicationSupportDirectory.appending(path: "Kototoro/\(folder)", directoryHint: .isDirectory)
    }

    func location(of file: File) -> URL { directory.appending(path: file.name) }

    /// Written once the files have been checked.
    fileprivate var marker: URL { directory.appending(path: "\(id).verified") }

    /// What the runtime prepares for the device; iOS may clear it.
    var cacheDirectory: URL { URL.cachesDirectory.appending(path: folder, directoryHint: .isDirectory) }

    var isInstalled: Bool {
        FileManager.default.fileExists(atPath: marker.path)
            && files.allSatisfy { FileManager.default.fileExists(atPath: location(of: $0).path) }
    }
}

/// The language model of offline translation, the same file as on Android.
enum OfflineTranslationModel {
    static let model = DownloadedModel(
        id: "gemma-4-E2B-it", name: "Gemma 4 E2B", folder: "translation-models",
        files: [.init(
            name: "gemma-4-E2B-it.litertlm", size: 2_481_831_936,
            sha256: "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415",
            huggingFace: "litert-community/gemma-4-E2B-it-litert-lm/resolve/c6a1202a829ddd234650c1adaebfa7215c935c8b/gemma-4-E2B-it.litertlm",
            modelScope: "litert-community/gemma-4-E2B-it-litert-lm/resolve/master/gemma-4-E2B-it.litertlm")],
        pages: [("Gemma 4 E2B", URL(string: "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm")!)])

    static var id: String { model.id }
    static var file: URL { model.location(of: model.files[0]) }
    static var cacheDirectory: URL { model.cacheDirectory }
    static var isInstalled: Bool { model.isInstalled }

    /// Smaller devices end apps before the model fits: phones with 6 GB report somewhat less.
    static var isSupported: Bool { ProcessInfo.processInfo.physicalMemory > 5_000_000_000 }
}

enum OfflineTranslationSettings {
    static let enabledKey = "translation.offline.enabled"

    static var isActive: Bool { UserDefaults.standard.bool(forKey: enabledKey) && OfflineTranslationModel.isInstalled }
}

/// Downloads, checks and deletes a model. The transfers belong to the system and go on while the app is away.
@MainActor
final class DownloadedModelStore: ObservableObject {
    static let translation = DownloadedModelStore(
        model: OfflineTranslationModel.model,
        didInstall: { OfflineLanguageModel.shared.forgetFailures() },
        willDelete: {
            UserDefaults.standard.set(false, forKey: OfflineTranslationSettings.enabledKey)
            await OfflineLanguageModel.shared.release()
        })

    enum State: Equatable {
        case missing, downloading(Int), verifying, installed
    }

    let model: DownloadedModel
    @Published private(set) var state: State
    @Published private(set) var error: String?
    private let didInstall: () -> Void
    private let willDelete: () async -> Void
    private var task: Task<Void, Never>?

    /// The host of a download that has not ended, so it is joined after a restart.
    private var hostKey: String { "model.\(model.id).host" }

    /// [willDelete] stops the use of the model and returns when its files are closed.
    init(model: DownloadedModel, didInstall: @escaping () -> Void, willDelete: @escaping () async -> Void) {
        self.model = model
        self.didInstall = didInstall
        self.willDelete = willDelete
        state = model.isInstalled ? .installed : .missing
        if state == .missing, let stored = UserDefaults.standard.string(forKey: hostKey),
           let host = DownloadedModel.Host(rawValue: stored) {
            download(from: host)
        }
    }

    func download(from host: DownloadedModel.Host) {
        guard task == nil, state == .missing else { return }
        error = nil
        // Files that are there but not checked: the app ended in between.
        var missing: [DownloadedModel.File] = []
        for file in model.files {
            let location = model.location(of: file)
            if !VideoTransfers.shared.takeFinished(location), !FileManager.default.fileExists(atPath: location.path) {
                missing.append(file)
            }
        }
        let missingSize = missing.reduce(0) { $0 + $1.size }
        // A transfer is written elsewhere on the disk first, and the runtime prepares files of its own.
        let needed = missingSize + missingSize * 2 / 5
        if !missing.isEmpty, !Self.hasSpace(needed) {
            error = String(localized: "存储空间不足，至少需要 \(Self.format(needed)) 可用空间。")
            UserDefaults.standard.removeObject(forKey: hostKey)
            return
        }
        UserDefaults.standard.set(host.rawValue, forKey: hostKey)
        let total = model.size
        state = missing.isEmpty ? .verifying : .downloading(Int((total - missingSize) * 100 / total))
        task = Task {
            defer { task = nil }
            do {
                try prepareDirectory()
                var done = total - missingSize
                for file in missing {
                    let location = model.location(of: file)
                    for try await percent in VideoTransfers.shared.fetch(
                        url: file.url(on: host), headers: [:], to: location, hls: false, title: model.name, wifiOnly: true) {
                        state = .downloading(Int((done + file.size * Int64(percent) / 100) * 100 / total))
                    }
                    try Task.checkCancellation()
                    _ = VideoTransfers.shared.takeFinished(location)
                    done += file.size
                }
                state = .verifying
                let checks = model.files.map { (model.location(of: $0), $0.sha256) }
                try await Task.detached(priority: .userInitiated) {
                    for (location, sha256) in checks { try Self.verify(location, sha256) }
                }.value
                try Task.checkCancellation()
                try Data().write(to: model.marker)
                didInstall()
                state = .installed
            } catch {
                removeFiles()
                state = .missing
                if !Task.isCancelled, !(error is CancellationError) { self.error = error.localizedDescription }
            }
            UserDefaults.standard.removeObject(forKey: hostKey)
        }
    }

    func cancel() {
        VideoTransfers.shared.cancel(directory: model.directory)
        task?.cancel()
    }

    func delete() {
        guard state == .installed else { return }
        // Without the marker nothing loads the model again.
        try? FileManager.default.removeItem(at: model.marker)
        state = .missing
        task = Task {
            defer { task = nil }
            await willDelete()
            removeFiles()
            try? FileManager.default.removeItem(at: model.cacheDirectory)
        }
    }

    static func format(_ bytes: Int64) -> String { bytes.formatted(.byteCount(style: .file)) }

    private static func hasSpace(_ bytes: Int64) -> Bool {
        let values = try? URL.applicationSupportDirectory.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey])
        guard let free = values?.volumeAvailableCapacityForImportantUsage else { return true }
        return free > bytes
    }

    private func removeFiles() {
        for file in model.files { try? FileManager.default.removeItem(at: model.location(of: file)) }
    }

    private func prepareDirectory() throws {
        var directory = model.directory
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        // The files can be downloaded again, so they do not belong into the device's backup.
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try directory.setResourceValues(values)
    }

    private nonisolated static func verify(_ file: URL, _ sha256: String) throws {
        let handle = try FileHandle(forReadingFrom: file)
        defer { try? handle.close() }
        var digest = SHA256()
        while try autoreleasepool(invoking: {
            guard let bytes = try handle.read(upToCount: 4 << 20), !bytes.isEmpty else { return false }
            digest.update(data: bytes)
            return true
        }) {}
        let hash = digest.finalize().map { String(format: "%02x", $0) }.joined()
        guard hash == sha256 else { throw DownloadedModelError.damaged }
    }
}

private enum DownloadedModelError: LocalizedError {
    case damaged
    var errorDescription: String? { String(localized: "下载的文件校验失败，请重试") }
}
