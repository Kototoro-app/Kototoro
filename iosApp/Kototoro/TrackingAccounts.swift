import AuthenticationServices
import Combine
import KototoroShared
import Security
import SwiftUI

/// One account owner for all screens; refreshed credentials are saved after every account operation.
@MainActor
final class TrackingAccountsModel: ObservableObject {
    static let comickService: Int32 = 11
    static let comickScheme = "org.skepsun.kototoro"
    static let comickRedirect = "org.skepsun.kototoro:/oauth/comick"

    static func isAuthorizationCallback(_ url: URL) -> Bool {
        // The provider requires a private-use scheme with no authority (single slash).
        if url.scheme?.lowercased() == comickScheme { return true }
        if url.absoluteString.components(separatedBy: "?").first == "kototoro://mangabaka-auth" { return true }
        return url.scheme == "kototoro" && ["shikimori-auth", "anilist-auth", "mal-auth", "bangumi-auth", "simkl-auth", "tmdb-auth"].contains(url.host ?? "")
    }
    @Published private(set) var accounts: [Int32: String] = [:]
    @Published private(set) var avatars: [Int32: String] = [:]
    @Published private(set) var syncMessages: [String: String] = UserDefaults.standard.dictionary(forKey: "tracking.syncMessages") as? [String: String] ?? [:]
    @Published private(set) var syncFailures: Set<String> = Set(UserDefaults.standard.stringArray(forKey: "tracking.syncFailures") ?? [])
    @Published private(set) var revision = 0
    private var api: IosTrackingAccounts?
    private(set) var tracking: IosTracking?
    private let authorizationPage = AuthorizationPage()
    private var preparing: Task<Void, Never>?
    private var syncing: Set<String> = []
    private var accountIdentities: [Int32: String] = [:]
    @Published private(set) var writableAccounts: Set<Int32> = []

    func prepare(_ tracking: IosTracking?) async {
        if let preparing { await preparing.value; return }
        guard api == nil, let tracking else { return }
        self.tracking = tracking
        api = tracking.accounts
        tracking.accounts.setMangaBakaKeychain(read: {
            do {
                guard let value = try TrackingKeychain.read(8) else { return nil }
                return String(data: value, encoding: .utf8) ?? ""
            } catch { return "" }
        }, write: { value in
            do {
                try TrackingKeychain.write(value?.data(using: .utf8), 8)
                return nil
            } catch { return error.localizedDescription }
        })
        tracking.accounts.setComickKeychain(read: {
            do {
                guard let value = try TrackingKeychain.read(Self.comickService) else { return nil }
                return String(data: value, encoding: .utf8) ?? ""
            } catch { return "" }
        }, write: { value in
            do {
                try TrackingKeychain.write(value?.data(using: .utf8), Self.comickService)
                return nil
            } catch { return error.localizedDescription }
        })
        let task = Task {
            for site in tracking.sites where site.supportsAccount && site.id != 8 && site.id != Self.comickService {
                do {
                    if let data = try TrackingKeychain.read(site.id), let value = String(data: data, encoding: .utf8) {
                        try await tracking.accounts.restore(serialized: value)
                    }
                } catch { syncMessages["account.\(site.id)"] = String(localized: "无法读取账号，请重新连接：\(error.localizedDescription)") }
            }
            await refresh()
        }
        preparing = task
        await task.value
        preparing = nil
        Task { await backfillProfiles() }
    }

    /// Accounts connected before avatars were stored have none; read their profiles once and keep the result.
    private func backfillProfiles() async {
        guard let api, let changed = try? await api.backfillProfiles(), !changed.isEmpty else { return }
        for service in changed { try? await persist(service.int32Value) }
        await refresh()
    }

    private func refresh() async {
        guard let api else { return }
        if let values = try? await api.accounts() {
            accounts = Dictionary(uniqueKeysWithValues: values.map { ($0.service, $0.username) })
            avatars = Dictionary(uniqueKeysWithValues: values.compactMap { account in
                account.avatarUrl.flatMap { url in url.isEmpty ? nil : (account.service, url) }
            })
            accountIdentities = Dictionary(uniqueKeysWithValues: values.map { ($0.service, $0.userId) })
            writableAccounts = Set(values.filter(\.canWrite).map(\.service))
            revision += 1
        }
    }

    /// [open] is only called for the sites that sign in through a web page.
    func connect(_ site: IosTrackingSite, username: String, password: String, token: String,
                 using open: AuthorizationOpener) async throws {
        guard let api else { throw TrackingError.message(String(localized: "正在准备账号，请稍后重试")) }
        if site.id == 8 || site.id == Self.comickService {
            let state = try Self.mangaBakaRandom()
            let verifier = try Self.mangaBakaRandom()
            let deadline = ContinuousClock().now.advanced(by: .seconds(600))
            let address = try await api.authorizationUrl(service: site.id, state: state, verifier: verifier)
            guard let url = URL(string: address) else { throw TrackingError.message(String(localized: "授权地址无效")) }
            let callback = try await authenticate(url, scheme: site.id == Self.comickService ? Self.comickScheme : "kototoro", using: open)
            guard ContinuousClock().now < deadline else {
                throw TrackingError.message(String(localized: "授权回调无法验证，请重新连接"))
            }
            if site.id == Self.comickService {
                guard callback.absoluteString.components(separatedBy: "?").first == Self.comickRedirect else {
                    throw TrackingError.message(String(localized: "授权回调无法验证，请重新连接"))
                }
                try await api.authorizeComick(callback: callback.absoluteString, state: state, verifier: verifier)
            } else {
                try await api.authorizeMangaBaka(callback: callback.absoluteString, state: state, verifier: verifier)
            }
        } else if !token.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            try await api.connectToken(service: site.id, token: token)
        } else if site.id == 4 || site.id == 6 {
            try await api.login(service: site.id, username: username.trimmingCharacters(in: .whitespacesAndNewlines), password: password)
        } else {
            let state = UUID().uuidString
            let verifier = UUID().uuidString.replacingOccurrences(of: "-", with: "") + UUID().uuidString.replacingOccurrences(of: "-", with: "")
            let address = try await api.authorizationUrl(service: site.id, state: state, verifier: verifier)
            guard let url = URL(string: address) else { throw TrackingError.message(String(localized: "授权地址无效")) }
            let callback = try await authenticate(url, using: open)
            let components = URLComponents(url: callback, resolvingAgainstBaseURL: false)
            let fields = components?.queryItems ?? []
            if site.id == 9 {
                let expectedToken = url.lastPathComponent
                guard callback.scheme == "kototoro", callback.host == "tmdb-auth",
                      !expectedToken.isEmpty, expectedToken != "authenticate" else {
                    throw TrackingError.message(String(localized: "授权回调无法验证，请重新连接"))
                }
                guard fields.first(where: { $0.name == "approved" })?.value == "true" else {
                    throw TrackingError.message(String(localized: "网站未完成授权，请重试"))
                }
                guard let requestToken = fields.first(where: { $0.name == "request_token" })?.value,
                      !requestToken.isEmpty, requestToken == expectedToken else {
                    throw TrackingError.message(String(localized: "授权回调无法验证，请重新连接"))
                }
                try await api.authorize(service: site.id, code: requestToken, verifier: verifier)
            } else {
                guard callback.scheme == "kototoro", callback.host == URLComponents(string: address)?.queryItems?
                    .first(where: { $0.name == "redirect_uri" }).flatMap({ $0.value }).flatMap(URL.init(string:))?.host,
                      fields.first(where: { $0.name == "state" })?.value == state else {
                    throw TrackingError.message(String(localized: "授权回调无法验证，请重新连接"))
                }
                guard let code = fields.first(where: { $0.name == "code" })?.value, !code.isEmpty else {
                    throw TrackingError.message(String(localized: "网站未完成授权，请重试"))
                }
                try await api.authorize(service: site.id, code: code, verifier: verifier)
            }
        }
        do { try await persist(site.id) }
        catch { try? await api.disconnect(service: site.id); await refresh(); throw error }
        await refresh()
    }

    func disconnect(_ service: Int32) async throws {
        if service != 8 && service != Self.comickService { try TrackingKeychain.write(nil, service) }
        do {
            try await api?.disconnect(service: service)
            await refresh()
        } catch {
            // ComicK retires the local credential even when revocation is not confirmed.
            if service == Self.comickService { await refresh() }
            throw error
        }
    }

    func automatic(_ service: Int32) -> Bool {
        guard service != Self.comickService, let userID = accountIdentities[service] else { return false }
        // Connected accounts sync by default; the switch only exists to opt a site out.
        let key = "tracking.auto.\(service).\(userID)"
        return UserDefaults.standard.object(forKey: key) == nil ? true : UserDefaults.standard.bool(forKey: key)
    }

    func setAutomatic(_ value: Bool, service: Int32) {
        guard service != Self.comickService, let userID = accountIdentities[service] else { return }
        UserDefaults.standard.set(value, forKey: "tracking.auto.\(service).\(userID)")
        revision += 1
    }

    /// What one binding action achieved, so the UI can say it plainly.
    enum BindOutcome { case linkedAccount, noAccount, linkedManual, noAccountManual, readOnlyManual, discoveryOnly, accountFailed(String) }

    /// One step: bind the work, optionally show the site's data, and, when that site's account is connected,
    /// attach the account's list entry so reading keeps it in sync. A site failure never undoes the binding.
    func bind(content: IosSourceContent, item: IosTrackingItem, useMetadata: Bool, tracking: IosTracking) async throws -> BindOutcome {
        try await tracking.bind(content: content, item: item, useMetadata: useMetadata)
        guard tracking.sites.first(where: { $0.id == item.service })?.supportsAccount == true else { return .discoveryOnly }
        await prepare(tracking)
        guard let api, accounts[item.service] != nil else { return item.service == Self.comickService ? .noAccountManual : .noAccount }
        do {
            let linked = try await api.link(content: content, item: item).boolValue
            try await persist(item.service)
            revision += 1
            if linked && (item.service != Self.comickService || writableAccounts.contains(item.service)) {
                syncMessages[content.id] = String(localized: "已关联并同步到 \(item.siteTitle)")
                syncFailures.remove(content.id); saveSyncState()
            }
            if item.service == Self.comickService {
                if !writableAccounts.contains(item.service) { return .readOnlyManual }
                return linked ? .linkedManual : .noAccountManual
            }
            return linked ? .linkedAccount : .noAccount
        } catch {
            try? await persist(item.service)
            // This provider only has explicit manual sync; do not offer the automatic reading retry.
            if item.service == Self.comickService { return .accountFailed(error.localizedDescription) }
            syncMessages[content.id] = String(localized: "已关联，但未能同步到 \(item.siteTitle)：\(error.localizedDescription)")
            syncFailures.insert(content.id); saveSyncState()
            return .accountFailed(error.localizedDescription)
        }
    }

    func syncAniListProgress(content: IosSourceContent, item: IosTrackingItem) async throws -> IosAniListProgressReport {
        guard let api else { throw TrackingError.message(String(localized: "正在准备账号，请稍后重试")) }
        let value = try await api.syncAniListProgress(content: content, item: item)
        try await persist(item.service)
        return value
    }

    func confirmAniListProgress(_ consent: IosAniListProgressConsent) async throws -> IosAniListProgressReport {
        guard let api else { throw TrackingError.message(String(localized: "正在准备账号，请稍后重试")) }
        let value = try await api.confirmAniListProgress(consent: consent)
        try await persist(consent.serviceId)
        return value
    }

    func progress(content: IosSourceContent, item: IosTrackingItem) async throws -> IosTrackingProgress {
        guard let api else { throw TrackingError.message(String(localized: "请先连接账号")) }
        do {
            let result = try await api.progress(content: content, item: item)
            try await persist(item.service)
            return result
        } catch { try? await persist(item.service); throw error }
    }

    func update(content: IosSourceContent, item: IosTrackingItem, status: String, progress: Int32, score: Float, note: String) async throws {
        guard let api else { throw TrackingError.message(String(localized: "请先连接账号")) }
        do {
            _ = try await api.update(content: content, item: item, status: status, progress: progress, score: score, note: note)
            try await persist(item.service)
            syncMessages[content.id] = String(localized: "已同步到 \(item.siteTitle)")
            syncFailures.remove(content.id)
            saveSyncState()
            revision += 1
        } catch { try? await persist(item.service); throw error }
    }

    /// ComicK never rounds fractional progress or writes an unchanged imported value.
    func updateComick(content: IosSourceContent, item: IosTrackingItem, status: String?,
                      progress: String?, volume: String?, score: Float?) async throws {
        guard let api else { throw TrackingError.message(String(localized: "请先连接账号")) }
        do {
            _ = try await api.updateComick(content: content, item: item, status: status,
                                           progress: progress, volume: volume, score: score.map { KotlinFloat(value: $0) })
            try await persist(item.service)
            syncMessages[content.id] = String(localized: "已同步到 \(item.siteTitle)")
            syncFailures.remove(content.id)
            saveSyncState()
            revision += 1
        } catch { try? await persist(item.service); throw error }
    }

    /// The trackers this work is bound to on a connected account, where the details page's rating is also sent.
    func ratingTargets(content: IosSourceContent, tracking: IosTracking?) async -> [IosTrackingRatingTarget] {
        await prepare(tracking)
        guard let api else { return [] }
        return (try? await api.ratingTargets(content: content)) ?? []
    }

    /// Writes only the score (0–10) to one bound tracker, keeping the entry's status and progress.
    func rate(content: IosSourceContent, service: Int32, score: Float) async throws {
        guard let api else { throw TrackingError.message(String(localized: "请先连接账号")) }
        do {
            guard try await api.rate(content: content, service: service, score: score).boolValue else {
                throw TrackingError.message(String(localized: "请先在追踪平台收藏该作品"))
            }
            try await persist(service)
            revision += 1
        } catch { try? await persist(service); throw error }
    }

    func collection(service: Int32, kind: String, status: String, page: Int32) async throws -> [IosTrackingCollectionItem] {
        guard let api else { throw TrackingError.message(String(localized: "请先连接账号")) }
        do {
            let result = try await api.collection(service: service, mediaKind: kind, status: status, page: page)
            try await persist(service)
            return result
        } catch { try? await persist(service); throw error }
    }

    func collectionPage(service: Int32, kind: String, status: String, page: Int32) async throws -> IosTrackingCollectionPage {
        guard let api else { throw TrackingError.message(String(localized: "请先连接账号")) }
        do {
            let result = try await api.collectionPage(service: service, mediaKind: kind, status: status, page: page)
            try await persist(service)
            return result
        } catch { try? await persist(service); throw error }
    }

    func previewPersonalFavourites(service: Int32, works: [IosSourceContent]) async throws -> IosPersonalFavouritePreview {
        guard let api else { throw TrackingError.message(String(localized: "请先连接账号")) }
        do {
            let preview = try await api.previewPersonalFavourites(service: service, contents: works)
            try await persist(service)
            return preview
        } catch { try? await persist(service); throw error }
    }

    func applyPersonalFavourites(preview: IosPersonalFavouritePreview, keys: [String]) async throws -> Int {
        guard let api else { throw TrackingError.message(String(localized: "请先连接账号")) }
        return try await api.applyPersonalFavouriteLinks(preview: preview, keys: keys).intValue
    }

    func supportsRecommendations(service: Int32, kind: String) -> Bool {
        api?.supportsRecommendations(service: service, mediaKind: kind) == true
    }

    func recommendations(service: Int32, kind: String, page: Int32) async throws -> IosTrackingPage {
        guard let api else { throw TrackingError.message(String(localized: "请先连接账号")) }
        do {
            let result = try await api.recommendations(service: service, mediaKind: kind, page: page)
            try await persist(service)
            return result
        } catch { try? await persist(service); throw error }
    }

    func supportsCommunityPosting(service: Int32) -> Bool {
        api?.supportsCommunityPosting(service: service) == true
    }

    func postCommunityComment(service: Int32, kind: String, remoteId: Int64?, text: String, score: Float? = nil) async throws {
        guard let api else { throw TrackingError.message(String(localized: "请先连接账号")) }
        do {
            _ = try await api.postCommunityComment(service: service, mediaKind: kind,
                                                   remoteId: remoteId.map { KotlinLong(value: $0) },
                                                   text: text, score: score.map { KotlinFloat(value: $0) })
            try await persist(service)
        } catch { try? await persist(service); throw error }
    }

    func replyToCommunityThread(service: Int32, targetId: String, isForumThread: Bool, text: String) async throws {
        guard let api else { throw TrackingError.message(String(localized: "请先连接账号")) }
        do {
            _ = try await api.replyToCommunityThread(service: service, targetId: targetId,
                                                     isForumThread: isForumThread, text: text)
            try await persist(service)
        } catch { try? await persist(service); throw error }
    }

    func syncAfterReading(_ content: IosSourceContent, tracking: IosTracking?) async {
        await prepare(tracking)
        guard let api, !syncing.contains(content.id) else { return }
        let services = accounts.keys.filter { automatic($0) }
        guard !services.isEmpty else { return }
        syncing.insert(content.id)
        defer { syncing.remove(content.id) }
        var completed: [String] = []
        var failed: [String] = []
        for service in services {
            do {
                if try await api.syncProgress(content: content, service: service).boolValue {
                    completed.append(tracking?.sites.first(where: { $0.id == service })?.title ?? String(localized: "网站"))
                }
                try await persist(service)
            } catch {
                try? await persist(service)
                failed.append("\(tracking?.sites.first(where: { $0.id == service })?.title ?? String(localized: "网站"))：\(error.localizedDescription)")
            }
        }
        if !failed.isEmpty {
            syncMessages[content.id] = String(localized: "进度尚未同步。") + failed.joined(separator: "；")
            syncFailures.insert(content.id)
        } else {
            syncFailures.remove(content.id)
            if !completed.isEmpty { syncMessages[content.id] = String(localized: "进度已同步到 ") + completed.joined(separator: "、") }
        }
        saveSyncState()
    }

    private func saveSyncState() {
        UserDefaults.standard.set(syncMessages, forKey: "tracking.syncMessages")
        UserDefaults.standard.set(Array(syncFailures), forKey: "tracking.syncFailures")
    }

    private func persist(_ service: Int32) async throws {
        if service == 8 || service == Self.comickService { await refresh(); return }
        guard let api else { return }
        let value = try await api.serialized(service: service)
        try TrackingKeychain.write(value?.data(using: .utf8), service)
    }

    private static func mangaBakaRandom() throws -> String {
        var bytes = Data(count: 32)
        let result = bytes.withUnsafeMutableBytes { buffer in
            SecRandomCopyBytes(kSecRandomDefault, buffer.count, buffer.baseAddress!)
        }
        guard result == errSecSuccess else {
            throw TrackingError.message(String(localized: "授权回调无法验证，请重新连接"))
        }
        return bytes.base64EncodedString().replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
    }

    private func authenticate(_ url: URL, scheme: String = "kototoro", using open: AuthorizationOpener) async throws -> URL {
        try await authorizationPage.callback(
            from: url, scheme: scheme, using: open,
            busy: TrackingError.message(String(localized: "正在连接…")),
            unavailable: TrackingError.message(String(localized: "无法打开授权页面")))
    }
}

private enum TrackingError: LocalizedError {
    case message(String)
    var errorDescription: String? { if case .message(let value) = self { value } else { nil } }
}

private enum TrackingKeychain {
    private static func query(_ service: Int32) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: "org.skepsun.kototoro.tracking",
         kSecAttrAccount as String: String(service)]
    }

    static func read(_ service: Int32) throws -> Data? {
        var fields = query(service)
        fields[kSecReturnData as String] = true
        fields[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(fields as CFDictionary, &result)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess else { throw TrackingError.message(String(localized: "无法访问安全存储（\(status)）")) }
        return result as? Data
    }

    static func write(_ data: Data?, _ service: Int32) throws {
        let fields = query(service)
        guard let data else {
            let status = SecItemDelete(fields as CFDictionary)
            guard status == errSecSuccess || status == errSecItemNotFound else { throw TrackingError.message(String(localized: "无法移除安全凭据（\(status)）")) }
            return
        }
        let values: [String: Any] = [kSecValueData as String: data,
                                    kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly]
        var status = SecItemUpdate(fields as CFDictionary, values as CFDictionary)
        if status == errSecItemNotFound { status = SecItemAdd(fields.merging(values) { _, new in new } as CFDictionary, nil) }
        guard status == errSecSuccess else { throw TrackingError.message(String(localized: "无法保存安全凭据（\(status)）")) }
    }
}

struct TrackingAccountView: View {
    let site: IosTrackingSite
    @ObservedObject var model: TrackingAccountsModel
    @Environment(\.webAuthenticationSession) private var webAuthenticationSession
    @State private var username = ""
    @State private var password = ""
    @State private var token = ""
    @State private var advanced = false
    @State private var busy = false
    @State private var error: String?
    @State private var disconnecting = false

    var body: some View {
        Form {
            Section {
                Label(site.title, systemImage: "person.crop.circle.badge.checkmark").font(.title2.weight(.semibold))
                if site.id == TrackingAccountsModel.comickService {
                    Text("连接后，可手动同步 ComicK 阅读或观看进度、状态和评分。").font(.subheadline).foregroundStyle(.secondary)
                } else {
                    Text(site.supportsProgress
                         ? "连接后，可在作品详情关联条目、同步阅读或观看进度，并管理状态和评分。"
                         : "连接后，可在作品详情关联条目，并同步想看列表与个人评分。")
                        .font(.subheadline).foregroundStyle(.secondary)
                }
            }
            if let name = model.accounts[site.id] {
                Section {
                    LabeledContent("账号", value: name)
                    NavigationLink {
                        TrackingCollectionView(site: site, model: model)
                    } label: { Label("我的网站列表", systemImage: "list.bullet.rectangle") }
                        .accessibilityIdentifier("tracking.collection")
                    if site.id == TrackingAccountsModel.comickService && !model.writableAccounts.contains(site.id) {
                        Text("目前只有读取权限。").font(.caption).foregroundStyle(.secondary)
                        Button("重新授权") { Task { await connect() } }.disabled(busy)
                    }
                    if site.supportsProgress {
                        Toggle("阅读后自动同步进度", isOn: Binding(get: { model.automatic(site.id) },
                                                              set: { model.setAutomatic($0, service: site.id) }))
                            .accessibilityIdentifier("tracking.automatic")
                    }
                } header: { Text("已连接") }
                footer: {
                    if site.id == TrackingAccountsModel.comickService {
                        Text("ComicK 的章节编号和本地计数可能不同，因此仅支持手动编辑。")
                    } else {
                        Text(site.supportsProgress
                             ? "仅同步已明确开启追踪的作品。网站状态、评分与短评保持原有设置；失败时在作品详情显示重试入口。"
                             : "TMDB 账号仅同步想看列表与个人评分，不记录播放进度。")
                    }
                }
                Section {
                    Button("断开账号连接", role: .destructive) { disconnecting = true }.disabled(busy)
                }
            } else {
                if site.id == 4 || site.id == 6 {
                    Section {
                        TextField(site.id == 4 ? "邮箱或用户名" : "用户名", text: $username)
                            .textContentType(.username).textInputAutocapitalization(.never).autocorrectionDisabled()
                        SecureField("密码", text: $password).textContentType(.password)
                    } header: { Text("登录 \(site.title)") }
                    footer: { Text("登录请求直接发送到网站，应用仅将授权凭据保存在此设备的钥匙串中。") }
                }
                Section {
                    Button {
                        Task { await connect() }
                    } label: {
                        HStack { Text(busy ? "正在连接…" : (site.id == 4 || site.id == 6 ? "登录" : "在浏览器中授权")); Spacer(); if busy { ProgressView() } }
                    }
                    .disabled(busy || ((site.id == 4 || site.id == 6) && (username.isEmpty || password.isEmpty) && token.isEmpty))
                    .accessibilityIdentifier("tracking.connect")
                }
                if site.id != 8 && site.id != TrackingAccountsModel.comickService { Section {
                    DisclosureGroup("使用访问令牌连接", isExpanded: $advanced) {
                        SecureField("访问令牌", text: $token).textInputAutocapitalization(.never).autocorrectionDisabled()
                            .accessibilityIdentifier("tracking.token")
                        Text("已有个人访问令牌时可直接连接。Bangumi 可在个人设置中创建；其他网站需使用有效的 API 访问令牌。")
                            .font(.caption).foregroundStyle(.secondary)
                        if site.id == 5 {
                            Link("创建 Bangumi 个人访问令牌", destination: URL(string: "https://next.bgm.tv/demo/access-token")!)
                        }
                        Button("验证并连接") { Task { await connect() } }.disabled(token.isEmpty || busy)
                    }
                } }
            }
            if let error { Section { Text(error).foregroundStyle(.red).textSelection(.enabled) } }
        }
        .navigationTitle(site.title).navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(busy)
        .confirmationDialog("断开 \(site.title) 账号？", isPresented: $disconnecting, titleVisibility: .visible) {
            Button("断开连接", role: .destructive) {
                Task {
                    busy = true; defer { busy = false }
                    do { try await model.disconnect(site.id) } catch { self.error = error.localizedDescription }
                }
            }
        } message: { Text("网站收藏和本地关联资料会保留。重新连接后可继续追踪。") }
        .onDisappear { password = ""; token = "" }
    }

    private func connect() async {
        busy = true; error = nil
        defer { busy = false; password = ""; token = "" }
        do {
            try await model.connect(site, username: username, password: password, token: token) { url, scheme in
                try await webAuthenticationSession.authenticate(
                    using: url, callback: .customScheme(scheme), additionalHeaderFields: [:])
            }
        }
        catch let authError as ASWebAuthenticationSessionError where authError.code == .canceledLogin { }
        catch is CancellationError { }
        catch { self.error = error.localizedDescription }
    }
}

private struct TrackingCollectionView: View {
    let site: IosTrackingSite
    @ObservedObject var model: TrackingAccountsModel
    @State private var kind: String
    @State private var status: String
    @State private var results: [IosTrackingCollectionItem] = []
    @State private var loading = false
    @State private var page: Int32 = 0
    @State private var hasMore = false
    @State private var error: String?
    @State private var preview: TrackingPreviewSelection?
    @State private var request: UUID?
    private var identity: String { "\(kind)|\(status)" }

    init(site: IosTrackingSite, model: TrackingAccountsModel) {
        self.site = site
        self.model = model
        _kind = State(initialValue: site.id == 9 ? "VIDEO_MOVIE" : site.id == 7 ? "VIDEO" : "MANGA")
        _status = State(initialValue: site.id == 9 ? "PLANNED" : "READING")
    }

    var body: some View {
        List {
            Section {
                if site.id == 8 {
                    Picker("作品类型", selection: $kind) {
                        Text("漫画").tag("MANGA")
                        Text("小说").tag("NOVEL")
                    }
                } else if site.id == TrackingAccountsModel.comickService {
                    Picker("作品类型", selection: $kind) {
                        Text("漫画").tag("MANGA")
                        Text("动画").tag("VIDEO")
                    }
                } else if site.id != 7 && site.id != 6 && site.id != 9 {
                    Picker("作品类型", selection: $kind) {
                        Text("漫画 / 小说").tag("MANGA")
                        Text("动画").tag("VIDEO")
                    }
                }
                if site.id == 7 {
                    Picker("影视类型", selection: $kind) {
                        Text("动画").tag("VIDEO")
                        Text("剧集").tag("VIDEO_TV")
                        Text("电影").tag("VIDEO_MOVIE")
                    }
                }
                if site.id == 9 {
                    Picker("影视类型", selection: $kind) {
                        Text("电影").tag("VIDEO_MOVIE")
                        Text("剧集").tag("VIDEO_TV")
                    }
                }
                Picker("状态", selection: $status) {
                    if site.id == 9 {
                        Text("想看").tag("PLANNED")
                        Text("已评分").tag("COMPLETED")
                    } else {
                        Text("想读 / 想看").tag("PLANNED")
                        Text("在读 / 在看").tag("READING")
                        Text("已完成").tag("COMPLETED")
                        Text("搁置").tag("ON_HOLD")
                        Text("放弃").tag("DROPPED")
                        if site.id == 1 || site.id == 2 || site.id == 8 { Text("重读 / 重看").tag("RE_READING") }
                    }
                }
            }
            Section {
                ForEach(results, id: \.item.key) { entry in
                    Button {
                        if let tracking = model.tracking {
                            preview = TrackingPreviewSelection(item: entry.item, tracking: tracking)
                        }
                    } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(entry.item.title).foregroundStyle(.primary)
                            if site.id == TrackingAccountsModel.comickService {
                                if let raw = entry.rawProgress {
                                    Text(kind.hasPrefix("VIDEO") ? String(localized: "已看第 \(raw) 集") : String(localized: "已读第 \(raw) 章"))
                                        .font(.caption).foregroundStyle(.secondary)
                                } else {
                                    Text("未知").font(.caption).foregroundStyle(.secondary)
                                }
                            } else if site.id == 9 || !site.supportsProgress {
                                if entry.score > 0 {
                                    Text("我的评分 \(Double(entry.score).formatted(.number.precision(.fractionLength(0...1)))) / 10")
                                        .font(.caption).foregroundStyle(.secondary)
                                } else if let score = entry.item.score, entry.item.scoreMax > 0, score.floatValue > 0 {
                                    StarScore(value: String(format: "%.1f", score.floatValue / entry.item.scoreMax * 10), spacing: 2)
                                        .font(.caption).foregroundStyle(.secondary)
                                } else {
                                    Text("未评分").font(.caption).foregroundStyle(.secondary)
                                }
                            } else {
                                Text(kind.hasPrefix("VIDEO") ? String(localized: "已看 \(entry.progress) 集") : String(localized: "已读 \(entry.progress) 章"))
                                    .font(.caption).foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                if loading { ProgressView("正在读取网站列表…") }
                else if let error {
                    Text(error).foregroundStyle(.red)
                    Button("重试") { Task { await load(reset: page == 0) } }
                } else if results.isEmpty && !hasMore {
                    ContentUnavailableView("这个列表还是空的", systemImage: "list.bullet.rectangle",
                                           description: Text("切换状态查看其他作品，或在作品详情中开始追踪。"))
                } else if hasMore { Button("加载更多") { Task { await load(reset: false) } } }
            } footer: { Text("列表来自 \(site.title)。点开条目可关联到本地收藏或最近阅读的作品。") }
        }
        .navigationTitle("我的 \(site.title) 列表").navigationBarTitleDisplayMode(.inline)
        .task(id: identity) { await load(reset: true) }
        .refreshable { await load(reset: true) }
        .sheet(item: $preview) { selection in
            TrackingItemPreview(item: selection.item, tracking: selection.tracking, content: nil, onBound: {})
        }
    }

    private func load(reset: Bool) async {
        guard site.supports(mediaKind: kind.hasPrefix("VIDEO") ? "VIDEO" : kind), reset || !loading else { return }
        let token = UUID()
        request = token; loading = true; error = nil
        if reset { results = []; page = 0; hasMore = false }
        defer { if request == token { loading = false } }
        do {
            let next = page + 1
            let result = try await model.collectionPage(service: site.id, kind: kind, status: status, page: next)
            guard !Task.isCancelled, request == token else { return }
            var keys = Set(results.map { $0.item.key })
            results += result.items.filter { keys.insert($0.item.key).inserted }
            page = next; hasMore = result.hasMore
        } catch { if !Task.isCancelled, request == token { self.error = error.localizedDescription } }
    }
}

struct TrackingProgressView: View {
    let content: IosSourceContent
    let item: IosTrackingItem
    let tracking: IosTracking
    @ObservedObject var model: TrackingAccountsModel
    var onSaved: () -> Void = {}
    @Environment(\.dismiss) private var dismiss
    @State private var status = "PLANNED"
    @State private var progress = "0"
    @State private var score: Double = 0
    @State private var note = ""
    @State private var loading = true
    @State private var loaded = false
    @State private var exists = false
    @State private var tracked = false
    @State private var stopping = false
    @State private var saving = false
    @State private var error: String?
    @State private var local: Int32 = 0
    @State private var completionCount: Int32 = -1
    @State private var originalComickProgress = ""
    @State private var comickVolume = ""
    @State private var originalComickVolume = ""
    @State private var originalComickStatus = "PLANNED"
    @State private var originalComickScore: Double = 0
    @State private var syncNotice: String?
    @State private var syncReport: IosAniListProgressReport?
    @State private var showSyncConfirmation = false

    private var site: IosTrackingSite? { tracking.sites.first { $0.id == item.service } }
    private var supportsProgress: Bool { site?.supportsProgress ?? true }
    private var isComick: Bool { item.service == TrackingAccountsModel.comickService }
    private var canEdit: Bool { !isComick || model.writableAccounts.contains(item.service) }
    /// ComicK has no documented way to clear a volume, so an emptied field keeps the saved one (shown as placeholder).
    private var comickProgressChanged: Bool {
        progress != originalComickProgress || (!comickVolume.isEmpty && comickVolume != originalComickVolume)
    }
    private var validComickProgress: Bool {
        if !comickProgressChanged { return true }
        return isDecimalProgress(progress) &&
            (comickVolume == originalComickVolume || comickVolume.isEmpty || isDecimalProgress(comickVolume))
    }

    private func isDecimalProgress(_ value: String) -> Bool {
        !value.isEmpty && value.count <= 32 &&
            value.range(of: #"^[0-9]+(\.[0-9]+)?$"#, options: .regularExpression) != nil
    }
    @AppStorage(IosTrackerProgressSettings.shared.enabledKey) private var progressSyncEnabled = false

    private var supportsProgressComparison: Bool {
        progressSyncEnabled && tracking.accounts.supportsProgressComparison(service: item.service, mediaKind: item.mediaKind)
    }
    private var scoreStep: Double { item.service == 2 ? 0.1 : (item.service == 4 || item.service == 9) ? 0.5 : 1 }
    private var isMovie: Bool { item.service == 7 && item.remoteType == "movies" }
    private var validProgress: Int32? {
        if !supportsProgress { return 0 }
        if isMovie { return status == "COMPLETED" ? 1 : 0 }
        return Int32(progress).flatMap { (0...100_000).contains($0) ? $0 : nil }
    }

    var body: some View {
        Form {
            Section {
                LabeledContent("网站", value: item.siteTitle)
                Text(item.title).font(.headline)
                if loading { ProgressView("正在读取网站记录…") }
            }
            if site?.supportsAccount != true {
                Section {
                    Text("此网站暂不支持账号登录").font(.subheadline).foregroundStyle(.secondary)
                }
            } else if model.accounts[item.service] == nil, let site {
                Section {
                    NavigationLink { TrackingAccountView(site: site, model: model) } label: { Label("连接 \(item.siteTitle) 账号", systemImage: "person.badge.key") }
                } footer: { Text("关联作品资料无需登录；同步进度需要连接账号。") }
            } else if loaded {
                if supportsProgressComparison, exists, completionCount >= 0 {
                    Section {
                        Button { Task { await runAniListSync() } } label: {
                            Label("双向同步进度", systemImage: "arrow.trianglehead.2.clockwise.rotate.90")
                        }
                        .disabled(saving)
                        .accessibilityIdentifier("tracking.syncAniListProgress")
                        LabeledContent(content.mediaKind == "VIDEO" ? String(localized: "本地已看集数") :
                            String(localized: "本地已读章节"), value: String(completionCount))
                        if let syncNotice { Text(syncNotice).font(.footnote).foregroundStyle(.secondary) }
                    } footer: {
                        if content.mediaKind == "VIDEO" {
                            Text("只同步已看集数，不移动续播位置。仅支持分集可以对应的已完结动画。")
                        } else {
                            Text("只同步已读章数，不移动续读位置。")
                        }
                    }
                }
                if !canEdit {
                    Section {
                        Text("目前只有读取权限。").font(.subheadline).foregroundStyle(.secondary)
                        if let site {
                            NavigationLink { TrackingAccountView(site: site, model: model) } label: { Text("重新授权") }
                        }
                    }
                }
                Section {
                    Picker("状态", selection: $status) {
                        if item.service == 9 {
                            Text("想看").tag("PLANNED")
                            Text("已评分").tag("COMPLETED")
                        } else {
                            Text(content.mediaKind == "VIDEO" ? "想看" : "想读").tag("PLANNED")
                            Text(content.mediaKind == "VIDEO" ? "在看" : "在读").tag("READING")
                            Text(content.mediaKind == "VIDEO" ? "看完" : "读完").tag("COMPLETED")
                            Text("搁置").tag("ON_HOLD")
                            Text("放弃").tag("DROPPED")
                            if item.service == 1 || item.service == 2 || item.service == 8 { Text("重读 / 重看").tag("RE_READING") }
                        }
                    }
                    if isComick {
                        HStack {
                            Text(content.mediaKind == "VIDEO" ? "已看集数" : "已读章节")
                            TextField(String(localized: "未知"), text: $progress).keyboardType(.decimalPad)
                                .multilineTextAlignment(.trailing)
                                .accessibilityIdentifier("tracking.progress")
                        }
                        if content.mediaKind == "MANGA" {
                            HStack {
                                Text("卷数")
                                TextField(originalComickVolume.isEmpty ? String(localized: "未知") : originalComickVolume, text: $comickVolume).keyboardType(.decimalPad)
                                    .multilineTextAlignment(.trailing)
                                    .accessibilityIdentifier("tracking.volume")
                            }
                        }
                    } else if supportsProgress && !isMovie { HStack {
                        Text(content.mediaKind == "VIDEO" ? "已看集数" : "已读章节")
                        TextField("0", text: $progress).keyboardType(.numberPad).multilineTextAlignment(.trailing)
                            .accessibilityIdentifier("tracking.progress")
                    } }
                    if supportsProgress && local > 0 && !isMovie {
                        Button(content.mediaKind == "VIDEO" ? String(localized: "使用本地进度 · 第 \(local) 集")
                               : String(localized: "使用本地进度 · 第 \(local) 章")) { progress = String(local) }
                            .accessibilityIdentifier("tracking.useLocalProgress")
                    }
                    if isComick {
                        Picker("我的评分", selection: $score) {
                            Text("未评分").tag(0.0)
                            if originalComickScore > 0 && originalComickScore.rounded() != originalComickScore {
                                Text(verbatim: "\(originalComickScore.formatted(.number.precision(.fractionLength(0...3)))) / 10")
                                    .tag(originalComickScore)
                            }
                            ForEach(1...10, id: \.self) { value in
                                Text(verbatim: "\(value) / 10").tag(Double(value))
                            }
                        }
                    } else {
                        Stepper(value: $score, in: 0...10, step: scoreStep) {
                            LabeledContent("我的评分", value: score == 0 ? String(localized: "未评分") :
                                "\(score.formatted(.number.precision(.fractionLength(0...1)))) / 10")
                        }
                    }
                    if site?.supportsNotes == true { TextField("短评 / 备注", text: $note, axis: .vertical).lineLimit(3...6) }
                    if exists && !tracked {
                        Text("已读取网站上的现有记录。开始追踪后，将此记录关联到当前本地作品。")
                            .font(.caption).foregroundStyle(.secondary)
                    }
                } header: { Text("网站追踪记录") }
                footer: {
                    if item.service == 9 {
                        Text("保存后写入 TMDB 的想看列表与个人评分。")
                    } else {
                        Text("保存后写入 \(item.siteTitle) 的账号列表。\(item.service == 7 ? String(localized: "SIMKL 当前仅支持增加已看集数。") : "")")
                    }
                }
                .disabled(!canEdit)
                Section {
                    Button(saving ? "正在同步…" : (tracked ? "保存并同步" : "开始追踪")) { Task { await save() } }
                        .disabled(saving || !canEdit || (isComick ? !validComickProgress : validProgress == nil))
                        .accessibilityIdentifier("tracking.saveProgress")
                }
                if tracked {
                    Section {
                        Button("停止此作品的追踪", role: .destructive) { stopping = true }.disabled(saving)
                    } footer: { Text("停止后保留网站列表与本地作品资料，不再自动同步此作品。") }
                }
            }
            if let error {
                Section {
                    Text(error).foregroundStyle(.red)
                    if !loaded { Button("重新读取") { Task { await load() } } }
                }
            }
        }
        .navigationTitle("追踪进度").navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(saving)
        .task(id: [model.accounts[item.service], progressSyncEnabled ? "on" : "off"]) { await load() }
        .onChange(of: progressSyncEnabled) { _, enabled in
            if !enabled {
                showSyncConfirmation = false
                syncReport = nil
            }
        }
        .interactiveDismissDisabled(saving)
        .alert("确认同步进度", isPresented: $showSyncConfirmation, presenting: syncReport) { report in
            if let consent = report.consent {
                Button(consent.towardLocal ? String(localized: "导入到本地") : String(localized: "上传到追踪网站")) {
                    syncReport = nil
                    Task { await runAniListSync(confirming: consent) }
                }
            }
            Button("取消", role: .cancel) { syncReport = nil }
        } message: { report in
            if content.mediaKind == "VIDEO" {
                Text("本地：\(report.localCount) 集 · 网站：\(report.remoteCount) 集。请确认两边是同一季。")
            } else {
                Text("本地：第 \(report.localCount) 章 · 网站：第 \(report.remoteCount) 章")
            }
        }
        .confirmationDialog("停止此作品的追踪？", isPresented: $stopping, titleVisibility: .visible) {
            Button("停止追踪", role: .destructive) {
                Task {
                    saving = true; defer { saving = false }
                    do { try await tracking.accounts.stopTracking(content: content, service: item.service); onSaved(); dismiss() }
                    catch { self.error = error.localizedDescription }
                }
            }
        }
    }

    private func load() async {
        guard model.accounts[item.service] != nil else { loading = false; return }
        loading = true; loaded = false; error = nil
        syncReport = nil; syncNotice = nil; showSyncConfirmation = false; completionCount = -1
        defer { loading = false }
        do {
            let value = try await model.progress(content: content, item: item)
            guard !Task.isCancelled else { return }
            status = value.status; progress = isComick ? (value.rawProgress ?? "") : String(value.progress)
            score = Double(value.score); note = value.note
            comickVolume = value.rawVolume ?? ""
            originalComickProgress = progress; originalComickVolume = comickVolume
            originalComickStatus = status; originalComickScore = score
            exists = value.exists; loaded = true
            tracked = (try? await tracking.accounts.isTracked(content: content, item: item))?.boolValue ?? false
            local = isComick ? 0 : ((try? await tracking.accounts.localProgress(content: content))?.int32Value ?? 0)
            if supportsProgressComparison {
                completionCount = (try? await tracking.accounts.aniListCompletedChapters(content: content, item: item))?.int32Value ?? -1
            }
        } catch { if !Task.isCancelled { self.error = error.localizedDescription } }
    }

    private func runAniListSync(confirming consent: IosAniListProgressConsent? = nil) async {
        guard supportsProgressComparison, !saving, model.accounts[item.service] != nil else { return }
        saving = true; error = nil; syncNotice = nil
        defer { saving = false }
        do {
            let value: IosAniListProgressReport
            if let consent { value = try await model.confirmAniListProgress(consent) }
            else { value = try await model.syncAniListProgress(content: content, item: item) }
            guard progressSyncEnabled else { return }
            if value.localCount >= 0 { completionCount = value.localCount }
            switch value.state {
            case "review":
                syncReport = value
                showSyncConfirmation = true
            case "imported":
                syncNotice = content.mediaKind == "VIDEO" ? String(localized: "已同步到本地：第 \(value.localCount) 集") :
                    String(localized: "已同步到本地：第 \(value.localCount) 章")
                progress = String(value.remoteCount)
                onSaved()
            case "uploaded":
                syncNotice = content.mediaKind == "VIDEO" ? String(localized: "已同步到追踪网站：第 \(value.remoteCount) 集") :
                    String(localized: "已同步到追踪网站：第 \(value.remoteCount) 章")
                progress = String(value.remoteCount)
                onSaved()
            case "same":
                syncNotice = String(localized: "两边的进度一致")
            case "stale":
                syncNotice = String(localized: "进度或绑定已变化，请重新同步")
            case "reset":
                syncNotice = String(localized: "检测到进度回退，未覆盖任何记录")
            default:
                syncNotice = content.mediaKind == "VIDEO" ? String(localized: "无法确认这一季的分集与追踪网站对应，未同步") :
                    String(localized: "无法确认本地章节与追踪网站的对应关系，未同步")
            }
        } catch { self.error = error.localizedDescription }
    }

    private func save() async {
        guard canEdit, (isComick ? validComickProgress : validProgress != nil) else { return }
        saving = true; error = nil
        defer { saving = false }
        do {
            if isComick {
                let changedProgress = comickProgressChanged
                try await model.updateComick(content: content, item: item,
                    status: !exists || status != originalComickStatus ? status : nil,
                    progress: changedProgress ? progress : nil,
                    volume: changedProgress && !comickVolume.isEmpty ? comickVolume : nil,
                    score: score != originalComickScore ? Float(score) : nil)
            } else if let value = validProgress {
                try await model.update(content: content, item: item, status: status, progress: value, score: Float(score), note: note)
            }
            onSaved(); dismiss()
        } catch { self.error = error.localizedDescription }
    }
}

struct TrackingSyncBanner: View {
    let content: IosSourceContent
    let tracking: IosTracking?
    @ObservedObject var model: TrackingAccountsModel
    var body: some View {
        if let message = model.syncMessages[content.id] {
            VStack(alignment: .leading, spacing: 6) {
                Label(message, systemImage: model.syncFailures.contains(content.id) ? "exclamationmark.arrow.trianglehead.2.clockwise.rotate.90" : "checkmark.icloud")
                    .font(.caption).foregroundStyle(.secondary)
                if model.syncFailures.contains(content.id) {
                    Button("重试同步") { Task { await model.syncAfterReading(content, tracking: tracking) } }.font(.caption)
                }
            }
            .accessibilityIdentifier("tracking.syncStatus")
        }
    }
}
