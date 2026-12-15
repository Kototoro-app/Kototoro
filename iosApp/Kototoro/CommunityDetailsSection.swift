import KototoroShared
import Security
import SwiftUI

/// A bound tracking site's public score of the work, on a 0–10 scale.
struct DetailsSiteScore: Identifiable {
    let id: String
    let title: String
    let score: Double

    init?(_ item: IosTrackingItem) {
        guard let value = item.score, item.scoreMax > 0, value.floatValue > 0 else { return nil }
        id = item.key
        title = item.siteTitle
        score = Double(value.floatValue / item.scoreMax * 10)
    }
}

/// The details page gathers ratings and comments in one place. Posting is opt-in per destination.
struct DetailsRatingSection<Comments: View>: View {
    /// Nil while the community is off or the work is adult; the section then rates on trackers only.
    let community: IosCommunityDetails?
    let content: IosSourceContent
    let sourceTitle: String?
    /// The source's score on a 0–10 scale.
    let sourceScore: Double?
    var siteScores: [DetailsSiteScore] = []
    let tracking: IosTracking?
    let bindings: [IosTrackingItem]
    @ObservedObject var trackingModel: TrackingAccountsModel
    /// The community's mean (0–10) once read, nil while unread, without ratings or unavailable; the header shows it.
    var onCommunityScore: (Double?) -> Void = { _ in }
    var onPublished: () -> Void = {}
    @ViewBuilder var comments: () -> Comments
    @State private var overview: IosCommunityOverview?
    @State private var unavailable = false
    @State private var loading = true
    @State private var showingComposer = false
    @State private var communityStars: Int32 = 0
    @State private var trackers: [IosTrackingRatingTarget] = []

    private var taskKey: String {
        content.contentKey + "|" + (community == nil ? "off" : "on") + "|" + bindings.map(\.key).joined(separator: ",")
    }

    /// The community rating when there is one, else the first bound tracker's score.
    private var myRating: Int32 {
        communityStars > 0 ? communityStars : Int32((trackers.first { $0.score > 0 }?.score ?? 0).rounded())
    }

    var body: some View {
        Section {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Text("评分与评论").font(.title3.weight(.bold))
                    Spacer()
                    if community != nil || !bindings.isEmpty {
                        Button("写评价") { showingComposer = true }
                            .buttonStyle(.bordered)
                            .buttonBorderShape(.capsule)
                            .controlSize(.small)
                            .accessibilityIdentifier("details.community.rate")
                    }
                }
                if community != nil {
                    if loading {
                        Label { Text("正在读取社区评分…") } icon: { ProgressView() }
                            .font(.subheadline).foregroundStyle(.secondary)
                    } else if unavailable {
                        Label("暂时无法读取社区评分", systemImage: "exclamationmark.circle")
                            .font(.subheadline).foregroundStyle(.secondary)
                    } else if let overview {
                        CommunityRatingSummaryRow(overview: overview)
                            .accessibilityIdentifier("details.community.rating")
                    }
                }
                if let sourceTitle, let sourceScore {
                    scoreRow(sourceTitle, sourceScore).accessibilityIdentifier("details.rating.source")
                }
                ForEach(siteScores) { site in
                    scoreRow(site.title, site.score).accessibilityIdentifier("details.rating.site.\(site.title)")
                }
                if myRating > 0 {
                    LabeledContent {
                        CommunityStars(value: Double(myRating) / 2, size: 17)
                        Text(verbatim: "\(myRating) / 10").monospacedDigit()
                    } label: { Text("我的评分") }
                    .font(.subheadline)
                }
                comments()
            }
            .padding(.vertical, 6)
            .listRowBackground(Color.clear)
            .listRowInsets(EdgeInsets(top: 6, leading: 0, bottom: 10, trailing: 0))
        }
        .listRowSeparator(.hidden)
        .task(id: taskKey) { await load() }
        .sheet(isPresented: $showingComposer) {
            DetailsFeedbackComposer(
                content: content, community: community, bindings: bindings, tracking: tracking,
                accounts: trackingModel, initialStars: myRating
            ) {
                onPublished()
                Task { await load() }
            }
        }
    }

    private func scoreRow(_ title: String, _ score: Double) -> some View {
        LabeledContent {
            Text(score.formatted(.number.precision(.fractionLength(1))))
                .font(.subheadline.weight(.semibold)).monospacedDigit().foregroundStyle(.primary)
        } label: {
            Text(verbatim: title).font(.subheadline)
        }
    }

    private func load() async {
        loading = true
        unavailable = false
        overview = nil
        onCommunityScore(nil)
        communityStars = 0
        trackers = await trackingModel.ratingTargets(content: content, tracking: tracking)
        guard let community else { loading = false; return }
        do {
            let result = try await community.overview(content: content)
            guard !Task.isCancelled else { return }
            overview = result
            onCommunityScore(result.flatMap { $0.ratingCount > 0 ? $0.score?.doubleValue : nil })
            communityStars = (try? await community.myRating(content: content))?.int32Value ?? 0
        } catch {
            guard !Task.isCancelled else { return }
            unavailable = true
        }
        loading = false
    }

}

/// Each destination is opt-in. Score and comment can go to different sites.
/// Finished operations are removed from the retry set, including queued Nostr events.
private struct DetailsFeedbackComposer: View {
    @Environment(\.dismiss) private var dismiss
    let content: IosSourceContent
    let community: IosCommunityDetails?
    let bindings: [IosTrackingItem]
    let tracking: IosTracking?
    @ObservedObject var accounts: TrackingAccountsModel
    let initialStars: Int32
    let onPublished: () -> Void

    @State private var stars: Int32 = 0
    @State private var comment = ""
    @State private var includesComment = false
    @State private var spoiler = false
    @State private var ratingSites: Set<Int32> = []
    @State private var commentSites: Set<Int32> = []
    @State private var ratingTargets: [IosTrackingRatingTarget] = []
    @State private var identity: IosCommunityIdentity?
    @State private var identitySettings = false
    @State private var sending = false
    @State private var submitted = false
    @State private var queued = false
    @State private var failures: [String] = []
    @State private var results: [String] = []
    @AppStorage("community_share_sources") private var shareSources = true

    private static let nostr: Int32 = -1
    private var bodyText: String {
        includesComment ? comment.trimmingCharacters(in: .whitespacesAndNewlines) : ""
    }
    private var commentBindings: [IosTrackingItem] {
        var seen: Set<Int32> = []
        return bindings.filter { item in
            (Int64(item.remoteId) ?? 0) > 0 && accounts.accounts[item.service] != nil &&
                accounts.supportsCommunityPosting(service: item.service) && seen.insert(item.service).inserted
        }
    }
    private var tooLong: Bool {
        (commentSites.contains(Self.nostr) && bodyText.utf16.count > Int(community?.maxCommentLength ?? 0)) ||
            (commentSites.contains(4) && bodyText.count > 140)
    }
    private var canSend: Bool {
        !sending && !tooLong && (!ratingSites.isEmpty || !commentSites.isEmpty) &&
            (ratingSites.isEmpty || stars > 0) &&
            (commentSites.isEmpty || !bodyText.isEmpty) &&
            (submitted || !includesComment || (!bodyText.isEmpty && !commentSites.isEmpty))
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("评分") {
                    CommunityStarPicker(stars: $stars)
                    if stars > 0 {
                        Text(verbatim: "\(stars) / 10").monospacedDigit()
                    }
                    if community != nil {
                        Toggle("Nostr", isOn: selected(Self.nostr, in: $ratingSites)).disabled(identity == nil)
                    }
                    ForEach(ratingTargets, id: \.service) { target in
                        Toggle(target.title, isOn: selected(target.service, in: $ratingSites))
                    }
                }
                .disabled(submitted)
                Section {
                    Toggle("写评论", isOn: $includesComment)
                        .accessibilityIdentifier("details.feedback.includeComment")
                        .onChange(of: includesComment) { _, included in
                            if !included { commentSites.removeAll() }
                        }
                    if includesComment {
                        TextEditor(text: $comment)
                            .frame(minHeight: 100)
                            .accessibilityIdentifier("tracking.community.editor")
                        if community != nil {
                            Toggle("Nostr", isOn: selected(Self.nostr, in: $commentSites)).disabled(identity == nil)
                            if commentSites.contains(Self.nostr) {
                                Toggle("包含剧透", isOn: $spoiler)
                            }
                        }
                        ForEach(commentBindings, id: \.service) { item in
                            Toggle(item.siteTitle, isOn: selected(item.service, in: $commentSites))
                        }
                        if tooLong { Text("评论超过所选平台的字数限制").foregroundStyle(.red) }
                        if !submitted && !bodyText.isEmpty && commentSites.isEmpty {
                            Text("请选择评论发布平台").foregroundStyle(.secondary)
                        }
                    }
                    if commentSites.contains(Self.nostr) || ratingSites.contains(Self.nostr) {
                        Toggle("发布时附带来源", isOn: $shareSources)
                    }
                } header: { Text("评论（可选）") } footer: {
                    Text("AniList 和 Bangumi 会更新收藏短评，且可能添加作品到账号收藏。剧透标记仅发往 Nostr。")
                    if commentSites.contains(Self.nostr) || ratingSites.contains(Self.nostr) {
                        Text("发布内容和公钥将发送到公共中继，可能被复制或归档。")
                    }
                }
                .disabled(submitted)
                if let community, identity == nil, !submitted {
                    Button("设置 Nostr 身份") { identitySettings = true }
                        .sheet(isPresented: $identitySettings, onDismiss: readIdentity) {
                            CommunityIdentitySettings(community: community)
                        }
                }
                if ratingTargets.isEmpty && commentBindings.isEmpty && !bindings.isEmpty && !submitted {
                    Text("登录已绑定的追踪平台后，可使用该平台支持的发布功能。")
                        .font(.footnote).foregroundStyle(.secondary)
                }
                if !results.isEmpty || !failures.isEmpty {
                    Section {
                        ForEach(results, id: \.self) { Text(verbatim: $0).foregroundStyle(.secondary) }
                        ForEach(failures, id: \.self) { Text(verbatim: $0).foregroundStyle(.red) }
                    }
                }
            }
            .disabled(sending)
            .navigationTitle("评分与评论")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(submitted ? "完成" : "取消") { dismiss() }.disabled(sending)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(submitted ? "重试失败项" : "发布") { Task { await publish() } }
                        .disabled(!canSend)
                        .accessibilityIdentifier("details.feedback.publish")
                }
            }
            .interactiveDismissDisabled(sending)
            .task {
                stars = initialStars
                readIdentity()
                ratingTargets = await accounts.ratingTargets(content: content, tracking: tracking)
            }
        }
    }

    private func readIdentity() {
        guard let key = try? CommunityKeychain.read() else { identity = nil; return }
        identity = IosCommunityIdentity.companion.restore(recoveryKey: key)
    }

    private func selected(_ service: Int32, in selection: Binding<Set<Int32>>) -> Binding<Bool> {
        Binding(get: { selection.wrappedValue.contains(service) }, set: { include in
            if include { selection.wrappedValue.insert(service) }
            else { selection.wrappedValue.remove(service) }
        })
    }

    private func deliver(_ label: String, onSuccess: () -> Void, action: () async throws -> Bool) async {
        do {
            let published = try await action()
            if !published { queued = true }
            let status = published ? String(localized: "已发布") : String(localized: "已保存到待发送队列")
            results.append(label + " · " + status)
            onSuccess()
        } catch {
            failures.append(label + " · " + error.localizedDescription)
        }
    }

    private func publish() async {
        guard canSend else { return }
        sending = true
        submitted = true
        failures = []
        let comments = bindings.reduce(into: [Int32: IosTrackingItem]()) { result, item in
            if result[item.service] == nil && (Int64(item.remoteId) ?? 0) > 0 { result[item.service] = item }
        }
        let text = bodyText
        defer { sending = false }
        if let community, let identity {
            if ratingSites.contains(Self.nostr) {
                await deliver("Nostr · " + String(localized: "评分"), onSuccess: { ratingSites.remove(Self.nostr) }) {
                    try await community.rate(content: content, stars: stars, identity: identity).published
                }
            }
            if commentSites.contains(Self.nostr) {
                await deliver("Nostr · " + String(localized: "评论"), onSuccess: { commentSites.remove(Self.nostr) }) {
                    try await community.replyComment(content: content, text: text, parentId: nil,
                                                     spoiler: spoiler, identity: identity).published
                }
            }
        }
        for service in commentSites.sorted() where service != Self.nostr {
            guard let item = comments[service], let remoteId = Int64(item.remoteId) else {
                failures.append(String(localized: "缺少关联作品"))
                continue
            }
            // Send comments before the score: a collection comment can create a remote entry.
            // Keep score on the dedicated API, which normalizes the site's scale and persists locally.
            await deliver(item.siteTitle + " · " + String(localized: "评论"), onSuccess: {
                commentSites.remove(service)
            }) {
                try await accounts.postCommunityComment(service: service, kind: item.mediaKind,
                    remoteId: remoteId, text: text)
                return true
            }
        }
        for target in ratingTargets where ratingSites.contains(target.service) {
            await deliver(target.title + " · " + String(localized: "评分"), onSuccess: { ratingSites.remove(target.service) }) {
                try await accounts.rate(content: content, service: target.service, score: Float(stars))
                return true
            }
        }
        if !results.isEmpty { onPublished() }
        if failures.isEmpty && ratingSites.isEmpty && commentSites.isEmpty && !queued { dismiss() }
    }
}

/// The score, its stars and count beside how the ratings spread over one to five stars, as in the App Store. Without
/// any rating it says so in a line instead of drawing an empty score and a row of empty stars.
private struct CommunityRatingSummaryRow: View {
    let overview: IosCommunityOverview

    var body: some View {
        let score = overview.ratingCount > 0 ? overview.score?.doubleValue : nil
        if let score {
            HStack(alignment: .center, spacing: 16) {
                VStack(spacing: 2) {
                    Text(score.formatted(.number.precision(.fractionLength(1))))
                        .font(.system(.largeTitle, design: .rounded, weight: .bold))
                    CommunityStars(value: score / 2, size: 11)
                    Text("\(overview.ratingCount) 人评分")
                        .font(.caption2).foregroundStyle(.secondary)
                }
                .frame(minWidth: 84)
                let counts = overview.starCounts.map(\.intValue)
                let total = max(counts.reduce(0, +), 1)
                VStack(spacing: 3) {
                    ForEach((1...5).reversed(), id: \.self) { star in
                        HStack(spacing: 6) {
                            Text(verbatim: "\(star)").font(.caption2.monospacedDigit()).foregroundStyle(.secondary)
                                .frame(width: 10)
                            ProgressView(value: Double(counts[star - 1]), total: Double(total))
                                .tint(.orange)
                        }
                    }
                }
                .accessibilityHidden(true)
            }
            .accessibilityElement(children: .combine)
        } else {
            VStack(alignment: .leading, spacing: 2) {
                Text("暂无评分").font(.title3.weight(.semibold))
                Text("来做第一个评分的人").font(.subheadline).foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .combine)
        }
    }
}

/// Five stars filled to `value` out of five, halves included: the filled part in orange, the rest in a quiet gray, as
/// the system draws ratings.
struct CommunityStars: View {
    let value: Double
    var size: CGFloat = 12

    var body: some View {
        HStack(spacing: size / 6) {
            ForEach(0..<5, id: \.self) { index in
                let fill = min(max(value - Double(index), 0), 1)
                ZStack {
                    Image(systemName: "star.fill").foregroundStyle(Color(uiColor: .tertiaryLabel))
                    if fill >= 0.25 {
                        // Half a star is the leading half of a filled one, so no outline sits on the gray star.
                        let shown = fill >= 0.75 ? 1.0 : 0.5
                        Image(systemName: "star.fill").foregroundStyle(.orange)
                            .mask(alignment: .leading) {
                                GeometryReader { proxy in Rectangle().frame(width: proxy.size.width * shown) }
                            }
                    }
                }
            }
        }
        .font(.system(size: size))
        .accessibilityHidden(true)
    }
}

/// Five large stars for choosing 1–10: a touch on a star's leading half gives half of it; dragging across adjusts.
private struct CommunityStarPicker: View {
    @Binding var stars: Int32

    var body: some View {
        GeometryReader { proxy in
            CommunityStars(value: Double(stars) / 2, size: 34)
                .frame(maxWidth: .infinity)
                .contentShape(Rectangle())
                .gesture(DragGesture(minimumDistance: 0).onChanged { value in
                    let width = proxy.size.width
                    let starsWidth = min(width, 34 * 5 + 34 / 6 * 4)
                    let x = value.location.x - (width - starsWidth) / 2
                    stars = Int32(min(max((x / starsWidth * 10).rounded(.up), 1), 10))
                })
        }
        .frame(height: 44)
        .accessibilityElement()
        .accessibilityLabel("我的评分")
        .accessibilityValue(stars > 0 ? "\(stars) / 10" : String(localized: "未评分"))
        .accessibilityAdjustableAction { direction in
            switch direction {
            case .increment: stars = min(stars + 1, 10)
            case .decrement: stars = max(stars - 1, 1)
            @unknown default: break
            }
        }
    }
}

private func communityRatingLevel(_ stars: Int32) -> LocalizedStringKey {
    switch (stars + 1) / 2 {
    case 1: "很差"
    case 2: "较差"
    case 3: "还行"
    case 4: "推荐"
    default: "力荐"
    }
}

/// A round initial in a colour picked from the author's name, so one author looks the same in every thread.
struct CommunityAvatar: View {
    let name: String
    let size: CGFloat
    private static let palette: [Color] = [.blue, .teal, .indigo, .orange, .pink, .green, .purple, .brown]

    var body: some View {
        let hash = name.unicodeScalars.reduce(0) { ($0 &* 31 &+ Int($1.value)) & 0x7fffffff }
        Circle()
            .fill(Self.palette[hash % Self.palette.count].gradient)
            .frame(width: size, height: size)
            .overlay {
                Text(verbatim: String(name.trimmingCharacters(in: .whitespaces).prefix(1)).uppercased())
                    .font(.system(size: size * 0.45, weight: .semibold, design: .rounded))
                    .foregroundStyle(.white)
            }
            .accessibilityHidden(true)
    }
}

struct CommunityCommentComposer: View {
    let community: IosCommunityDetails
    let content: IosSourceContent?
    let trackingItem: IosTrackingItem?
    let replyTo: IosCommunityComment?
    @State private var text = ""
    @State private var spoiler = false

    var body: some View {
        CommunityPublishingForm(
            title: replyTo == nil ? "写社区评论 / 读后感" : "回复评论",
            community: community,
            publishTitle: replyTo == nil ? "公开发布" : "发送回复",
            publishIdentifier: "details.community.publishComment",
            canPublish: !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty &&
                text.utf16.count <= Int(community.maxCommentLength),
            operation: { identity in
                let result: IosCommunityPublication
                if let content {
                    result = try await community.replyComment(content: content, text: text, parentId: replyTo?.id,
                                                          spoiler: spoiler, identity: identity)
                } else if let trackingItem {
                    result = try await community.postCommentForTracking(item: trackingItem, text: text,
                                                                    parentId: replyTo?.id, spoiler: spoiler,
                                                                    identity: identity)
                } else {
                    throw NSError(domain: "Community", code: 1,
                                  userInfo: [NSLocalizedDescriptionKey: String(localized: "缺少关联作品")])
                }
                text = ""
                return result
            }
        ) {
            if let replyTo {
                VStack(alignment: .leading, spacing: 4) {
                    Text("回复 @\(replyTo.author)").font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                    Text(verbatim: replyTo.content).font(.caption).foregroundStyle(.secondary).lineLimit(2)
                }
                .padding(.vertical, 4)
            }
            TextEditor(text: $text).frame(minHeight: 100)
                .accessibilityLabel("评论内容")
            Toggle("包含剧透", isOn: $spoiler)
        }
    }
}

struct CommunityIdentitySettings: View {
    let community: IosCommunityDetails

    var body: some View {
        CommunityPublishingForm(
            title: "社区身份", community: community, publishTitle: "", publishIdentifier: "",
            canPublish: false, operation: nil
        ) { EmptyView() }
    }
}

private struct CommunityPublishingForm<Controls: View>: View {
    typealias Operation = (IosCommunityIdentity) async throws -> IosCommunityPublication
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    let title: LocalizedStringKey
    let community: IosCommunityDetails
    let publishTitle: LocalizedStringKey
    let publishIdentifier: String
    let canPublish: Bool
    let operation: Operation?
    @ViewBuilder let controls: () -> Controls
    @State private var identity: IosCommunityIdentity?
    @State private var recoveryKey = ""
    @State private var nickname = ""
    @State private var savedNickname = ""
    @State private var loadingNickname = false
    @State private var showingBackup = false
    @State private var busy = false
    @State private var pending: Int32 = 0
    @State private var message: String?
    /** Read by the shared engine as `community_share_sources` (IosCommunityDetails). */
    @AppStorage("community_share_sources") private var shareSources = true

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    if let identity {
                        Text(verbatim: identity.publicKey).font(.caption.monospaced())
                            .textSelection(.enabled)
                        Button(showingBackup ? "隐藏恢复密钥" : "显示恢复密钥") { showingBackup.toggle() }
                        if showingBackup {
                            Text(verbatim: identity.recoveryKey()).font(.caption.monospaced())
                                .textSelection(.enabled)
                        }
                    } else {
                        Button("创建社区身份") { install(IosCommunityIdentity.companion.create()) }
                        SecureField("已有恢复密钥（nsec）", text: $recoveryKey)
                            .textInputAutocapitalization(.never).autocorrectionDisabled()
                        Button("恢复社区身份") {
                            guard let restored = IosCommunityIdentity.companion.restore(recoveryKey: recoveryKey) else {
                                message = String(localized: "恢复密钥无效")
                                return
                            }
                            install(restored)
                        }.disabled(recoveryKey.isEmpty)
                    }
                } header: {
                    Text("社区身份")
                } footer: {
                    Text("恢复密钥只保存在本机钥匙串，不随备份同步。请勿分享恢复密钥。")
                }
                if let identity {
                    Section {
                        TextField("社区昵称", text: $nickname)
                            .disabled(loadingNickname)
                            .accessibilityIdentifier("community.nickname")
                        Button("公开保存昵称") { saveNickname(identity) }
                            .disabled(loadingNickname || trimmedNickname.isEmpty || trimmedNickname == savedNickname ||
                                trimmedNickname.utf16.count > Int(community.maxNicknameLength))
                    } footer: {
                        Text("昵称会与公钥一起发布到公共中继，并显示在评论旁。")
                    }
                    .task(id: identity.publicKey) {
                        loadingNickname = true
                        defer { loadingNickname = false }
                        do {
                            let value = try await community.nickname(identity: identity) ?? ""
                            guard !Task.isCancelled else { return }
                            nickname = value
                            savedNickname = value
                        } catch {
                            guard !Task.isCancelled else { return }
                            message = error.localizedDescription
                        }
                    }
                    Section {
                        Toggle("发布时附带来源", isOn: $shareSources)
                            .accessibilityIdentifier("community.shareSources")
                    } footer: {
                        Text("评分和评论会公开你在哪个来源阅读这部作品，其他读者可以在同一来源直接打开。本地、自定义和成人来源不会附带。")
                    }
                    if operation != nil {
                        Section {
                            controls()
                            Button(publishTitle) { start() }
                                .disabled(!canPublish)
                                .accessibilityIdentifier(publishIdentifier)
                        } footer: {
                            Text("发布内容和公钥将发送到公共中继，可能被复制或归档。")
                        }
                    }
                    if pending > 0 {
                        Section {
                            Text("待发送：\(pending) 条")
                            Button("重试待发送内容") { retry() }
                        }
                    }
                }
                if busy { ProgressView("正在准备签名或发送…") }
                if let message { Text(message).foregroundStyle(.secondary) }
            }
            .disabled(busy)
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() }.disabled(busy) }
            }
            .interactiveDismissDisabled(busy)
            .onChange(of: scenePhase) { if scenePhase != .active { showingBackup = false } }
            .task {
                do {
                    if let key = try CommunityKeychain.read() {
                        identity = IosCommunityIdentity.companion.restore(recoveryKey: key)
                    }
                    pending = try await community.pendingCount().int32Value
                } catch { message = String(localized: "无法读取本地社区身份或待发送内容") }
            }
        }
    }

    private func install(_ newIdentity: IosCommunityIdentity) {
        do {
            try CommunityKeychain.save(newIdentity.recoveryKey())
            identity = newIdentity
            recoveryKey = ""
            message = nil
        } catch { message = String(localized: "无法保存社区身份，未覆盖已有密钥") }
    }

    private var trimmedNickname: String { nickname.trimmingCharacters(in: .whitespacesAndNewlines) }

    private func saveNickname(_ identity: IosCommunityIdentity) {
        let name = trimmedNickname
        submit {
            let result = try await community.setNickname(nickname: name, identity: identity)
            nickname = name
            savedNickname = name
            return result
        }
    }

    private func start() {
        guard let identity, let operation else { return }
        submit { try await operation(identity) }
    }

    private func submit(_ operation: @escaping () async throws -> IosCommunityPublication) {
        guard !busy else { return }
        busy = true
        showingBackup = false
        message = nil
        Task {
            defer { busy = false }
            do {
                let result = try await operation()
                pending = result.pendingCount
                message = result.published ? String(localized: "中继已接收") : String(localized: "已保存到待发送队列")
            } catch { message = error.localizedDescription }
        }
    }

    private func retry() {
        guard let identity, !busy else { return }
        busy = true
        Task {
            defer { busy = false }
            do {
                pending = try await community.retryPending(identity: identity).int32Value
                message = pending == 0 ? String(localized: "待发送内容已清空") : String(localized: "仍有内容待发送")
            } catch { message = error.localizedDescription }
        }
    }
}

private enum CommunityKeychain {
    private static var query: [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: "org.skepsun.kototoro.community",
         kSecAttrAccount as String: "nostr"]
    }

    static func read() throws -> String? {
        var query = query
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess, let data = result as? Data, let secret = String(data: data, encoding: .utf8) else {
            throw CocoaError(.fileReadUnknown)
        }
        return secret
    }

    static func save(_ secret: String) throws {
        var attributes = query
        attributes[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        attributes[kSecValueData as String] = Data(secret.utf8)
        guard SecItemAdd(attributes as CFDictionary, nil) == errSecSuccess else { throw CocoaError(.fileWriteUnknown) }
    }
}
