import CryptoKit
import Foundation

/// Translation through an OpenAI-compatible chat API (Android's "translation API"), for manga pages and novels
/// alike. The provider presets are Android's `TranslationApiProviderCatalog`; the styles are Android's novel prompt
/// styles plus any number of the reader's own templates.
struct AITranslationProvider: Identifiable, Equatable {
    let id: String
    let name: String
    /// The API root; chat requests go to `<base>/chat/completions`.
    let base: String
    let model: String
    let keyURL: String

    var chatURL: String { base.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + "/chat/completions" }
    var modelsURL: String { base.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + "/models" }

    static let custom = "CUSTOM"

    static let all: [AITranslationProvider] = [
        .init(id: "OPENAI", name: "OpenAI", base: "https://api.openai.com/v1", model: "gpt-4o-mini", keyURL: "https://platform.openai.com/api-keys"),
        .init(id: "DEEPSEEK", name: "DeepSeek", base: "https://api.deepseek.com", model: "deepseek-chat", keyURL: "https://platform.deepseek.com/api_keys"),
        .init(id: "ZHIPU", name: "Zhipu AI", base: "https://open.bigmodel.cn/api/paas/v4", model: "glm-4-flash", keyURL: "https://open.bigmodel.cn/usercenter/apikeys"),
        .init(id: "ZAI", name: "Z.AI", base: "https://api.z.ai/api/paas/v4", model: "glm-4.5-flash", keyURL: "https://z.ai/manage-apikey/apikey-list"),
        .init(id: "ALIBABA", name: "Alibaba Cloud (China)", base: "https://dashscope.aliyuncs.com/compatible-mode/v1", model: "qwen-plus", keyURL: "https://bailian.console.aliyun.com/?apiKey=1#/api-key"),
        .init(id: "ALIBABA_GLOBAL", name: "Alibaba Cloud (Global)", base: "https://dashscope-intl.aliyuncs.com/compatible-mode/v1", model: "qwen-plus", keyURL: "https://modelstudio.console.alibabacloud.com/?tab=globalset#/efm/api_key"),
        .init(id: "MOONSHOT", name: "Moonshot AI", base: "https://api.moonshot.ai/v1", model: "kimi-k2-turbo-preview", keyURL: "https://platform.moonshot.ai/console/api-keys"),
        .init(id: "MOONSHOT_CN", name: "Moonshot AI (China)", base: "https://api.moonshot.cn/v1", model: "kimi-k2-turbo-preview", keyURL: "https://platform.moonshot.cn/console/api-keys"),
        .init(id: "ANTHROPIC", name: "Anthropic", base: "https://api.anthropic.com/v1", model: "claude-3-5-haiku-latest", keyURL: "https://console.anthropic.com/settings/keys"),
        .init(id: "GEMINI", name: "Google Gemini", base: "https://generativelanguage.googleapis.com/v1beta/openai", model: "gemini-3.6-flash", keyURL: "https://aistudio.google.com/apikey"),
        .init(id: "OPENROUTER", name: "OpenRouter", base: "https://openrouter.ai/api/v1", model: "openai/gpt-4o-mini", keyURL: "https://openrouter.ai/settings/keys"),
        .init(id: "NANOGPT", name: "NanoGPT", base: "https://nano-gpt.com/api/v1", model: "gpt-4o-mini", keyURL: "https://nano-gpt.com/api"),
        .init(id: "OPENCODE", name: "OpenCode Zen", base: "https://opencode.ai/zen/v1", model: "big-pickle", keyURL: "https://opencode.ai/auth"),
        .init(id: "OPENCODE_GO", name: "OpenCode Go", base: "https://opencode.ai/zen/go/v1", model: "deepseek-v4-flash", keyURL: "https://opencode.ai/auth"),
        .init(id: "GROQ", name: "Groq", base: "https://api.groq.com/openai/v1", model: "llama-3.3-70b-versatile", keyURL: "https://console.groq.com/keys"),
        .init(id: "XAI", name: "xAI", base: "https://api.x.ai/v1", model: "grok-3-mini", keyURL: "https://console.x.ai/"),
        .init(id: "MISTRAL", name: "Mistral", base: "https://api.mistral.ai/v1", model: "mistral-small-latest", keyURL: "https://console.mistral.ai/api-keys"),
        .init(id: "TOGETHER", name: "Together AI", base: "https://api.together.xyz/v1", model: "meta-llama/Llama-3.3-70B-Instruct-Turbo", keyURL: "https://api.together.ai/settings/api-keys"),
        .init(id: "FIREWORKS", name: "Fireworks AI", base: "https://api.fireworks.ai/inference/v1", model: "accounts/fireworks/models/llama-v3p3-70b-instruct", keyURL: "https://fireworks.ai/account/api-keys"),
        .init(id: "CEREBRAS", name: "Cerebras", base: "https://api.cerebras.ai/v1", model: "llama-3.3-70b", keyURL: "https://cloud.cerebras.ai/platform"),
        .init(id: "PERPLEXITY", name: "Perplexity", base: "https://api.perplexity.ai", model: "sonar", keyURL: "https://www.perplexity.ai/settings/api"),
        .init(id: "SILICONFLOW", name: "SiliconFlow", base: "https://api.siliconflow.com/v1", model: "Qwen/Qwen2.5-7B-Instruct", keyURL: "https://cloud.siliconflow.com/account/ak"),
        .init(id: "SILICONFLOW_CN", name: "SiliconFlow (China)", base: "https://api.siliconflow.cn/v1", model: "Qwen/Qwen2.5-7B-Instruct", keyURL: "https://cloud.siliconflow.cn/account/ak"),
        .init(id: "NVIDIA", name: "NVIDIA NIM", base: "https://integrate.api.nvidia.com/v1", model: "meta/llama-3.3-70b-instruct", keyURL: "https://build.nvidia.com/"),
        .init(id: "NEBIUS", name: "Nebius Token Factory", base: "https://api.tokenfactory.nebius.com/v1", model: "meta-llama/Llama-3.3-70B-Instruct", keyURL: "https://studio.nebius.com/"),
        .init(id: "MODELSCOPE", name: "ModelScope", base: "https://api-inference.modelscope.cn/v1", model: "Qwen/Qwen3-235B-A22B-Instruct-2507", keyURL: "https://modelscope.cn/my/myaccesstoken"),
        .init(id: "HUGGINGFACE", name: "Hugging Face", base: "https://router.huggingface.co/v1", model: "Qwen/Qwen2.5-7B-Instruct", keyURL: "https://huggingface.co/settings/tokens"),
        .init(id: "GITHUB_MODELS", name: "GitHub Models", base: "https://models.github.ai/inference", model: "openai/gpt-4.1-mini", keyURL: "https://github.com/settings/tokens"),
        .init(id: "OLLAMA_CLOUD", name: "Ollama Cloud", base: "https://ollama.com/v1", model: "deepseek-v3.1:671b-cloud", keyURL: "https://ollama.com/settings/keys"),
        .init(id: "NOVITA", name: "Novita AI", base: "https://api.novita.ai/openai", model: "meta-llama/llama-3.3-70b-instruct", keyURL: "https://novita.ai/settings/key-management"),
        .init(id: "STEPFUN", name: "StepFun (China)", base: "https://api.stepfun.com/v1", model: "step-1-32k", keyURL: "https://platform.stepfun.com/interface-key"),
        .init(id: "STEPFUN_GLOBAL", name: "StepFun (Global)", base: "https://api.stepfun.ai/v1", model: "step-1-32k", keyURL: "https://platform.stepfun.ai/interface-key"),
        .init(id: "XIAOMI", name: "Xiaomi MiMo", base: "https://api.xiaomimimo.com/v1", model: "mimo-v2-flash", keyURL: "https://platform.xiaomimimo.com/"),
    ]

    static func find(_ id: String) -> AITranslationProvider? { all.first { $0.id == id } }
}

/// A translation prompt: its tone instructions and sampling temperature. The output rules are appended to every one.
struct AITranslationStyle: Identifiable, Equatable, Codable {
    var id: String
    var name: String
    var instructions: String
    var temperature: Double
    var builtIn = false

    static let standardID = "standard"

    static let builtIns: [AITranslationStyle] = [
        .init(id: standardID, name: "标准", instructions: """
            Translate faithfully and accurately: keep the original meaning, tone and level of detail, and follow the \
            source sentences as closely as the target language allows.
            Keep names, places and recurring terms consistent.
            """, temperature: 0, builtIn: true),
        .init(id: "natural", name: "自然口语", instructions: """
            Translate into natural, idiomatic, contemporary language, the way a native speaker would actually write \
            and talk.
            Make dialogue sound like real speech; render idioms, slang, interjections and forms of address with \
            natural equivalents instead of literal wording.
            Keep the meaning, tone and each character's voice; do not add, drop or summarise content.
            Keep names, places and recurring terms consistent.
            """, temperature: 0.3, builtIn: true),
        .init(id: "literary", name: "文学", instructions: """
            You are an experienced literary translator localising a work for publication.
            Write fluent, polished prose with a natural narrative rhythm and rich, precise vocabulary. Restructure \
            sentences freely where the target language reads better, convey imagery, mood and emotion rather than \
            word-for-word wording, and keep each character's voice distinct in dialogue.
            Stay faithful to the plot, meaning and tone; do not add, drop or summarise content.
            Keep names, places and recurring terms consistent.
            """, temperature: 0.5, builtIn: true),
        .init(id: "concise", name: "简洁", instructions: """
            Translate as briefly as the meaning allows: short, punchy wording that fits a small space, without \
            dropping information. Prefer common words over formal ones.
            Keep names, places and recurring terms consistent.
            """, temperature: 0.2, builtIn: true),
    ]
}

enum AITranslationSettings {
    static let enabledKey = "translation.ai.enabled"
    static let consentKey = "translation.ai.consent"
    static let providerKey = "translation.ai.provider"
    static let customEndpointKey = "translation.ai.endpoint"
    static let retryKey = "translation.ai.retryEnabled"
    static let headersKey = "translation.ai.headers"
    static let styleKey = "translation.ai.style"
    static let customStylesKey = "translation.ai.customStyles"
    static let defaultProvider = "OPENAI"

    static func modelKey(_ provider: String) -> String { "translation.ai.model.\(provider)" }

    private static var defaults: UserDefaults { .standard }

    static var provider: String { defaults.string(forKey: providerKey) ?? defaultProvider }
    static var enabled: Bool { defaults.bool(forKey: enabledKey) && defaults.bool(forKey: consentKey) }
    static var customEndpoint: String { defaults.string(forKey: customEndpointKey) ?? "" }

    /// Gemini models Google shut down on 2026-06-01, with its recommended replacements.
    private static let retiredGeminiModels = [
        "gemini-2.0-flash": "gemini-3.6-flash", "gemini-2.0-flash-001": "gemini-3.6-flash",
        "gemini-2.0-flash-lite": "gemini-3.1-flash-lite", "gemini-2.0-flash-lite-001": "gemini-3.1-flash-lite",
    ]

    /// The settings page stores the model name, so a new default alone would not reach existing users.
    static func replaceRetiredModel(_ provider: String) {
        guard provider == "GEMINI", let stored = defaults.string(forKey: modelKey(provider)),
              let replacement = retiredGeminiModels[stored.trimmingCharacters(in: .whitespaces)] else { return }
        defaults.set(replacement, forKey: modelKey(provider))
    }

    static func model(_ provider: String) -> String {
        replaceRetiredModel(provider)
        let stored = defaults.string(forKey: modelKey(provider))?.trimmingCharacters(in: .whitespaces) ?? ""
        return stored.isEmpty ? (AITranslationProvider.find(provider)?.model ?? "") : stored
    }

    /// The chat endpoint: a preset's, or the typed one normalized to `/chat/completions`
    /// (a bare origin without a path defaults to `/v1/chat/completions`).
    static func chatURL(provider: String, custom: String) -> URL? {
        if let preset = AITranslationProvider.find(provider) { return URL(string: preset.chatURL) }
        return normalizeCustomURL(custom, targetSuffix: "/chat/completions", alternateSuffix: "/models")
    }

    static func modelsURL(provider: String, custom: String) -> URL? {
        if let preset = AITranslationProvider.find(provider) { return URL(string: preset.modelsURL) }
        return normalizeCustomURL(custom, targetSuffix: "/models", alternateSuffix: "/chat/completions")
    }

    private static func normalizeCustomURL(_ custom: String, targetSuffix: String, alternateSuffix: String) -> URL? {
        let text = custom.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty,
              var components = URLComponents(string: text),
              let scheme = components.scheme?.lowercased(), ["http", "https"].contains(scheme),
              let host = components.host, !host.isEmpty else { return nil }
        var path = components.percentEncodedPath
        while path.hasSuffix("/") { path.removeLast() }
        let lower = path.lowercased()
        if lower.hasSuffix(targetSuffix) {
            // Keep existing path.
        } else if lower.hasSuffix(alternateSuffix) {
            path = String(path.dropLast(alternateSuffix.count)) + targetSuffix
        } else if path.isEmpty {
            path = "/v1" + targetSuffix
        } else {
            path += targetSuffix
        }
        components.percentEncodedPath = path
        return components.url
    }

    /// "Name: value" lines.
    static func headers(_ text: String) -> [(String, String)] {
        text.split(whereSeparator: \.isNewline).compactMap { line in
            guard let colon = line.firstIndex(of: ":") else { return nil }
            let name = line[..<colon].trimmingCharacters(in: .whitespaces)
            let value = line[line.index(after: colon)...].trimmingCharacters(in: .whitespaces)
            return name.isEmpty ? nil : (name, value)
        }
    }

    /// The custom headers sent to [provider]. They belong to the reader's own endpoint and may hold its credentials, so
    /// a preset gets none; the text is kept for when the custom endpoint is chosen again.
    static func requestHeaders(provider: String, text: String) -> [(String, String)] {
        provider == AITranslationProvider.custom ? headers(text) : []
    }

    // MARK: Keys (Keychain, one per provider)

    private static func keychain(_ provider: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: "org.skepsun.kototoro.translation-api",
         kSecAttrAccount as String: provider]
    }

    static func apiKey(_ provider: String) -> String {
        var query = keychain(provider)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess, let data = result as? Data else { return "" }
        return String(decoding: data, as: UTF8.self)
    }

    static func setAPIKey(_ key: String, provider: String) {
        SecItemDelete(keychain(provider) as CFDictionary)
        let trimmed = key.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        var item = keychain(provider)
        item[kSecValueData as String] = Data(trimmed.utf8)
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(item as CFDictionary, nil)
    }

    // MARK: Styles

    static var customStyles: [AITranslationStyle] {
        get {
            guard let data = defaults.data(forKey: customStylesKey),
                  let styles = try? JSONDecoder().decode([AITranslationStyle].self, from: data) else { return [] }
            return styles
        }
        set { defaults.set(try? JSONEncoder().encode(newValue), forKey: customStylesKey) }
    }

    static var allStyles: [AITranslationStyle] { AITranslationStyle.builtIns + customStyles }

    /// The chosen style; a deleted or blank custom one falls back to the standard style.
    static var style: AITranslationStyle {
        let id = defaults.string(forKey: styleKey) ?? AITranslationStyle.standardID
        let chosen = allStyles.first { $0.id == id }
        if let chosen, !chosen.instructions.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return chosen }
        return AITranslationStyle.builtIns[0]
    }

    /// The request settings, or nil when the API is not set up (a preset needs a key; a custom endpoint may not).
    static var configuration: AITranslationClient.Configuration? {
        let provider = provider
        guard let url = chatURL(provider: provider, custom: customEndpoint) else { return nil }
        let key = apiKey(provider)
        let model = model(provider)
        guard !model.isEmpty, provider == AITranslationProvider.custom || !key.isEmpty else { return nil }
        return .init(url: url, apiKey: key, model: model,
                     headers: requestHeaders(provider: provider, text: defaults.string(forKey: headersKey) ?? ""),
                     style: style, bearerOnly: AITranslationProvider.find(provider) != nil,
                     retryEnabled: defaults.bool(forKey: retryKey))
    }

    /// AI translation is switched on, confirmed and set up.
    static var isActive: Bool { enabled && configuration != nil }

    /// A value that changes when anything affecting the translations does, so cached and rendered ones are redone.
    static var signature: String {
        guard isActive, let configuration else { return "system" }
        let key = SHA256.hash(data: Data(configuration.apiKey.utf8)).prefix(4).map { String(format: "%02x", $0) }.joined()
        return [configuration.url.absoluteString, configuration.model, key, configuration.style.id,
                configuration.style.instructions, "\(configuration.style.temperature)",
                configuration.headers.map { "\($0.0)=\($0.1)" }.joined(separator: ",")].joined(separator: "|")
    }

    /// A short, stable tag of [signature] for cache keys; empty for the system translator.
    static var cacheTag: String {
        guard isActive else { return "" }
        return SHA256.hash(data: Data(signature.utf8)).prefix(6).map { String(format: "%02x", $0) }.joined()
    }
}

/// The glossary's terms for a request's texts, as (original, translation).
typealias AITranslationTerms = ([String]) -> [(String, String)]

enum AITranslationKind {
    case manga, novel
}

enum AITranslationError: LocalizedError {
    case notConfigured
    case http(Int, String)
    case badReply

    var errorDescription: String? {
        switch self {
        case .notConfigured: String(localized: "AI 翻译接口尚未配置")
        case .http(let code, let body):
            body.isEmpty ? String(localized: "接口返回错误 \(code)") : String(localized: "接口返回错误 \(code)：\(body)")
        case .badReply: String(localized: "接口返回了无法识别的内容")
        }
    }
}

/// Chat-completions requests for translation. Several texts go in one request as a JSON array (so the model sees
/// the page's neighbouring bubbles); anything missing from the reply is asked again on its own.
struct AITranslationClient {
    struct Configuration {
        var url: URL
        var apiKey: String
        var model: String
        var headers: [(String, String)]
        var style: AITranslationStyle
        /// Presets authenticate with a bearer token; a custom endpoint also gets `X-API-Key`, as on Android.
        var bearerOnly: Bool
        var retryEnabled = false
    }

    let configuration: Configuration
    var session: URLSession = .shared

    private static let batchLimit = 24
    private static let characterBudget = 4_000
    private static let defaultMaxAttempts = 3
    private static let baseRetryDelayNanoseconds: UInt64 = 600_000_000
    private static let maxRetryDelayNanoseconds: UInt64 = 10_000_000_000

    /// Translations of [texts], in the same order; a text the model could not read comes back empty. Each request
    /// names the fixed translations [terms] gives for its texts.
    func translate(_ texts: [String], source: Locale.Language?, target: Locale.Language,
                   kind: AITranslationKind, terms: AITranslationTerms? = nil) async throws -> [String] {
        var results = Array(repeating: "", count: texts.count)
        var start = 0
        while start < texts.count {
            var end = start
            var characters = 0
            while end < texts.count, end - start < Self.batchLimit,
                  end == start || characters + texts[end].count <= Self.characterBudget {
                characters += texts[end].count
                end += 1
            }
            let chunk = Array(texts[start..<end])
            let batch = chunk.count == 1 ? [:] : try await requestBatch(chunk, source, target, kind, terms)
            for (offset, text) in chunk.enumerated() {
                if let translated = batch[offset + 1], !translated.isEmpty {
                    results[start + offset] = translated
                } else if !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    results[start + offset] = try await requestSingle(text, source, target, kind, terms)
                }
            }
            start = end
        }
        return results
    }

    /// The answer to [prompt] on its own, without a translation style.
    func answer(_ prompt: String) async throws -> String {
        Self.clean(try await chat(system: "Follow the instructions of the message exactly.", user: prompt, temperature: 0))
    }

    /// A one-line check of the configuration.
    func test(target: Locale.Language) async throws -> String {
        try await requestSingle("Hello, how are you?", Locale.Language(identifier: "en"), target, .novel)
    }

    /// The model ids the endpoint lists.
    static func models(url: URL, apiKey: String, headers: [(String, String)], bearerOnly: Bool) async throws -> [String] {
        var request = URLRequest(url: url, timeoutInterval: 30)
        authenticate(&request, apiKey: apiKey, headers: headers, bearerOnly: bearerOnly)
        let (data, response) = try await performWithRetry(session: .shared, request: request)
        try check(response, data)
        guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let items = root["data"] as? [[String: Any]] else { throw AITranslationError.badReply }
        return items.compactMap { $0["id"] as? String }.sorted()
    }

    // MARK: Requests

    private func requestBatch(_ texts: [String], _ source: Locale.Language?, _ target: Locale.Language,
                              _ kind: AITranslationKind, _ terms: AITranslationTerms?) async throws -> [Int: String] {
        let items = texts.enumerated().map { ["id": $0.offset + 1, "text": $0.element] as [String: Any] }
        let array = String(decoding: try JSONSerialization.data(withJSONObject: items), as: UTF8.self)
        let prompt = """
            Translate the "text" of each item from \(Self.name(source)) to \(Self.name(target)).
            Return strict JSON only, in this array format:
            [{"id":1,"translation":"..."},{"id":2,"translation":"..."}]
            Keep ids unchanged. If a text is unreadable or uncertain, use an empty translation.
            \(Self.glossary(terms?(texts) ?? []))
            \(array)
            """
        let content = try await chat(system: Self.system(configuration.style, kind), user: prompt)
        return Self.parseBatch(content)
    }

    private func requestSingle(_ text: String, _ source: Locale.Language?, _ target: Locale.Language,
                               _ kind: AITranslationKind, _ terms: AITranslationTerms? = nil) async throws -> String {
        let prompt = """
            Translate the following text from \(Self.name(source)) to \(Self.name(target)).
            Only output the translation itself.
            \(Self.glossary(terms?([text]) ?? []))
            \(text)
            """
        return Self.clean(try await chat(system: Self.system(configuration.style, kind), user: prompt))
    }

    private func chat(system: String, user: String, temperature: Double? = nil) async throws -> String {
        var body: [String: Any] = [
            "model": configuration.model,
            "temperature": temperature ?? configuration.style.temperature,
            "messages": [["role": "system", "content": system], ["role": "user", "content": user]],
        ]
        if configuration.url.host?.contains("deepseek") == true { body["thinking"] = ["type": "disabled"] }
        // Gemini 3 thinks at a medium level by default, which slows translation.
        if configuration.url.host == "generativelanguage.googleapis.com", configuration.model.hasPrefix("gemini-3") {
            body["reasoning_effort"] = "low"
        }
        var request = URLRequest(url: configuration.url, timeoutInterval: 120)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if configuration.url.host?.lowercased() == "api.perplexity.ai" {
            request.setValue("kototoro", forHTTPHeaderField: "X-Pplx-Integration")
        }
        Self.authenticate(&request, apiKey: configuration.apiKey, headers: configuration.headers,
                          bearerOnly: configuration.bearerOnly)
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        // Inference may have been billed even if the response is lost. Only replay after opt-in.
        let (data, response) = try await Self.performWithRetry(
            session: session, request: request,
            maxAttempts: configuration.retryEnabled ? Self.defaultMaxAttempts : 1
        )
        try Self.check(response, data)
        guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let message = (root["choices"] as? [[String: Any]])?.first?["message"] as? [String: Any] else {
            throw AITranslationError.badReply
        }
        if let content = message["content"] as? String { return content }
        // Some providers answer with content parts.
        if let parts = message["content"] as? [[String: Any]] { return parts.compactMap { $0["text"] as? String }.joined() }
        throw AITranslationError.badReply
    }

    private static func isRetryableStatus(_ statusCode: Int) -> Bool {
        statusCode == 408 || statusCode == 429 || (500...599).contains(statusCode)
    }

    private static let retryableInferenceStatuses: Set<Int> = [408, 429, 500, 502, 503, 504]

    private static func isRetryableError(_ error: Error, inference: Bool) -> Bool {
        if error is CancellationError { return false }
        if let urlError = error as? URLError {
            if inference {
                return [.timedOut, .cannotConnectToHost, .networkConnectionLost].contains(urlError.code)
            }
            return urlError.code != .cancelled
        }
        return false
    }

    private static func canWaitForInferenceRetry(_ response: HTTPURLResponse) -> Bool {
        guard let header = response.value(forHTTPHeaderField: "Retry-After") else { return true }
        guard let seconds = UInt64(header.trimmingCharacters(in: .whitespaces)) else { return false }
        return seconds <= maxRetryDelayNanoseconds / 1_000_000_000
    }

    private static func retryDelayNanoseconds(attemptIndex: Int, response: HTTPURLResponse?) -> UInt64 {
        if let header = response?.value(forHTTPHeaderField: "Retry-After")?.trimmingCharacters(in: .whitespaces),
           let seconds = UInt64(header) {
            let clampedSeconds = min(seconds, maxRetryDelayNanoseconds / 1_000_000_000)
            return clampedSeconds * 1_000_000_000
        }
        let shift = min(max(attemptIndex, 0), 10)
        return min(baseRetryDelayNanoseconds << shift, maxRetryDelayNanoseconds)
    }

    private static func performWithRetry(
        session: URLSession,
        request: URLRequest,
        maxAttempts: Int = defaultMaxAttempts
    ) async throws -> (Data, URLResponse) {
        let inference = request.httpMethod == "POST"
        let boundedAttempts = min(defaultMaxAttempts, max(1, maxAttempts))
        var lastError: Error?
        for attempt in 1...boundedAttempts {
            try Task.checkCancellation()
            do {
                let (data, response) = try await session.data(for: request)
                if let http = response as? HTTPURLResponse,
                   (inference ? retryableInferenceStatuses.contains(http.statusCode) : isRetryableStatus(http.statusCode)),
                   (!inference || canWaitForInferenceRetry(http)),
                   attempt < boundedAttempts {
                    let delay = retryDelayNanoseconds(attemptIndex: attempt - 1, response: http)
                    if delay > 0 { try await Task.sleep(nanoseconds: delay) }
                    continue
                }
                return (data, response)
            } catch {
                if error is CancellationError { throw error }
                lastError = error
                guard isRetryableError(error, inference: inference), attempt < boundedAttempts else { throw error }
                let delay = retryDelayNanoseconds(attemptIndex: attempt - 1, response: nil)
                if delay > 0 { try await Task.sleep(nanoseconds: delay) }
            }
        }
        throw lastError ?? AITranslationError.badReply
    }

    private static func authenticate(_ request: inout URLRequest, apiKey: String, headers: [(String, String)],
                                     bearerOnly: Bool) {
        if !apiKey.isEmpty {
            request.setValue("Bearer \(apiKey)", forHTTPHeaderField: "Authorization")
            if !bearerOnly { request.setValue(apiKey, forHTTPHeaderField: "X-API-Key") }
        }
        for (name, value) in headers { request.setValue(value, forHTTPHeaderField: name) }
    }

    private static func check(_ response: URLResponse, _ data: Data) throws {
        guard let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) else { return }
        var message = String(decoding: data.prefix(300), as: UTF8.self)
        if let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let error = (root["error"] as? [String: Any])?["message"] as? String ?? root["message"] as? String {
            message = error
        }
        throw AITranslationError.http(http.statusCode, message.trimmingCharacters(in: .whitespacesAndNewlines))
    }

    // MARK: Prompt and reply

    static func system(_ style: AITranslationStyle, _ kind: AITranslationKind) -> String {
        let subject = switch kind {
        case .manga:
            """
            You translate text recognized from manga pages: speech bubbles, captions and sound effects. The items of \
            one request come from the same page in reading order, so use them as context. Keep each translation short \
            enough to fit its speech bubble.
            """
        case .novel: "You translate novel text."
        }
        return [subject, style.instructions.trimmingCharacters(in: .whitespacesAndNewlines), """
            Output only the translation.
            Preserve line breaks and paragraph structure.
            Do not explain or add notes.
            """].joined(separator: "\n\n")
    }

    /// The part of a request that fixes the translation of [terms], as Android words it; only an empty line without.
    static func glossary(_ terms: [(String, String)]) -> String {
        guard !terms.isEmpty else { return "" }
        return "\nTerminology glossary. Keep these translations consistent when the term appears:\n"
            + terms.map { "- \($0.0) => \($0.1)\n" }.joined()
    }

    private static func name(_ language: Locale.Language?) -> String {
        guard let language else { return "the original language" }
        return Locale(identifier: "en").localizedString(forIdentifier: language.minimalIdentifier)
            ?? language.minimalIdentifier
    }

    /// Reasoning blocks and surrounding code fences removed.
    static func clean(_ content: String) -> String {
        var text = content.replacingOccurrences(of: "(?is)<think>.*?</think>", with: "", options: .regularExpression)
        text = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.hasPrefix("```") {
            text = text.replacingOccurrences(of: "^```[A-Za-z]*\\s*", with: "", options: .regularExpression)
            text = text.replacingOccurrences(of: "\\s*```$", with: "", options: .regularExpression)
        }
        return text.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// The `[{"id":1,"translation":"..."}]` reply, tolerating prose or fences around the array.
    static func parseBatch(_ content: String) -> [Int: String] {
        let text = clean(content)
        guard let open = text.firstIndex(of: "["), let close = text.lastIndex(of: "]"), open < close,
              let array = try? JSONSerialization.jsonObject(with: Data(text[open...close].utf8)) as? [[String: Any]]
        else { return [:] }
        var result: [Int: String] = [:]
        for item in array {
            let id = (item["id"] as? Int) ?? (item["id"] as? String).flatMap(Int.init)
            if let id, let translation = item["translation"] as? String {
                result[id] = translation.trimmingCharacters(in: .whitespacesAndNewlines)
            }
        }
        return result
    }
}
