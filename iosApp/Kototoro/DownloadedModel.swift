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

/// The language models of offline translation, PLaMo Translate on llama.cpp, the same files as on Android. The chosen
/// one translates.
enum OfflineTranslationModel: String, CaseIterable, Identifiable {
    case plamoSmall = "plamo-3-translate-0.8b"
    case plamoLarge = "plamo-3-translate-2b"

    var id: String { rawValue }

    var model: DownloadedModel {
        switch self {
        case .plamoSmall: Self.plamoSmallModel
        case .plamoLarge: Self.plamoLargeModel
        }
    }

    var file: URL { model.location(of: model.files[0]) }
    var isInstalled: Bool { model.isInstalled }

    /// Smaller devices end apps before the model fits: phones with 6 GB report somewhat less, and with 4 GB less
    /// than 4 GB.
    var isSupported: Bool {
        ProcessInfo.processInfo.physicalMemory > (self == .plamoSmall ? 3_000_000_000 : 5_000_000_000)
    }

    static let selectedKey = "translation.offline.model"

    /// What is offered until a model is chosen: the smaller one, which runs on more devices.
    static let standard = OfflineTranslationModel.plamoSmall

    /// The model that translates.
    static var selected: OfflineTranslationModel {
        get { UserDefaults.standard.string(forKey: selectedKey).flatMap(Self.init(rawValue:)) ?? .standard }
        set { UserDefaults.standard.set(newValue.rawValue, forKey: selectedKey) }
    }

    @MainActor var store: DownloadedModelStore {
        switch self {
        case .plamoSmall: .plamoSmall
        case .plamoLarge: .plamoLarge
        }
    }

    private static let plamoSmallModel = DownloadedModel(
        id: "plamo-3-translate-0.8b-q4_0", name: "PLaMo 3 Translate 0.8B", folder: "translation-models-plamo-0.8b",
        files: [.init(
            name: "plamo-3-translate-0.8b-Q4_0.gguf", size: 547_543_232,
            sha256: "33deed2822f799de4d15bb03bea1ac40efa7d663d9239ee54cc7f65f5ab92917",
            huggingFace: "pfnet/plamo-3-translate-0.8b-GGUF/resolve/437115d67f543bcf630eac1cdc0735f8cdee4b2e/plamo-3-translate-0.8b-Q4_0.gguf",
            modelScope: "pfnet/plamo-3-translate-0.8b-GGUF/resolve/master/plamo-3-translate-0.8b-Q4_0.gguf")],
        pages: [("PLaMo 3 Translate 0.8B", URL(string: "https://huggingface.co/pfnet/plamo-3-translate-0.8b-GGUF")!)])

    private static let plamoLargeModel = DownloadedModel(
        id: "plamo-3-translate-2b-q4_0", name: "PLaMo 3 Translate 2B", folder: "translation-models-plamo-2b",
        files: [.init(
            name: "plamo-3-translate-2b-Q4_0.gguf", size: 1_698_577_120,
            sha256: "429b7934c88332262b4cca9fd5de36eb02e00f42dcd08ceb511a23e7ee4abafb",
            huggingFace: "pfnet/plamo-3-translate-2b-GGUF/resolve/784723518cc5a92bdca184a79b4b9934c9543b2d/plamo-3-translate-2b-Q4_0.gguf",
            modelScope: "pfnet/plamo-3-translate-2b-GGUF/resolve/master/plamo-3-translate-2b-Q4_0.gguf")],
        pages: [("PLaMo 3 Translate 2B", URL(string: "https://huggingface.co/pfnet/plamo-3-translate-2b-GGUF")!)])

    /// The languages PLaMo was trained with, the same as on Android.
    static let languages: Set<String> =
        ["ar", "bg", "bn", "ca", "de", "en", "es", "fr", "hi", "hr", "id", "it", "ja", "ko", "nl", "pl", "ru", "sk",
         "th", "tl", "vi", "zh"]
}

enum OfflineTranslationSettings {
    static let enabledKey = "translation.offline.enabled"

    static var isActive: Bool {
        UserDefaults.standard.bool(forKey: enabledKey) && OfflineTranslationModel.selected.isInstalled
    }
}

/// Gemma 4, which translated on LiteRT-LM up to version 2.8. iOS ended the app too often for want of memory.
enum RetiredGemma {
    private static let id = "gemma-4-E2B-it"

    /// Hands offline translation over to a PLaMo model that is already downloaded, or back to the system, and gives
    /// back the storage. Called at every start before anything reads the settings; does nothing once all is gone.
    static func remove() {
        let defaults = UserDefaults.standard
        let selected = defaults.string(forKey: OfflineTranslationModel.selectedKey)
        // No choice stood for Gemma too.
        if selected == nil || selected == id {
            if let installed = OfflineTranslationModel.allCases.first(where: \.isInstalled) {
                OfflineTranslationModel.selected = installed
            } else {
                defaults.removeObject(forKey: OfflineTranslationModel.selectedKey)
                defaults.removeObject(forKey: OfflineTranslationSettings.enabledKey)
            }
        }
        for key in ["model.\(id).host", "translation.offline.loading", "translation.offline.cpu"] {
            defaults.removeObject(forKey: key)
        }

        // Both folders were made for this model alone.
        let folder = URL.applicationSupportDirectory.appending(path: "Kototoro/translation-models", directoryHint: .isDirectory)
        let cache = URL.cachesDirectory.appending(path: "translation-models", directoryHint: .isDirectory)
        guard [folder, cache].contains(where: { FileManager.default.fileExists(atPath: $0.path) }) else { return }
        // A download that had just ended may still be put there; the next start removes it.
        VideoTransfers.shared.cancel(directory: folder)
        Task.detached(priority: .utility) {
            let files = FileManager.default
            let model = folder.appending(path: "\(id).litertlm")
            _ = VideoTransfers.shared.takeFinished(model)
            try? files.removeItem(at: model)
            try? files.removeItem(at: folder.appending(path: "\(id).verified"))
            // Only when nothing else is in it.
            rmdir(folder.path)
            try? files.removeItem(at: cache)
        }
    }
}

/// Downloads, checks and deletes a model. The transfers belong to the system and go on while the app is away.
@MainActor
final class DownloadedModelStore: ObservableObject {
    static let plamoSmall = offlineTranslation(.plamoSmall)
    static let plamoLarge = offlineTranslation(.plamoLarge)

    private static func offlineTranslation(_ choice: OfflineTranslationModel) -> DownloadedModelStore {
        DownloadedModelStore(
            model: choice.model,
            willDelete: {
                if OfflineTranslationModel.selected == choice {
                    UserDefaults.standard.set(false, forKey: OfflineTranslationSettings.enabledKey)
                }
                await LlamaLanguageModel.shared.release()
            })
    }

    enum State: Equatable {
        case missing, downloading(Int), verifying, installed
    }

    let model: DownloadedModel
    @Published private(set) var state: State
    @Published private(set) var error: String?
    private let willDelete: () async -> Void
    private var task: Task<Void, Never>?

    /// The host of a download that has not ended, so it is joined after a restart.
    private var hostKey: String { "model.\(model.id).host" }

    /// [willDelete] stops the use of the model and returns when its files are closed.
    init(model: DownloadedModel, willDelete: @escaping () async -> Void) {
        self.model = model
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

    /// The name of [model] in a list of choices, which tells when it has to be downloaded first.
    static func title(_ model: DownloadedModel) -> String {
        model.isInstalled ? model.name : String(localized: "\(model.name)（未下载）")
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
