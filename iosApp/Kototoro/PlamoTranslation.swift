import KototoroShared
import UIKit

enum OfflineTranslationError: LocalizedError {
    case notInstalled
    case runtime(String)
    case unsupportedLanguage(String)

    var errorDescription: String? {
        switch self {
        case .notInstalled: String(localized: "离线翻译模型尚未下载")
        case .runtime(let message): String(localized: "离线模型运行失败：\(message)")
        case .unsupportedLanguage(let language): String(localized: "所选离线模型不能翻译成\(language)")
        }
    }
}

/// One translation's use of PLaMo, which can be stopped from any thread.
final class LlamaJob: @unchecked Sendable {
    private let lock = NSLock()
    private var running: KTRLlamaModel?
    private var stopped = false
    private var interrupted = false

    var isStopped: Bool { lock.withLock { stopped } }

    /// Ends the translation.
    func stop() { lock.withLock { stopped = true; running?.setCancelled(true) } }

    /// Ends only the current completion, which is asked for again when the app is back on screen.
    func interrupt() { lock.withLock { interrupted = true; running?.setCancelled(true) } }

    fileprivate func takeInterruption() -> Bool {
        lock.withLock { defer { interrupted = false }; return interrupted }
    }

    fileprivate func begin(_ model: KTRLlamaModel) throws {
        try lock.withLock {
            if stopped || interrupted { throw CancellationError() }
            model.setCancelled(false)
            running = model
        }
    }

    fileprivate func end() { lock.withLock { running = nil } }
}

/// PLaMo Translate on llama.cpp, on the CPU as on Android. It is loaded for the first page and released when it is not
/// used for a while or the app leaves the screen.
final class LlamaLanguageModel: @unchecked Sendable {
    static let shared = LlamaLanguageModel()

    /// The same as Android's LlamaModel and LlamaPageTranslator.
    private static let contextTokens: Int32 = 4096
    private static let maxOutputTokens: Int32 = 1024
    private static let idleSeconds = 60.0

    /// Everything below runs here; completions block it one at a time.
    private let queue = DispatchQueue(label: "org.skepsun.kototoro.llama", qos: .userInitiated)
    private var loaded: (choice: OfflineTranslationModel, model: KTRLlamaModel)?
    private var uses = 0

    private let lock = NSLock()
    private var current: LlamaJob?

    private init() {
        let center = NotificationCenter.default
        center.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: nil) { [weak self] _ in
            guard let self else { return }
            self.lock.withLock { self.current }?.interrupt()
            self.queue.async { self.loaded = nil }
        }
        for name in [UIApplication.didReceiveMemoryWarningNotification, .readerMemoryShortage] {
            center.addObserver(forName: name, object: nil, queue: nil) { [weak self] _ in
                // While it answers, releasing it would only load it again for the next page.
                guard let self, self.lock.withLock({ self.current == nil }) else { return }
                self.queue.async { self.loaded = nil }
            }
        }
    }

    /// Returns when the model's file is no longer used.
    func release() async {
        await withCheckedContinuation { continuation in
            queue.async { self.loaded = nil; continuation.resume() }
        }
    }

    /// The continuation of [prompt] by [choice] up to the next tag of PLaMo's format.
    func complete(_ prompt: String, with choice: OfflineTranslationModel, for job: LlamaJob) async throws -> String {
        while true {
            while await UIApplication.shared.applicationState == .background {
                if job.isStopped { throw CancellationError() }
                try await Task.sleep(for: .seconds(1))
            }
            do {
                return try await withCheckedThrowingContinuation { continuation in
                    queue.async {
                        continuation.resume(with: Result { try self.run(prompt, choice, job) })
                    }
                }
            } catch {
                let interrupted = job.takeInterruption()
                if job.isStopped { throw CancellationError() }
                if !interrupted { throw error }
            }
        }
    }

    // MARK: On the queue

    private func run(_ prompt: String, _ choice: OfflineTranslationModel, _ job: LlamaJob) throws -> String {
        lock.withLock { current = job }
        defer {
            lock.withLock { current = nil }
            releaseWhenIdle()
        }
        let model = try load(choice)
        try job.begin(model)
        defer { job.end() }
        do {
            let answer = try model.complete(prompt, maxTokens: Self.maxOutputTokens)
            // A character split between tokens at the very end is left out rather than failing the page.
            return String(decoding: answer, as: UTF8.self)
        } catch let error as NSError where error.code == KTRLlamaCancelledError {
            throw CancellationError()
        } catch {
            throw OfflineTranslationError.runtime(error.localizedDescription)
        }
    }

    private func load(_ choice: OfflineTranslationModel) throws -> KTRLlamaModel {
        if let loaded, loaded.choice == choice { return loaded.model }
        loaded = nil
        guard choice.isInstalled else { throw OfflineTranslationError.notInstalled }
        do {
            let model = try KTRLlamaModel(path: choice.file.path, contextTokens: Self.contextTokens,
                                          threads: Self.threadCount())
            loaded = (choice, model)
            return model
        } catch {
            throw OfflineTranslationError.runtime(error.localizedDescription)
        }
    }

    private func releaseWhenIdle() {
        uses += 1
        let use = uses
        queue.asyncAfter(deadline: .now() + Self.idleSeconds) {
            if self.uses == use { self.loaded = nil }
        }
    }

    /// The performance cores: each step waits for all threads, so the efficiency cores would hold them up, which is
    /// how Android picks its threads too.
    private static func threadCount() -> Int32 {
        var cores: Int32 = 0
        var size = MemoryLayout<Int32>.size
        if sysctlbyname("hw.perflevel0.physicalcpu", &cores, &size, nil, 0) != 0 || cores <= 0 {
            cores = Int32(ProcessInfo.processInfo.activeProcessorCount)
        }
        return min(max(cores, 2), 6)
    }
}

/// Hands PLaMo's prompts to the model.
private final class LlamaBridge: IosLanguageModel {
    private let choice: OfflineTranslationModel
    private let job: LlamaJob

    init(choice: OfflineTranslationModel, job: LlamaJob) {
        self.choice = choice
        self.job = job
    }

    func answer(prompt: String, completion: @escaping (String?, String?) -> Void) {
        let (choice, job) = (choice, job)
        Task {
            do {
                completion(try await LlamaLanguageModel.shared.complete(prompt, with: choice, for: job), nil)
            } catch {
                completion(nil, error.localizedDescription)
            }
        }
    }
}

/// Translates on the device with a downloaded PLaMo Translate model, the same way as Android: the lines of a page
/// together, and one at a time when they come back joined or split.
struct PlamoTranslator: ModelTranslator {
    let choice: OfflineTranslationModel

    func translate(_ texts: [String], source: Locale.Language?, target: Locale.Language, kind: AITranslationKind,
                   terms: AITranslationTerms?) async throws -> [String] {
        if let code = target.languageCode?.identifier, !OfflineTranslationModel.languages.contains(code) {
            throw OfflineTranslationError.unsupportedLanguage(NovelTranslationSettings.title(target))
        }
        let job = LlamaJob()
        let glossary = (terms?(texts) ?? []).map { IosGlossaryTerm(original: $0.0, translation: $0.1) }
        return try await withTaskCancellationHandler {
            do {
                return try await IosPlamoTranslator(model: LlamaBridge(choice: choice, job: job)).translate(
                    texts: texts, source: source?.minimalIdentifier, target: target.minimalIdentifier, terms: glossary)
            } catch {
                try Task.checkCancellation()
                throw error
            }
        } onCancel: {
            job.stop()
        }
    }
}
