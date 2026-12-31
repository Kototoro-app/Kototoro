import KototoroShared
import SwiftUI

/// The Settings tab: only entries, grouped by subject, as the system Settings app (and Android's settings root) do;
/// every control lives on the page an entry opens.
struct SettingsView: View {
    var library: LibraryModel
    let extensionUpdates: Int
    @AppStorage("community_enabled") private var communityEnabled = false
    @State private var showingCommunityIdentity = false

    var body: some View {
        List {
            Section {
                NavigationLink { RepositoriesView() } label: {
                    SettingsEntry("仓库与扩展", symbol: "shippingbox.fill")
                }
                // The tab already carries the count; the row repeats it with the system badge only.
                .badge(extensionUpdates)
                .accessibilityIdentifier("settings.extensions")
            }
            Section("阅读") {
                NavigationLink { ReaderSettingsPage() } label: { SettingsEntry("阅读器", symbol: "book.fill") }
                    .accessibilityIdentifier("settings.reader")
                NavigationLink { TranslationSettingsView() } label: { SettingsEntry("翻译", symbol: "translate") }
                    .accessibilityIdentifier("settings.translation")
                if let rules = library.library?.replaceRules {
                    NavigationLink { ReplaceRulesView(rules: rules) } label: {
                        SettingsEntry("文本替换规则", symbol: "text.badge.checkmark")
                    }
                    .accessibilityIdentifier("settings.replaceRules")
                }
            }
            Section("外观") {
                NavigationLink { ContentSpaceSettingsPage() } label: {
                    SettingsEntry("内容空间", symbol: "square.stack.3d.up.fill") { ContentSpaceValue() }
                }
                .accessibilityIdentifier("settings.contentSpaces")
                NavigationLink { DetailsSettingsPage() } label: {
                    SettingsEntry("详情页", symbol: "photo.on.rectangle") { DetailsPanoramaValue() }
                }
                .accessibilityIdentifier("settings.details")
                NavigationLink { TabBarSettingsPage() } label: {
                    SettingsEntry("导航栏", symbol: "dock.rectangle") { TabBarValue() }
                }
                .accessibilityIdentifier("settings.tabBar")
            }
            Section("数据") {
                // The queue and its settings are one page: speed and retries sit under the queue there.
                NavigationLink { ReaderDownloadsView() } label: {
                    SettingsEntry("下载", symbol: "arrow.down.circle.fill") { DownloadsValue() }
                }
                .accessibilityIdentifier("settings.downloads")
                NavigationLink { ReaderStorageView() } label: {
                    SettingsEntry("存储管理", symbol: "internaldrive.fill")
                }
                .accessibilityIdentifier("settings.storage")
                NavigationLink { BackupView() } label: {
                    SettingsEntry("备份与同步", symbol: "arrow.triangle.2.circlepath") {
                        BackupValue(drive: library.googleDrive)
                    }
                }
                .accessibilityIdentifier("settings.backup")
                #if LAN_SYNC_EXPERIMENTAL_UI && !LAN_SYNC_AVAILABLE && canImport(KototoroLanPakeNative)
                NavigationLink { IosLanPairingSettings() } label: {
                    SettingsEntry("局域网配对（实验）", symbol: "dot.radiowaves.left.and.right")
                }
                .accessibilityIdentifier("settings.lanPairing")
                #endif
                #if LAN_SYNC_EXPERIMENTAL_UI && !LAN_SYNC_AVAILABLE
                NavigationLink { IosLanSyncSettings(model: library) } label: {
                    SettingsEntry("已配对设备（实验）", symbol: "arrow.left.arrow.right")
                }
                .accessibilityIdentifier("settings.lanSync")
                #endif
                NavigationLink { TrackingSitesView() } label: { SettingsEntry("追踪网站", symbol: "link") }
                    .accessibilityIdentifier("settings.tracking")
                TrackerTitleLanguagePicker()
                NavigationLink { TrackerProgressSettingsPage() } label: {
                    SettingsEntry("双向同步进度（实验）", symbol: "arrow.left.arrow.right")
                }
                .accessibilityIdentifier("settings.tracking.progressSync")
                NavigationLink { TrackingSuggestionSettingsView() } label: {
                    SettingsEntry("自动推荐追踪关联", symbol: "sparkles")
                }
                .accessibilityIdentifier("settings.tracking.suggestions")
                if let scores = SourcesModel.shared.scores {
                    NavigationLink { SourceScoreSettings(scores: scores) } label: {
                        SettingsEntry("来源质量评分", symbol: "chart.bar.fill")
                    }
                    .accessibilityIdentifier("settings.sourceScores")
                }
                if communityEnabled, library.library != nil {
                    Button { showingCommunityIdentity = true } label: {
                        SettingsEntry("社区身份", symbol: "person.fill")
                    }
                    .foregroundStyle(.primary)
                    .accessibilityIdentifier("settings.communityIdentity")
                }
            }
            Section {
                NavigationLink { PrivacySettingsPage() } label: {
                    SettingsEntry("隐私与安全", symbol: "hand.raised.fill") { PrivacyStatusValue() }
                }
                .accessibilityIdentifier("settings.privacy")
                NavigationLink { GeneralSettingsPage(library: library) } label: {
                    SettingsEntry("通用", symbol: "gearshape.fill")
                }
                .accessibilityIdentifier("settings.general")
                NavigationLink { AboutSettingsPage(library: library) } label: {
                    SettingsEntry("关于", symbol: "info.circle.fill") {
                        Text(AppBuildInfo.current.version.description)
                    }
                }
                .accessibilityIdentifier("settings.about")
            }
        }
        .headerProminence(.increased)
        .navigationTitle("设置")
        .navigationBarTitleDisplayMode(.large)
        .incognitoNavigationSubtitle()
        .sheet(isPresented: $showingCommunityIdentity) {
            if let community = library.library?.community {
                CommunityIdentitySettings(community: community)
            }
        }
    }
}

/// A settings root row: a symbol in the accent colour, the title, and an optional state on the trailing side. The
/// symbols share one colour because a colour of its own on each row said nothing about it. The state only reads what
/// is already in memory; the root never computes.
private struct SettingsEntry<Value: View>: View {
    let title: LocalizedStringKey
    let symbol: String
    @ViewBuilder let value: () -> Value

    init(_ title: LocalizedStringKey, symbol: String, @ViewBuilder value: @escaping () -> Value) {
        self.title = title
        self.symbol = symbol
        self.value = value
    }

    var body: some View {
        LabeledContent {
            value()
        } label: {
            Label {
                Text(title)
            } icon: {
                Image(systemName: symbol).foregroundStyle(.tint).accessibilityHidden(true)
            }
        }
    }
}

private extension SettingsEntry where Value == EmptyView {
    init(_ title: LocalizedStringKey, symbol: String) {
        self.init(title, symbol: symbol) { EmptyView() }
    }
}

/// The content space in effect; nothing while spaces are off.
private struct ContentSpaceValue: View {
    @AppStorage(ContentSpace.key) private var space = ""
    @AppStorage(ContentSpace.enabledKey) private var enabled = true
    var body: some View {
        if enabled { Text(ContentSpace.title(space)) }
    }
}

/// Summary of the details page panorama setting.
private struct DetailsPanoramaValue: View {
    @AppStorage(PanoramaKeys.enabled) private var enabled = true
    @AppStorage(PanoramaKeys.preset) private var preset = PanoramaPreset.balanced
    var body: some View {
        Text(enabled ? preset.title : String(localized: "已关闭"))
    }
}

/// Active privacy protections (global incognito and app lock) surfaced on the Settings root.
private struct PrivacyStatusValue: View {
    @AppStorage(ReadingIncognito.globalKey) private var incognito = false
    @AppStorage(AppLock.key) private var appLock = false
    var body: some View {
        let parts = [
            incognito ? String(localized: "无痕中") : nil,
            appLock ? String(localized: "已锁定") : nil,
        ].compactMap { $0 }
        if !parts.isEmpty {
            Text(parts.joined(separator: " · "))
        }
    }
}

/// Downloads waiting or running. Its own view, so the queue's per-page progress redraws only this text.
private struct DownloadsValue: View {
    @EnvironmentObject private var queue: ReaderDownloadQueue
    var body: some View {
        let active = queue.entries.count { $0.state == .queued || $0.state == .running }
        if active > 0 { Text("\(active) 个进行中") }
    }
}

/// When the library last left the device: the later of the Google Drive sync and the WebDAV upload.
private struct BackupValue: View {
    @ObservedObject var drive: GoogleDriveSyncModel
    @AppStorage(WebDavConfig.lastUploadKey) private var webDavUpload = 0.0
    var body: some View {
        let webDav = webDavUpload > 0 ? Date(timeIntervalSince1970: webDavUpload) : nil
        if let last = [drive.lastSync, webDav].compactMap({ $0 }).max() {
            Text(last, format: .relative(presentation: .named))
        }
    }
}

/// How the readers load pages.
struct ReaderSettingsPage: View {
    var body: some View {
        Form { ReaderLoadingSettingsSection() }
            .navigationTitle("阅读器")
    }
}

struct ContentSpaceSettingsPage: View {
    var body: some View {
        Form { ContentSpaceSettingsSection() }
            .navigationTitle("内容空间")
    }
}

/// The details page's panorama cover.
struct DetailsSettingsPage: View {
    var body: some View {
        Form { PanoramaSettingsSection() }
            .navigationTitle("详情页")
    }
}

/// The keys of the main tab bar's behaviour.
enum TabBarSettings {
    /// Whether scrolling down folds the tab bar into a compact control; on by default.
    static let minimizeKey = "tabBar.minimizeOnScroll"
}

/// Summary of the tab bar setting.
private struct TabBarValue: View {
    @AppStorage(TabBarSettings.minimizeKey) private var minimizes = true
    var body: some View {
        Text(minimizes ? String(localized: "滚动时收起") : String(localized: "始终显示"))
    }
}

/// How the main tab bar behaves while a page scrolls.
struct TabBarSettingsPage: View {
    @AppStorage(TabBarSettings.minimizeKey) private var minimizes = true
    var body: some View {
        Form {
            Section {
                Toggle("向下滚动时收起", isOn: $minimizes)
                    .accessibilityIdentifier("settings.tabBar.minimize")
            } footer: {
                Text("向下滚动时导航栏收成一个紧凑的控件，继续阅读按钮移到它旁边；向上滚动时恢复。")
            }
        }
        .navigationTitle("导航栏")
    }
}

/// The app lock, incognito reading and what the lists leave out.
struct PrivacySettingsPage: View {
    @AppStorage(SpotlightLibraryIndex.enabledKey) private var spotlight = true

    var body: some View {
        Form {
            Section {
                AppLockToggle()
            } footer: {
                Text("打开应用或从后台返回时需要面容 ID、触控 ID 或设备密码。")
            }
            Section {
                ReadingIncognitoSettingsRows()
            } header: {
                Text("无痕阅读")
            } footer: {
                Text("无痕阅读时不记录历史、进度、统计与追踪；书签和下载不受影响。")
            }
            Section {
                Toggle("在系统搜索（Spotlight）中显示收藏", isOn: $spotlight)
                    .accessibilityIdentifier("settings.spotlightIndex")
                    .onChange(of: spotlight) { _, enabled in
                        if enabled { SpotlightLibraryIndex.sync(favourites: LibraryModel.shared.favourites) }
                        else { SpotlightLibraryIndex.clear() }
                    }
            } footer: {
                Text("仅索引非成人收藏，关闭后立即清除索引")
            }
            Section("内容过滤") {
                NavigationLink { TagBlacklistView() } label: { Text("标签黑名单") }
                    .badge(TagFilterStore.shared.selected.count)
                    .accessibilityIdentifier("settings.tagBlacklist")
                NavigationLink { AdultContentFilterView() } label: { Text("成人内容过滤") }
                    .accessibilityIdentifier("settings.adultFilter")
            }
        }
        .navigationTitle("隐私与安全")
    }
}

/// Background update checks and the GitHub mirror.
struct GeneralSettingsPage: View {
    var library: LibraryModel
    var body: some View {
        Form {
            Section {
                BackgroundUpdateSettingsRows(library: library)
            } header: {
                Text("作品更新")
            } footer: {
                Text("在后台检查收藏作品的新章节并发送通知。检查时机由系统决定，不保证准时。")
            }
            Section {
                NavigationLink { GitHubMirrorView() } label: { Text("GitHub 镜像") }
                    .accessibilityIdentifier("settings.githubMirror")
            } header: {
                Text("网络")
            } footer: {
                Text("下载扩展时使用的 GitHub 加速地址。")
            }
        }
        .navigationTitle("通用")
    }
}

/// The app's version and what helps diagnose it.
struct AboutSettingsPage: View {
    var library: LibraryModel
    @AppStorage(ReaderHitchMetrics.ratioKey) private var hitchRatio = -1.0

    var body: some View {
        Form {
            Section {
                LabeledContent("应用", value: "Kototoro")
                LabeledContent("版本", value: AppBuildInfo.current.description)
                    .accessibilityIdentifier("settings.appVersion")
                LabeledContent("构建渠道", value: AppBuildInfo.current.channel.title)
                NavigationLink { AppUpdateView() } label: {
                    Label("检查更新", systemImage: "arrow.clockwise")
                }
                .accessibilityIdentifier("settings.appUpdates")
            }
            Section {
                if let version = library.schemaVersion {
                    LabeledContent("数据库版本", value: "\(version)")
                        .accessibilityIdentifier("database.ready")
                } else {
                    Text("正在打开数据库…")
                }
                LabeledContent("扩展运行时", value: NativeSourceTransport.isAvailable
                    ? (SourcesModel.shared.previewLabel ?? String(localized: "已启用"))
                    : String(localized: "未包含"))
                    .accessibilityIdentifier("settings.extensionRuntime")
                LabeledContent("滚动卡顿") {
                    if hitchRatio >= 0 {
                        Text(verbatim: hitchRatio.formatted(.number.precision(.fractionLength(1))) + " ms/s")
                    } else {
                        Text("暂无数据")
                    }
                }
                .accessibilityIdentifier("settings.scrollHitches")
            } header: {
                Text("诊断")
            } footer: {
                Text("滚动卡顿为系统统计的本机前一天每秒滚动中卡顿的毫秒数，5 以下为流畅。")
            }
        }
        .navigationTitle("关于")
    }
}

private struct TrackerProgressSettingsPage: View {
    @AppStorage(IosTrackerProgressSettings.shared.enabledKey) private var enabled = false

    var body: some View {
        Form {
            Section {
                Toggle("双向同步进度", isOn: $enabled)
                    .accessibilityIdentifier("tracking.progressSync.enabled")
            } footer: {
                Text("开启后，可在已绑定作品的追踪进度页面手动同步。不会开启后台同步，也不影响已有的自动上报。")
            }
        }
        .navigationTitle("双向同步进度（实验）")
        .navigationBarTitleDisplayMode(.inline)
    }
}

private struct TrackerTitleLanguagePicker: View {
    @AppStorage("tracker_title_language") private var selection = "default"
    var body: some View {
        Picker(selection: $selection) {
            Text("站点默认").tag("default")
            Text("跟随应用语言").tag("system")
            Text("英文").tag("en")
            Text("原文").tag("native")
            Text("罗马字").tag("romaji")
            Text("中文").tag("zh")
        } label: {
            // Not `textformat`: in Chinese the system draws that one as the two characters 格式.
            Label("追踪网站标题语言", systemImage: "globe")
        }
        .accessibilityHint(Text("没有对应译名时显示站点默认标题。"))
        .accessibilityIdentifier("settings.trackerTitleLanguage")
    }
}

private struct SourceScoreSettings: View {
    let scores: IosSourceScores
    @Environment(\.scenePhase) private var scenePhase
    @State private var download = false
    @State private var adult = false
    @State private var upload = false
    @State private var region = ""
    @State private var busy = false
    @State private var confirmUpload = false
    @State private var confirmDisable = false
    @State private var confirmClear = false
    @State private var preview = ""
    @State private var showPreview = false
    @State private var failed = false
    @State private var failureMessage = ""
    @State private var checked: Date?
    @State private var sent: Date?
    @State private var withdrawing = false
    @State private var syncFailed = false
    @State private var todayPeriod = ""
    @State private var todayLocal: Int64 = 0
    @State private var todayShareable: Int64 = 0
    @State private var statisticsError = false
    @State private var pendingState = "DISABLED"
    @State private var pendingRequests: Int64 = 0
    @State private var pendingDays = 0
    @State private var pendingSettledDays = 0
    @State private var firstUpload: Date?
    @State private var firstUploadPassed = false
    @State private var lastSuccess: Date?
    @State private var lastSuccessRequestsKnown = false
    @State private var lastSuccessRequests: Int64 = 0

    private func reload() {
        download = scores.download
        adult = scores.adult
        upload = scores.upload
        region = scores.region
        withdrawing = scores.remaining > 0
        checked = scores.checkedAt > 0 ? Date(timeIntervalSince1970: Double(scores.checkedAt) / 1000) : nil
        sent = scores.lastUpload > 0 ? Date(timeIntervalSince1970: Double(scores.lastUpload) / 1000) : nil
        syncFailed = scores.fetchFailed || scores.uploadFailed
        todayPeriod = formatLocalRange(scores.todayStartAt, scores.todayEndAt)
        todayLocal = Int64(scores.todayRequests)
        todayShareable = Int64(scores.todayShareableRequests)
        statisticsError = scores.statisticsError
        pendingState = scores.pendingState
        pendingRequests = Int64(scores.pendingRequests)
        pendingDays = Int(scores.pendingDays)
        pendingSettledDays = Int(scores.pendingSettledDays)
        let firstAt = scores.firstUploadAt
        firstUpload = firstAt > 0 ? Date(timeIntervalSince1970: Double(firstAt) / 1000) : nil
        firstUploadPassed = scores.firstUploadPassed
        let statsLastAt = scores.statisticsLastUploadAt
        lastSuccess = statsLastAt > 0 ? Date(timeIntervalSince1970: Double(statsLastAt) / 1000) : sent
        lastSuccessRequestsKnown = scores.lastUploadRequestsKnown
        lastSuccessRequests = Int64(scores.lastUploadRequests)
    }

    private func formatLocalRange(_ startAt: Int64, _ endAt: Int64) -> String {
        let start = Date(timeIntervalSince1970: Double(startAt) / 1000)
        let end = Date(timeIntervalSince1970: Double(endAt) / 1000)
        return "\(start.formatted(date: .abbreviated, time: .shortened)) – \(end.formatted(date: .abbreviated, time: .shortened))"
    }

    private func refreshFromHost() {
        Task {
            try? await scores.refreshStatistics()
            reload()
        }
    }

    private var todaySummary: String {
        if statisticsError { return String(localized: "暂时无法读取本机统计。") }
        return String(
            format: String(localized: "本地时间 %@ · 本机 %lld 次来源请求 · 预计可分享 %lld 次"),
            locale: Locale.current,
            todayPeriod as NSString,
            todayLocal,
            todayShareable
        )
    }

    private var pendingSummary: String {
        switch pendingState {
        case "DISABLED":
            return String(localized: "上传未开启，当前没有待上传内容。")
        case "UNSETTLED":
            return String(localized: "首个统计周期还未结束，结束后才能上传。")
        case "EMPTY":
            return String(localized: "已结算的统计中暂无待上传内容。")
        case "PENDING":
            return String(
                format: String(localized: "预计可分享 %lld 次来源请求，来自 %lld 天的统计（已检查 %lld 天）。"),
                locale: Locale.current,
                pendingRequests,
                Int64(pendingDays),
                Int64(pendingSettledDays)
            )
        default:
            return String(localized: "无法读取待上传统计。")
        }
    }

    private func perform(_ action: @escaping () async throws -> KotlinBoolean) {
        busy = true
        Task {
            defer { busy = false }
            do {
                if !(try await action()).boolValue {
                    failureMessage = String(localized: "操作失败，请稍后重试")
                    failed = true
                }
            } catch {
                failureMessage = String(localized: "操作失败，请稍后重试")
                failed = true
            }
            reload()
        }
    }

    private func configure(use: Bool? = nil, includeAdult: Bool? = nil, area: String? = nil) {
        perform {
            try await scores.configure(download: use ?? download, adult: includeAdult ?? adult, region: area ?? region)
        }
    }

    private func changeUpload(_ enabled: Bool, withdraw: Bool = false) {
        perform { try await scores.changeUpload(enabled: enabled, withdraw: withdraw) }
    }

    private func regionName(_ id: String) -> String {
        if id == "GLOBAL" { return String(localized: "全球") }
        if id == "OTHER" { return String(localized: "其他") }
        let codes = ["SOUTH_ASIA": "034", "AFRICA": "002", "EU": "150",
                     "NA": "003", "LATAM": "419"]
        if id == "MENA" { return String(localized: "中东和北非") }
        if id == "APAC" { return String(localized: "亚太地区") }
        return Locale.current.localizedString(forRegionCode: codes[id] ?? id) ?? id
    }

    var body: some View {
        Form {
            Section {
                Toggle("使用公开来源评分", isOn: Binding(get: { download }, set: { configure(use: $0) }))
                    .accessibilityIdentifier("scores.download")
                Toggle("包含成人来源", isOn: Binding(get: { adult }, set: { configure(includeAdult: $0) }))
                Picker("地区", selection: Binding(get: { region }, set: { configure(area: $0) })) {
                    ForEach(scores.regions, id: \.self) { id in Text(regionName(id)).tag(id) }
                }
                if download, let checked { LabeledContent("上次检查", value: checked.formatted()) }
            } footer: {
                Text("关闭后移除公开评分，仅使用本机统计排序。")
            }
            Section {
                Toggle("自愿上传来源统计", isOn: Binding(get: { upload }, set: {
                    if $0 { confirmUpload = true } else { confirmDisable = true }
                })).disabled(withdrawing)
                    .accessibilityIdentifier("scores.upload")
                if withdrawing { Text("正在撤回最近的上传") }
                Button("查看待上传数据") {
                    busy = true
                    Task {
                        defer { busy = false }
                        if !upload {
                            preview = String(localized: "上传未开启，当前没有待上传内容。")
                            showPreview = true
                            return
                        }
                        guard let body = try? await scores.preview() else {
                            failureMessage = String(localized: "暂时无法准备待上传内容，请检查网络后重试。")
                            failed = true
                            return
                        }
                        if !body.isEmpty {
                            preview = body
                            showPreview = true
                            return
                        }
                        try? await scores.refreshStatistics()
                        reload()
                        let state = scores.pendingState
                        switch state {
                        case "DISABLED":
                            preview = String(localized: "上传未开启，当前没有待上传内容。")
                            showPreview = true
                        case "UNSETTLED":
                            let firstAt = scores.firstUploadAt
                            if firstAt > 0 {
                                let time = Date(timeIntervalSince1970: Double(firstAt) / 1000)
                                    .formatted(date: .abbreviated, time: .shortened)
                                preview = scores.firstUploadPassed
                                    ? String(
                                        format: String(localized: "首个统计周期还未结束，结束后才能上传。最早可于本地时间 %@ 上传，该时间已过；实际时间取决于后台调度。"),
                                        locale: Locale.current,
                                        time as NSString
                                    )
                                    : String(
                                        format: String(localized: "首个统计周期还未结束，结束后才能上传。最早可于本地时间 %@ 上传，实际时间取决于后台调度。"),
                                        locale: Locale.current,
                                        time as NSString
                                    )
                            } else {
                                preview = String(localized: "首个统计周期还未结束，结束后才能上传。")
                            }
                            showPreview = true
                        case "ERROR":
                            failureMessage = String(localized: "无法读取待上传统计。")
                            failed = true
                        default:
                            preview = String(localized: "已结算的统计中暂无待上传内容。")
                            showPreview = true
                        }
                    }
                }
                if syncFailed { Text("同步失败，将自动重试").foregroundStyle(.secondary) }
            }
            Section("上传统计") {
                VStack(alignment: .leading, spacing: 4) {
                    Text("今日统计周期")
                    Text(todaySummary)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("scores.today")
                VStack(alignment: .leading, spacing: 4) {
                    Text("待上传（本地估计）")
                    Text(pendingSummary)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("scores.pending")
                if upload, let first = firstUpload {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("最早可上传时间")
                        Text(
                            firstUploadPassed
                                ? String(
                                    format: String(localized: "最早可于本地时间 %@ 上传，该时间已过；实际时间取决于后台调度。"),
                                    locale: Locale.current,
                                    first.formatted(date: .abbreviated, time: .shortened) as NSString
                                )
                                : String(
                                    format: String(localized: "最早可于本地时间 %@ 上传。实际时间取决于后台调度。"),
                                    locale: Locale.current,
                                    first.formatted(date: .abbreviated, time: .shortened) as NSString
                                )
                        )
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    }
                    .accessibilityElement(children: .combine)
                    .accessibilityIdentifier("scores.firstUpload")
                }
                if let last = lastSuccess {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("最近一次成功上传")
                        Text(
                            lastSuccessRequestsKnown
                                ? String(
                                    format: String(localized: "本地时间 %@ · 已分享 %lld 次来源请求的统计"),
                                    locale: Locale.current,
                                    last.formatted(date: .abbreviated, time: .shortened) as NSString,
                                    lastSuccessRequests
                                )
                                : String(
                                    format: String(localized: "本地时间 %@ · 未记录请求数"),
                                    locale: Locale.current,
                                    last.formatted(date: .abbreviated, time: .shortened) as NSString
                                )
                        )
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    }
                    .accessibilityElement(children: .combine)
                    .accessibilityIdentifier("scores.lastSuccess")
                }
            }
            Button("清除本机来源统计", role: .destructive) { confirmClear = true }
        }
        .disabled(busy)
        .navigationTitle("来源质量评分")
        .task(id: SourcesModel.shared.scoreRevision) { reload() }
        .task(id: SourcesModel.shared.scoreStatisticsRevision) { reload() }
        .onAppear { refreshFromHost() }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { refreshFromHost() }
        }
        .alert("上传匿名来源统计？", isPresented: $confirmUpload) {
            Button("同意并开启") { changeUpload(true) }
            Button("取消", role: .cancel) {}
        } message: {
            Text("从下一个 UTC 日起上传公开来源标识、类型、地区、成人标记、操作成功与失败次数及延迟。每日使用不同的匿名标识，不含书名、搜索词和阅读记录。原始统计最多保留 7 天。")
        }
        .confirmationDialog("关闭上传", isPresented: $confirmDisable, titleVisibility: .visible) {
            Button("关闭并撤回最近 7 天") { changeUpload(false, withdraw: true) }
            Button("仅关闭并删除本机上传密钥", role: .destructive) { changeUpload(false) }
            Button("取消", role: .cancel) {}
        }
        .confirmationDialog("清除本机来源统计？", isPresented: $confirmClear, titleVisibility: .visible) {
            Button("清除", role: .destructive) { perform { try await scores.clearStatistics() } }
            Button("取消", role: .cancel) {}
        }
        .alert(failureMessage, isPresented: $failed) { Button("好") {} }
        .sheet(isPresented: $showPreview) {
            NavigationStack {
                ScrollView { Text(verbatim: preview).textSelection(.enabled).padding() }
                    .navigationTitle("查看待上传数据")
                    .toolbar { Button("完成") { showPreview = false } }
            }
        }
    }
}
