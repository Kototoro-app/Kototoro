import KototoroShared
import SwiftUI

struct ReaderDownloadsSheet: View {
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack {
            ReaderDownloadsView(onClose: { dismiss() })
        }
    }
}

/// The download queue: tasks split into in progress, failed and finished, grouped by work under each.
struct ReaderDownloadsView: View {
    /// Shown as the sheet's Done button, which gives way to Cancel while choosing tasks.
    var onClose: (() -> Void)? = nil
    @EnvironmentObject private var queue: ReaderDownloadQueue
    @Environment(SourcesModel.self) private var sources
    @State private var actionError: String?
    @State private var works = DownloadedWorks()
    @State private var confirmingClear = false
    @State private var confirmingRemoval = false
    @State private var expanded: Set<String> = []
    @State private var editMode: EditMode = .inactive
    @State private var selection: Set<String> = []

    /// Chapters a work shows before "Show all".
    private static let preview = 3
    /// Chapter rows line up under the work's title, past its cover.
    private static let coverWidth: CGFloat = 40
    private static let indent: CGFloat = coverWidth + 12

    private var editing: Bool { editMode.isEditing }

    var body: some View {
        let sections = DownloadQueueSection.build(queue.entries)
        let selected = selectedIDs(in: sections)
        List(selection: $selection) {
            if let error = actionError ?? queue.storageFailure ?? queue.error {
                Text(error).foregroundStyle(.red).accessibilityIdentifier("downloads.error")
            }
            ForEach(sections) { section in
                Section {
                    ForEach(section.groups) { group in rows(group) }
                } header: { header(section) }
            }
            if !editing {
                Section {
                    NavigationLink { DownloadSettingsView() } label: {
                        Label("下载设置", systemImage: "slider.horizontal.3")
                    }
                    .accessibilityIdentifier("downloads.settings")
                    NavigationLink { ReaderStorageView() } label: {
                        Label("存储管理", systemImage: "internaldrive")
                    }
                    .accessibilityIdentifier("downloads.storage")
                } footer: {
                    Text("仅在应用前台下载，进入后台会暂停。继续时校验已保存的内容并从未完成处恢复；移除任务保留已下载文件。")
                }
            }
        }
        .environment(\.editMode, $editMode)
        .overlay {
            if queue.isLoading {
                ProgressView("正在读取下载队列…")
            } else if queue.entries.isEmpty && queue.error == nil && queue.storageFailure == nil {
                ContentUnavailableView("暂无下载任务", systemImage: "arrow.down.circle",
                                       description: Text("在漫画、小说或视频播放器中下载章节与剧集。已保存文件可从“存储管理”查看。"))
                    .allowsHitTesting(false)
            }
        }
        .navigationTitle(editing ? Text("已选择 \(selected.count) 项") : Text("下载"))
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(editing)
        // The selection's actions sit in the bottom bar, which the tab bar would cover.
        .toolbar(editing ? .hidden : .automatic, for: .tabBar)
        .toolbar { toolbar(sections: sections, selected: selected) }
        .onChange(of: queue.entries.isEmpty) { _, empty in if empty { endSelection() } }
        .onChange(of: selection) { old, new in syncSelection(old: old, new: new, sections: sections) }
        .confirmationDialog("清除 \(queue.completedCount) 个已完成的任务？", isPresented: $confirmingClear,
                            titleVisibility: .visible) {
            Button("清除已完成", role: .destructive) { clearCompleted() }
                .accessibilityIdentifier("downloads.clearCompleted.confirm")
        } message: {
            Text("已下载的文件会保留，仍可离线阅读，并可从“存储管理”查看或删除。")
        }
        .confirmationDialog("移除 \(selected.count) 个任务？", isPresented: $confirmingRemoval,
                            titleVisibility: .visible) {
            Button("移除任务", role: .destructive) {
                remove(selected)
                selection = []
            }
            .accessibilityIdentifier("downloads.removeSelected.confirm")
        } message: {
            Text("正在下载的任务会停止；已下载的文件会保留。")
        }
        .task { await queue.prepare() }
    }

    // MARK: Toolbar

    @ToolbarContentBuilder
    private func toolbar(sections: [DownloadQueueSection], selected: Set<String>) -> some ToolbarContent {
        if editing {
            ToolbarItem(placement: .topBarLeading) {
                let all = Set(queue.entries.map(\.id))
                Button(selected == all ? "取消全选" : "全选") {
                    selection = selected == all ? [] : all.union(sections.flatMap(\.groups).map(\.tag))
                }
                .accessibilityIdentifier("downloads.selectAll")
            }
            ToolbarItem(placement: .primaryAction) {
                Button("取消") { endSelection() }.accessibilityIdentifier("downloads.select.cancel")
            }
            ToolbarItemGroup(placement: .bottomBar) {
                let chosen = queue.entries.filter { selected.contains($0.id) }
                Button("暂停", systemImage: "pause") { pause(Set(chosen.filter(\.isActive).map(\.id))) }
                    .disabled(!chosen.contains(where: \.isActive))
                    .accessibilityIdentifier("downloads.selected.pause")
                Spacer()
                Button("继续", systemImage: "play") { resume(Set(chosen.filter(\.isResumable).map(\.id))) }
                    .disabled(!chosen.contains(where: \.isResumable))
                    .accessibilityIdentifier("downloads.selected.resume")
                Spacer()
                Button("移除", systemImage: "xmark", role: .destructive) { confirmingRemoval = true }
                    .disabled(chosen.isEmpty)
                    .accessibilityIdentifier("downloads.selected.remove")
            }
        } else {
            ToolbarItem(placement: .primaryAction) { moreMenu }
            if let onClose {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { onClose() }.accessibilityIdentifier("downloads.close")
                }
            }
        }
    }

    private var moreMenu: some View {
        let entries = queue.entries
        return Menu {
            Button("选择", systemImage: "checkmark.circle") { editMode = .active }
                .disabled(entries.isEmpty)
                .accessibilityIdentifier("downloads.select")
            Section {
                Button("全部暂停", systemImage: "pause") { pause(Set(entries.filter(\.isActive).map(\.id))) }
                    .disabled(!entries.contains(where: \.isActive))
                    .accessibilityIdentifier("downloads.pauseAll")
                Button("全部继续", systemImage: "play") {
                    resume(Set(entries.filter { $0.state == .paused }.map(\.id)))
                }
                .disabled(!entries.contains { $0.state == .paused })
                .accessibilityIdentifier("downloads.resumeAll")
                Button("重试失败", systemImage: "arrow.clockwise") {
                    resume(Set(entries.filter { $0.state == .failed }.map(\.id)))
                }
                .disabled(!entries.contains { $0.state == .failed })
                .accessibilityIdentifier("downloads.retryFailed")
            }
            Button("清除已完成", systemImage: "xmark.circle", role: .destructive) { confirmingClear = true }
                .disabled(queue.completedCount == 0)
                .accessibilityIdentifier("downloads.clearCompleted")
        } label: {
            Label("更多", systemImage: "ellipsis.circle")
        }
        .accessibilityIdentifier("downloads.more")
    }

    // MARK: Sections and groups

    private func header(_ section: DownloadQueueSection) -> some View {
        HStack {
            Text("\(section.kind.title) · \(section.count)")
            Spacer()
            if !editing {
                switch section.kind {
                case .failed:
                    Button("全部重试") { resume(Set(section.entryIDs)) }
                        .accessibilityIdentifier("downloads.section.retry")
                case .completed:
                    Button("清除") { confirmingClear = true }
                        .accessibilityIdentifier("downloads.section.clear")
                case .active: EmptyView()
                }
            }
        }
        .textCase(nil)
        .font(.subheadline)
    }

    @ViewBuilder
    private func rows(_ group: DownloadQueueGroup) -> some View {
        if group.entries.count == 1, let entry = group.entries.first {
            entryRow(entry, showsWork: true).tag(entry.id)
        } else {
            groupRow(group).tag(group.tag)
            let open = expanded.contains(group.id)
            ForEach(open ? group.entries : Array(group.entries.prefix(Self.preview))) { entry in
                entryRow(entry, showsWork: false).tag(entry.id)
            }
            if group.entries.count > Self.preview {
                Button {
                    withAnimation { if open { expanded.remove(group.id) } else { expanded.insert(group.id) } }
                } label: {
                    Text(open ? "收起" : "显示全部 \(group.entries.count) 章").font(.subheadline)
                }
                .padding(.leading, Self.indent)
                .selectionDisabled()
                .accessibilityIdentifier("download.group.more.\(group.id)")
            }
        }
    }

    private func groupRow(_ group: DownloadQueueGroup) -> some View {
        let first = group.entries[0]
        let content = works.content(of: first)
        return link(content, id: group.id) {
            HStack(spacing: 12) {
                cover(content)
                VStack(alignment: .leading, spacing: 3) {
                    Text(first.request.title).font(.subheadline.weight(.semibold)).lineLimit(1)
                    Text(group.summary).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                }
                Spacer(minLength: 8)
                if !editing { groupControl(group) }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("\(first.request.title) · \(group.summary)")
        .accessibilityIdentifier("download.group.\(group.id)")
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            Button("全部移除", systemImage: "xmark", role: .destructive) { remove(Set(group.entries.map(\.id))) }
                .accessibilityIdentifier("download.group.remove.\(group.id)")
        }
        .contextMenu {
            groupActions(group)
            Button("全部移除", systemImage: "xmark", role: .destructive) { remove(Set(group.entries.map(\.id))) }
        }
    }

    private func entryRow(_ entry: ReaderDownloadEntry, showsWork: Bool) -> some View {
        let content = showsWork ? works.content(of: entry) : nil
        let body = HStack(spacing: 12) {
            if showsWork { cover(content) }
            VStack(alignment: .leading, spacing: 3) {
                if showsWork {
                    Text(entry.request.title).font(.subheadline.weight(.semibold)).lineLimit(1)
                    Text(entry.request.chapterTitle).font(.subheadline).foregroundStyle(.secondary).lineLimit(1)
                } else {
                    Text(entry.request.chapterTitle).font(.subheadline).lineLimit(1)
                }
                Text(entry.status).font(.caption).lineLimit(2)
                    .foregroundStyle(entry.state == .failed ? AnyShapeStyle(.red) : AnyShapeStyle(.secondary))
                    .accessibilityIdentifier("download.status.\(entry.id)")
                if entry.state == .paused && queue.isFinishing(entry.id) {
                    Text("正在等待当前源请求结束…").font(.caption2).foregroundStyle(.secondary)
                }
            }
            Spacer(minLength: 8)
            // Inside a finished work, its row's mark already says every chapter is downloaded.
            if !editing && (showsWork || entry.state != .completed) { control(entry) }
        }
        .padding(.leading, showsWork ? 0 : Self.indent)
        return Group {
            if showsWork { link(content, id: entry.id) { body } } else { body }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("\(entry.request.title) · \(entry.request.chapterTitle)")
        .accessibilityIdentifier("download.entry.\(entry.id)")
        .swipeActions(edge: .trailing) {
            Button("移除任务", systemImage: "xmark", role: .destructive) { remove([entry.id]) }
                .accessibilityIdentifier("download.remove.\(entry.id)")
        }
        .contextMenu {
            entryActions(entry)
            Button("移除任务", systemImage: "xmark", role: .destructive) { remove([entry.id]) }
        }
    }

    /// A record opens its work's details, as Android's download list does.
    @ViewBuilder
    private func link(_ content: IosSourceContent?, id: String, @ViewBuilder label: () -> some View) -> some View {
        if let runtime = sources.runtime, let content {
            NavigationLink { SourceDetailsView(runtime: runtime, content: content) } label: { label() }
                .accessibilityIdentifier("download.open.\(id)")
        } else {
            label()
        }
    }

    private func cover(_ content: IosSourceContent?) -> some View {
        Group {
            if let runtime = sources.runtime, let content { CoverImage(runtime: runtime, content: content) }
            else { Rectangle().fill(.quaternary) }
        }
        .frame(width: Self.coverWidth, height: Self.coverWidth * 1.5)
        .clipShape(RoundedRectangle(cornerRadius: AppShape.thumbnail))
    }

    // MARK: Controls

    @ViewBuilder
    private func control(_ entry: ReaderDownloadEntry) -> some View {
        switch entry.state {
        case .queued, .running:
            DownloadRingButton(progress: entry.progress, tint: entry.state == .running ? .accentColor : .secondary,
                               symbol: "pause.fill", label: "暂停") { pause([entry.id]) }
                .accessibilityIdentifier("download.pause.\(entry.id)")
        case .paused:
            DownloadRingButton(progress: entry.progress, tint: .secondary, symbol: "play.fill", label: "继续") {
                resume([entry.id])
            }
            .accessibilityIdentifier("download.resume.\(entry.id)")
        case .failed:
            DownloadRingButton(progress: 1, tint: .red, symbol: "arrow.clockwise", label: "重试") { resume([entry.id]) }
                .accessibilityIdentifier("download.resume.\(entry.id)")
        case .completed:
            DownloadDoneMark()
        }
    }

    @ViewBuilder
    private func groupControl(_ group: DownloadQueueGroup) -> some View {
        let active = group.entries.filter(\.isActive)
        let resumable = group.entries.filter(\.isResumable)
        if !active.isEmpty {
            DownloadRingButton(progress: group.progress, tint: .accentColor, symbol: "pause.fill", label: "全部暂停") {
                pause(Set(active.map(\.id)))
            }
            .accessibilityIdentifier("download.group.pause.\(group.id)")
        } else if !resumable.isEmpty {
            let failed = group.kind == .failed
            DownloadRingButton(progress: failed ? 1 : group.progress, tint: failed ? .red : .secondary,
                               symbol: failed ? "arrow.clockwise" : "play.fill", label: failed ? "全部重试" : "全部继续") {
                resume(Set(resumable.map(\.id)))
            }
            .accessibilityIdentifier("download.group.resume.\(group.id)")
        } else {
            DownloadDoneMark()
        }
    }

    @ViewBuilder
    private func entryActions(_ entry: ReaderDownloadEntry) -> some View {
        switch entry.state {
        case .queued, .running: Button("暂停", systemImage: "pause") { pause([entry.id]) }
        case .paused: Button("继续", systemImage: "play") { resume([entry.id]) }
        case .failed: Button("重试", systemImage: "arrow.clockwise") { resume([entry.id]) }
        case .completed: EmptyView()
        }
    }

    @ViewBuilder
    private func groupActions(_ group: DownloadQueueGroup) -> some View {
        let active = group.entries.filter(\.isActive)
        let resumable = group.entries.filter(\.isResumable)
        if !active.isEmpty { Button("全部暂停", systemImage: "pause") { pause(Set(active.map(\.id))) } }
        if !resumable.isEmpty {
            Button(group.kind == .failed ? "全部重试" : "全部继续",
                   systemImage: group.kind == .failed ? "arrow.clockwise" : "play") { resume(Set(resumable.map(\.id))) }
        }
    }

    // MARK: Actions

    /// Tasks behind the chosen rows: a work's row stands for all its tasks in that section, shown or not.
    private func selectedIDs(in sections: [DownloadQueueSection]) -> Set<String> {
        guard editing, !selection.isEmpty else { return [] }
        var ids = Set<String>()
        for section in sections {
            for group in section.groups {
                if selection.contains(group.tag) { ids.formUnion(group.entries.map(\.id)) }
                for entry in group.entries where selection.contains(entry.id) { ids.insert(entry.id) }
            }
        }
        return ids
    }

    /// Choosing a work chooses its chapters with it; leaving out one of them no longer stands for the whole work.
    private func syncSelection(old: Set<String>, new: Set<String>, sections: [DownloadQueueSection]) {
        guard editing else { return }
        var next = new
        for group in sections.flatMap(\.groups) where group.entries.count > 1 {
            let ids = Set(group.entries.map(\.id))
            let chosen = new.contains(group.tag)
            if chosen && !old.contains(group.tag) {
                next.formUnion(ids)
            } else if !chosen && old.contains(group.tag) && ids.isSubset(of: new) {
                // The work itself was left out (not one chapter, which already dropped the work above).
                next.subtract(ids)
            } else if chosen && !ids.isSubset(of: new) {
                next.remove(group.tag)
            } else if !chosen && ids.isSubset(of: new) && !ids.isSubset(of: old) {
                next.insert(group.tag)
            }
        }
        if next != new { selection = next }
    }

    private func endSelection() {
        editMode = .inactive
        selection = []
    }

    private func pause(_ ids: Set<String>) {
        guard !ids.isEmpty else { return }
        perform { try await queue.pause(ids) }
    }

    private func resume(_ ids: Set<String>) {
        guard !ids.isEmpty else { return }
        perform { try await queue.resume(ids) }
    }

    /// Removes the tasks; a finished one first keeps its request beside its files, so a download made before
    /// requests were kept still lists its work once its task is gone.
    private func remove(_ ids: Set<String>) {
        guard !ids.isEmpty else { return }
        let finished = queue.entries.filter { ids.contains($0.id) && $0.state == .completed }.map(\.request)
        perform {
            await Self.keep(finished)
            try await queue.remove(ids)
        }
    }

    /// Android's "Remove completed": the tasks go, their files stay.
    private func clearCompleted() {
        let finished = queue.entries.filter { $0.state == .completed }.map(\.request)
        perform {
            await Self.keep(finished)
            try await queue.removeCompleted()
        }
    }

    private static func keep(_ requests: [ReaderDownloadRequest]) async {
        guard !requests.isEmpty, let store = try? ReaderStorageModel.downloadStore() else { return }
        for request in requests { try? await store.keep(payload: request.payload, for: request.storageMetadata) }
    }

    private func perform(_ action: @escaping () async throws -> Void) {
        Task {
            do { try await action(); actionError = nil }
            catch { actionError = error.localizedDescription }
        }
    }
}

/// A circular progress ring with the action it performs in the middle, as App Store and Podcasts downloads show.
private struct DownloadRingButton: View {
    let progress: Double
    let tint: Color
    let symbol: String
    let label: LocalizedStringKey
    let action: () -> Void
    /// Grows with Dynamic Type inside the 44-point touch target.
    @ScaledMetric(relativeTo: .caption2) private var scaledSide: CGFloat = 28

    var body: some View {
        let side = min(scaledSide, 40)
        Button(action: action) {
            ZStack {
                Circle().stroke(tint.opacity(0.25), lineWidth: 2.5)
                Circle().trim(from: 0, to: min(max(progress, 0), 1))
                    .stroke(tint, style: StrokeStyle(lineWidth: 2.5, lineCap: .round))
                    .rotationEffect(.degrees(-90))
                Image(systemName: symbol).font(.system(size: side * 0.4, weight: .heavy)).foregroundStyle(tint)
            }
            .frame(width: side, height: side)
            .animation(.linear(duration: 0.2), value: progress)
            .frame(width: 44, height: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.borderless)
        .accessibilityLabel(label)
        .accessibilityValue(Text(progress, format: .percent.precision(.fractionLength(0))))
    }
}

private struct DownloadDoneMark: View {
    var body: some View {
        Image(systemName: ChapterOfflineMark.downloaded.icon)
            .font(.title3)
            .foregroundStyle(.secondary)
            .frame(width: 44, height: 44)
            .accessibilityLabel("已下载")
    }
}

/// The queue's sections, in the order they are listed.
enum DownloadQueueSectionKind: String, CaseIterable {
    case active, failed, completed

    func contains(_ state: ReaderDownloadEntry.State) -> Bool {
        switch self {
        case .active: state == .queued || state == .running || state == .paused
        case .failed: state == .failed
        case .completed: state == .completed
        }
    }

    var title: String {
        switch self {
        case .active: String(localized: "下载中")
        case .failed: String(localized: "失败")
        case .completed: String(localized: "已完成")
        }
    }
}

/// One work's tasks within a section: the next to download first, or the latest finished first.
struct DownloadQueueGroup: Identifiable {
    let id: String
    let kind: DownloadQueueSectionKind
    let entries: [ReaderDownloadEntry]
    var tag: String { "group." + id }

    /// Finished tasks count whole, the others by the share already downloaded.
    var progress: Double {
        entries.reduce(0) { $0 + ($1.state == .completed ? 1 : $1.progress) } / Double(max(entries.count, 1))
    }

    var summary: String {
        let count = entries.count
        switch kind {
        case .active:
            if let running = entries.first(where: { $0.state == .running }) {
                return String(localized: "\(count) 章 · 正在下载 \(running.request.chapterTitle)")
            }
            if entries.allSatisfy({ $0.state == .paused }) { return String(localized: "\(count) 章 · 已暂停") }
            return String(localized: "\(count) 章 · 等待下载")
        case .failed: return String(localized: "\(count) 章下载失败")
        case .completed: return String(localized: "\(count) 章已下载")
        }
    }
}

struct DownloadQueueSection: Identifiable {
    let kind: DownloadQueueSectionKind
    let groups: [DownloadQueueGroup]
    var id: String { kind.rawValue }
    var count: Int { groups.reduce(0) { $0 + $1.entries.count } }
    var entryIDs: [String] { groups.flatMap { $0.entries.map(\.id) } }

    /// Empty sections are left out; works keep the order their first task has in the section.
    static func build(_ entries: [ReaderDownloadEntry]) -> [DownloadQueueSection] {
        DownloadQueueSectionKind.allCases.compactMap { kind in
            var matching = entries.filter { kind.contains($0.state) }
            guard !matching.isEmpty else { return nil }
            if kind == .completed { matching.reverse() }
            var order: [String] = []
            var grouped: [String: [ReaderDownloadEntry]] = [:]
            for entry in matching {
                let work = entry.request.source + "|" + entry.request.contentID
                if grouped[work] == nil { order.append(work) }
                grouped[work, default: []].append(entry)
            }
            return DownloadQueueSection(kind: kind, groups: order.map { work in
                DownloadQueueGroup(id: kind.rawValue + "." + ReaderStorageMetadata.directoryID(contentID: work, chapterID: ""),
                                   kind: kind, entries: grouped[work] ?? [])
            })
        }
    }
}

extension ReaderDownloadEntry {
    /// Queued or downloading: what a pause stops.
    var isActive: Bool { state == .queued || state == .running }
    /// Paused or failed: what resuming queues again.
    var isResumable: Bool { state == .paused || state == .failed }
    /// Share already downloaded; an episode reports percent, a chapter its pages.
    var progress: Double { totalPages > 0 ? Double(completedPages) / Double(totalPages) : 0 }
}

/// The work each download record was queued for, decoded once from its payload (which keeps the source's fields).
final class DownloadedWorks {
    private var decoded: [String: IosSourceContent?] = [:]

    func content(of entry: ReaderDownloadEntry) -> IosSourceContent? {
        if let known = decoded[entry.id] { return known }
        let content = try? IosDownloadArchive().decode(json: entry.request.payload).content
        decoded[entry.id] = content
        return content
    }
}

/// A work with finished offline chapters, as the download records list it.
struct DownloadedWork: Identifiable {
    let id: String
    /// The work with its downloaded chapters (see `IosDownloadArchive.offlineContent`).
    let content: IosSourceContent
    let chapterCount: Int
    let latest: Date
    /// When each chapter finished, newest first.
    let completions: [Date]
}

/// Finished downloads grouped by work, read from the offline files (they outlive their queue tasks).
@MainActor
final class DownloadedWorksModel: ObservableObject {
    @Published private(set) var works: [DownloadedWork] = []
    @Published private(set) var loaded = false

    func load(queue: ReaderDownloadQueue) async {
        guard let records = try? await Self.records(queue: queue) else { loaded = true; return }
        let archive = IosDownloadArchive()
        var grouped: [String: [ReaderDownloadRecord]] = [:]
        for record in records { grouped[Self.key(record.metadata.source, record.metadata.contentID), default: []].append(record) }
        works = grouped.compactMap { key, records in
            guard let content = archive.offlineContent(payloads: records.compactMap(\.payload)) else { return nil }
            let completions = records.map(\.completedAt).sorted(by: >)
            return DownloadedWork(id: key, content: content, chapterCount: records.count,
                                  latest: completions.first ?? .distantPast, completions: completions)
        }.sorted { $0.latest > $1.latest }
        loaded = true
    }

    /// The work as its downloads list it, when the source cannot list its chapters and none were saved.
    static func offlineContent(for content: IosSourceContent, queue: ReaderDownloadQueue) async -> IosSourceContent? {
        guard let records = try? await records(queue: queue) else { return nil }
        let payloads = records.filter { $0.metadata.source == content.sourceName && $0.metadata.contentID == content.id }
            .compactMap(\.payload)
        return IosDownloadArchive().offlineContent(payloads: payloads)
    }

    /// Finished chapters with their requests; downloads made before requests were kept borrow their queue task's.
    private static func records(queue: ReaderDownloadQueue) async throws -> [ReaderDownloadRecord] {
        let store = try ReaderStorageModel.downloadStore()
        let records = try await store.downloadRecords()
        let tasks = Dictionary(queue.entries.map { ($0.request.storageMetadata.directoryID, $0.request.payload) },
                               uniquingKeysWith: { first, _ in first })
        var result: [ReaderDownloadRecord] = []
        for record in records {
            guard record.payload == nil, let payload = tasks[record.metadata.directoryID] else { result.append(record); continue }
            try? await store.keep(payload: payload, for: record.metadata)
            result.append(ReaderDownloadRecord(metadata: record.metadata, payload: payload, completedAt: record.completedAt))
        }
        return result
    }

    private static func key(_ source: String, _ contentID: String) -> String { source + "|" + contentID }
}
