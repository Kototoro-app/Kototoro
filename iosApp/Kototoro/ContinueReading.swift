import AppIntents
import CoreSpotlight
import KototoroShared
import SwiftUI
import UniformTypeIdentifiers

/// Ongoing reading in the tab bar bottom accessory; hidden when there is nothing to resume.
struct ContinueReadingAccessory: View {
    @Environment(LibraryModel.self) private var library
    @Environment(SourcesModel.self) private var sources
    @Environment(\.tabViewBottomAccessoryPlacement) private var placement
    @AppStorage(ContentSpace.key) private var space = ""
    @AppStorage(ContentSpace.enabledKey) private var spacesEnabled = true
    @Environment(\.openContinueReading) private var open

    private var latest: IosLibraryEntry? {
        ContentSpace.latest(in: library.history, enabled: spacesEnabled, space: space)
    }

    private var compact: Bool { placement == .inline }
    var body: some View {
        if let latest {
            resumeButton(latest)
                .frame(maxWidth: .infinity, alignment: .leading)
                .buttonStyle(.plain)
        }
    }

    private func resumeButton(_ latest: IosLibraryEntry) -> some View {
        let video = latest.content.mediaKind == "VIDEO"
        return Button {
            open(CategoryContent(content: latest.content))
        } label: {
            HStack(spacing: compact ? 6 : 10) {
                // The tab container loads covers; system-hosted accessory views do not run their tasks.
                Group {
                    if let cover = ContinueReadingCover.shared.image {
                        Image(uiImage: cover).renderingMode(.original).resizable().scaledToFill()
                    } else {
                        Rectangle().fill(.quaternary)
                    }
                }
                .frame(width: 24, height: 34)
                .clipShape(RoundedRectangle(cornerRadius: AppShape.mark, style: .continuous))
                .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 1) {
                    Text(latest.content.title).font(.subheadline.weight(.semibold)).lineLimit(1)
                    if placement != .inline {
                        Text(ContinueReadingDetail.text(latest))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                Spacer(minLength: 4)
                Image(systemName: video ? "play.fill" : "book.fill")
                    .font(.body.weight(.semibold))
            }
            .padding(.horizontal, compact ? 8 : 12)
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .contentShape(Rectangle())
        }
        .disabled(sources.runtime == nil)
        .accessibilityLabel(
            "\(video ? String(localized: "继续播放") : String(localized: "继续阅读"))：\(latest.content.title)"
        )
        .accessibilityIdentifier("continueReading")
    }
}

enum ContinueReadingDetail {
    /// "继续阅读 · 第 12 话 · 35%": the chapter read last, then the overall progress when known.
    static func text(_ entry: IosLibraryEntry) -> String {
        let action = entry.content.mediaKind == "VIDEO" ? String(localized: "继续播放") : String(localized: "继续阅读")
        var parts = [action]
        if let chapter = entry.lastChapterTitle { parts.append(chapter) }
        if entry.hasProgress && entry.progress >= 0.01 { parts.append("\(Int(entry.progress * 100))%") }
        return parts.joined(separator: " · ")
    }
}

private struct ContinueReadingPresentation: ViewModifier {
    @Binding var opened: CategoryContent?
    @Environment(LibraryModel.self) private var library
    @Environment(SourcesModel.self) private var sources
    @EnvironmentObject private var downloads: ReaderDownloadQueue
    func body(content: Content) -> some View {
        content.fullScreenCover(item: $opened) { item in
            if let runtime = sources.runtime {
                NavigationStack {
                    SourceDetailsView(runtime: runtime, content: item.content, autoResume: true)
                        .background(ContinueReadingEdgeDismiss { opened = nil })
                        .toolbar {
                            ToolbarItem(placement: .topBarLeading) {
                                Button("关闭", systemImage: "xmark") { opened = nil }
                                    .accessibilityIdentifier("continueReading.close")
                            }
                        }
                }
                // A cover sits outside the injected environment; pass the models explicitly.
                .environment(library)
                .environment(sources)
                .environmentObject(downloads)
                .environmentObject(downloads.downloaded)
            }
        }
    }
}

// MARK: - Automated runs

/// Under tests, windows neither restore nor remember their state and nothing reaches system search, so that one
/// case cannot leak into the next. XCUITest does not give the app it launches the `XCTest*` variables, so the UI tests
/// mark their launches themselves (`XCUIApplication.isolated()`).
enum AutomatedRun {
    static let isActive: Bool = {
        let process = ProcessInfo.processInfo
        return process.arguments.contains("-ui-testing")
            || ["KOTOTORO_UI_TEST", "XCTestSessionIdentifier", "XCTestConfigurationFilePath"]
                .contains { process.environment[$0] != nil }
    }()
}

// MARK: - System entry rules (Foundation only)

/// The rules shared by the Spotlight index and its tapped results, free of app types.
enum SystemEntryRules {
    static let identifierPrefix = "kototoro:work:"

    static func identifier(forWorkKey key: String) -> String { identifierPrefix + key }

    static func workKey(fromIdentifier identifier: String) -> String? {
        guard identifier.hasPrefix(identifierPrefix) else { return nil }
        let key = String(identifier.dropFirst(identifierPrefix.count))
        return key.isEmpty ? nil : key
    }

    /// Adult works never reach system search; local files and untitled records stay out too.
    static func indexes(enabled: Bool, isAdult: Bool, isLocal: Bool, title: String) -> Bool {
        enabled && !isAdult && !isLocal && !title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }
}

// MARK: - Continue reading requests

struct KototoroAppShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: ContinueReadingIntent(),
            phrases: [
                "在 \(.applicationName) 中继续阅读",
                "用 \(.applicationName) 继续阅读",
            ],
            shortTitle: "继续阅读",
            systemImageName: "book.fill"
        )
    }
}

// MARK: - Spotlight

/// Favourites in system search, adult works excluded; the privacy settings can turn it off.
@MainActor
enum SpotlightLibraryIndex {
    static let enabledKey = "spotlight.index.enabled"
    static let domainIdentifier = "org.skepsun.kototoro.favourites"

    private struct Record: Equatable {
        let identifier: String
        let title: String
        let altTitles: [String]
        let authors: [String]
        let source: String
        let tags: [String]
    }

    /// The last queued job; each waits for it, so a clear can never be overtaken by an older sync.
    private static var job: Task<Void, Never>?
    /// What the index holds or is about to hold; nil until the first job of this launch and after a failure.
    private static var requested: [Record]?

    private static var isEnabled: Bool { UserDefaults.standard.object(forKey: enabledKey) as? Bool ?? true }

    static func sync(favourites: [IosLibraryEntry]) {
        guard isEnabled else {
            // Every refresh passes here; one clear is enough while the switch stays off.
            if requested != [] { clear() }
            return
        }
        enqueue(delay: .seconds(1)) {
            let records = favourites.compactMap { record($0.content) }
            guard records != requested else { return }
            await replace(with: records)
        }
    }

    static func clear() {
        enqueue(delay: nil) { await replace(with: []) }
    }

    /// A delayed job is dropped when a newer one arrives before it starts, which debounces bursts of refreshes.
    private static func enqueue(delay: Duration?, _ work: @escaping @MainActor () async -> Void) {
        guard !AutomatedRun.isActive else { return }
        let previous = job
        previous?.cancel()
        job = Task {
            await previous?.value
            if let delay {
                do { try await Task.sleep(for: delay) } catch { return }
            }
            await work()
        }
    }

    private static func record(_ content: IosSourceContent) -> Record? {
        guard SystemEntryRules.indexes(enabled: true, isAdult: content.isNsfw, isLocal: content.isLocal,
                                       title: content.title) else { return nil }
        let installed = SourcesModel.shared.source(named: content.sourceName)?.title
        return Record(identifier: SystemEntryRules.identifier(forWorkKey: ContentMarks.key(content)),
                      title: content.title, altTitles: content.altTitles, authors: content.authors,
                      source: content.favouriteSourceTitle(installed: installed, restored: nil), tags: content.tags)
    }

    /// Rewrites the whole domain, so removed favourites and works since marked adult leave with it.
    private static func replace(with records: [Record]) async {
        requested = records
        let items = records.map { record in
            let attributes = CSSearchableItemAttributeSet(contentType: .content)
            attributes.title = record.title
            attributes.displayName = record.title
            attributes.alternateNames = record.altTitles
            attributes.contentDescription = (record.authors + [record.source]).joined(separator: " · ")
            attributes.keywords = record.tags + record.authors
            let item = CSSearchableItem(uniqueIdentifier: record.identifier, domainIdentifier: domainIdentifier,
                                        attributeSet: attributes)
            // The default expires after a month; a favourite stays until removed.
            item.expirationDate = .distantFuture
            return item
        }
        do {
            let index = CSSearchableIndex.default()
            try await index.deleteSearchableItems(withDomainIdentifiers: [domainIdentifier])
            if !items.isEmpty { try await index.indexSearchableItems(items) }
        } catch {
            requested = nil
            NSLog("Spotlight index update failed: %@", error.localizedDescription)
        }
    }
}

/// The resumed details are the cover's navigation root, so UIKit has no previous page to pop to.
private struct ContinueReadingEdgeDismiss: UIViewControllerRepresentable {
    let dismiss: () -> Void

    func makeUIViewController(context: Context) -> Controller { Controller(dismiss: dismiss) }
    func updateUIViewController(_ controller: Controller, context: Context) { controller.dismissCover = dismiss }

    final class Controller: UIViewController, UIGestureRecognizerDelegate {
        var dismissCover: () -> Void
        private weak var installedView: UIView?
        private lazy var edge = UIScreenEdgePanGestureRecognizer(target: self, action: #selector(swiped(_:)))

        init(dismiss: @escaping () -> Void) {
            dismissCover = dismiss
            super.init(nibName: nil, bundle: nil)
        }

        required init?(coder: NSCoder) { fatalError("init(coder:) is not used") }

        override func viewDidAppear(_ animated: Bool) {
            super.viewDidAppear(animated)
            guard let navigationView = navigationController?.view else { return }
            edge.edges = .left
            edge.delegate = self
            navigationView.addGestureRecognizer(edge)
            installedView = navigationView
        }

        override func viewWillDisappear(_ animated: Bool) {
            super.viewWillDisappear(animated)
            installedView?.removeGestureRecognizer(edge)
        }

        func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
            navigationController?.viewControllers.count == 1
        }

        @objc private func swiped(_ gesture: UIScreenEdgePanGestureRecognizer) {
            guard gesture.state == .ended, let view = gesture.view else { return }
            let distance = gesture.translation(in: view).x
            if distance > view.bounds.width * 0.25 || (distance > 0 && gesture.velocity(in: view).x > 500) {
                dismissCover()
            }
        }
    }
}

/// Pushed readers cover the screen, so the tab bar's continue-reading accessory steps aside while one is shown.
@MainActor @Observable
final class ReaderPresence {
    static let shared = ReaderPresence()
    private(set) var visibleReaders = 0
    private(set) var visibleDetails = 0
    private var protectedDirectories: [UUID: Set<String>] = [:]
    var isReading: Bool { visibleReaders > 0 }
    /// Pages in batch selection: their actions take the bottom bar, where the accessory would cover them.
    private(set) var activeSelections = 0
    var shouldSuppressAccessory: Bool { visibleReaders > 0 || visibleDetails > 0 || activeSelections > 0 }
    func selectionBegan() { activeSelections += 1 }
    func selectionEnded() { activeSelections = max(0, activeSelections - 1) }
    func appear() { visibleReaders += 1 }
    func disappear() {
        visibleReaders = max(0, visibleReaders - 1)
        Task { await ReaderStorageAccess.shared.requestIdleAction() }
    }
    func detailAppear() { visibleDetails += 1 }
    func detailDisappear() { visibleDetails = max(0, visibleDetails - 1) }
    func protect(_ directories: Set<String>, owner: UUID) { protectedDirectories[owner] = directories }
    func release(_ owner: UUID) { protectedDirectories[owner] = nil }
    func protects(_ directory: String) -> Bool { protectedDirectories.values.contains { $0.contains(directory) } }
}

private struct ReaderPresenceModifier: ViewModifier {
    let directories: Set<String>
    @State private var owner = UUID()
    func body(content: Content) -> some View {
        content
            .onAppear { ReaderPresence.shared.appear(); ReaderPresence.shared.protect(directories, owner: owner) }
            .onChange(of: directories) { _, value in ReaderPresence.shared.protect(value, owner: owner) }
            .onDisappear { ReaderPresence.shared.disappear(); ReaderPresence.shared.release(owner) }
    }
}

private struct SelectionPresenceModifier: ViewModifier {
    let active: Bool
    @State private var counted = false
    private func set(_ value: Bool) {
        guard value != counted else { return }
        counted = value
        if value { ReaderPresence.shared.selectionBegan() } else { ReaderPresence.shared.selectionEnded() }
    }
    func body(content: Content) -> some View {
        content
            .onChange(of: active, initial: true) { _, value in set(value) }
            .onDisappear { set(false) }
    }
}

private struct DetailsPresenceModifier: ViewModifier {
    func body(content: Content) -> some View {
        content
            .onAppear { ReaderPresence.shared.detailAppear() }
            .onDisappear { ReaderPresence.shared.detailDisappear() }
    }
}

extension View {
    /// Details and their pushed directories replace the tab container's global resume controls.
    func detailsPresence() -> some View {
        modifier(DetailsPresenceModifier())
    }

    /// Hides the tab bar and the resume accessory while [active], so a bottom-bar of batch actions is reachable.
    func batchSelectionChrome(_ active: Bool) -> some View {
        modifier(SelectionPresenceModifier(active: active))
            .toolbar(active ? .hidden : .automatic, for: .tabBar)
    }

    /// Marks a full-screen reading surface (manga, novel or video) while it is on screen.
    func readerPresence(directories: Set<String> = []) -> some View {
        modifier(ReaderPresenceModifier(directories: directories))
    }

    /// One resume presentation shared by the tab accessory and the space panel.
    func continueReadingPresentation(opened: Binding<CategoryContent?>) -> some View {
        modifier(ContinueReadingPresentation(opened: opened))
    }

    /// The continue-reading accessory, shown only while there is something to continue where the system allows it.
    func continueReadingAccessory(enabled: Bool) -> some View {
        modifier(ContinueReadingAccessoryModifier(enabled: enabled))
    }
}

private struct ContinueReadingAccessoryModifier: ViewModifier {
    let enabled: Bool
    func body(content: Content) -> some View {
        if #available(iOS 26.1, *) {
            content.tabViewBottomAccessory(isEnabled: enabled) {
                if enabled {
                    ContinueReadingAccessory()
                }
            }
        } else {
            content.tabViewBottomAccessory {
                if enabled {
                    ContinueReadingAccessory()
                }
            }
        }
    }
}

/// Presents a resumed work from the tab container rather than the accessory, which hides while a reader is shown
/// and must not take its own presentation down with it.
/// The accessory's cover, loaded by the tab container. Observable rather than an environment value: the
/// system-hosted accessory keeps the environment it was created with, but follows observation.
@MainActor @Observable
final class ContinueReadingCover {
    static let shared = ContinueReadingCover()
    var image: UIImage?
}

private struct OpenContinueReadingKey: EnvironmentKey {
    static let defaultValue: (CategoryContent) -> Void = { _ in }
}

extension EnvironmentValues {
    var openContinueReading: (CategoryContent) -> Void {
        get { self[OpenContinueReadingKey.self] }
        set { self[OpenContinueReadingKey.self] = newValue }
    }
}

/// In-place page search (library, browse, records): the system field under the title, as Mail and Notes place it
/// (`navigationBarDrawer`), shown at the top and tucked away while the content scrolls. The search tab stays the
/// app-wide search; the minimized toolbar search could not be closed inside this TabView, which this placement avoids.
extension View {
    func pageSearch(text: Binding<String>, prompt: String) -> some View {
        searchable(text: text, placement: .navigationBarDrawer(displayMode: .automatic), prompt: prompt)
    }
}
