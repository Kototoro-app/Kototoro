import ImageIO
import KototoroShared
import SwiftUI

let TrackingCommunitySectionId = "community"

// MARK: - Tracking Site Community Feed (Browse & Discovery Pages)

/// Community articles/reviews and discussions/comments for one tracking site and media kind, with login & posting.
struct TrackingCommunityFeedView: View {
    let service: Int
    let mediaKind: String
    let site: IosTrackingSite?
    let tracking: IosTracking
    @ObservedObject var accountsModel: TrackingAccountsModel
    let onOpenWork: (IosTrackingItem) -> Void

    @State private var postKind = "REVIEW"
    @State private var posts: [IosTrackingCommunityPost] = []
    @State private var page = 1
    @State private var hasMore = false
    @State private var loading = false
    @State private var error: String?
    @State private var expandedIds: Set<String> = []
    @State private var openedBlog: TrackerArticleRoute?
    @State private var showingLogin = false
    @State private var showingComposer = false
    @State private var replyTarget: ReplyPostTarget?

    private struct ReplyPostTarget: Identifiable {
        let post: IosTrackingCommunityPost
        var id: String { post.id }
    }

    private var service32: Int32 { Int32(service) }
    private var isLoggedIn: Bool { accountsModel.accounts[service32] != nil }
    private var canPost: Bool { accountsModel.supportsCommunityPosting(service: service32) }
    private var requestIdentity: String { "\(service)|\(mediaKind)|\(postKind)" }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Picker("社区内容", selection: $postKind) {
                Text("文章 / 长评").tag("REVIEW")
                Text("评论 / 讨论").tag("COMMENT")
            }
            .pickerStyle(.segmented)
            .padding(.horizontal)
            .accessibilityIdentifier("discovery.community.kind")

            accountActionBar
                .padding(.horizontal)

            if loading && posts.isEmpty {
                ProgressView("正在读取社区内容…")
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 32)
            } else if let error, posts.isEmpty {
                VStack(spacing: 10) {
                    Text(error).font(.subheadline).foregroundStyle(.secondary)
                    Button("重试") { Task { await load(page: 1, reset: true) } }
                        .buttonStyle(.bordered)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 28)
            } else if posts.isEmpty {
                ContentUnavailableView(
                    postKind == "REVIEW" ? "暂无文章或长评" : "暂无评论或讨论",
                    systemImage: "text.bubble",
                    description: Text("该追踪网站当前分区暂无可展示的公开社区内容。")
                )
            } else {
                LazyVStack(spacing: 12) {
                    ForEach(posts, id: \.id) { post in
                        communityPostCard(post)
                    }
                    if hasMore {
                        Button {
                            Task { await load(page: page + 1, reset: false) }
                        } label: {
                            HStack(spacing: 8) {
                                if loading { ProgressView() }
                                Text(loading ? "正在加载…" : "加载更多")
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 8)
                        }
                        .buttonStyle(.bordered)
                        .disabled(loading)
                    }
                }
                .padding(.horizontal)
            }
        }
        .task(id: requestIdentity) {
            await accountsModel.prepare(tracking)
            await load(page: 1, reset: true)
        }
        .sheet(item: $openedBlog) { route in
            NavigationStack { TrackerArticleReader(route: route, showsClose: true) }
        }
        .sheet(isPresented: $showingLogin) {
            if let site {
                NavigationStack {
                    TrackingAccountView(site: site, model: accountsModel)
                        .toolbar {
                            ToolbarItem(placement: .cancellationAction) { Button("完成") { showingLogin = false } }
                        }
                }
            }
        }
        .sheet(isPresented: $showingComposer, onDismiss: {
            Task { await load(page: 1, reset: true) }
        }) {
            TrackingCommunityComposerSheet(
                service: service32,
                siteTitle: site?.title ?? "",
                mediaKind: mediaKind,
                remoteId: nil,
                workTitle: nil,
                tracking: tracking,
                suggestedWorks: posts.compactMap(\.subject),
                accountsModel: accountsModel
            )
        }
        .sheet(item: $replyTarget, onDismiss: {
            Task { await load(page: 1, reset: true) }
        }) { target in
            TrackingThreadReplySheet(
                service: service32,
                targetId: target.post.replyTargetId ?? "",
                author: target.post.author,
                excerpt: target.post.title.isEmpty ? target.post.content : target.post.title,
                isForumThread: true,
                accountsModel: accountsModel
            )
        }
    }

    @ViewBuilder
    private var accountActionBar: some View {
        HStack(spacing: 12) {
            if let username = accountsModel.accounts[service32] {
                Label("已登录 · \(username)", systemImage: "person.crop.circle.badge.checkmark")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                Spacer(minLength: 0)
                if canPost {
                    Button {
                        showingComposer = true
                    } label: {
                        Label("发表内容", systemImage: "square.and.pencil")
                            .font(.subheadline.weight(.semibold))
                    }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.small)
                    .accessibilityIdentifier("discovery.community.compose")
                }
            } else if let site, site.supportsAccount {
                Label("登录后可发表评论与回复", systemImage: "person.crop.circle")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                Spacer(minLength: 0)
                Button("登录 \(site.title)") { showingLogin = true }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.small)
                    .accessibilityIdentifier("discovery.community.login")
            }
        }
        .padding(12)
        .background(Color(.secondarySystemGroupedBackground), in: .rect(cornerRadius: 14))
    }

    private func communityPostCard(_ post: IosTrackingCommunityPost) -> some View {
        let blog = TrackerArticleRoute(bangumiPost: post)
        let expanded = expandedIds.contains(post.id)
        return VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 10) {
                CommunityAuthorAvatar(name: post.author, avatarUrl: post.authorAvatarUrl, size: 32)
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: post.author).font(.subheadline.weight(.semibold)).lineLimit(1)
                    if let postedAt = post.postedAt, !postedAt.isEmpty {
                        Text(verbatim: postedAt).font(.caption2).foregroundStyle(.secondary)
                    }
                }
                Spacer(minLength: 0)
                if let rating = post.rating, rating.floatValue > 0 {
                    HStack(spacing: 3) {
                        Image(systemName: "star.fill").font(.caption2).foregroundStyle(.orange)
                        Text(String(format: "%.1f", rating.floatValue)).font(.caption.weight(.semibold).monospacedDigit())
                    }
                    .padding(.horizontal, 8).padding(.vertical, 3)
                    .background(Color.orange.opacity(0.12), in: .capsule)
                }
            }

            if !post.title.isEmpty {
                Text(verbatim: post.title)
                    .font(.headline)
                    .lineLimit(expanded ? nil : 2)
            }

            if !post.content.isEmpty && post.content != post.title {
                Text(verbatim: post.content)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(expanded ? nil : 4)
                    .textSelection(.enabled)
                if blog == nil && post.content.count > 120 {
                    Button(expanded ? "收起" : "展开全文") {
                        if expanded { expandedIds.remove(post.id) } else { expandedIds.insert(post.id) }
                    }
                    .font(.caption.weight(.semibold))
                }
            }

            if let subject = post.subject {
                Button { onOpenWork(subject) } label: {
                    HStack(spacing: 10) {
                        TrackingCoverImage(urlString: subject.coverUrl) {
                            Rectangle().fill(.quaternary)
                        }
                        .frame(width: 34, height: 48)
                        .clipShape(.rect(cornerRadius: 6))
                        VStack(alignment: .leading, spacing: 2) {
                            Text(verbatim: subject.title)
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                            Text("查看关联作品详情")
                                .font(.caption2)
                                .foregroundStyle(Color.accentColor)
                        }
                        Spacer(minLength: 0)
                        Image(systemName: "chevron.right").font(.caption2).foregroundStyle(.tertiary)
                    }
                    .padding(8)
                    .background(Color(.tertiarySystemFill).opacity(0.6), in: .rect(cornerRadius: 10))
                }
                .buttonStyle(.plain)
            }

            HStack(spacing: 14) {
                if let count = post.repliesCount {
                    Label("\(count.intValue) 条回复", systemImage: "bubble.right")
                        .font(.caption).foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                if post.replyTargetId != nil, isLoggedIn, (service == 1 || service == 2) {
                    Button {
                        replyTarget = ReplyPostTarget(post: post)
                    } label: {
                        Label("回复", systemImage: "arrowshape.turn.up.left")
                            .font(.caption.weight(.medium))
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.mini)
                }
                if let blog {
                    Button { openedBlog = blog } label: {
                        Label("阅读全文", systemImage: "book").font(.caption.weight(.medium))
                    }
                } else if let urlStr = post.url, let url = URL(string: urlStr) {
                    Link(destination: url) {
                        Label("原文", systemImage: "arrow.up.right.square").font(.caption.weight(.medium))
                    }
                }
            }
        }
        .padding(14)
        .background(Color(.secondarySystemGroupedBackground), in: .rect(cornerRadius: 16))
        .accessibilityIdentifier("discovery.community.post.\(post.id)")
    }

    private func load(page targetPage: Int, reset: Bool) async {
        if reset { posts = []; page = 1; hasMore = false }
        loading = true
        error = nil
        do {
            let result = try await tracking.communityFeed(
                service: service32,
                mediaKind: mediaKind,
                kind: postKind,
                page: Int32(targetPage)
            )
            guard !Task.isCancelled else { return }
            if reset {
                posts = result.posts
            } else {
                let existing = Set(posts.map(\.id))
                posts.append(contentsOf: result.posts.filter { !existing.contains($0.id) })
            }
            page = targetPage
            hasMore = result.hasMore
        } catch {
            guard !Task.isCancelled else { return }
            self.error = error.localizedDescription
        }
        loading = false
    }
}

// MARK: - Browse Home Community Rail

/// Community preview rail on the iOS Browse home page for the active tracking site and media kind.
struct BrowseCommunitySection: View {
    let site: IosTrackingSite
    let mediaKind: String
    let tracking: IosTracking
    @ObservedObject var accountsModel: TrackingAccountsModel
    var suggestedWorks: [IosTrackingItem] = []
    let onOpenWork: (IosTrackingItem) -> Void
    let onLogin: () -> Void

    @State private var posts: [IosTrackingCommunityPost] = []
    @State private var loading = false
    @State private var showingComposer = false
    @State private var openedBlog: TrackerArticleRoute?

    private var service32: Int32 { site.id }
    private var isLoggedIn: Bool { accountsModel.accounts[service32] != nil }
    private var canPost: Bool { accountsModel.supportsCommunityPosting(service: service32) }

    var body: some View {
        if tracking.supportsCommunity(service: service32, mediaKind: mediaKind) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .firstTextBaseline) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("社区 · 评论与文章").font(.title3.weight(.bold))
                        Text("\(site.title) 最新长评与讨论").font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 8)
                    if isLoggedIn && canPost {
                        Button("发表") { showingComposer = true }
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.secondary)
                            .buttonStyle(.plain)
                            .accessibilityIdentifier("browse.community.compose")
                    } else if !isLoggedIn && site.supportsAccount {
                        Button("登录") { onLogin() }
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.secondary)
                            .buttonStyle(.plain)
                            .accessibilityIdentifier("browse.community.login")
                    }
                    NavigationLink {
                        TrackingDiscoveryView(
                            service: Int(site.id),
                            mediaKind: mediaKind,
                            sectionId: TrackingCommunitySectionId
                        )
                    } label: {
                        HStack(spacing: 1) {
                            Text("全部")
                            Image(systemName: "chevron.right").font(.caption.weight(.semibold))
                        }
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("browse.community.all")
                }
                .padding(.horizontal, 16)

                if loading && posts.isEmpty {
                    ProgressView()
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 16)
                } else if posts.isEmpty {
                    Text("点击“全部”浏览或发表社区评论与文章")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 16)
                } else {
                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack(alignment: .top, spacing: 12) {
                            ForEach(posts.prefix(10), id: \.id) { post in
                                Button {
                                    if let blog = TrackerArticleRoute(bangumiPost: post) { openedBlog = blog }
                                    else if let subject = post.subject { onOpenWork(subject) }
                                } label: {
                                    VStack(alignment: .leading, spacing: 8) {
                                        HStack(spacing: 6) {
                                            CommunityAuthorAvatar(name: post.author, avatarUrl: post.authorAvatarUrl, size: 22)
                                            Text(verbatim: post.author).font(.caption.weight(.semibold)).lineLimit(1)
                                            Spacer(minLength: 0)
                                            if let rating = post.rating, rating.floatValue > 0 {
                                                Label(String(format: "%.1f", rating.floatValue), systemImage: "star.fill")
                                                    .font(.caption2.weight(.semibold))
                                                    .foregroundStyle(.orange)
                                            }
                                        }
                                        if !post.title.isEmpty {
                                            Text(verbatim: post.title)
                                                .font(.subheadline.weight(.semibold))
                                                .foregroundStyle(.primary)
                                                .lineLimit(2)
                                        }
                                        Text(verbatim: post.content)
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                            .lineLimit(3)
                                        Spacer(minLength: 0)
                                        if let subject = post.subject {
                                            Text(verbatim: subject.title)
                                                .font(.caption2.weight(.medium))
                                                .foregroundStyle(Color.accentColor)
                                                .lineLimit(1)
                                        }
                                    }
                                    .padding(12)
                                    .frame(width: 240, height: 152, alignment: .topLeading)
                                    .background(Color(.secondarySystemGroupedBackground), in: .rect(cornerRadius: 16))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 16)
                    }
                }
            }
            .task(id: "\(site.id)|\(mediaKind)") {
                loading = true
                let reviews = (try? await tracking.communityFeed(service: service32, mediaKind: mediaKind,
                                                                 kind: "REVIEW", page: 1))?.posts ?? []
                if !reviews.isEmpty {
                    posts = reviews
                } else {
                    let comments = (try? await tracking.communityFeed(service: service32, mediaKind: mediaKind,
                                                                      kind: "COMMENT", page: 1))?.posts ?? []
                    posts = comments
                }
                loading = false
            }
            .sheet(item: $openedBlog) { route in
                NavigationStack { TrackerArticleReader(route: route, showsClose: true) }
            }
            .sheet(isPresented: $showingComposer) {
                TrackingCommunityComposerSheet(
                    service: service32,
                    siteTitle: site.title,
                    mediaKind: mediaKind,
                    remoteId: nil,
                    workTitle: nil,
                    tracking: tracking,
                    suggestedWorks: suggestedWorks + posts.compactMap(\.subject),
                    accountsModel: accountsModel
                )
            }
        }
    }
}

/// Renders a tracking work's official title logo artwork (e.g. TMDB `images.logos`) with a clean text fallback.
struct TrackingTitleLogo<Fallback: View>: View {
    let urlString: String?
    let maxWidth: CGFloat
    let maxHeight: CGFloat
    let alignment: Alignment
    @ViewBuilder let fallback: () -> Fallback

    var body: some View {
        if let urlString, !urlString.isEmpty, let url = URL(string: urlString) {
            AsyncImage(url: url) { phase in
                switch phase {
                case .success(let image):
                    image
                        .resizable()
                        .scaledToFit()
                        .frame(maxWidth: maxWidth, maxHeight: maxHeight, alignment: alignment)
                        .shadow(color: .black.opacity(0.28), radius: 6, y: 2)
                case .failure:
                    fallback()
                case .empty:
                    fallback()
                @unknown default:
                    fallback()
                }
            }
        } else {
            fallback()
        }
    }
}

// MARK: - Unified Work Detail Community Section

/// Inline comments, reviews/articles, and reply/compose actions for a work's unified details page.
struct WorkCommunitySection: View {
    let content: IosSourceContent?
    let trackingItem: IosTrackingItem?
    let supplement: IosTrackingSupplement?
    let tracking: IosTracking?
    let community: IosCommunityDetails?
    @ObservedObject var accountsModel: TrackingAccountsModel
    let inset: CGFloat
    var showsInlineComposer = true
    var feedbackRevision = 0
    let onRefreshSupplement: () -> Void

    private enum CommentTab: Hashable {
        case tracker
        case community
    }

    @State private var selectedTab: CommentTab = .tracker
    @State private var didPickTab = false
    @State private var communityComments: [IosCommunityComment] = []
    @State private var loadingCommunity = false
    @State private var communityLoaded = false
    @State private var communityError: String?
    @State private var communityRequest = 0
    @State private var revealedSpoilers: Set<String> = []
    @State private var openedReview: TrackerArticleRoute?
    @State private var showingAllSheet = false

    @State private var composingCommunity = false
    @State private var replyingCommunity: IosCommunityComment?
    @State private var composingTracking = false
    @State private var replyingTracking: IosTrackingCommentThread?
    @State private var loginTarget: LoginSiteTarget?

    private struct LoginSiteTarget: Identifiable {
        let site: IosTrackingSite
        var id: Int32 { site.id }
    }

    private var trackingSite: IosTrackingSite? {
        guard let item = trackingItem, let tracking else { return nil }
        return tracking.sites.first { $0.id == item.service }
    }

    private var isLoggedInToTracker: Bool {
        guard let item = trackingItem else { return false }
        return accountsModel.accounts[item.service] != nil
    }

    private var canPostToTracker: Bool {
        guard let item = trackingItem else { return false }
        return accountsModel.supportsCommunityPosting(service: item.service)
    }

    var body: some View {
        let reviews = supplement?.reviews ?? []
        let trackerComments = supplement?.comments ?? []
        let hasAnyTracker = trackingItem != nil && (!reviews.isEmpty || !trackerComments.isEmpty || canPostToTracker)
        let hasCommunity = community != nil && (content?.isNsfw != true)
        let activeTab: CommentTab = {
            if hasAnyTracker && hasCommunity { return selectedTab }
            return hasAnyTracker ? .tracker : .community
        }()
        let trackerTotal = reviews.count + trackerComments.count
        let activeTotal = activeTab == .tracker ? trackerTotal : communityComments.count
        let shouldLoadCommunity = hasCommunity && (activeTab == .community || showingAllSheet)
        let communityTaskKey = shouldLoadCommunity
            ? "\(content?.contentKey ?? "")|\(trackingItem?.key ?? "")|\(communityRequest)|\(feedbackRevision)"
            : ""

        if hasAnyTracker || hasCommunity {
            VStack(alignment: .leading, spacing: 12) {
                headerRow(
                    activeTab: activeTab,
                    hasAnyTracker: hasAnyTracker,
                    hasCommunity: hasCommunity,
                    activeTotal: activeTotal
                )

                if hasAnyTracker && hasCommunity, let item = trackingItem {
                    Picker("", selection: Binding(
                        get: { selectedTab },
                        set: { selectedTab = $0; didPickTab = true }
                    )) {
                        Text(trackerTotal > 0 ? "\(item.siteTitle) (\(trackerTotal))" : item.siteTitle)
                            .tag(CommentTab.tracker)
                        Text(communityComments.isEmpty ? String(localized: "社区") : String(localized: "社区 (\(communityComments.count))"))
                            .tag(CommentTab.community)
                    }
                    .pickerStyle(.segmented)
                    .labelsHidden()
                    .padding(.horizontal, inset)
                }

                if activeTab == .tracker, let item = trackingItem {
                    trackerPreview(item: item, reviews: reviews, comments: trackerComments)
                } else if hasCommunity {
                    communityPreview()
                }
            }
            // This whole block is one List row on the details page. A row with several automatic-style buttons
            // fires all of them on one tap, which opened the community composer and then the tracker's.
            .buttonStyle(.borderless)
            .onAppear {
                if !didPickTab {
                    selectedTab = hasAnyTracker ? .tracker : .community
                }
            }
            .onChange(of: hasAnyTracker) { _, nowHasTracker in
                if !didPickTab {
                    selectedTab = nowHasTracker ? .tracker : .community
                }
            }
            .task(id: communityTaskKey) {
                guard shouldLoadCommunity, let community else { return }
                await loadCommunityComments(community: community)
            }
            .sheet(item: $openedReview) { route in
                NavigationStack {
                    TrackerArticleReader(route: route, showsClose: true)
                }
            }
            .sheet(isPresented: $showingAllSheet) {
                WorkAllCommentsSheet(
                    content: content,
                    trackingItem: trackingItem,
                    trackingSite: trackingSite,
                    community: community,
                    accountsModel: accountsModel,
                    hasAnyTracker: hasAnyTracker,
                    hasCommunity: hasCommunity,
                    isLoggedInToTracker: isLoggedInToTracker,
                    canPostToTracker: canPostToTracker,
                    reviews: reviews,
                    trackerComments: trackerComments,
                    communityComments: communityComments,
                    loadingCommunity: loadingCommunity,
                    communityLoaded: communityLoaded,
                    communityError: communityError,
                    selectedTab: Binding(
                        get: { selectedTab == .tracker ? 0 : 1 },
                        set: { selectedTab = $0 == 0 ? .tracker : .community; didPickTab = true }
                    ),
                    revealedSpoilers: $revealedSpoilers,
                    onRetryCommunity: { communityRequest += 1 },
                    onRefreshSupplement: onRefreshSupplement
                )
            }
            .sheet(isPresented: $composingCommunity, onDismiss: { communityRequest += 1 }) {
                if let community {
                    CommunityCommentComposer(community: community, content: content,
                                             trackingItem: trackingItem, replyTo: nil)
                }
            }
            .sheet(item: Binding(
                get: { replyingCommunity.map { CommunityReplyBox(comment: $0) } },
                set: { if $0 == nil { replyingCommunity = nil } }
            ), onDismiss: { communityRequest += 1 }) { box in
                if let community {
                    CommunityCommentComposer(community: community, content: content,
                                             trackingItem: trackingItem, replyTo: box.comment)
                }
            }
            .sheet(isPresented: $composingTracking, onDismiss: onRefreshSupplement) {
                if let item = trackingItem {
                    TrackingCommunityComposerSheet(
                        service: item.service,
                        siteTitle: item.siteTitle,
                        mediaKind: item.mediaKind,
                        remoteId: Int64(item.remoteId),
                        workTitle: item.title,
                        accountsModel: accountsModel
                    )
                }
            }
            .sheet(item: Binding(
                get: { replyingTracking.map { TrackerReplyBox(thread: $0) } },
                set: { if $0 == nil { replyingTracking = nil } }
            ), onDismiss: onRefreshSupplement) { box in
                if let item = trackingItem {
                    TrackingThreadReplySheet(
                        service: item.service,
                        targetId: box.thread.replyTargetId ?? "",
                        author: box.thread.author,
                        excerpt: box.thread.content,
                        isForumThread: item.service == 1 || item.service == 2,
                        accountsModel: accountsModel
                    )
                }
            }
            .sheet(item: $loginTarget) { target in
                NavigationStack {
                    TrackingAccountView(site: target.site, model: accountsModel)
                        .toolbar {
                            ToolbarItem(placement: .cancellationAction) { Button("完成") { loginTarget = nil } }
                        }
                }
            }
        }
    }

    @ViewBuilder
    private func headerRow(activeTab: CommentTab, hasAnyTracker: Bool, hasCommunity: Bool, activeTotal: Int) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 12) {
            Text(hasAnyTracker && !hasCommunity ? "\(trackingItem?.siteTitle ?? "") 评论" : String(localized: "评论"))
                .font(.title3.weight(.bold))
            Spacer(minLength: 8)
            if showsInlineComposer { composeButton(activeTab: activeTab) }
            if activeTotal > 0 {
                Button {
                    showingAllSheet = true
                } label: {
                    HStack(spacing: 3) {
                        Text("全部 \(activeTotal) 条")
                        Image(systemName: "chevron.right").font(.caption2.weight(.semibold))
                    }
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.secondary)
                }
                .accessibilityIdentifier("details.community.allComments")
            }
        }
        .padding(.horizontal, inset)
    }

    @ViewBuilder
    private func composeButton(activeTab: CommentTab) -> some View {
        if activeTab == .tracker {
            if canPostToTracker {
                if isLoggedInToTracker {
                    Button {
                        composingTracking = true
                    } label: {
                        Label("写评论", systemImage: "square.and.pencil")
                            .font(.subheadline.weight(.medium))
                    }
                    .accessibilityIdentifier("details.tracker.compose")
                } else if let site = trackingSite, site.supportsAccount {
                    Button("登录") { loginTarget = LoginSiteTarget(site: site) }
                        .font(.subheadline.weight(.medium))
                        .accessibilityIdentifier("details.tracker.login")
                }
            }
        } else if community != nil {
            Button {
                composingCommunity = true
            } label: {
                Label("写评论", systemImage: "square.and.pencil")
                    .font(.subheadline.weight(.medium))
            }
            .accessibilityIdentifier("details.community.inlineCompose")
        }
    }

    @ViewBuilder
    private func trackerPreview(item: IosTrackingItem, reviews: [IosTrackingReview],
                                comments: [IosTrackingCommentThread]) -> some View {
        let previewReviews = Array(reviews.prefix(1))
        let previewComments = Array(comments.prefix(3))
        if previewReviews.isEmpty && previewComments.isEmpty {
            Text("暂无 \(item.siteTitle) 评论")
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .padding(.horizontal, inset)
        } else {
            VStack(alignment: .leading, spacing: 10) {
                ForEach(previewReviews, id: \.id) { review in
                    TrackerReviewCard(review: review, service: item.service, compact: true) {
                        openedReview = TrackerArticleRoute(review: review, item: item)
                    }
                    .padding(.horizontal, inset)
                }
                ForEach(previewComments, id: \.id) { thread in
                    trackerCommentCard(thread, item: item, compact: true)
                }
                let total = reviews.count + comments.count
                if reviews.count > previewReviews.count || !comments.isEmpty {
                    Button("查看全部 \(total) 条评论") {
                        showingAllSheet = true
                    }
                    .font(.subheadline.weight(.medium))
                    .padding(.horizontal, inset)
                }
            }
        }
    }

    @ViewBuilder
    private func communityPreview() -> some View {
        if loadingCommunity && !communityLoaded {
            HStack(spacing: 8) {
                ProgressView().controlSize(.small)
                Text("正在读取社区评论…").font(.subheadline).foregroundStyle(.secondary)
            }
            .padding(.horizontal, inset)
        } else if let communityError, communityComments.isEmpty {
            HStack(spacing: 8) {
                Text(communityError).font(.caption).foregroundStyle(.secondary)
                Button("重试") { communityRequest += 1 }.font(.caption.weight(.medium))
            }
            .padding(.horizontal, inset)
        } else if communityComments.isEmpty {
            Text("暂无社区评论")
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .padding(.horizontal, inset)
        } else {
            VStack(alignment: .leading, spacing: 10) {
                ForEach(communityComments.prefix(3), id: \.id) { comment in
                    communityCommentCard(comment, compact: true)
                }
                if communityComments.count > 3 {
                    Button("查看全部 \(communityComments.count) 条评论") {
                        showingAllSheet = true
                    }
                    .font(.subheadline.weight(.medium))
                    .padding(.horizontal, inset)
                }
            }
        }
    }

    @ViewBuilder
    private func trackerCommentCard(_ thread: IosTrackingCommentThread, item: IosTrackingItem, compact: Bool,
                                    horizontalPadding: CGFloat? = nil) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top, spacing: 8) {
                CommunityAuthorAvatar(name: thread.author, avatarUrl: thread.avatarUrl, size: 26)
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 6) {
                        Text(verbatim: thread.author).font(.subheadline.weight(.semibold)).lineLimit(1)
                        if let rating = thread.rating, rating.floatValue > 0 {
                            Label(String(format: "%.0f", rating.floatValue), systemImage: "star.fill")
                                .font(.caption2).foregroundStyle(.orange)
                        }
                        if let postedAt = thread.postedAt, !postedAt.isEmpty {
                            Text(verbatim: postedAt).font(.caption2).foregroundStyle(.secondary)
                        }
                    }
                    TrackerDiscussionExcerpt(thread: thread, compact: compact) {
                        openedReview = TrackerArticleRoute(thread: thread, item: item)
                    }
                    if !compact, thread.replyTargetId != nil, isLoggedInToTracker,
                       (item.service == 1 || item.service == 2) {
                        Button {
                            replyingTracking = thread
                        } label: {
                            Label("回复", systemImage: "arrowshape.turn.up.left")
                                .font(.caption.weight(.medium))
                        }
                        .buttonStyle(.plain)
                        .foregroundStyle(.secondary)
                    }
                }
                Spacer(minLength: 0)
            }
            if !compact, !thread.replies.isEmpty {
                VStack(alignment: .leading, spacing: 6) {
                    ForEach(thread.replies, id: \.id) { reply in
                        HStack(alignment: .top, spacing: 6) {
                            CommunityAuthorAvatar(name: reply.author, avatarUrl: reply.avatarUrl, size: 20)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(verbatim: reply.author).font(.caption.weight(.semibold))
                                Text(verbatim: reply.content).font(.caption).foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                .padding(.leading, 34)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(Color(.secondarySystemGroupedBackground), in: .rect(cornerRadius: 14))
        .padding(.horizontal, horizontalPadding ?? inset)
    }

    @ViewBuilder
    private func communityCommentCard(_ comment: IosCommunityComment, compact: Bool,
                                      horizontalPadding: CGFloat? = nil) -> some View {
        HStack(alignment: .top, spacing: 10) {
            CommunityAvatar(name: comment.author, size: comment.isReply ? 24 : 28)
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    Text(verbatim: comment.author).font(.subheadline.weight(.semibold)).lineLimit(1)
                    if comment.isPending {
                        Text("待发送").font(.caption).foregroundStyle(.tint)
                    } else {
                        Text(Date(timeIntervalSince1970: TimeInterval(comment.createdAt)), style: .relative)
                            .font(.caption).foregroundStyle(.secondary)
                    }
                }
                if comment.spoiler && !revealedSpoilers.contains(comment.id) {
                    Button { revealedSpoilers.insert(comment.id) } label: {
                        Label("显示剧透内容", systemImage: "eye.slash").font(.caption)
                    }
                    .buttonStyle(.bordered).controlSize(.small)
                } else {
                    Text(verbatim: comment.content)
                        .font(.subheadline)
                        .lineLimit(compact ? 3 : nil)
                        .textSelection(.enabled)
                }
                if !compact, !comment.isPending {
                    Button { replyingCommunity = comment } label: {
                        Label("回复", systemImage: "arrowshape.turn.up.left")
                            .font(.caption.weight(.medium))
                    }
                    .buttonStyle(.plain)
                    .foregroundStyle(.secondary)
                }
            }
            Spacer(minLength: 0)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .padding(.leading, comment.isReply ? 20 : 0)
        .background(Color(.secondarySystemGroupedBackground), in: .rect(cornerRadius: 14))
        .padding(.horizontal, horizontalPadding ?? inset)
        .accessibilityIdentifier("details.community.comment.\(comment.id)")
    }

    private func loadCommunityComments(community: IosCommunityDetails) async {
        loadingCommunity = true
        communityError = nil
        do {
            let result: [IosCommunityComment]
            if let content {
                result = try await community.comments(content: content)
            } else if let trackingItem {
                result = try await community.commentsForTracking(item: trackingItem)
            } else {
                result = []
            }
            guard !Task.isCancelled else { return }
            communityComments = result
            communityLoaded = true
        } catch {
            guard !Task.isCancelled else { return }
            communityError = error.localizedDescription
        }
        loadingCommunity = false
    }

    private struct CommunityReplyBox: Identifiable {
        let comment: IosCommunityComment
        var id: String { comment.id }
    }

    private struct TrackerReplyBox: Identifiable {
        let thread: IosTrackingCommentThread
        var id: String { thread.id }
    }
}

// MARK: - Full Comments Sheet

private struct WorkAllCommentsSheet: View {
    let content: IosSourceContent?
    let trackingItem: IosTrackingItem?
    let trackingSite: IosTrackingSite?
    let community: IosCommunityDetails?
    @ObservedObject var accountsModel: TrackingAccountsModel
    let hasAnyTracker: Bool
    let hasCommunity: Bool
    let isLoggedInToTracker: Bool
    let canPostToTracker: Bool
    let reviews: [IosTrackingReview]
    let trackerComments: [IosTrackingCommentThread]
    let communityComments: [IosCommunityComment]
    let loadingCommunity: Bool
    let communityLoaded: Bool
    let communityError: String?
    @Binding var selectedTab: Int
    @Binding var revealedSpoilers: Set<String>
    let onRetryCommunity: () -> Void
    let onRefreshSupplement: () -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var openedReview: TrackerArticleRoute?
    @State private var composingCommunity = false
    @State private var replyingCommunity: IosCommunityComment?
    @State private var composingTracking = false
    @State private var replyingTracking: IosTrackingCommentThread?
    @State private var loginTarget: LoginSiteBox?

    private struct LoginSiteBox: Identifiable {
        let site: IosTrackingSite
        var id: Int32 { site.id }
    }
    private struct CommunityReplyBox: Identifiable {
        let comment: IosCommunityComment
        var id: String { comment.id }
    }
    private struct TrackerReplyBox: Identifiable {
        let thread: IosTrackingCommentThread
        var id: String { thread.id }
    }

    private var activeIsTracker: Bool {
        if hasAnyTracker && hasCommunity { return selectedTab == 0 }
        return hasAnyTracker
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if hasAnyTracker && hasCommunity, let item = trackingItem {
                        Picker("", selection: $selectedTab) {
                            Text(item.siteTitle).tag(0)
                            Text("社区").tag(1)
                        }
                        .pickerStyle(.segmented)
                        .labelsHidden()
                        .padding(.horizontal, 16)
                    }

                    if activeIsTracker, let item = trackingItem {
                        if reviews.isEmpty && trackerComments.isEmpty {
                            ContentUnavailableView("暂无评论", systemImage: "bubble.left.and.bubble.right")
                                .padding(.top, 40)
                        } else {
                            if !reviews.isEmpty {
                                Text("长评 / 文章")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                    .padding(.horizontal, 16)
                                ForEach(reviews, id: \.id) { review in
                                    TrackerReviewCard(review: review, service: item.service, compact: false) {
                                        openedReview = TrackerArticleRoute(review: review, item: item)
                                    }
                                    .padding(.horizontal, 16)
                                }
                            }
                            if !trackerComments.isEmpty {
                                Text("短评 / 讨论")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                    .padding(.horizontal, 16)
                                ForEach(trackerComments, id: \.id) { thread in
                                    trackerRow(thread, item: item)
                                }
                            }
                        }
                    } else if hasCommunity {
                        if loadingCommunity && !communityLoaded {
                            ProgressView("正在读取社区评论…")
                                .frame(maxWidth: .infinity)
                                .padding(.top, 40)
                        } else if let communityError, communityComments.isEmpty {
                            VStack(spacing: 10) {
                                Text(communityError).font(.subheadline).foregroundStyle(.secondary)
                                Button("重试", action: onRetryCommunity)
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.top, 40)
                        } else if communityComments.isEmpty {
                            ContentUnavailableView("暂无社区评论", systemImage: "bubble.left.and.bubble.right")
                                .padding(.top, 40)
                        } else {
                            ForEach(communityComments, id: \.id) { comment in
                                communityRow(comment)
                            }
                        }
                    }
                }
                .padding(.vertical, 12)
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("评论")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
                ToolbarItem(placement: .primaryAction) {
                    if activeIsTracker {
                        if canPostToTracker {
                            if isLoggedInToTracker {
                                Button { composingTracking = true } label: {
                                    Label("写评论", systemImage: "square.and.pencil")
                                }
                            } else if let site = trackingSite, site.supportsAccount {
                                Button("登录") { loginTarget = LoginSiteBox(site: site) }
                            }
                        }
                    } else if community != nil {
                        Button { composingCommunity = true } label: {
                            Label("写评论", systemImage: "square.and.pencil")
                        }
                    }
                }
            }
            .navigationDestination(item: $openedReview) { route in
                TrackerArticleReader(route: route, showsClose: false)
            }
            .sheet(isPresented: $composingCommunity, onDismiss: onRetryCommunity) {
                if let community {
                    CommunityCommentComposer(community: community, content: content,
                                             trackingItem: trackingItem, replyTo: nil)
                }
            }
            .sheet(item: Binding(
                get: { replyingCommunity.map { CommunityReplyBox(comment: $0) } },
                set: { if $0 == nil { replyingCommunity = nil } }
            ), onDismiss: onRetryCommunity) { box in
                if let community {
                    CommunityCommentComposer(community: community, content: content,
                                             trackingItem: trackingItem, replyTo: box.comment)
                }
            }
            .sheet(isPresented: $composingTracking, onDismiss: onRefreshSupplement) {
                if let item = trackingItem {
                    TrackingCommunityComposerSheet(
                        service: item.service,
                        siteTitle: item.siteTitle,
                        mediaKind: item.mediaKind,
                        remoteId: Int64(item.remoteId),
                        workTitle: item.title,
                        accountsModel: accountsModel
                    )
                }
            }
            .sheet(item: Binding(
                get: { replyingTracking.map { TrackerReplyBox(thread: $0) } },
                set: { if $0 == nil { replyingTracking = nil } }
            ), onDismiss: onRefreshSupplement) { box in
                if let item = trackingItem {
                    TrackingThreadReplySheet(
                        service: item.service,
                        targetId: box.thread.replyTargetId ?? "",
                        author: box.thread.author,
                        excerpt: box.thread.content,
                        isForumThread: item.service == 1 || item.service == 2,
                        accountsModel: accountsModel
                    )
                }
            }
            .sheet(item: $loginTarget) { target in
                NavigationStack {
                    TrackingAccountView(site: target.site, model: accountsModel)
                        .toolbar {
                            ToolbarItem(placement: .cancellationAction) { Button("完成") { loginTarget = nil } }
                        }
                }
            }
        }
    }

    private func trackerRow(_ thread: IosTrackingCommentThread, item: IosTrackingItem) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top, spacing: 8) {
                CommunityAuthorAvatar(name: thread.author, avatarUrl: thread.avatarUrl, size: 28)
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 6) {
                        Text(verbatim: thread.author).font(.subheadline.weight(.semibold)).lineLimit(1)
                        if let rating = thread.rating, rating.floatValue > 0 {
                            Label(String(format: "%.0f", rating.floatValue), systemImage: "star.fill")
                                .font(.caption2).foregroundStyle(.orange)
                        }
                        if let postedAt = thread.postedAt, !postedAt.isEmpty {
                            Text(verbatim: postedAt).font(.caption2).foregroundStyle(.secondary)
                        }
                    }
                    TrackerDiscussionExcerpt(thread: thread, compact: false) {
                        openedReview = TrackerArticleRoute(thread: thread, item: item)
                    }
                    if thread.replyTargetId != nil, isLoggedInToTracker,
                       (item.service == 1 || item.service == 2) {
                        Button { replyingTracking = thread } label: {
                            Label("回复", systemImage: "arrowshape.turn.up.left").font(.caption.weight(.medium))
                        }
                        .buttonStyle(.plain)
                        .foregroundStyle(.secondary)
                    }
                }
                Spacer(minLength: 0)
            }
            if !thread.replies.isEmpty {
                VStack(alignment: .leading, spacing: 6) {
                    ForEach(thread.replies, id: \.id) { reply in
                        HStack(alignment: .top, spacing: 6) {
                            CommunityAuthorAvatar(name: reply.author, avatarUrl: reply.avatarUrl, size: 20)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(verbatim: reply.author).font(.caption.weight(.semibold))
                                Text(verbatim: reply.content).font(.caption).foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                .padding(.leading, 36)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(Color(.secondarySystemGroupedBackground), in: .rect(cornerRadius: 14))
        .padding(.horizontal, 16)
    }

    private func communityRow(_ comment: IosCommunityComment) -> some View {
        HStack(alignment: .top, spacing: 10) {
            CommunityAvatar(name: comment.author, size: comment.isReply ? 24 : 30)
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    Text(verbatim: comment.author).font(.subheadline.weight(.semibold)).lineLimit(1)
                    if comment.isPending {
                        Text("待发送").font(.caption).foregroundStyle(.tint)
                    } else {
                        Text(Date(timeIntervalSince1970: TimeInterval(comment.createdAt)), style: .relative)
                            .font(.caption).foregroundStyle(.secondary)
                    }
                }
                if comment.spoiler && !revealedSpoilers.contains(comment.id) {
                    Button { revealedSpoilers.insert(comment.id) } label: {
                        Label("显示剧透内容", systemImage: "eye.slash").font(.caption)
                    }
                    .buttonStyle(.bordered).controlSize(.small)
                } else {
                    Text(verbatim: comment.content)
                        .font(.subheadline)
                        .textSelection(.enabled)
                }
                if !comment.isPending {
                    Button { replyingCommunity = comment } label: {
                        Label("回复", systemImage: "arrowshape.turn.up.left").font(.caption.weight(.medium))
                    }
                    .buttonStyle(.plain)
                    .foregroundStyle(.secondary)
                }
            }
            Spacer(minLength: 0)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .padding(.leading, comment.isReply ? 24 : 0)
        .background(Color(.secondarySystemGroupedBackground), in: .rect(cornerRadius: 14))
        .padding(.horizontal, 16)
    }
}

// MARK: - Helpers & Composers

private struct TrackerArticleRoute: Identifiable, Hashable {
    let id: String
    let site: String
    let isDiscussion: Bool
    let containsSpoilerMarkup: Bool
    let hasSpoilerFlag: Bool
    let author: String
    let avatarUrl: String?
    let postedAt: String?
    let rating: Float?
    let title: String?
    let url: String?
    let body: String?
    let markdown: Bool
    let bangumiBlog: URL?

    init(review: IosTrackingReview, item: IosTrackingItem) {
        site = item.siteTitle
        id = "review:\(item.service):\(review.id):\(review.url)"
        isDiscussion = false
        containsSpoilerMarkup = review.bodyUsesSpoilerMarkup
        hasSpoilerFlag = review.isSpoiler
        author = review.author
        avatarUrl = review.avatarUrl
        postedAt = review.postedAt
        rating = review.rating?.floatValue
        title = review.title
        url = review.url
        body = review.body
        markdown = review.bodyIsMarkdown
        bangumiBlog = Self.blogURL(service: item.service, value: review.url)
    }

    init(thread: IosTrackingCommentThread, item: IosTrackingItem) {
        site = item.siteTitle
        id = "discussion:\(item.service):\(thread.id)"
        isDiscussion = true
        containsSpoilerMarkup = thread.bodyUsesSpoilerMarkup
        hasSpoilerFlag = false
        author = thread.author
        avatarUrl = thread.avatarUrl
        postedAt = thread.postedAt
        rating = thread.rating?.floatValue
        title = thread.title
        url = thread.url
        body = thread.body
        markdown = thread.bodyIsMarkdown
        bangumiBlog = nil
    }

    init?(bangumiPost post: IosTrackingCommunityPost) {
        guard let blog = Self.blogURL(service: post.service, value: post.url) else { return nil }
        id = "bangumi-blog:\(blog.path)"
        site = "Bangumi"
        isDiscussion = false
        containsSpoilerMarkup = false
        hasSpoilerFlag = false
        author = post.author
        avatarUrl = post.authorAvatarUrl
        postedAt = post.postedAt
        rating = post.rating?.floatValue
        title = post.title
        url = post.url
        body = nil
        markdown = false
        bangumiBlog = blog
    }

    static func blogURL(service: Int32, value: String?) -> URL? {
        // PublicTrackingSite.BANGUMI; only fetch public, canonical numeric blog pages.
        guard service == 5, let value, let parts = URLComponents(string: value),
              ["http", "https"].contains(parts.scheme?.lowercased() ?? ""),
              parts.host?.lowercased() == "bgm.tv", parts.port == nil,
              parts.user == nil, parts.password == nil, parts.query == nil, parts.fragment == nil,
              parts.percentEncodedPath.range(of: "^/blog/[1-9][0-9]{0,11}$", options: .regularExpression) != nil
        else { return nil }
        return URL(string: "https://bgm.tv" + parts.percentEncodedPath)
    }

    static func == (lhs: Self, rhs: Self) -> Bool { lhs.id == rhs.id }
    func hash(into hasher: inout Hasher) { hasher.combine(id) }
}

private struct TrackerDiscussionExcerpt: View {
    let thread: IosTrackingCommentThread
    let compact: Bool
    let onRead: () -> Void

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var opensReader: Bool {
        guard let body = thread.body else { return false }
        let inlineLimit = dynamicTypeSize.isAccessibilitySize ? 40 : 88
        return max(thread.content.count, body.count) > inlineLimit || body.contains("\n") ||
            (thread.bodyIsMarkdown && ["**", "__", "](", "`", "> ", "~!"].contains(where: { body.contains($0) }))
    }

    var body: some View {
        Text(verbatim: thread.content)
            .font(.subheadline)
            .lineLimit(compact || opensReader ? (compact ? 3 : 4) : nil)
            .textSelection(.enabled)
        if opensReader {
            Button(action: onRead) {
                Label("阅读全文", systemImage: "book")
            }
            .font(.subheadline.weight(.medium))
        } else if thread.body == nil, let link = thread.url, let url = trackerReviewWebURL(link) {
            Link(destination: url) { Label("查看原文", systemImage: "arrow.up.right.square") }
                .font(.subheadline.weight(.medium))
        }
    }
}

private func trackerReviewWebURL(_ value: String) -> URL? {
    guard let parts = URLComponents(string: value),
          let scheme = parts.scheme?.lowercased(), ["https", "http"].contains(scheme),
          let host = parts.host, !host.isEmpty, parts.user == nil, parts.password == nil else { return nil }
    return parts.url
}

private struct TrackerReviewByline: View {
    let author: String
    let avatarUrl: String?
    let postedAt: String?
    let rating: Float?
    var avatarSize: CGFloat = 24

    var body: some View {
        HStack(spacing: 8) {
            CommunityAuthorAvatar(name: author, avatarUrl: avatarUrl, size: avatarSize)
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: author).font(.subheadline.weight(.semibold))
                if let postedAt, !postedAt.isEmpty {
                    Text(verbatim: postedAt).font(.caption).foregroundStyle(.secondary)
                }
            }
            Spacer(minLength: 4)
            if let rating, rating > 0 {
                Label(String(format: "%.1f", rating), systemImage: "star.fill")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.orange)
            }
        }
    }
}

private struct TrackerReviewCard: View {
    let review: IosTrackingReview
    let service: Int32
    let compact: Bool
    let onRead: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            TrackerReviewByline(author: review.author, avatarUrl: review.avatarUrl,
                                    postedAt: review.postedAt, rating: review.rating?.floatValue)
            if review.isSpoiler {
                Label("包含剧透", systemImage: "eye.slash")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            if !review.title.isEmpty {
                Text(verbatim: review.title).font(.subheadline.weight(.semibold)).lineLimit(compact ? 1 : 2)
            }
            if !review.excerpt.isEmpty {
                Text(verbatim: review.excerpt).font(.callout).foregroundStyle(.secondary)
                    .lineLimit(compact ? 2 : 4)
            }
            if review.body != nil || TrackerArticleRoute.blogURL(service: service, value: review.url) != nil {
                Button(action: onRead) {
                    Label("阅读全文", systemImage: "book")
                }
                .font(.subheadline.weight(.medium))
            } else if let url = trackerReviewWebURL(review.url) {
                Link(destination: url) {
                    Label("查看原文", systemImage: "arrow.up.right.square")
                }
                .font(.subheadline.weight(.medium))
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(Color(.secondarySystemGroupedBackground), in: .rect(cornerRadius: 14))
    }
}

private struct TrackerArticleReader: View {
    let route: TrackerArticleRoute
    let showsClose: Bool
    @Environment(\.dismiss) private var dismiss
    @State private var revealsFlaggedBody = false
    @State private var blogBlocks: [IosBangumiBlogBlock]?
    @State private var retryBlog = 0

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                Text(verbatim: route.site)
                    .font(.subheadline.weight(.semibold)).foregroundStyle(.tint)
                if let title = route.title, !title.isEmpty, route.body?.hasPrefix(title) != true {
                    Text(verbatim: title)
                        .font(.largeTitle.weight(.bold)).accessibilityAddTraits(.isHeader)
                }
                TrackerReviewByline(author: route.author, avatarUrl: route.avatarUrl, postedAt: route.postedAt,
                                    rating: route.rating, avatarSize: 38)
                Divider()
                if let body = route.body {
                    if route.hasSpoilerFlag {
                        Button { revealsFlaggedBody.toggle() } label: {
                            if revealsFlaggedBody {
                                Label("隐藏剧透", systemImage: "eye.slash")
                            } else {
                                Label("显示剧透", systemImage: "eye")
                            }
                        }
                        .font(.subheadline.weight(.medium))
                    }
                    if !route.hasSpoilerFlag || revealsFlaggedBody {
                        TrackerArticleText(source: body, markdown: route.markdown, supportsSpoilers: route.containsSpoilerMarkup)
                            .textSelection(.enabled)
                    }
                }
                if route.body == nil, let blog = route.bangumiBlog {
                    bangumiContent
                        .task(id: retryBlog) {
                            blogBlocks = nil
                            let result = await BangumiBlogTransport.read(blog)
                            if !Task.isCancelled { blogBlocks = result }
                        }
                }
                if let link = route.url, let url = trackerReviewWebURL(link) {
                    Divider()
                    Link(destination: url) {
                        Label("查看原文", systemImage: "arrow.up.right.square")
                    }
                }
            }
            .frame(maxWidth: 640, alignment: .leading)
            .padding(.horizontal, 24)
            .padding(.vertical, 28)
            .frame(maxWidth: .infinity)
        }
        .navigationTitle(route.isDiscussion ? Text("讨论") : Text("长评"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if showsClose {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
            }
        }
        .environment(\.openURL, OpenURLAction { url in
            trackerReviewWebURL(url.absoluteString) == nil ? .discarded : .systemAction
        })
    }
    @ViewBuilder
    private var bangumiContent: some View {
        if let blogBlocks {
            if blogBlocks.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    Text("无法加载正文").foregroundStyle(.secondary)
                    Button("重试") { retryBlog += 1 }
                }
            } else {
                LazyVStack(alignment: .leading, spacing: 16) {
                    ForEach(Array(blogBlocks.enumerated()), id: \.offset) { _, block in
                        if let imageUrl = block.imageUrl, let url = URL(string: imageUrl) {
                            BangumiBlogImage(url: url, caption: block.text)
                        } else {
                            Text(verbatim: block.text)
                                .font(.body).lineSpacing(5).textSelection(.enabled)
                        }
                    }
                }
                .accessibilityIdentifier("tracking.bangumi.article.body")
            }
        } else {
            ProgressView("加载中")
        }
    }
}

private final class BangumiBlogNoRedirect: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    func urlSession(_ session: URLSession, task: URLSessionTask,
                    willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
                    completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

private enum BangumiBlogTransport {
    private static let session: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.httpShouldSetCookies = false
        config.httpCookieStorage = nil
        config.urlCredentialStorage = nil
        config.timeoutIntervalForRequest = 8
        config.timeoutIntervalForResource = 15
        return URLSession(configuration: config, delegate: BangumiBlogNoRedirect(), delegateQueue: nil)
    }()

    @MainActor
    static func read(_ url: URL) async -> [IosBangumiBlogBlock] {
        guard let data = try? await load(url, limit: 768 * 1024, mimePrefix: "text/html"),
              let html = String(data: data, encoding: .utf8), !Task.isCancelled else { return [] }
        return IosTrackingArticleMarkdown.shared.bangumiBlogBlocks(html: html)
    }

    static func load(_ url: URL, limit: Int, mimePrefix: String) async throws -> Data? {
        var request = URLRequest(url: url)
        request.setValue("Kototoro-iOS/1.0", forHTTPHeaderField: "User-Agent")
        let (bytes, response) = try await session.bytes(for: request)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
              http.mimeType?.hasPrefix(mimePrefix) == true, http.expectedContentLength <= Int64(limit)
        else { return nil }
        var data = Data()
        for try await byte in bytes {
            guard data.count < limit else { return nil }
            data.append(byte)
        }
        return data
    }
}

private struct BangumiBlogImage: View {
    let url: URL
    let caption: String
    @State private var image: UIImage?
    @State private var failed = false

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image).resizable().scaledToFit()
                    .accessibilityLabel(caption.isEmpty ? Text("图片") : Text(verbatim: caption))
            } else if failed {
                Label("图片加载失败", systemImage: "photo").foregroundStyle(.secondary)
            } else {
                ProgressView().frame(maxWidth: .infinity, minHeight: 80)
            }
        }
        .task(id: url) {
            guard image == nil, !failed else { return }
            let data = try? await BangumiBlogTransport.load(url, limit: 8 * 1024 * 1024, mimePrefix: "image/")
            guard !Task.isCancelled else { return }
            if let data, let thumbnail = Self.thumbnail(data) {
                image = thumbnail
            } else {
                failed = true
            }
        }
    }

    private static func thumbnail(_ data: Data) -> UIImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: 2048,
              ] as CFDictionary) else { return nil }
        return UIImage(cgImage: image)
    }
}

private struct TrackerArticleText: View {
    let source: String
    let markdown: Bool
    let supportsSpoilers: Bool
    @State private var showsSpoilers = false

    var body: some View {
        if markdown {
            VStack(alignment: .leading, spacing: 14) {
                let containsSpoiler = supportsSpoilers && source.contains("~!")
                if containsSpoiler {
                    Button { showsSpoilers.toggle() } label: {
                        if showsSpoilers {
                            Label("隐藏剧透", systemImage: "eye.slash")
                        } else {
                            Label("显示剧透", systemImage: "eye")
                        }
                    }
                    .font(.subheadline.weight(.medium))
                }
                let body = containsSpoiler ? spoilerText(reveal: showsSpoilers) : source
                ForEach(Array(IosTrackingArticleMarkdown.shared.blocks(text: body).enumerated()), id: \.offset) { _, block in
                    markdownBlock(block)
                }
            }
        } else {
            Text(verbatim: source).font(.body).lineSpacing(5)
        }
    }

    // Provider spoiler syntax is normalized to ~!spoiler!~. An unclosed marker stays hidden to the end.
    private func spoilerText(reveal: Bool) -> String {
        var remaining = source[...]
        var visible = ""
        while let start = remaining.range(of: "~!") {
            visible += String(remaining[..<start.lowerBound])
            remaining = remaining[start.upperBound...]
            guard let end = remaining.range(of: "!~") else {
                return visible + (reveal ? String(remaining) : "•••")
            }
            visible += reveal ? String(remaining[..<end.lowerBound]) : "•••"
            remaining = remaining[end.upperBound...]
        }
        return visible + String(remaining)
    }

    @ViewBuilder
    private func markdownBlock(_ block: IosTrackingReviewBlock) -> some View {
        switch block.kind {
        case "heading":
            styled(block.text)
                .font(block.depth == 1 ? .title2.bold() : .title3.bold())
                .accessibilityAddTraits(.isHeader)
        case "quote":
            styled(block.text)
                .foregroundStyle(.secondary)
                .padding(.leading, 12)
                .background(alignment: .leading) {
                    RoundedRectangle(cornerRadius: 1.5).fill(.tint).frame(width: 3)
                }
        case "list":
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Text(verbatim: block.marker).foregroundStyle(.secondary)
                styled(block.text)
            }
            .padding(.leading, CGFloat(min(max(block.depth, 0), 6)) * 14)
        case "rule":
            Divider()
        case "code":
            ScrollView(.horizontal) {
                Text(verbatim: block.text).font(.system(.footnote, design: .monospaced)).padding(12)
            }
            .background(Color(.secondarySystemGroupedBackground), in: .rect(cornerRadius: 10))
        case "table":
            ScrollView(.horizontal) {
                Grid(alignment: .leading, horizontalSpacing: 0, verticalSpacing: 0) {
                    tableRow(block.header, alignments: block.alignments, header: true)
                    ForEach(Array(block.rows.enumerated()), id: \.offset) { _, row in
                        Divider().gridCellUnsizedAxes(.horizontal)
                        tableRow(row.cells, alignments: block.alignments, header: false)
                    }
                }
            }
            .background(Color(.secondarySystemGroupedBackground), in: .rect(cornerRadius: 10))
        default:
            styled(block.text)
        }
    }

    private func tableRow(_ cells: [String], alignments: [String], header: Bool) -> some View {
        GridRow {
            ForEach(Array(cells.enumerated()), id: \.offset) { index, text in
                let value = index < alignments.count ? alignments[index] : "START"
                let alignment: HorizontalAlignment = value == "CENTER" ? .center : value == "END" ? .trailing : .leading
                styled(text)
                    .font(header ? .subheadline.bold() : .subheadline)
                    .padding(.horizontal, 10).padding(.vertical, 7)
                    .frame(maxWidth: 240, alignment: Alignment(horizontal: alignment, vertical: .center))
                    .gridColumnAlignment(alignment)
            }
        }
    }

    private func styled(_ value: String) -> some View {
        let options = AttributedString.MarkdownParsingOptions(
            allowsExtendedAttributes: false, interpretedSyntax: .inlineOnlyPreservingWhitespace,
            failurePolicy: .returnPartiallyParsedIfPossible
        )
        let result = (try? AttributedString(markdown: value, options: options)) ?? AttributedString(value)
        return Text(result).lineSpacing(5)
    }
}

private struct CommunityAuthorAvatar: View {
    let name: String
    let avatarUrl: String?
    let size: CGFloat

    var body: some View {
        if let avatarUrl, !avatarUrl.isEmpty, let url = URL(string: avatarUrl) {
            AsyncImage(url: url) { image in
                image.resizable().scaledToFill()
            } placeholder: {
                CommunityAvatar(name: name, size: size)
            }
            .frame(width: size, height: size)
            .clipShape(.circle)
        } else {
            CommunityAvatar(name: name, size: size)
        }
    }
}

struct TrackingCommunityComposerSheet: View {
    @Environment(\.dismiss) private var dismiss
    let service: Int32
    let siteTitle: String
    let mediaKind: String
    let remoteId: Int64?
    let workTitle: String?
    var tracking: IosTracking? = nil
    var suggestedWorks: [IosTrackingItem] = []
    @ObservedObject var accountsModel: TrackingAccountsModel

    @State private var text = ""
    @State private var score = 0
    @State private var selectedWork: IosTrackingItem?
    @State private var searchQuery = ""
    @State private var searchResults: [IosTrackingItem] = []
    @State private var searching = false
    @State private var sending = false
    @State private var error: String?

    private var effectiveRemoteId: Int64? {
        remoteId ?? selectedWork.flatMap { Int64($0.remoteId) }
    }

    private var effectiveWorkTitle: String? {
        workTitle ?? selectedWork?.title
    }

    private var requiresWork: Bool {
        service != 2
    }

    private var canSubmit: Bool {
        !sending && !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty &&
            (!requiresWork || effectiveRemoteId != nil)
    }

    var body: some View {
        NavigationStack {
            Form {
                if let fixedTitle = workTitle, !fixedTitle.isEmpty {
                    Section {
                        LabeledContent("关联作品", value: fixedTitle)
                    }
                } else {
                    Section {
                        if let picked = selectedWork {
                            HStack(spacing: 10) {
                                TrackingCoverImage(urlString: picked.coverUrl) {
                                    Rectangle().fill(.quaternary)
                                }
                                .frame(width: 34, height: 48)
                                .clipShape(.rect(cornerRadius: 6))
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(verbatim: picked.title).font(.subheadline.weight(.semibold)).lineLimit(1)
                                    Text(picked.siteTitle).font(.caption).foregroundStyle(.secondary)
                                }
                                Spacer(minLength: 0)
                                Button("重选") { selectedWork = nil }
                                    .font(.caption.weight(.medium))
                            }
                        } else {
                            HStack {
                                TextField("搜索并选择关联作品…", text: $searchQuery)
                                    .submitLabel(.search)
                                    .onSubmit { Task { await runSearch() } }
                                if searching {
                                    ProgressView()
                                } else if !searchQuery.trimmingCharacters(in: .whitespaces).isEmpty {
                                    Button("搜索") { Task { await runSearch() } }
                                }
                            }
                            let candidates = searchResults.isEmpty ? Array(suggestedWorks.prefix(8)) : searchResults
                            if !candidates.isEmpty {
                                ScrollView(.horizontal, showsIndicators: false) {
                                    HStack(spacing: 8) {
                                        ForEach(candidates, id: \.key) { item in
                                            Button {
                                                selectedWork = item
                                            } label: {
                                                HStack(spacing: 6) {
                                                    TrackingCoverImage(urlString: item.coverUrl) {
                                                        Rectangle().fill(.quaternary)
                                                    }
                                                    .frame(width: 22, height: 32)
                                                    .clipShape(.rect(cornerRadius: 4))
                                                    Text(verbatim: item.title)
                                                        .font(.caption)
                                                        .lineLimit(1)
                                                }
                                                .padding(.horizontal, 8).padding(.vertical, 5)
                                                .background(Color(.secondarySystemFill), in: .capsule)
                                            }
                                            .buttonStyle(.plain)
                                        }
                                    }
                                    .padding(.vertical, 2)
                                }
                            }
                        }
                    } header: {
                        Text(requiresWork ? "关联作品（必选）" : "关联作品（可选，不选则发为动态）")
                    }
                }
                if effectiveRemoteId != nil {
                    Section {
                        Stepper(score > 0 ? "评分：\(score) / 10" : "评分：不评分", value: $score, in: 0...10)
                    }
                }
                Section {
                    TextEditor(text: $text)
                        .frame(minHeight: 140)
                        .accessibilityIdentifier("tracking.community.editor")
                } header: {
                    Text("内容")
                } footer: {
                    if (service == 5 || service == 2), effectiveRemoteId != nil {
                        Text("将同步更新你已登录的 \(siteTitle) 账号对该作品的收藏短评（每个作品仅保留一条）。")
                    } else {
                        Text("将使用已登录的 \(siteTitle) 账号发布。")
                    }
                }
                if let error {
                    Section {
                        Text(error).foregroundStyle(.red).font(.footnote)
                    }
                }
            }
            .navigationTitle(effectiveRemoteId == nil ? "发表动态" : "发表评论 / 读后感")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(sending ? "发送中…" : "发布") {
                        Task { await publish() }
                    }
                    .disabled(!canSubmit)
                    .accessibilityIdentifier("tracking.community.submit")
                }
            }
        }
    }

    private func runSearch() async {
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty, let tracking else { return }
        searching = true
        if let page = try? await tracking.searchPage(service: service, query: q, mediaKind: mediaKind, page: 1) {
            searchResults = page.items
        }
        searching = false
    }

    private func publish() async {
        sending = true
        error = nil
        do {
            try await accountsModel.postCommunityComment(
                service: service,
                kind: mediaKind,
                remoteId: effectiveRemoteId,
                text: text,
                score: score > 0 ? Float(score) : nil
            )
            dismiss()
        } catch {
            self.error = error.localizedDescription
        }
        sending = false
    }
}

struct TrackingThreadReplySheet: View {
    @Environment(\.dismiss) private var dismiss
    let service: Int32
    let targetId: String
    let author: String
    let excerpt: String
    let isForumThread: Bool
    @ObservedObject var accountsModel: TrackingAccountsModel

    @State private var text = ""
    @State private var sending = false
    @State private var error: String?

    var body: some View {
        NavigationStack {
            Form {
                Section("回复 @\(author)") {
                    Text(verbatim: excerpt).font(.caption).foregroundStyle(.secondary).lineLimit(3)
                }
                Section("回复内容") {
                    TextEditor(text: $text).frame(minHeight: 120)
                }
                if let error {
                    Section { Text(error).foregroundStyle(.red).font(.footnote) }
                }
            }
            .navigationTitle("回复讨论")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(sending ? "发送中…" : "发送") { Task { await send() } }
                        .disabled(sending || text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
    }

    private func send() async {
        sending = true
        error = nil
        do {
            try await accountsModel.replyToCommunityThread(service: service, targetId: targetId,
                                                           isForumThread: isForumThread, text: text)
            dismiss()
        } catch {
            self.error = error.localizedDescription
        }
        sending = false
    }
}
