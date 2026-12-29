import CLiteRTLM
import KototoroShared
import os
import UIKit

enum OfflineTranslationError: LocalizedError {
    case notInstalled
    case runtime(String)
    /// No free range of addresses was long enough for the model, whatever memory is free.
    case outOfAddresses(String)
    case outOfMemory(String)
    case textTooLong
    case unsupportedLanguage(String)

    var errorDescription: String? {
        switch self {
        case .notInstalled: String(localized: "离线翻译模型尚未下载")
        case .runtime(let message): String(localized: "离线模型运行失败：\(message)")
        case .outOfAddresses(let details): String(localized: "应用的地址空间不够连续，放不下离线模型。请从后台划掉应用再重新打开，仍不行就改用更小的 PLaMo 模型。（\(details)）")
        case .outOfMemory(let details): String(localized: "内存不足，离线模型无法运行。请关闭其他应用后再试，或改用更小的 PLaMo 模型。（\(details)）")
        case .textTooLong: String(localized: "这一段文字太长，超出了离线模型一次能处理的长度。")
        case .unsupportedLanguage(let language): String(localized: "所选离线模型不能翻译成\(language)")
        }
    }

    /// The error for the runtime's [message]: a trace of source locations that ends with the cause.
    static func from(_ message: String) -> OfflineTranslationError {
        // The runtime reports a text that is too long as an exhausted resource too.
        if ["context window", "available state entries", "KV cache of"].contains(where: { message.contains($0) }) {
            return .textTooLong
        }
        let cause = (message.split(whereSeparator: \.isNewline).last.map(String.init) ?? message)
            .trimmingCharacters(in: CharacterSet(charactersIn: " └─├│\t"))
        let isMemory = ["Cannot allocate memory", "RESOURCE_EXHAUSTED"].contains { message.contains($0) }
        let mapping = ktr_mapping_state()
        if mapping.failed_length > 0 { return .outOfAddresses(details(mapping)) }
        return isMemory ? .outOfMemory("\(details(mapping)) \(cause.suffix(160))") : .runtime(cause)
    }

    /// Tells from a screenshot why the model did not fit: the longest mapping that failed and the longest free range at
    /// that time, the end of the addresses, the memory left, and whether LiteRT's calls are redirected and the file is
    /// mapped as a whole. The same in every language.
    private static func details(_ mapping: KTRMappingState) -> String {
        func gigabytes(_ bytes: UInt64) -> String { String(format: "%.2f", Double(bytes) / 1_073_741_824) }
        let failure = mapping.failed_length > 0
            ? "need \(gigabytes(mapping.failed_length)), free \(gigabytes(mapping.failed_largest_free))"
            : "free \(gigabytes(mapping.largest_free))"
        return "\(failure), VA \(gigabytes(mapping.limit)), RAM \(gigabytes(UInt64(os_proc_available_memory()))) GB, "
            + "\(mapping.covered ? "H1" : "H0")\(mapping.whole ? "W1" : "W0")"
    }

    /// The CPU's error with what the [gpu] failed with before it; nil when it was not tried.
    func onCPU(after gpu: Error?) -> OfflineTranslationError {
        let first = switch gpu as? OfflineTranslationError {
        case .outOfAddresses(let details), .outOfMemory(let details), .runtime(let details): String(details.suffix(160))
        default: "-"
        }
        return switch self {
        case .outOfAddresses(let details): .outOfAddresses("CPU: \(details); GPU: \(first)")
        case .outOfMemory(let details): .outOfMemory("CPU: \(details); GPU: \(first)")
        case .runtime(let message): .runtime("CPU: \(message); GPU: \(first)")
        default: self
        }
    }
}

/// One translation's use of the model, which can be stopped from any thread.
final class OfflineModelJob: @unchecked Sendable {
    let reviewLimit: Int32?

    init(reviewLimit: Int32? = nil) { self.reviewLimit = reviewLimit }

    private let lock = NSLock()
    private var conversation: OpaquePointer?
    private var stopped = false
    private var interrupted = false

    var isStopped: Bool { lock.withLock { stopped } }

    /// Ends the translation.
    func stop() { lock.withLock { stopped = true; cancel() } }

    /// Translations can resume in the foreground. A review is always a single attempt.
    func interrupt() {
        if reviewLimit != nil { stop(); return }
        lock.withLock { interrupted = true; cancel() }
    }

    fileprivate func takeInterruption() -> Bool {
        lock.withLock { defer { interrupted = false }; return interrupted }
    }

    fileprivate func check() throws {
        if lock.withLock({ stopped || interrupted }) { throw CancellationError() }
    }

    fileprivate func begin(_ conversation: OpaquePointer, start: () throws -> Void) throws {
        try lock.withLock {
            if stopped || interrupted { throw CancellationError() }
            try start()
            self.conversation = conversation
        }
    }

    /// Must be called before the conversation is deleted.
    fileprivate func end() { lock.withLock { conversation = nil } }

    private func cancel() {
        guard let conversation else { return }
        _ = litert_lm_conversation_cancel_process(conversation)
        self.conversation = nil
    }
}

/// The downloaded language model on LiteRT-LM. It is loaded for the first answer and released when it is not used for
/// a while or the app leaves the screen, where iOS neither allows work on the GPU nor keeps large apps for long.
final class OfflineLanguageModel: @unchecked Sendable {
    static let shared = OfflineLanguageModel()

    private static let maxTokens: Int32 = 4096
    private static let maxOutputTokens: Int32 = 2048
    private static let idleSeconds = 60.0
    /// Set while the model is loaded onto the GPU for the first time. Still set at the next load, the app did not
    /// survive it, and the CPU is used, which needs less memory.
    private static let loadingKey = "translation.offline.loading"
    private static let cpuKey = "translation.offline.cpu"
    private static let logger = Logger(subsystem: "org.skepsun.kototoro", category: "OfflineLanguageModel")

    /// Everything below runs here; answers block it one at a time.
    private let queue = DispatchQueue(label: "org.skepsun.kototoro.offline-translation", qos: .userInitiated)
    private var engine: OpaquePointer?
    private var uses = 0

    private let lock = NSLock()
    private var current: OfflineModelJob?

    private init() {
        let center = NotificationCenter.default
        center.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: nil) { [weak self] _ in
            guard let self else { return }
            self.lock.withLock { self.current }?.interrupt()
            UserDefaults.standard.removeObject(forKey: Self.loadingKey)
            self.queue.async { self.unload() }
        }
        center.addObserver(forName: UIApplication.didReceiveMemoryWarningNotification, object: nil, queue: nil) { [weak self] _ in
            // While it answers, releasing it would only load it again for the next page.
            guard let self, self.lock.withLock({ self.current == nil }) else { return }
            self.queue.async { self.unload() }
        }
    }

    /// Takes the addresses that Gemma needs while a range that is long enough is still free, if it is what translates.
    /// Called before anything else maps much, above all the extensions' Java runtime.
    static func reserveAddresses() {
        guard OfflineTranslationSettings.isActive, OfflineTranslationModel.selected == .gemma else { return }
        _ = ktr_map_model(OfflineTranslationModel.gemma.file.path)
    }

    /// Lets the GPU be tried again after it failed. Also called when the model is chosen or has been downloaded, so it
    /// takes the model's addresses, as [reserveAddresses] does when the app starts.
    func forgetFailures() {
        if OfflineTranslationModel.gemma.isInstalled { _ = ktr_map_model(OfflineTranslationModel.gemma.file.path) }
        UserDefaults.standard.removeObject(forKey: Self.cpuKey)
        UserDefaults.standard.removeObject(forKey: Self.loadingKey)
    }

    /// Returns when the model's file is no longer used.
    func release() async {
        await withCheckedContinuation { continuation in
            queue.async { self.unload(); ktr_unmap_model(); continuation.resume() }
        }
    }

    func answer(_ prompt: String, for job: OfflineModelJob) async throws -> String {
        // Translating what is being read comes before a review, as on Android.
        if job.reviewLimit == nil, let review = lock.withLock({ current }), review.reviewLimit != nil { review.stop() }
        while true {
            while await UIApplication.shared.applicationState == .background {
                if job.reviewLimit != nil { job.stop() }
                if job.isStopped { throw CancellationError() }
                try await Task.sleep(for: .seconds(1))
            }
            do {
                return try await withCheckedThrowingContinuation { continuation in
                    queue.async {
                        continuation.resume(with: Result { try self.run(prompt, job) })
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

    private func run(_ prompt: String, _ job: OfflineModelJob) throws -> String {
        lock.withLock { current = job }
        defer {
            lock.withLock { current = nil }
            releaseWhenIdle()
        }
        try job.check()
        // Only what fails from here on explains an error.
        ktr_reset_mapping_failure()
        let engine = try load()

        let sampler = try Self.create { litert_lm_sampler_params_create(kLiteRtLmSamplerTypeTopP, $0) }
        defer { litert_lm_sampler_params_delete(sampler) }
        // The most likely word every time, as on Android.
        try Self.check(litert_lm_sampler_params_set_top_k(sampler, 1))
        try Self.check(litert_lm_sampler_params_set_top_p(sampler, 1))
        try Self.check(litert_lm_sampler_params_set_temperature(sampler, 0))
        let session = try Self.create { litert_lm_session_config_create($0) }
        defer { litert_lm_session_config_delete(session) }
        try Self.check(litert_lm_session_config_set_sampler_params(session, sampler))
        try Self.check(litert_lm_session_config_set_max_output_tokens(session, job.reviewLimit ?? Self.maxOutputTokens))
        let config = try Self.create { litert_lm_conversation_config_create($0) }
        defer { litert_lm_conversation_config_delete(config) }
        try Self.check(litert_lm_conversation_config_set_session_config(config, session))
        let conversation = try Self.create { litert_lm_conversation_create(engine, config, $0) }
        defer { litert_lm_conversation_delete(conversation) }

        let message: [String: Any] = ["role": "user", "content": [["type": "text", "text": prompt]]]
        let json = String(decoding: try JSONSerialization.data(withJSONObject: message), as: UTF8.self)
        let answer = Answer()
        // Balanced by the final chunk. An error is not known to be the last call, so its context is never released.
        let context = Unmanaged.passRetained(answer)
        try job.begin(conversation) {
            do {
                try Self.check(litert_lm_conversation_send_message_stream(
                    conversation, json, nil, nil, receiveChunk, context.toOpaque()))
            } catch {
                context.release()
                throw error
            }
        }
        answer.finished.wait()
        job.end()
        try job.check()
        if let error = answer.error {
            Self.logger.error("\(error, privacy: .public)")
            throw OfflineTranslationError.from(error)
        }
        UserDefaults.standard.removeObject(forKey: Self.loadingKey)
        return answer.text
    }

    private func load() throws -> OpaquePointer {
        if let engine { return engine }
        guard OfflineTranslationModel.gemma.isInstalled else { throw OfflineTranslationError.notInstalled }
        // The weights need more than a gigabyte of addresses in one piece, which the other models may be taking up.
        ComicTextReader.shared.releaseAndWait()
        LlamaLanguageModel.shared.releaseAndWait()
        // Mapped since the app started, unless Gemma was chosen later.
        _ = ktr_map_model(OfflineTranslationModel.gemma.file.path)
        let mapping = ktr_mapping_state()
        Self.logger.info("""
            Loading with \(os_proc_available_memory(), privacy: .public) bytes available, redirected: \
            \(mapping.covered, privacy: .public), whole: \(mapping.whole, privacy: .public), longest free range: \
            \(mapping.largest_free, privacy: .public) of \(mapping.limit, privacy: .public)
            """)
        let defaults = UserDefaults.standard
        if defaults.bool(forKey: Self.loadingKey) {
            defaults.set(true, forKey: Self.cpuKey)
            defaults.removeObject(forKey: Self.loadingKey)
        }
        var gpuError: Error?
        if !defaults.bool(forKey: Self.cpuKey) {
            defaults.set(true, forKey: Self.loadingKey)
            do {
                let engine = try open("gpu")
                self.engine = engine
                ktr_reset_mapping_failure()
                return engine
            } catch {
                Self.logger.error("The GPU cannot be used: \(error.localizedDescription, privacy: .public)")
                gpuError = error
            }
            defaults.removeObject(forKey: Self.loadingKey)
        }
        let engine: OpaquePointer
        do {
            engine = try open("cpu")
        } catch let error as OfflineTranslationError {
            throw error.onCPU(after: gpuError)
        }
        self.engine = engine
        ktr_reset_mapping_failure()
        return engine
    }

    private func open(_ backend: String) throws -> OpaquePointer {
        let settings = try Self.create {
            litert_lm_engine_settings_create(OfflineTranslationModel.gemma.file.path, backend, nil, nil, $0)
        }
        defer { litert_lm_engine_settings_delete(settings) }
        try Self.check(litert_lm_engine_settings_set_max_num_tokens(settings, Self.maxTokens))
        let cache = OfflineTranslationModel.gemma.cacheDirectory
        try FileManager.default.createDirectory(at: cache, withIntermediateDirectories: true)
        try Self.check(litert_lm_engine_settings_set_cache_dir(settings, cache.path))
        return try Self.create { litert_lm_engine_create(settings, $0) }
    }

    private func unload() {
        guard let engine else { return }
        litert_lm_engine_delete(engine)
        self.engine = nil
    }

    private func releaseWhenIdle() {
        uses += 1
        let use = uses
        queue.asyncAfter(deadline: .now() + Self.idleSeconds) {
            if self.uses == use { self.unload() }
        }
    }

    private static func check(_ status: LiteRtLmStatusCode) throws {
        guard status != kLiteRtLmStatusOk else { return }
        // Kept for each thread, so it has to be read here.
        let message = litert_lm_get_last_error_message().map { String(cString: $0) } ?? "\(status.rawValue)"
        logger.error("\(message, privacy: .public)")
        throw OfflineTranslationError.from(message)
    }

    private static func create(_ body: (UnsafeMutablePointer<OpaquePointer?>) -> LiteRtLmStatusCode) throws -> OpaquePointer {
        var result: OpaquePointer?
        try check(body(&result))
        guard let result else { throw OfflineTranslationError.runtime("null") }
        return result
    }
}

/// What the model has answered so far. Written only by the runtime until [finished] is signalled.
private final class Answer {
    var text = ""
    var error: String?
    var ended = false
    let finished = DispatchSemaphore(value: 0)

    /// Appends the text of a chunk: a message whose content is a string or a list of parts.
    func append(_ json: String) {
        guard let message = try? JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any] else { return }
        if let content = message["content"] as? String {
            text += content
        } else if let parts = message["content"] as? [[String: Any]] {
            text += parts.compactMap { $0["text"] as? String }.joined()
        }
    }
}

private func receiveChunk(_ data: UnsafeMutableRawPointer?, _ chunk: OpaquePointer?) {
    guard let data, let chunk else { return }
    let context = Unmanaged<Answer>.fromOpaque(data)
    let answer = context.takeUnretainedValue()
    guard !answer.ended else { return }
    var error: UnsafePointer<CChar>?
    var text: UnsafePointer<CChar>?
    var isFinal = false
    _ = litert_lm_stream_chunk_get_error(chunk, &error)
    if let error {
        answer.ended = true
        answer.error = String(cString: error)
        answer.finished.signal()
        return
    }
    _ = litert_lm_stream_chunk_get_text(chunk, &text)
    if let text { answer.append(String(cString: text)) }
    _ = litert_lm_stream_chunk_is_final(chunk, &isFinal)
    if isFinal {
        answer.ended = true
        answer.finished.signal()
        context.release()
    }
}

/// Hands the shared prompts to the model.
final class OfflineModelBridge: IosLanguageModel {
    private let job: OfflineModelJob
    private let isCurrent: @MainActor () -> Bool

    init(job: OfflineModelJob, isCurrent: @escaping @MainActor () -> Bool = { true }) {
        self.job = job
        self.isCurrent = isCurrent
    }

    func answer(prompt: String, completion: @escaping (String?, String?) -> Void) {
        let job = job
        Task { [isCurrent] in
            guard !job.isStopped, await isCurrent() else {
                job.stop()
                completion(nil, "Cancelled")
                return
            }
            do {
                completion(try await OfflineLanguageModel.shared.answer(prompt, for: job), nil)
            } catch {
                completion(nil, job.reviewLimit == nil ? error.localizedDescription : "Review failed")
            }
        }
    }
}

/// Translates on the device with the downloaded model.
struct OfflineTranslator: ModelTranslator {
    func translate(_ texts: [String], source: Locale.Language?, target: Locale.Language, kind: AITranslationKind,
                   terms: AITranslationTerms?, before: [String]) async throws -> [String] {
        let job = OfflineModelJob()
        let glossary = (terms?(texts) ?? []).map { IosGlossaryTerm(original: $0.0, translation: $0.1) }
        return try await withTaskCancellationHandler {
            do {
                return try await IosPageTranslator(model: OfflineModelBridge(job: job)).translate(
                    texts: texts, source: source?.minimalIdentifier, target: target.minimalIdentifier, before: before,
                    terms: glossary)
            } catch {
                try Task.checkCancellation()
                throw error
            }
        } onCancel: {
            job.stop()
        }
    }
}
