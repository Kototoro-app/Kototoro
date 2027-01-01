import Foundation
import KototoroShared
import Security
import SwiftUI
import UniformTypeIdentifiers

/// The three providers are opt-in; the account credentials never enter UserDefaults or a backup.
private enum OnlineSubtitleProvider: String, CaseIterable, Identifiable {
    case openSubtitles = "OPENSUBTITLES", assrt = "ASSRT", subDL = "SUBDL"
    var id: String { rawValue }
    var title: String {
        switch self {
        case .openSubtitles: return "OpenSubtitles"
        case .assrt: return "ASSRT"
        case .subDL: return "SubDL"
        }
    }
}

private struct OnlineSubtitleCredentials: Equatable {
    var openKey = ""
    var openToken = ""
    var assrt = ""
    var subDL = ""

    private static let service = "org.skepsun.kototoro.online-subtitles"

    static func read() throws -> Self {
        var result = Self()
        result.openKey = try retrieve("opensubtitles-key")
        result.openToken = try retrieve("opensubtitles-token")
        result.assrt = try retrieve("assrt-token")
        result.subDL = try retrieve("subdl-key")
        return result
    }

    func save() throws {
        try write(openKey, account: "opensubtitles-key")
        try write(openToken, account: "opensubtitles-token")
        try write(assrt, account: "assrt-token")
        try write(subDL, account: "subdl-key")
    }

    func configured(_ provider: OnlineSubtitleProvider) -> Bool {
        switch provider {
        case .openSubtitles: return !openKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        case .assrt: return !assrt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        case .subDL: return !subDL.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }
    }

    func service(for provider: OnlineSubtitleProvider?) -> IosOnlineSubtitles {
        func key(_ value: String, for site: OnlineSubtitleProvider) -> String {
            guard provider == nil || provider == site else { return "" }
            return value.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "1.0"
        return IosOnlineSubtitles(openSubtitlesKey: key(openKey, for: .openSubtitles),
                                  openSubtitlesAccessToken: key(openToken, for: .openSubtitles),
                                  assrtToken: key(assrt, for: .assrt), subDlKey: key(subDL, for: .subDL),
                                  userAgent: "Kototoro-iOS/\(version)")
    }

    private static func query(_ account: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: service,
         kSecAttrAccount as String: account]
    }

    private static func retrieve(_ account: String) throws -> String {
        var fields = query(account)
        fields[kSecReturnData as String] = true
        fields[kSecMatchLimit as String] = kSecMatchLimitOne
        var data: CFTypeRef?
        let status = SecItemCopyMatching(fields as CFDictionary, &data)
        if status == errSecItemNotFound { return "" }
        guard status == errSecSuccess, let bytes = data as? Data, let value = String(data: bytes, encoding: .utf8) else {
            throw CocoaError(.fileReadUnknown)
        }
        return value
    }

    private func write(_ value: String, account: String) throws {
        let fields = Self.query(account)
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty {
            let status = SecItemDelete(fields as CFDictionary)
            guard status == errSecSuccess || status == errSecItemNotFound else { throw CocoaError(.fileWriteUnknown) }
            return
        }
        let values: [String: Any] = [kSecValueData as String: Data(trimmed.utf8),
                                    kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly]
        var status = SecItemUpdate(fields as CFDictionary, values as CFDictionary)
        if status == errSecItemNotFound {
            status = SecItemAdd(fields.merging(values) { _, new in new } as CFDictionary, nil)
        }
        guard status == errSecSuccess else { throw CocoaError(.fileWriteUnknown) }
    }
}

private struct OnlineSubtitleQuery: Equatable {
    var title: String
    var movie = false
    var year = ""
    var imdb = ""
    var tmdb = ""
    var season = ""
    var episode = ""
    var language = OnlineSubtitleLanguage.preferred
    var provider: OnlineSubtitleProvider?

    init(title: String, chapterNumber: Float) {
        self.title = title
        if chapterNumber.isFinite, chapterNumber.rounded() == chapterNumber, (1...99999).contains(chapterNumber) {
            episode = String(Int(chapterNumber))
        }
    }

    enum Field: Hashable { case title, season, episode, year, imdb, tmdb }

    // Keep the same contract as SubtitleSearchQuery.validated(). In particular, an episode number
    // is not proof of season 1. Explain exactly what needs attention instead of silently disabling.
    var invalidField: (Field, String)? {
        let name = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty, name.utf16.count <= 300 else {
            return (.title, String(localized: "请输入作品名称（最多 300 个字符）。"))
        }
        if !movie {
            if Int32(season).map({ $0 >= 0 }) != true {
                return (.season, String(localized: "剧集搜索需要季号，请核对后填写。"))
            }
            if Int32(episode).map({ $0 >= 0 }) != true {
                return (.episode, String(localized: "剧集搜索需要集数，请核对后填写。"))
            }
        }
        if !year.isEmpty, Int32(year).map({ (1870...2200).contains($0) }) != true {
            return (.year, String(localized: "发行年份须为 1870 至 2200，或留空。"))
        }
        if !imdb.isEmpty, imdb.range(of: "^tt[0-9]{5,12}$", options: .regularExpression) == nil {
            return (.imdb, String(localized: "IMDb ID 须以 tt 开头，后接 5 至 12 位数字，或留空。"))
        }
        if !tmdb.isEmpty, Int64(tmdb).map({ $0 > 0 }) != true {
            return (.tmdb, String(localized: "TMDB ID 须为正整数，或留空。"))
        }
        return nil
    }
}

private enum OnlineSubtitleLanguage {
    static let options = ["", "zh-Hans", "zh-Hant", "zh+en", "zh", "en", "ja", "ko", "ar", "id", "fr", "es", "pt-BR", "ru"]
    static var preferred: String {
        let tag = Locale.preferredLanguages.first?.lowercased() ?? "en"
        if tag.hasPrefix("zh") {
            return tag.contains("hant") || tag.contains("-tw") || tag.contains("-hk") ? "zh-Hant" : "zh-Hans"
        }
        let code = tag.split(separator: "-").first.map(String.init) ?? "en"
        return options.contains(code) ? code : ""
    }

    static func title(_ language: String?) -> String {
        switch language {
        case nil: return String(localized: "未知语言")
        case "": return String(localized: "全部字幕语言")
        case "zh-Hans": return String(localized: "简体中文")
        case "zh-Hant": return String(localized: "繁体中文")
        case "zh+en": return String(localized: "中英双语")
        case .some(let value): return Locale.current.localizedString(forIdentifier: value) ?? value
        }
    }
}

private final class OnlineSubtitleProgress: NSObject, IosOnlineSubtitleProgress, @unchecked Sendable {
    let receive: @MainActor (IosOnlineSubtitleProviderResult) -> Void
    init(receive: @escaping @MainActor (IosOnlineSubtitleProviderResult) -> Void) { self.receive = receive }
    func completed(result: IosOnlineSubtitleProviderResult) {
        Task { @MainActor [receive] in receive(result) }
    }
}

@MainActor
private final class OnlineSubtitleSearchModel: ObservableObject {
    @Published private(set) var results: [IosOnlineSubtitleProviderResult] = []
    @Published private(set) var busy = false
    @Published private(set) var didSearch = false
    @Published private(set) var message: String?
    private var generation = UUID()
    private var job: Task<Void, Never>?
    private var searchCredentials: OnlineSubtitleCredentials?
    private var cached: (id: String, file: IosOnlineSubtitleFile)?
    @Published private(set) var needsEncoding = false
    private var pending: (candidate: IosOnlineSubtitleCandidate, raw: IosRawSubtitle, apply: @MainActor (IosOnlineSubtitleFile) throws -> Void)?

    func clear() {
        cancel()
        results = []
        didSearch = false
        searchCredentials = nil
        cached = nil
        message = nil
    }

    func cancel() {
        generation = UUID()
        job?.cancel()
        job = nil
        busy = false
        pending = nil
        needsEncoding = false
    }

    func notice(_ value: String?) { message = value }

    func search(_ query: OnlineSubtitleQuery, credentials: OnlineSubtitleCredentials) {
        guard query.invalidField == nil else { return }
        clear()
        searchCredentials = credentials
        let request = generation
        busy = true
        didSearch = true
        job = Task {
            let client = credentials.service(for: query.provider)
            let cancellation = IosCancellation()
            defer {
                client.close()
                if generation == request { busy = false; job = nil }
            }
            let progress = OnlineSubtitleProgress { [weak self] outcome in
                guard let self, self.generation == request, self.busy else { return }
                self.include(outcome)
            }
            do {
                let outcomes = try await withTaskCancellationHandler {
                    try await client.search(title: query.title.trimmingCharacters(in: .whitespacesAndNewlines),
                        movie: query.movie, year: Int32(query.year) ?? -1, imdbId: query.imdb,
                        tmdbId: Int64(query.tmdb) ?? -1, season: Int32(query.season) ?? -1,
                        episode: Int32(query.episode) ?? -1, languages: query.language.isEmpty ? [] : [query.language],
                        progress: progress, cancellation: cancellation)
                } onCancel: { cancellation.cancel() }
                guard !Task.isCancelled, generation == request else { return }
                results = outcomes.sorted { $0.provider < $1.provider }
                if outcomes.isEmpty {
                    message = String(localized: "没有字幕服务返回结果，请检查字幕服务设置后重试。")
                }
            } catch {
                guard !Task.isCancelled, generation == request else { return }
                message = String(localized: "字幕搜索失败，请检查网络和搜索条件。")
            }
        }
    }

    private func include(_ outcome: IosOnlineSubtitleProviderResult) {
        var updated = results.filter { $0.provider != outcome.provider }
        updated.append(outcome)
        results = updated.sorted { $0.provider < $1.provider }
    }

    func fetch(_ candidate: IosOnlineSubtitleCandidate, apply: @escaping @MainActor (IosOnlineSubtitleFile) throws -> Void) {
        guard !busy, let credentials = searchCredentials,
              let provider = OnlineSubtitleProvider(rawValue: candidate.provider),
              results.contains(where: { $0.candidates.contains { $0.id == candidate.id } }) else { return }
        pending = nil
        needsEncoding = false
        if let cached, cached.id == candidate.id {
            do { message = nil; try apply(cached.file) }
            catch is CancellationError {}
            catch { message = String(localized: "无法使用此字幕文件") }
            return
        }

        let request = generation
        busy = true
        message = nil
        job = Task {
            let client = credentials.service(for: provider)
            let cancellation = IosCancellation()
            defer {
                client.close()
                if generation == request { busy = false; job = nil }
            }
            do {
                let result = try await withTaskCancellationHandler {
                    try await client.download(candidate: candidate, cancellation: cancellation)
                } onCancel: { cancellation.cancel() }
                guard !Task.isCancelled, generation == request else { return }
                guard let file = result.file else {
                    if result.failure == "ENCODING_REQUIRED", let raw = result.raw {
                        pending = (candidate, raw, apply)
                        needsEncoding = true
                    } else {
                        message = Self.failureText(result.failure, retry: result.retryAfterSeconds)
                    }
                    return
                }
                cached = (candidate.id, file)
                try apply(file)
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, generation == request else { return }
                message = String(localized: "无法使用此字幕文件")
            }
        }
    }

    func chooseEncoding(_ encoding: String) {
        guard let pending else { return }
        let result = IosSubtitleFiles.companion.normalize(raw: pending.raw, encoding: encoding, languageHint: pending.candidate.language)
        guard let file = result.file else {
            message = Self.failureText(result.failure, retry: result.retryAfterSeconds)
            return
        }
        self.pending = nil
        needsEncoding = false
        cached = (pending.candidate.id, file)
        do { message = nil; try pending.apply(file) }
        catch is CancellationError {}
        catch { message = String(localized: "无法使用此字幕文件") }
    }

    func discardEncoding() {
        pending = nil
        needsEncoding = false
    }

    static func failureText(_ failure: String?, retry: Int64) -> String {
        switch failure {
        case "AUTHENTICATION": return String(localized: "凭据无效，请检查此服务的 API 密钥。")
        case "RATE_LIMIT":
            return retry > 0 ? String(localized: "请求受限，请在 \(retry) 秒后重试。") : String(localized: "请求受限，请稍后重试。")
        case "ENCODING_REQUIRED": return String(localized: "请选择字幕编码。")
        case "UNSUPPORTED": return String(localized: "字幕格式或编码暂不支持。")
        case "NOT_FOUND": return String(localized: "字幕已不可用。")
        case "OVERSIZE": return String(localized: "字幕文件过大。")
        case "INVALID_RESPONSE": return String(localized: "字幕服务返回了无效数据。")
        default: return String(localized: "字幕服务不可用，请稍后重试。")
        }
    }
}

/// Native track search fits the existing player controls. Nothing is sent until Search; credentials are
/// individually configured and fetched from device-only Keychain, never from source extensions.
@MainActor
struct OnlineSubtitleSearchView: View {
    let player: VideoPlayerModel
    let contextID: UUID
    @Environment(\.dismiss) private var dismiss
    @StateObject private var model = OnlineSubtitleSearchModel()
    @State private var query: OnlineSubtitleQuery
    @State private var credentials = OnlineSubtitleCredentials()
    @State private var draft = OnlineSubtitleCredentials()
    @FocusState private var focused: OnlineSubtitleQuery.Field?
    @State private var pendingCorrection: OnlineSubtitleQuery.Field?
    @State private var configuring = false
    @State private var showingMatchInfo = false
    @State private var suggestedBinding: OnlineSubtitleQuery?
    @State private var credentialError: String?
    @State private var hideSDH = false
    @State private var hideMachine = false
    @State private var loadedID: String?
    @State private var exporting = false
    @State private var export: OnlineSubtitleDocument?

    init(player: VideoPlayerModel, contextID: UUID) {
        self.player = player
        self.contextID = contextID
        _query = State(initialValue: OnlineSubtitleQuery(
            title: player.content.canonicalTitle, chapterNumber: player.chapter.number
        ))
    }

    var body: some View {
        NavigationStack {
            ScrollViewReader { scroll in
                searchForm(scroll)
                    .onChange(of: model.didSearch) { _, started in
                        if started { scroll.scrollTo("subtitle.results", anchor: .top) }
                    }
            }
            .navigationTitle("搜索在线字幕")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } } }
            .fileExporter(isPresented: $exporting, document: export, contentType: export?.type ?? .plainText,
                          defaultFilename: export?.fileName) { result in
                if case .success = result { model.notice(String(localized: "字幕已保存")) }
                else if case .failure(let error as CocoaError) = result, error.code == .userCancelled {}
                else { model.notice(String(localized: "无法保存字幕")) }
                export = nil
            }
            .task { await prepare() }
            .onChange(of: showingMatchInfo) { _, shown in
                if shown, let field = pendingCorrection {
                    pendingCorrection = nil
                    focused = field
                }
            }
            .onChange(of: query) { _, updated in
                if let binding = suggestedBinding, (updated.title != binding.title || updated.movie != binding.movie) {
                    if updated.tmdb == binding.tmdb { query.tmdb = "" }
                    if updated.year == binding.year { query.year = "" }
                    suggestedBinding = nil
                }
                model.clear()
            }
            .onChange(of: player.subtitleContextID) { _, updated in
                if updated != contextID { model.clear(); dismiss() }
            }
            .onDisappear { model.clear() }
            .accessibilityIdentifier("player.subtitleSearch")
        }
    }

    private func searchForm(_ scroll: ScrollViewProxy) -> some View {
        List {
            Section {
                TextField("作品名称", text: $query.title)
                    .focused($focused, equals: .title)
                    .accessibilityIdentifier("player.subtitleSearch.title")
                Picker("作品类型", selection: $query.movie) {
                    Text("剧集").tag(false)
                    Text("电影").tag(true)
                }
                if !query.movie {
                    HStack {
                        TextField("季号", text: $query.season).keyboardType(.numberPad)
                            .focused($focused, equals: .season)
                            .accessibilityIdentifier("player.subtitleSearch.season")
                        Divider()
                        TextField("集数", text: $query.episode).keyboardType(.numberPad)
                            .focused($focused, equals: .episode)
                            .accessibilityIdentifier("player.subtitleSearch.episode")
                    }
                }
                Picker("字幕语言", selection: $query.language) {
                    ForEach(OnlineSubtitleLanguage.options, id: \.self) { lang in
                        Text(OnlineSubtitleLanguage.title(lang)).tag(lang)
                    }
                }
                Picker("字幕服务", selection: $query.provider) {
                    Text("全部已配置服务").tag(Optional<OnlineSubtitleProvider>.none)
                    ForEach(OnlineSubtitleProvider.allCases.filter(credentials.configured)) {
                        Text($0.title).tag(Optional($0))
                    }
                }
                DisclosureGroup("匹配信息（可选）", isExpanded: $showingMatchInfo) {
                    TextField("发行年份", text: $query.year).keyboardType(.numberPad)
                        .focused($focused, equals: .year)
                    TextField("IMDb ID", text: $query.imdb).textInputAutocapitalization(.never).autocorrectionDisabled()
                        .focused($focused, equals: .imdb)
                    TextField("TMDB ID", text: $query.tmdb).keyboardType(.numberPad)
                        .focused($focused, equals: .tmdb)
                }
                Button {
                    guard player.subtitleContextID == contextID else { dismiss(); return }
                    if !hasProviders {
                        focused = nil
                        configuring = true
                        withAnimation { scroll.scrollTo("subtitle.credentials", anchor: .top) }
                    } else if let (field, _) = query.invalidField {
                        if [.year, .imdb, .tmdb].contains(field), !showingMatchInfo {
                            pendingCorrection = field
                            showingMatchInfo = true
                        } else {
                            focused = field
                        }
                    } else {
                        focused = nil
                        model.search(query, credentials: credentials)
                    }
                } label: {
                    if model.busy {
                        HStack { ProgressView(); Text("正在请求字幕服务…") }
                            .frame(maxWidth: .infinity, alignment: .leading)
                    } else if !hasProviders {
                        Label("配置字幕服务", systemImage: "key")
                            .frame(maxWidth: .infinity, alignment: .leading)
                    } else {
                        Label("搜索字幕", systemImage: "magnifyingglass")
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
                .disabled(model.busy)
                .accessibilityIdentifier("player.subtitleSearch.search")
                if !hasProviders {
                    Text("先配置至少一个字幕服务的 API 密钥，再搜索字幕。")
                        .font(.footnote).foregroundStyle(.secondary)
                        .accessibilityIdentifier("player.subtitleSearch.requirement")
                } else if let (_, message) = query.invalidField {
                    Text(verbatim: message)
                        .font(.footnote).foregroundStyle(.secondary)
                        .accessibilityIdentifier("player.subtitleSearch.requirement")
                }
            } footer: {
                Text("请核对季号、集数和版本。字幕搜索会将上述作品信息发送给所选字幕服务。")
            }

            if model.didSearch {
                Section {
                    Toggle("隐藏听障字幕", isOn: $hideSDH)
                        .id("subtitle.results")
                    Toggle("隐藏机器翻译", isOn: $hideMachine)
                    if model.busy {
                        HStack {
                            ProgressView()
                            Spacer()
                            Button("取消") { model.cancel(); model.notice(String(localized: "已取消")) }
                        }
                    }
                    if model.needsEncoding {
                        SubtitleEncodingChoices(onChoose: { model.chooseEncoding($0) }, onCancel: { model.discardEncoding() })
                    }
                    if let message = model.message { Text(message).foregroundStyle(.secondary) }
                }
                ForEach(model.results, id: \.provider) { outcome in
                    Section {
                        if let failure = outcome.failure {
                            Text(OnlineSubtitleSearchModel.failureText(failure, retry: outcome.retryAfterSeconds))
                                .foregroundStyle(.secondary)
                        } else {
                            let candidates = outcome.candidates.filter {
                                !(hideSDH && $0.hearingImpaired == "yes") &&
                                !(hideMachine && $0.machineTranslated == "yes")
                            }
                            if candidates.isEmpty { Text("未找到匹配字幕").foregroundStyle(.secondary) }
                            ForEach(candidates, id: \.id) { candidate in
                                candidateRow(candidate)
                            }
                        }
                    } header: {
                        if outcome.provider == "ASSRT" {
                            Link("ASSRT（射手网）", destination: URL(string: "https://assrt.net/")!)
                        } else {
                            Text(OnlineSubtitleProvider(rawValue: outcome.provider)?.title ?? outcome.provider)
                        }
                    }
                }
            }
            Section {
                DisclosureGroup(isExpanded: $configuring) {
                    SecureField("OpenSubtitles API 密钥", text: $draft.openKey)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                    SecureField("OpenSubtitles 访问令牌（可选）", text: $draft.openToken)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                    Link("OpenSubtitles", destination: URL(string: "https://www.opensubtitles.com/")!)
                    SecureField("ASSRT API 令牌", text: $draft.assrt)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                    Link("ASSRT（射手网）", destination: URL(string: "https://assrt.net/")!)
                    SecureField("SubDL API 密钥", text: $draft.subDL)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                    Link("SubDL", destination: URL(string: "https://subdl.com/")!)
                    Button("保存凭据") { saveCredentials() }
                        .disabled(draft == credentials || model.busy)
                    if let credentialError { Text(credentialError).foregroundStyle(.red).font(.footnote) }
                } label: {
                    Label("字幕服务设置", systemImage: "key")
                }
                .id("subtitle.credentials")
            } footer: {
                Text("API 密钥仅保存在此设备的钥匙串中，不随备份同步。")
            }
        }
    }

    private var hasProviders: Bool {
        if let selected = query.provider { return credentials.configured(selected) }
        return OnlineSubtitleProvider.allCases.contains(where: credentials.configured)
    }

    private func prepare() async {
        do {
            credentials = try OnlineSubtitleCredentials.read()
            draft = credentials
            configuring = !hasProviders
        } catch {
            credentialError = String(localized: "无法访问安全存储")
            configuring = true
        }
        // Reuse an already bound, uniquely identified TMDB work only. No automatic remote search/association.
        let initial = query
        guard let tracking = player.library?.tracking,
              let bindings = try? await tracking.bindings(content: player.content), !Task.isCancelled,
              player.subtitleContextID == contextID, query == initial, !model.didSearch else { return }
        let matches = bindings.filter { $0.service == 9 && ($0.remoteType == "movie" || $0.remoteType == "tv") }
        guard matches.count == 1, let item = matches.first, let remoteType = item.remoteType,
              let rawId = IosOnlineSubtitles.companion.tmdbIdForBinding(encodedId: item.remoteId, remoteType: remoteType)
        else { return }
        query.tmdb = rawId
        query.movie = item.remoteType == "movie"
        if let year = item.year { query.year = year.stringValue }
        suggestedBinding = query
        showingMatchInfo = true
    }

    private func saveCredentials() {
        do {
            try draft.save()
            credentials = try OnlineSubtitleCredentials.read()
            draft = credentials
            if let provider = query.provider, !credentials.configured(provider) { query.provider = nil }
            model.clear()
            configuring = !hasProviders
            credentialError = nil
        } catch {
            // A Keychain operation can fail after another saved successfully: reflect actual reads.
            if let stored = try? OnlineSubtitleCredentials.read() { credentials = stored }
            model.clear()
            credentialError = String(localized: "无法保存安全凭据")
        }
    }

    private func candidateRow(_ candidate: IosOnlineSubtitleCandidate) -> some View {
        HStack(alignment: .center, spacing: 12) {
            Button {
                model.fetch(candidate) { file in
                    try player.loadOnlineSubtitle(file, candidate: candidate, contextID: contextID)
                    loadedID = candidate.id
                    model.notice(String(localized: "字幕已加载"))
                }
            } label: {
                VStack(alignment: .leading, spacing: 4) {
                    HStack {
                        Text(OnlineSubtitleLanguage.title(candidate.language)).font(.subheadline.weight(.semibold))
                        if loadedID == candidate.id { Image(systemName: "checkmark.circle.fill").foregroundStyle(.tint) }
                    }
                    Text(candidate.releaseLabel ?? candidate.fileName ?? candidate.title)
                        .font(.subheadline).lineLimit(3)
                    Text(details(candidate)).font(.caption).foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.borderless)
            .disabled(model.busy)
            Button {
                model.fetch(candidate) { file in
                    guard player.subtitleContextID == contextID else { throw CancellationError() }
                    export = OnlineSubtitleDocument(file: file)
                    exporting = true
                }
            } label: {
                Image(systemName: "square.and.arrow.down")
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.borderless)
            .disabled(model.busy)
            .accessibilityLabel("保存原始字幕")
        }
    }

    private func details(_ candidate: IosOnlineSubtitleCandidate) -> String {
        var metadata = [candidate.format?.uppercased(), candidate.season >= 0 && candidate.episode >= 0 ?
                        "S\(candidate.season)E\(candidate.episode)" : nil].compactMap { $0 }
        if !query.movie && (candidate.season < 0 || candidate.episode < 0) {
            metadata.append(String(localized: "季集未知"))
        }
        if candidate.hearingImpaired == "yes" { metadata.append(String(localized: "听障字幕")) }
        if candidate.machineTranslated == "yes" { metadata.append(String(localized: "机器翻译")) }
        if candidate.hearingImpaired == "unknown" || candidate.machineTranslated == "unknown" {
            metadata.append(String(localized: "部分标记未知"))
        }
        return metadata.joined(separator: " · ")
    }
}

struct OnlineSubtitleDocument: FileDocument {
    static var readableContentTypes: [UTType] { [.plainText, .data, type("srt"), type("vtt"), type("ass"), type("ssa")] }
    let data: Data
    let fileName: String
    var type: UTType { Self.type((fileName as NSString).pathExtension) }

    init(file: IosOnlineSubtitleFile, adjusted: Bool = false) {
        data = (adjusted ? file.bytes : file.originalBytes) as Data
        if adjusted {
            let name = file.fileName as NSString
            fileName = name.deletingPathExtension + "-adjusted." + name.pathExtension
        } else {
            fileName = file.fileName
        }
    }

    init(configuration: ReadConfiguration) throws { throw CocoaError(.fileReadUnsupportedScheme) }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: data)
    }

    private static func type(_ ext: String) -> UTType { UTType(filenameExtension: ext, conformingTo: .text) ?? .plainText }
}


/// A deliberate encoding choice resolves an ambiguous legacy file locally, without another provider request.
@MainActor
struct SubtitleEncodingChoices: View {
    let onChoose: @MainActor (String) -> Void
    let onCancel: @MainActor () -> Void
    var body: some View {
        Text("请选择字幕编码。").font(.footnote).foregroundStyle(.secondary)
        ForEach(["UTF-8", "GB18030", "Big5", "UTF-16LE", "UTF-16BE"], id: \.self) { encoding in
            Button(encoding) { onChoose(encoding) }
        }
        Button("取消", role: .cancel, action: onCancel)
    }
}

/// The player's external cue overlay uses an immutable source and a time offset. Source/embedded tracks
/// cannot be silently rewritten. File import/export is explicitly initiated from this sheet.
@MainActor
struct VideoSubtitleTimingView: View {
    @ObservedObject var model: VideoPlayerModel
    let contextID: UUID
    @Environment(\.dismiss) private var dismiss
    @State private var importing = false
    @State private var exporting = false
    @State private var export: OnlineSubtitleDocument?
    @State private var message: String?
    @State private var importTask: Task<Void, Never>?

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Button {
                        importing = true
                    } label: {
                        Label("从文件加载字幕", systemImage: "folder")
                    }
                    .accessibilityIdentifier("player.subtitleTiming.import")
                    .disabled(importTask != nil)
                    if model.subtitleNeedsEncoding {
                        SubtitleEncodingChoices(onChoose: { encoding in
                            do { try model.chooseSubtitleEncoding(encoding); message = nil }
                            catch { message = String(localized: "无法使用此字幕文件") }
                        }, onCancel: { model.cancelSubtitleEncoding() })
                    }
                    if importTask != nil { ProgressView() }
                } footer: {
                    Text("支持 SRT、VTT、ASS 和 SSA。ASS/SSA 在 iOS 上以纯文本显示，原始排版文件仍可保存。")
                }
                Section {
                    if let file = model.currentExternalFile {
                        Text(file.fileName).font(.footnote).foregroundStyle(.secondary)
                        HStack {
                            Text("字幕时间偏移")
                            Spacer()
                            Text(String(format: "%+.1f s", Double(model.subtitleOffsetMillis) / 1000))
                                .monospacedDigit()
                                .accessibilityIdentifier("player.subtitleTiming.offset")
                        }
                        HStack(spacing: 12) {
                            timingButton(-500, "-0.5 s")
                            timingButton(-100, "-0.1 s")
                            timingButton(100, "+0.1 s")
                            timingButton(500, "+0.5 s")
                        }
                        Button("重置") { model.setSubtitleOffset(0) }
                            .disabled(model.subtitleOffsetMillis == 0)
                            .accessibilityIdentifier("player.subtitleTiming.reset")
                    } else {
                        Text("时间偏移仅适用于已加载的外挂字幕。内嵌字幕不支持此操作。")
                            .foregroundStyle(.secondary)
                    }
                } footer: {
                    Text("正值延后字幕，负值提前字幕。仅影响当前视频和字幕轨道。")
                }
                if let file = model.currentExternalFile {
                    Section {
                        Button {
                            export = OnlineSubtitleDocument(file: file)
                            exporting = true
                        } label: {
                            Label("保存原始字幕", systemImage: "square.and.arrow.down")
                        }
                        Button {
                            let result = IosSubtitleFiles.companion.shifted(file: file, offsetMillis: model.subtitleOffsetMillis)
                            if let adjusted = result.file {
                                export = OnlineSubtitleDocument(file: adjusted, adjusted: true)
                                exporting = true
                            } else { message = String(localized: "无法生成调整后的字幕") }
                        } label: {
                            Label("保存调整后的字幕", systemImage: "square.and.arrow.down")
                        }
                        .disabled(model.subtitleOffsetMillis == 0)
                    } footer: {
                        Text("原始字幕不会被覆盖；调整后的文件使用独立文件名。")
                    }
                }
                if let message { Text(message).foregroundStyle(.secondary) }
            }
            .navigationTitle("字幕时间偏移与文件")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } } }
            .fileImporter(isPresented: $importing, allowedContentTypes: OnlineSubtitleDocument.readableContentTypes) { result in
                guard case .success(let url) = result, model.subtitleContextID == contextID else { return }
                importTask = Task {
                    defer { importTask = nil }
                    do { try await model.importLocalSubtitle(url, contextID: contextID); message = nil }
                    catch is CancellationError {}
                    catch { message = String(localized: "无法使用此字幕文件") }
                }
            }
            .fileExporter(isPresented: $exporting, document: export, contentType: export?.type ?? .plainText,
                          defaultFilename: export?.fileName) { result in
                if case .success = result { message = String(localized: "字幕已保存") }
                else if case .failure(let error as CocoaError) = result, error.code == .userCancelled {}
                else { message = String(localized: "无法保存字幕") }
                export = nil
            }
            .onChange(of: model.subtitleContextID) { _, value in
                if value != contextID { importTask?.cancel(); dismiss() }
            }
            .onDisappear {
                importTask?.cancel()
                model.cancelSubtitleEncoding()
            }
            .accessibilityIdentifier("player.subtitleTiming")
        }
    }

    private func timingButton(_ delta: Int64, _ label: String) -> some View {
        Button(label) {
            if model.setSubtitleOffset(model.subtitleOffsetMillis + delta) { message = nil }
            else { message = String(localized: "此偏移将移除全部字幕，未应用。") }
        }
            .buttonStyle(.bordered)
            .frame(maxWidth: .infinity)
            .accessibilityIdentifier("player.subtitleTiming.\(delta)")
    }
}
