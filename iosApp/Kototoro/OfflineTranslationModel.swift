import CryptoKit
import Foundation

/// The model of offline translation, the same file as on Android.
enum OfflineTranslationModel {
    static let name = "Gemma 4 E2B"
    static let id = "gemma-4-E2B-it"
    static let size: Int64 = 2_481_831_936
    static let page = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm"
    fileprivate static let sha256 = "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415"

    /// Smaller devices end apps before the model fits: phones with 6 GB report somewhat less.
    static var isSupported: Bool { ProcessInfo.processInfo.physicalMemory > 5_000_000_000 }

    fileprivate static var directory: URL {
        URL.applicationSupportDirectory.appending(path: "Kototoro/translation-models", directoryHint: .isDirectory)
    }
    static var file: URL { directory.appending(path: "\(id).litertlm") }
    /// Written once the file has been checked.
    fileprivate static var marker: URL { directory.appending(path: "\(id).verified") }
    /// What the runtime prepares for the device; iOS may clear it.
    static var cacheDirectory: URL { URL.cachesDirectory.appending(path: "translation-models", directoryHint: .isDirectory) }

    static var isInstalled: Bool {
        FileManager.default.fileExists(atPath: marker.path) && FileManager.default.fileExists(atPath: file.path)
    }

    enum Host: String, CaseIterable, Identifiable {
        case huggingFace = "Hugging Face"
        case modelScope = "ModelScope"

        var id: String { rawValue }

        var url: URL {
            switch self {
            case .huggingFace: URL(string: "\(OfflineTranslationModel.page)/resolve/c6a1202a829ddd234650c1adaebfa7215c935c8b/\(OfflineTranslationModel.id).litertlm")!
            case .modelScope: URL(string: "https://www.modelscope.cn/models/litert-community/gemma-4-E2B-it-litert-lm/resolve/master/\(OfflineTranslationModel.id).litertlm")!
            }
        }
    }
}

enum OfflineTranslationSettings {
    static let enabledKey = "translation.offline.enabled"

    static var isActive: Bool { UserDefaults.standard.bool(forKey: enabledKey) && OfflineTranslationModel.isInstalled }
}

/// Downloads, checks and deletes the model. The transfer belongs to the system and goes on while the app is away.
@MainActor
final class OfflineModelStore: ObservableObject {
    static let shared = OfflineModelStore()

    enum State: Equatable {
        case missing, downloading(Int), verifying, installed
    }

    @Published private(set) var state: State
    @Published private(set) var error: String?
    private var task: Task<Void, Never>?

    /// The host of a download that has not ended, so it is joined after a restart.
    private static let hostKey = "translation.offline.host"

    private init() {
        state = OfflineTranslationModel.isInstalled ? .installed : .missing
        if state == .missing, let stored = UserDefaults.standard.string(forKey: Self.hostKey),
           let host = OfflineTranslationModel.Host(rawValue: stored) {
            download(from: host)
        }
    }

    func download(from host: OfflineTranslationModel.Host) {
        guard task == nil, state == .missing else { return }
        error = nil
        let file = OfflineTranslationModel.file
        // A file that is there but not checked: the app ended in between.
        let isFetched = VideoTransfers.shared.takeFinished(file) || FileManager.default.fileExists(atPath: file.path)
        if !isFetched, !hasSpace {
            error = String(localized: "存储空间不足，至少需要 \(Self.format(OfflineTranslationModel.size + Self.spareSpace)) 可用空间。")
            UserDefaults.standard.removeObject(forKey: Self.hostKey)
            return
        }
        UserDefaults.standard.set(host.rawValue, forKey: Self.hostKey)
        state = isFetched ? .verifying : .downloading(0)
        task = Task {
            defer { task = nil }
            do {
                if !isFetched {
                    try Self.prepareDirectory()
                    for try await percent in VideoTransfers.shared.fetch(
                        url: host.url, headers: [:], to: file, hls: false, title: OfflineTranslationModel.name, wifiOnly: true) {
                        state = .downloading(percent)
                    }
                    try Task.checkCancellation()
                    _ = VideoTransfers.shared.takeFinished(file)
                }
                state = .verifying
                try await Task.detached(priority: .userInitiated) { try Self.verify(file) }.value
                try Task.checkCancellation()
                try Data(OfflineTranslationModel.sha256.utf8).write(to: OfflineTranslationModel.marker)
                OfflineLanguageModel.shared.forgetFailures()
                state = .installed
            } catch {
                try? FileManager.default.removeItem(at: file)
                state = .missing
                if !Task.isCancelled, !(error is CancellationError) { self.error = error.localizedDescription }
            }
            UserDefaults.standard.removeObject(forKey: Self.hostKey)
        }
    }

    func cancel() {
        VideoTransfers.shared.cancel(directory: OfflineTranslationModel.directory)
        task?.cancel()
    }

    func delete() {
        guard state == .installed else { return }
        UserDefaults.standard.set(false, forKey: OfflineTranslationSettings.enabledKey)
        // Without the marker nothing loads the model again.
        try? FileManager.default.removeItem(at: OfflineTranslationModel.marker)
        state = .missing
        task = Task {
            defer { task = nil }
            await OfflineLanguageModel.shared.release()
            do {
                try FileManager.default.removeItem(at: OfflineTranslationModel.file)
            } catch { self.error = error.localizedDescription }
            try? FileManager.default.removeItem(at: OfflineTranslationModel.cacheDirectory)
        }
    }

    static func format(_ bytes: Int64) -> String { bytes.formatted(.byteCount(style: .file)) }

    private static let spareSpace: Int64 = 1_000_000_000

    private var hasSpace: Bool {
        let values = try? URL.applicationSupportDirectory.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey])
        guard let free = values?.volumeAvailableCapacityForImportantUsage else { return true }
        return free > OfflineTranslationModel.size + Self.spareSpace
    }

    private static func prepareDirectory() throws {
        var directory = OfflineTranslationModel.directory
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        // The file can be downloaded again, so it does not belong into the device's backup.
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try directory.setResourceValues(values)
    }

    private nonisolated static func verify(_ file: URL) throws {
        let handle = try FileHandle(forReadingFrom: file)
        defer { try? handle.close() }
        var digest = SHA256()
        while try autoreleasepool(invoking: {
            guard let bytes = try handle.read(upToCount: 4 << 20), !bytes.isEmpty else { return false }
            digest.update(data: bytes)
            return true
        }) {}
        let hash = digest.finalize().map { String(format: "%02x", $0) }.joined()
        guard hash == OfflineTranslationModel.sha256 else { throw OfflineModelError.damaged }
    }
}

private enum OfflineModelError: LocalizedError {
    case damaged
    var errorDescription: String? { String(localized: "下载的文件校验失败，请重试") }
}
