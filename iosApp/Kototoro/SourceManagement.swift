import KototoroShared
import os
import SwiftUI

/// The user's languages for default source selection: multilingual extensions start with only these enabled.
enum SourceLanguage {
    static let preferred: Set<String> = Set(Locale.preferredLanguages.prefix(3).compactMap { code(of: $0) })

    /// Language-agnostic ("all"/"multi"/empty) and the user's own languages.
    static func isUserLanguage(_ locale: String) -> Bool {
        let value = locale.lowercased()
        if value.isEmpty || value == "all" || value == "multi" || value == "other" { return true }
        return code(of: value).map(preferred.contains) ?? false
    }

    /// A catalog has thousands of sources but only a few dozen locales, and lists ask again on every filter pass:
    /// each answer builds a `Locale` and queries ICU once, then is reused. The app restarts on a language change.
    private static let codes = OSAllocatedUnfairLock(initialState: [String: String?]())
    private static let titles = OSAllocatedUnfairLock(initialState: [String: String]())

    static func code(of identifier: String) -> String? {
        if let cached = codes.withLock({ $0[identifier] }) { return cached }
        let normalized = identifier.replacingOccurrences(of: "_", with: "-")
        let code = Locale(identifier: normalized).language.languageCode?.identifier.lowercased()
            ?? normalized.split(separator: "-").first.map { String($0).lowercased() }
        codes.withLock { $0[identifier] = .some(code) }
        return code
    }

    static func title(_ locale: String) -> String {
        if let cached = titles.withLock({ $0[locale] }) { return cached }
        let value = locale.lowercased()
        let title = value.isEmpty || value == "all" || value == "multi" ? String(localized: "多语言")
            : Locale.current.localizedString(forIdentifier: locale.replacingOccurrences(of: "_", with: "-")) ?? locale
        titles.withLock { $0[locale] = title }
        return title
    }
}

/// Browse source kinds (content) and ecosystems (where a source comes from), for filtering the source list.
enum SourceFilterOption {
    static let kinds: [(id: String, title: String, icon: String)] = [
        ("MANGA", String(localized: "漫画"), "book.closed"), ("NOVEL", String(localized: "小说"), "text.book.closed"), ("VIDEO", String(localized: "视频"), "play.rectangle"),
    ]

    static func ecosystemKey(_ source: IosSource) -> String { source.kind == "video" ? "TVBOX" : source.ecosystem }

    /// Stored as comma-separated keys of what is hidden, so new kinds and ecosystems show by default.
    static func decode(_ stored: String) -> Set<String> { Set(stored.split(separator: ",").map(String.init)) }
    static func encode(_ hidden: Set<String>) -> String { hidden.sorted().joined(separator: ",") }
}

/// Per-page content-type switch (全部 · 漫画 · 小说 · 视频), used while content spaces are turned off. Pages show it
/// only while they hold more than one kind, and a stored kind that is no longer present filters nothing.
struct ContentKindPicker: View {
    @Binding var selection: String
    let available: Set<String>

    var body: some View {
        Picker("内容类型", selection: $selection) {
            Text("全部").tag("")
            ForEach(SourceFilterOption.kinds.filter { available.contains($0.id) }, id: \.id) { kind in
                Text(kind.title).tag(kind.id)
            }
        }
        .pickerStyle(.segmented)
        .accessibilityIdentifier("contentKind")
    }

    static func isShown(_ available: Set<String>) -> Bool { available.count > 1 }

    /// The kind to filter by, or nil for every kind.
    static func effective(_ selection: String, available: Set<String>) -> String? {
        isShown(available) && available.contains(selection) ? selection : nil
    }
}

/// Android's media spaces, built in: one app-wide choice of what the browse, library and history pages show.
enum ContentSpace {
    static let key = "space.kind"
    /// Spaces can be turned off; pages then switch content types on their own ([ContentKindPicker]).
    static let enabledKey = "space.enabled"

    /// What a page filters by: the app-wide space while spaces are on, otherwise the page's own switch.
    @MainActor
    static func filter(enabled: Bool, space: String, page: String, available: Set<String>) -> String? {
        enabled ? kind(space) : ContentKindPicker.effective(page, available: available)
    }

    @MainActor
    static func title(_ kind: String) -> String {
        if isCustom(kind) { return CustomSpaceStore.shared.space(kind)?.title ?? String(localized: "全部") }
        return SourceFilterOption.kinds.first { $0.id == kind }?.title ?? String(localized: "全部")
    }

    @MainActor
    static func icon(_ kind: String) -> String {
        if isCustom(kind) { return "square.grid.2x2" }
        return SourceFilterOption.kinds.first { $0.id == kind }?.icon ?? "square.stack"
    }

    /// Whether a work of [mediaKind] belongs to Space [kind] (built-in kind or custom Space id).
    @MainActor
    static func matches(_ kind: String, _ mediaKind: String) -> Bool {
        guard let wanted = self.kind(kind) else { return true }
        return wanted == mediaKind
    }

    /// The latest history entry the app-wide space admits; every kind while spaces are off.
    @MainActor
    static func latest(in history: [IosLibraryEntry], enabled: Bool, space: String) -> IosLibraryEntry? {
        history.first { !enabled || matches(space, $0.content.mediaKind) }
    }

}

/// The same selector is available in the toolbar and the tab bar accessory.
struct SpaceMenu: View {
    var accessibilityID = "space.menu"
    var compact = false
    /// Replaces the "全部" title of the all-content space (the library reads "全部媒体"); other pages keep "全部".
    var allTitle: String? = nil
    @AppStorage(ContentSpace.key) private var kind = ""
    @Environment(\.openSpaceSwitcher) private var open

    private var title: String { kind.isEmpty ? allTitle ?? ContentSpace.title(kind) : ContentSpace.title(kind) }

    var body: some View {
        Button(action: open) {
            HStack(spacing: compact ? 3 : 5) {
                if compact {
                    Image(systemName: ContentSpace.icon(kind))
                } else {
                    Text(title)
                }
                if !compact {
                    Image(systemName: "chevron.down")
                        .font(.caption.weight(.semibold))
                }
            }
            .font(.subheadline.weight(.semibold))
            .frame(minWidth: compact ? 44 : nil, minHeight: 44)
            .contentShape(Rectangle())
        }
        .accessibilityLabel("当前：\(title)，切换内容空间")
        .accessibilityIdentifier(accessibilityID)
    }
}

/// The tab container owns presentation: the accessory can disappear when a resumed reader opens.
private struct SpaceSwitcherPresentation: ViewModifier {
    let resume: (CategoryContent) -> Void
    @AppStorage(ContentSpace.key) private var kind = ""
    @Environment(LibraryModel.self) private var library
    @Environment(SourcesModel.self) private var sources
    @State private var presented = false
    @State private var pendingResume: CategoryContent?

    func body(content: Content) -> some View {
        content
            .environment(\.openSpaceSwitcher) { presented = true }
            .sheet(isPresented: $presented, onDismiss: {
                if let pendingResume {
                    self.pendingResume = nil
                    resume(pendingResume)
                }
            }) {
                ContentSpacePanel(selection: $kind) { entry in
                    pendingResume = CategoryContent(content: entry.content)
                    presented = false
                }
                .environment(library)
                .environment(sources)
                .presentationDetents([.height(540), .large])
                .presentationDragIndicator(.visible)
            }
    }
}

private struct OpenSpaceSwitcherKey: EnvironmentKey {
    static let defaultValue: () -> Void = {}
}

extension EnvironmentValues {
    var openSpaceSwitcher: () -> Void {
        get { self[OpenSpaceSwitcherKey.self] }
        set { self[OpenSpaceSwitcherKey.self] = newValue }
    }
}

extension View {
    func spaceSwitcherPresentation(resume: @escaping (CategoryContent) -> Void) -> some View {
        modifier(SpaceSwitcherPresentation(resume: resume))
    }
}

private struct ContentSpacePanel: View {
    @Binding var selection: String
    @ObservedObject private var customSpaces = CustomSpaceStore.shared
    let resume: (IosLibraryEntry) -> Void
    @Environment(LibraryModel.self) private var library
    @Environment(SourcesModel.self) private var sources
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorSchemeContrast) private var contrast
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 10) {
                    card("")
                    ForEach(SourceFilterOption.kinds, id: \.id) { kind in card(kind.id) }
                    ForEach(customSpaces.enabledSpaces, id: \.id) { space in card(space.id) }
                    NavigationLink { CustomSpacesView() } label: {
                        Label("管理自定义空间", systemImage: "slider.horizontal.3").frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.bordered)
                    .accessibilityIdentifier("space.manage")
                }
                .padding(16)
            }
            .background(Color(uiColor: .systemGroupedBackground))
            .navigationTitle("内容空间")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭", systemImage: "xmark") { dismiss() }
                        .accessibilityIdentifier("space.close")
                }
            }
        }
        .accessibilityIdentifier("space.panel")
        .sensoryFeedback(.selection, trigger: selection)
    }

    private func card(_ kind: String) -> some View {
        let selected = selection == kind
        let latest = library.history.first { ContentSpace.matches(kind, $0.content.mediaKind) }
        let artwork = library.spaceArtwork[kind] ?? latest?.content
        let id = kind.isEmpty ? "ALL" : ContentSpace.isCustom(kind) ? "CUSTOM.\(ContentSpace.title(kind))" : kind
        return VStack(alignment: .leading, spacing: 0) {
            Button {
                selection = kind
                dismiss()
            } label: {
                HStack(spacing: 10) {
                    Image(systemName: ContentSpace.icon(kind))
                        .font(.title3)
                        .frame(width: 28)
                    Text(kind.isEmpty ? String(localized: "全部内容") : ContentSpace.title(kind))
                        .font(.headline)
                    Spacer(minLength: 8)
                    if selected {
                        Image(systemName: "checkmark.circle.fill")
                            .accessibilityLabel("当前空间")
                    }
                }
                .padding(16)
                .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("space.select.\(id)")
            .accessibilityAddTraits(selected ? .isSelected : [])

            if !kind.isEmpty, let latest {
                HStack(alignment: .bottom, spacing: 12) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(latest.content.title).font(.subheadline.weight(.medium)).lineLimit(1)
                        Text(ContinueReadingDetail.text(latest)).font(.caption).lineLimit(1)
                    }
                    Spacer(minLength: 0)
                    Button {
                        selection = kind
                        resume(latest)
                    } label: {
                        Label(kind == "VIDEO" ? "继续播放" : "继续阅读",
                              systemImage: kind == "VIDEO" ? "play.fill" : "book.fill")
                            .font(.caption.weight(.semibold))
                            .padding(.horizontal, 10)
                            .padding(.vertical, 8)
                            .background(.white.opacity(0.16), in: Capsule())
                            .contentShape(Capsule())
                    }
                    .buttonStyle(.plain)
                    .disabled(sources.runtime == nil)
                    .accessibilityLabel(
                        "\(kind == "VIDEO" ? String(localized: "继续播放") : String(localized: "继续阅读"))：\(latest.content.title)，\(ContinueReadingDetail.text(latest))"
                    )
                    .accessibilityIdentifier("space.resume.\(id)")
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 14)
            } else {
                Text(kind.isEmpty ? String(localized: "汇总查看漫画、小说与视频") : ContentSpace.isCustom(kind)
                     ? (CustomSpaceStore.shared.space(kind).map(CustomSpaceText.summary) ?? "")
                     : String(localized: "浏览来源与作品库"))
                    .font(.caption)
                    .padding(.horizontal, 16)
                    .padding(.bottom, 14)
                    .allowsHitTesting(false)
            }
        }
        .foregroundStyle(.white)
        .background {
            Color(white: 0.16)
                .overlay {
                    if !reduceTransparency, let artwork, let runtime = sources.runtime {
                        CoverImage(runtime: runtime, content: artwork, plain: true)
                            .id(CoverCache.identity(artwork))
                            .blur(radius: 3, opaque: true)
                            .overlay {
                                LinearGradient(
                                    colors: [.black.opacity(0.80), .black.opacity(0.64), .black.opacity(0.38)],
                                    startPoint: .leading, endPoint: .trailing
                                )
                            }
                            .overlay(.black.opacity(contrast == .increased ? 0.3 : 0.12))
                    }
                }
                .accessibilityHidden(true)
                .allowsHitTesting(false)
        }
        .clipShape(RoundedRectangle(cornerRadius: AppShape.card))
        .overlay {
            RoundedRectangle(cornerRadius: AppShape.card)
                .strokeBorder(.white.opacity(selected ? 0.95 : 0.18), lineWidth: selected ? 2 : 0.5)
                .allowsHitTesting(false)
        }
    }
}

/// Settings switch between app-wide spaces and per-page content-type switches.
struct ContentSpaceSettingsSection: View {
    @AppStorage(ContentSpace.enabledKey) private var enabled = true

    var body: some View {
        Section {
            Toggle("内容空间", isOn: $enabled).accessibilityIdentifier("settings.spaces")
            if enabled {
                NavigationLink { CustomSpacesView() } label: { Text("自定义空间") }
                    .accessibilityIdentifier("settings.customSpaces")
            }
        } footer: {
            Text(enabled ? "浏览、作品库与记录共用导航栏中的空间选择。"
                         : "各页面在顶部分别切换内容类型。")
        }
    }
}

/// Shown when the active space leaves a page empty while other spaces have content.
struct SpaceEmptyView: View {
    @AppStorage(ContentSpace.key) private var kind = ""
    let what: String

    var body: some View {
        ContentUnavailableView {
            Label("\(ContentSpace.title(kind))空间没有\(what)", systemImage: ContentSpace.icon(kind))
        } description: {
            Text("其他内容空间里还有\(what)。")
        } actions: {
            Button("显示全部") { kind = "" }.buttonStyle(.bordered).accessibilityIdentifier("space.showAll")
        }
    }
}

extension View {
    /// Marks a filter menu whose filters narrow the page, without touching the menu's label: a changed label makes
    /// the system replace the button and close the open menu after each toggle.
    /// In a toolbar, where an overlay is not drawn, the bar button's own badge counts the filters in effect; elsewhere
    /// a dot over the corner (`inset` moves it in from the corner of a label framed larger than its image).
    func filterBadge(_ active: Bool, inset: CGFloat = -2) -> some View {
        overlay(alignment: .topTrailing) {
            Circle().fill(.tint).frame(width: 8, height: 8)
                .offset(x: -inset, y: inset)
                .opacity(active ? 1 : 0)
                .allowsHitTesting(false)
                .accessibilityHidden(true)
        }
        .accessibilityValue(active ? String(localized: "已筛选") : "")
    }

    func toolbarFilterBadge(_ count: Int) -> some View {
        badge(count)
            .accessibilityValue(count > 0 ? String(localized: "已筛选") : "")
    }
}

/// The empty state of a list that a filter menu narrows, laid out like ContentUnavailableView. A list holding a
/// ContentUnavailableView counts as an empty page to the system, which rebuilds the navigation bar when one appears
/// and so closes a filter menu that is meant to stay open for further choices.
struct FilterEmptyState<Actions: View>: View {
    let title: LocalizedStringKey
    let systemImage: String
    let message: LocalizedStringKey
    @ViewBuilder var actions: Actions

    var body: some View {
        VStack(spacing: 12) {
            Image(systemName: systemImage)
                .font(.system(size: 44)).foregroundStyle(.secondary)
                .accessibilityHidden(true)
            Text(title)
                .font(.title2.bold())
                .accessibilityAddTraits(.isHeader)
            Text(message)
                .font(.subheadline).foregroundStyle(.secondary)
            actions
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(.vertical, 32)
    }
}

struct SourceQualityBadges: View {
    let quality: IosSourceQuality?

    var body: some View {
        if let quality, quality.popular || quality.stable {
            HStack(spacing: 3) {
                if quality.popular { badge("热门") }
                if quality.stable { badge("稳定") }
            }
            .lineLimit(1)
            .minimumScaleFactor(0.7)
        }
    }

    private func badge(_ title: LocalizedStringKey) -> some View {
        Text(title).font(.caption2.weight(.medium)).foregroundStyle(Color.accentColor)
            .padding(.horizontal, 3)
            .background(Color.accentColor.opacity(0.12), in: RoundedRectangle(cornerRadius: 4))
    }
}

/// One source with its on/off switch, used by the management tab and extension details.
struct SourceToggleRow: View {
    var provider: String? = nil
    let source: IosSource
    /// One of two cells in a list row of a large group: no icon (the group's header names the package), a name that
    /// may wrap to a second line, and the language and type on one line under it.
    var compact = false
    var switchOnly = false
    @Environment(SourcesModel.self) private var sources
    @State private var migration: LibraryMigrationRequest?

    var body: some View {
        let details = [source.kind == "video" ? String(localized: "影视站点") : SourceLanguage.title(source.locale),
                       SourcesView.kindName(source.mediaKind)].joined(separator: " · ")
        let toggle = Toggle(isOn: Binding(get: { sources.isEnabled(source) },
                                          set: { value in Task { await sources.setEnabled([source], value) } })) {
            if switchOnly {
                Text(source.title)
            } else if compact {
                // A cut name or detail is still read in full by VoiceOver, which reads the label's text.
                VStack(alignment: .leading, spacing: 1) {
                    Text(source.title).font(.subheadline).lineLimit(2)
                    SourceQualityBadges(quality: sources.quality(source))
                    Text(details).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                }
            } else {
                HStack(spacing: 10) {
                    SourceIcon(runtime: sources.runtime, source: source, size: 28)
                    VStack(alignment: .leading, spacing: 1) {
                        Text(source.title).lineLimit(1)
                        SourceQualityBadges(quality: sources.quality(source))
                        if let provider {
                            Text(provider).font(.footnote).foregroundStyle(.secondary).lineLimit(2)
                        }
                        Text(details).font(.footnote).foregroundStyle(.secondary).lineLimit(1)
                    }
                }
            }
        }
        Group {
            if switchOnly {
                VStack(spacing: 2) {
                    toggle.labelsHidden().frame(minHeight: 44)
                    SourceQualityBadges(quality: sources.quality(source))
                }
            } else if compact {
                // A compact cell shares its list row: it fills its own column, keeps a full touch height, and lifts
                // alone for its menu.
                toggle
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                    .contentShape(.contextMenuPreview, RoundedRectangle(cornerRadius: AppShape.cover))
            } else {
                toggle
            }
        }
        .accessibilityIdentifier(provider == nil ? "source.toggle.\(source.name)" : "source.site.toggle.\(source.name)")
        .contextMenu {
            if source.ecosystem != "LOCAL" {
                Button("迁移此来源的收藏与历史", systemImage: "arrow.triangle.swap") {
                    // Read when tapped: observing the library would redraw every switch on each library change.
                    let library = LibraryModel.shared
                    migration = LibraryMigrationRequest(contents: (library.favourites + library.history)
                        .map(\.content).filter { $0.sourceName == source.name })
                }
            }
        }
        .sheet(item: $migration) { request in
            NavigationStack { BatchMigrationView(contents: request.contents) }
        }
    }
}

/// Section header with the group's enabled count and bulk actions.
struct SourceGroupHeader: View {
    let title: String
    let members: [IosSource]
    /// Counted by a caller that already holds the members as `SourceFacts`, without bridging each name again.
    var enabledCount: Int? = nil
    // The extension details page reuses the header without a disclosure.
    var disclosure: (key: String, expanded: Binding<Bool>)?
    /// Asks to uninstall the extension this group stands for; nil where it cannot be (sites, bundled ones).
    var uninstall: (() -> Void)?
    @Environment(SourcesModel.self) private var sources

    var body: some View {
        let enabled = enabledCount ?? members.filter(sources.isEnabled).count
        let label = HStack {
            Text(title).lineLimit(1)
            // An installed extension whose sources are not loaded has no switches to count or change.
            if !members.isEmpty {
                Text("\(enabled)/\(members.count)").monospacedDigit().foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
        }
        HStack {
            if let disclosure {
                let expanded = disclosure.expanded.wrappedValue
                Button {
                    disclosure.expanded.wrappedValue.toggle()
                } label: {
                    HStack {
                        Image(systemName: expanded ? "chevron.down" : "chevron.forward")
                            .font(.caption.weight(.semibold)).frame(width: 14)
                            .accessibilityHidden(true)
                        label
                    }
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityHint(expanded ? Text("收起") : Text("展开"))
                .accessibilityIdentifier("source.disclosure.\(disclosure.key)")
            } else {
                label
            }
            if !members.isEmpty || uninstall != nil { bulkMenu }
        }
    }

    private var bulkMenu: some View {
        Menu {
            if !members.isEmpty {
                Button("全部开启", systemImage: "checkmark.circle") { Task { await sources.setEnabled(members, true) } }
                Button("全部关闭", systemImage: "circle") { Task { await sources.setEnabled(members, false) } }
                Button("仅开启我的语言", systemImage: "globe") {
                    Task {
                        let mine = members.filter { SourceLanguage.isUserLanguage($0.locale) }
                        await sources.setEnabled(mine, true)
                        await sources.setEnabled(members.filter { !SourceLanguage.isUserLanguage($0.locale) }, false)
                    }
                }
            }
            if let uninstall {
                Divider()
                Button("卸载扩展", systemImage: "trash", role: .destructive, action: uninstall)
            }
        } label: {
            Image(systemName: "ellipsis.circle").imageScale(.large)
        }
        .textCase(nil)
        .accessibilityLabel("批量开关\(title)")
        .accessibilityIdentifier("source.group.\(title)")
    }
}

/// Compact tile for the browse grid layout.
struct SourceTile: View {
    let runtime: IosSources?
    let source: IosSource
    let quality: IosSourceQuality?
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    /// The tile's height from the fonts it lays out, so every tile and the grids sized from it agree without any
    /// measuring. [size] is only read to rebuild the tile when the text size changes.
    static func height(_ size: DynamicTypeSize) -> CGFloat {
        _ = size
        let title = UIFont.preferredFont(forTextStyle: .caption1).lineHeight
        let language = UIFont.preferredFont(forTextStyle: .caption2).lineHeight
        // Icon with its 2 pt top inset, the two 4 pt gaps and the tile's 8 pt insets. The language line keeps its
        // height when it is empty, so every tile in a row lines up.
        return 2 + 40 + 4 + title + 4 + language + 16
    }

    /// Only what sets the source apart: a site, or a language that is not one of the user's. A label on every tile
    /// repeated the same “中文” down the whole grid.
    private var note: String? {
        if source.kind == "video" { return String(localized: "影视") }
        return SourceLanguage.isUserLanguage(source.locale) ? nil : SourceLanguage.title(source.locale)
    }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: AppShape.card, style: .continuous)
        VStack(spacing: 4) {
            SourceIcon(runtime: runtime, source: source, size: 40)
                .shadow(color: .black.opacity(0.12), radius: 2.5, y: 1)
                .padding(.top, 2)

            Text(source.title)
                .font(.caption.weight(.medium))
                .lineLimit(1)
                .multilineTextAlignment(.center)

            if let quality, quality.popular || quality.stable {
                SourceQualityBadges(quality: quality)
                    .accessibilityHint(Text(verbatim: note ?? ""))
            } else {
                Text(verbatim: note ?? " ")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .accessibilityHidden(note == nil)
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 8).padding(.horizontal, 4)
        .frame(height: Self.height(dynamicTypeSize))
        .background(.background.secondary, in: shape)
        .overlay { shape.strokeBorder(.primary.opacity(0.06), lineWidth: 0.5) }
        .contentShape(shape)
    }
}

/// Drag to arrange the browse order (all enabled sources; pinned ones stay in their own section on top).
struct SourceOrderSheet: View {
    @Environment(SourcesModel.self) private var sources
    @Environment(\.dismiss) private var dismiss
    @State private var pinned: [IosSource] = []
    @State private var others: [IosSource] = []
    @State private var saving = false

    var body: some View {
        NavigationStack {
            List {
                if !pinned.isEmpty {
                    Section("置顶") {
                        ForEach(pinned, id: \.name) { row($0) }
                            .onMove { pinned.move(fromOffsets: $0, toOffset: $1) }
                    }
                }
                Section {
                    ForEach(others, id: \.name) { row($0) }
                        .onMove { others.move(fromOffsets: $0, toOffset: $1) }
                } footer: {
                    Text("拖动调整浏览页中的来源顺序；分组时各组内保持这个顺序。")
                }
            }
            .environment(\.editMode, .constant(.active))
            .navigationTitle("调整来源顺序")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") {
                        saving = true
                        Task {
                            await sources.saveOrder(pinned + others)
                            saving = false
                            dismiss()
                        }
                    }
                    .disabled(saving)
                    .accessibilityIdentifier("sources.reorder.done")
                }
            }
            .onAppear {
                let enabled = sources.ordered(sources.sources.filter(sources.isEnabled))
                pinned = enabled.filter(sources.isPinned)
                others = enabled.filter { !sources.isPinned($0) }
            }
        }
    }

    private func row(_ source: IosSource) -> some View {
        HStack(spacing: 10) {
            SourceIcon(runtime: sources.runtime, source: source, size: 28)
            VStack(alignment: .leading, spacing: 1) {
                Text(source.title).lineLimit(1)
                Text(source.kind == "video" ? String(localized: "影视站点") : SourceLanguage.title(source.locale))
                    .font(.caption).foregroundStyle(.secondary)
            }
        }
        .accessibilityIdentifier("sources.order.\(source.name)")
    }
}
