import KototoroShared
import SwiftUI

private struct SourceChangeCandidate: Identifiable {
    let item: IosSourceContent
    let exact: Bool
    var id: String { ContentMarks.key(item) }
}

private struct SourceChangeResultGroup: Identifiable {
    let id: String
    let title: String
    var items: [SourceChangeCandidate]
}

/// Source selection and multi-source parallel search reuse the global search pipeline.
struct SourceChangeView: View {
    @Environment(SourcesModel.self) private var sources
    @Environment(\.dismiss) private var dismiss
    @AppStorage("sources.showAdult") private var showAdult = false
    let runtime: IosSources
    let content: IosSourceContent
    let preloadedMatches: [TrackingSourceMatch]
    let onChanged: (IosSourceContent) -> Void

    @StateObject private var searchModel = GlobalSearchModel()
    @State private var query: String
    private let initialQuery: String
    @State private var selectedSources: Set<String> = []
    /// Until the picker is answered every candidate is searched; an emptied answer never means "all".
    @State private var sourcesChosen = false
    @State private var showingSourceFilter = false
    @State private var expandedSources: Set<String> = []
    @Environment(LibraryModel.self) private var library
    /// Whether the work is a favourite or was read: only then is "keep original" meaningful.
    @State private var hasRecords = false

    init(runtime: IosSources, content: IosSourceContent, preloadedMatches: [TrackingSourceMatch] = [],
         onChanged: @escaping (IosSourceContent) -> Void) {
        self.runtime = runtime
        self.content = content
        self.preloadedMatches = preloadedMatches
        self.onChanged = onChanged
        self.initialQuery = content.canonicalTitle
        _query = State(initialValue: content.canonicalTitle)
    }

    private var reusableMatches: [TrackingSourceMatch] {
        guard query.trimmingCharacters(in: .whitespacesAndNewlines) == initialQuery.trimmingCharacters(in: .whitespacesAndNewlines) else {
            return []
        }
        return preloadedMatches.filter {
            $0.content.mediaKind == content.mediaKind && $0.content.sourceName != content.sourceName
        }
    }

    private var candidateSources: [IosSource] {
        sources.ordered(sources.sources.filter {
            $0.name != content.sourceName && $0.mediaKind == content.mediaKind && $0.ecosystem != "LOCAL" &&
                sources.isEnabled($0) && (showAdult || !$0.isAdult || content.contentType.hasPrefix("HENTAI_"))
        })
    }

    private var activeSources: [IosSource] {
        sourcesChosen ? candidateSources.filter { selectedSources.contains($0.name) } : candidateSources
    }

    private var summary: String {
        if activeSources.isEmpty { return String(localized: "未选择检索源") }
        return String(localized: "在 \(activeSources.count) 个来源中检索可替换的作品")
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(content.title).font(.headline)
                        Text(summary)
                            .font(.caption).foregroundStyle(.secondary)
                    }
                }

                if activeSources.isEmpty {
                    Section {
                        Text(candidateSources.isEmpty ? "没有其他可用来源。先在扩展管理安装或启用同类型来源。"
                             : "在「筛选源」中至少选择一个来源后再搜索。")
                            .font(.subheadline).foregroundStyle(.secondary)
                    }
                }

                if searchModel.isSearching {
                    Section {
                        HStack(spacing: 12) {
                            ProgressView()
                            Text("正在扩展搜索更多来源 (\(searchModel.completed)/\(activeSources.count))…")
                                .font(.subheadline).foregroundStyle(.secondary)
                        }
                    }
                }

                let groups = resultGroups()
                ForEach(groups) { group in
                    Section {
                        SourceChangeResultsGrid(
                            group: group, runtime: runtime, expanded: expandedSources.contains(group.id),
                            destination: destination(for:)
                        )
                        .listRowInsets(EdgeInsets(top: 10, leading: 12, bottom: 12, trailing: 12))
                    } header: {
                        HStack {
                            Text(group.title).lineLimit(1)
                            Spacer(minLength: 6)
                            if group.items.count > SourceChangeResultsGrid.previewCount {
                                let expanded = expandedSources.contains(group.id)
                                Button {
                                    if !expandedSources.insert(group.id).inserted { expandedSources.remove(group.id) }
                                } label: {
                                    HStack(spacing: 5) {
                                        Text("\(group.items.count) 个结果")
                                            .font(.subheadline.weight(.medium))
                                        Image(systemName: expanded ? "chevron.up" : "chevron.down")
                                            .font(.caption2.weight(.semibold))
                                            .accessibilityHidden(true)
                                    }
                                    .fixedSize(horizontal: true, vertical: false)
                                    .padding(.leading, 8)
                                    .frame(minHeight: 44)
                                    .contentShape(.rect)
                                }
                                .buttonStyle(.borderless)
                                .accessibilityLabel(Text("\(group.items.count) 个结果"))
                                .accessibilityValue(expanded ? String(localized: "已展开") : String(localized: "已收起"))
                                .accessibilityHint(expanded ? String(localized: "收起结果") : String(localized: "展开结果"))
                                .accessibilityIdentifier("sourceChange.expand.\(group.id)")
                            } else {
                                Text("\(group.items.count) 个结果")
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .textCase(nil)
                    }
                }
                if groups.isEmpty && !searchModel.isSearching && searchModel.completed > 0 && !activeSources.isEmpty {
                    Section {
                        Text("未在所选来源中找到相关作品，请尝试调整搜索关键词。")
                            .foregroundStyle(.secondary)
                    }
                }
            }
            .searchable(text: $query, prompt: "搜索替换作品")
            .onSubmit(of: .search) { triggerSearch(force: true) }
            .navigationTitle("换源")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        showingSourceFilter = true
                    } label: {
                        Label(sourcesChosen ? "筛选源（\(activeSources.count)）" : "筛选源",
                              systemImage: sourcesChosen ? "line.3.horizontal.decrease.circle.fill"
                                                         : "line.3.horizontal.decrease.circle")
                    }
                    .accessibilityIdentifier("sourceChange.sources")
                }
            }
            .sheet(isPresented: $showingSourceFilter) {
                SourceSelectionSheet(
                    title: String(localized: "选择检索源"),
                    sources: candidateSources,
                    selected: sourcesChosen ? selectedSources : Set(candidateSources.map(\.name))
                ) { chosen in
                    sourcesChosen = true
                    selectedSources = chosen
                    triggerSearch(force: true)
                }
            }
            .task {
                triggerSearch(force: false)
                await readRecords()
            }
        }
    }

    private func readRecords() async {
        guard let database = library.library,
              let favourite = try? await database.isFavourite(content: content).boolValue else { return }
        do {
            let position = try await database.position(content: content)
            hasRecords = favourite || position != nil
        } catch {}
    }

    private func resultGroups() -> [SourceChangeResultGroup] {
        let active = Set(activeSources.map(\.name))
        var groups: [SourceChangeResultGroup] = []
        var index: [String: Int] = [:]
        var seen = Set<String>()
        func add(_ item: IosSourceContent, title: String, exact: Bool) {
            let candidate = SourceChangeCandidate(item: item, exact: exact)
            guard seen.insert(candidate.id).inserted else { return }
            if let existing = index[item.sourceName] {
                groups[existing].items.append(candidate)
            } else {
                index[item.sourceName] = groups.count
                groups.append(SourceChangeResultGroup(id: item.sourceName, title: title, items: [candidate]))
            }
        }
        for match in reusableMatches where !sourcesChosen || active.contains(match.content.sourceName) {
            add(match.content, title: match.sourceTitle, exact: match.exact)
        }
        for row in searchModel.arrived where active.contains(row.source.name) {
            guard case .done(let items) = row.status else { continue }
            for item in items where item.mediaKind == content.mediaKind && item.sourceName != content.sourceName {
                add(item, title: row.source.title, exact: false)
            }
        }
        return groups
    }

    private func destination(for target: IosSourceContent) -> SourceChangeConfirmView {
        SourceChangeConfirmView(runtime: runtime, original: content, target: target,
                                hasRecords: hasRecords, onChanged: onChanged)
    }

    private func triggerSearch(force: Bool = false) {
        let text = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty, !activeSources.isEmpty else { return }
        if !force && searchModel.submitted == text && !searchModel.rows.isEmpty {
            return
        }
        expandedSources.removeAll()
        searchModel.search(text, sources: activeSources, runtime: runtime)
    }
}

/// Preview scrolls across the first covers; expanded results use the parent list's vertical scroll.
private struct SourceChangeResultsGrid: View {
    static let previewCount = 4
    let group: SourceChangeResultGroup
    let runtime: IosSources
    let expanded: Bool
    let destination: (IosSourceContent) -> SourceChangeConfirmView
    @ScaledMetric(relativeTo: .subheadline) private var scaledWidth: CGFloat = 102

    private var width: CGFloat { min(max(scaledWidth, 102), 220) }

    var body: some View {
        Group {
            if expanded {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: width), spacing: 12, alignment: .top)],
                          alignment: .leading, spacing: 16) {
                    ForEach(group.items) { candidate in
                        candidateCard(candidate)
                    }
                }
            } else {
                ScrollView(.horizontal) {
                    HStack(alignment: .top, spacing: 12) {
                        ForEach(group.items.prefix(Self.previewCount)) { candidate in
                            candidateCard(candidate)
                                .frame(width: width)
                        }
                    }
                }
                .scrollIndicators(.hidden)
            }
        }
        .navigationLinkIndicatorVisibility(.hidden)
        .accessibilityIdentifier("sourceChange.grid.\(group.id)")
    }

    private func candidateCard(_ candidate: SourceChangeCandidate) -> some View {
        NavigationLink {
            destination(candidate.item)
        } label: {
            VStack(alignment: .leading, spacing: 5) {
                Color.clear
                    .aspectRatio(1 / 1.38, contentMode: .fit)
                    .overlay {
                        CoverImage(runtime: runtime, content: candidate.item)
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                    }
                    .clipShape(RoundedRectangle(cornerRadius: AppShape.cover))
                    .overlay(alignment: .bottomLeading) {
                        if candidate.exact {
                            Text("标题一致")
                                .font(.caption2).fontWeight(.medium)
                                .padding(.horizontal, 5).padding(.vertical, 3)
                                .background(.regularMaterial, in: Capsule())
                                .padding(4)
                        }
                    }
                Text(candidate.item.title)
                    .font(.subheadline.weight(.semibold)).lineLimit(2)
                if !candidate.item.authors.isEmpty {
                    Text(candidate.item.authors.joined(separator: "、"))
                        .font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                }
            }
            .frame(maxWidth: .infinity, alignment: .topLeading)
            .contentShape(.rect)
            .accessibilityElement(children: .combine)
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("sourceChange.candidate.\(candidate.id)")
    }
}

private struct SourceChangeConfirmView: View {
    @Environment(LibraryModel.self) private var library
    @StateObject private var model: SourceDetailsModel
    @State private var keepOriginal = false
    @State private var isSaving = false
    @State private var error: String?
    let original: IosSourceContent
    /// The candidate the user chose; model.content may be replaced while loading details.
    let selected: IosSourceContent
    /// Whether the original work has favourites or reading progress that can be kept or migrated.
    let hasRecords: Bool
    let onChanged: (IosSourceContent) -> Void

    init(runtime: IosSources, original: IosSourceContent, target: IosSourceContent, hasRecords: Bool,
         onChanged: @escaping (IosSourceContent) -> Void) {
        _model = StateObject(wrappedValue: SourceDetailsModel(runtime: runtime, content: target))
        self.original = original
        self.selected = target
        self.hasRecords = hasRecords
        self.onChanged = onChanged
    }

    var body: some View {
        List {
            Section("目标作品") {
                let shown = model.details ?? model.content
                HStack(alignment: .top) {
                    CoverImage(runtime: model.runtime, content: shown).frame(width: 72, height: 108).clipped()
                    VStack(alignment: .leading, spacing: 8) {
                        Text(shown.title).font(.headline)
                        if !shown.authors.isEmpty {
                            Text(shown.authors.joined(separator: "、")).font(.subheadline).foregroundStyle(.secondary)
                        }
                        if model.isLoading {
                            Text("正在读取章节…").font(.subheadline).foregroundStyle(.secondary)
                        } else {
                            Text("\(model.chapters.count) 个章节").accessibilityIdentifier("sourceChange.chapterCount")
                        }
                    }
                }
                if let summary = shown.summary { Text(summary).font(.footnote).lineLimit(8) }
                if model.isLoading { ProgressView("正在读取目标章节…") }
                if let message = model.error {
                    Text(message).foregroundStyle(.red)
                    if let challenge = model.challenge {
                        ChallengeVerifyButton(challenge: challenge, runtime: model.runtime,
                                              sourceName: model.content.sourceName) { await model.load() }
                    }
                    Button("重试") { Task { await model.load() } }.disabled(model.isLoading)
                } else if !model.isLoading, model.details != nil, model.chapters.isEmpty {
                    Text("目标作品没有可用章节，无法换源。").foregroundStyle(.orange)
                }
            }
            if hasRecords {
                Section {
                    Toggle("保留原作品", isOn: $keepOriginal).accessibilityIdentifier("sourceChange.keepOriginal")
                    Text(keepOriginal ? "复制收藏分类和阅读进度，保留原作品的收藏与历史。"
                         : "迁移收藏分类和阅读进度，移除原作品的收藏与历史。")
                        .font(.footnote).foregroundStyle(.secondary)
                    Text("原有离线文件和书签保留在旧作品下。章节优先按卷号、章节号匹配，否则按章节位置匹配。")
                        .font(.footnote).foregroundStyle(.secondary)
                }
            }
            if let error { Text(error).foregroundStyle(.red).accessibilityIdentifier("sourceChange.error") }
            Button {
                Task { await save() }
            } label: {
                HStack {
                    if isSaving { ProgressView() }
                    Text(hasRecords && keepOriginal ? "确认复制到此来源" : "确认换源")
                }.frame(maxWidth: .infinity)
            }
            .disabled(isSaving || model.isLoading || model.error != nil || model.chapters.isEmpty || library.library == nil)
            .accessibilityIdentifier("sourceChange.confirm")
        }
        .navigationTitle("确认换源")
        .navigationBarBackButtonHidden(isSaving)
        .interactiveDismissDisabled(isSaving)
        .disabled(isSaving)
        .task {
            await model.load()
        }
    }

    @MainActor
    private func save() async {
        guard !isSaving, let database = library.library, let target = model.details, !model.chapters.isEmpty else { return }
        error = nil
        guard ContentMarks.key(target) == ContentMarks.key(selected) else {
            error = String(localized: "目标作品身份已变化，未迁移；请重新搜索并选择")
            return
        }
        isSaving = true
        defer { isSaving = false }
        do {
            try await database.changeSource(content: original, target: target, keepOriginal: keepOriginal, allowEmptySource: true)
            await library.refresh()
            onChanged(target)
        } catch { self.error = error.localizedDescription }
    }
}
