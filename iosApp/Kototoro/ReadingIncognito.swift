import KototoroShared
import SwiftUI

/// Android's incognito reading: the global switch (`incognito`) and the adult-work choice (`incognito_nsfw`,
/// enabled / ask / disabled, ASK by default). An incognito session records no history, progress, statistics or
/// tracker updates; bookmarks and downloads stay explicit actions.
enum ReadingIncognito {
    static let globalKey = "incognito"
    static let nsfwKey = "incognito_nsfw"

    enum Choice: String, CaseIterable, Identifiable {
        case enabled = "ENABLED", ask = "ASK", disabled = "DISABLED"
        var id: String { rawValue }
        var title: String {
            switch self {
            case .enabled: String(localized: "启用")
            case .ask: String(localized: "每次询问")
            case .disabled: String(localized: "禁用")
            }
        }
    }

    static var nsfwChoice: Choice {
        get { UserDefaults.standard.string(forKey: nsfwKey).flatMap(Choice.init) ?? .ask }
        set { UserDefaults.standard.set(newValue.rawValue, forKey: nsfwKey) }
    }

    /// What opening [content] does: Android's `DetailsInteractor.observeIncognitoMode` rule.
    static func choice(for content: IosSourceContent) -> Choice {
        if UserDefaults.standard.bool(forKey: globalKey) { return .enabled }
        return content.isNsfw ? nsfwChoice : .disabled
    }
}

/// Shows a subtle subtitle on root tabs while global incognito reading is turned on.
private struct IncognitoNavigationSubtitleModifier: ViewModifier {
    let fallback: String
    @AppStorage(ReadingIncognito.globalKey) private var incognito = false

    func body(content: Content) -> some View {
        let subtitle = if incognito && !fallback.isEmpty {
            "\(fallback) · \(String(localized: "无痕模式"))"
        } else if incognito {
            String(localized: "无痕模式")
        } else {
            fallback
        }
        content.navigationSubtitle(subtitle)
    }
}

extension View {
    func incognitoNavigationSubtitle(_ fallback: String = "") -> some View {
        modifier(IncognitoNavigationSubtitleModifier(fallback: fallback))
    }
}

/// Settings rows for both switches, shown in the content-filter section.
struct ReadingIncognitoSettingsRows: View {
    @AppStorage(ReadingIncognito.globalKey) private var global = false
    @AppStorage(ReadingIncognito.nsfwKey) private var nsfw = ReadingIncognito.Choice.ask.rawValue

    var body: some View {
        Toggle("无痕模式", isOn: $global)
            .accessibilityIdentifier("settings.incognito")
        Picker("成人内容无痕阅读", selection: $nsfw) {
            ForEach(ReadingIncognito.Choice.allCases) { Text($0.title).tag($0.rawValue) }
        }
        .disabled(global)
        .accessibilityIdentifier("settings.incognitoNsfw")
    }
}

/// Decides incognito before the reader exists, so not even its opening save is recorded; asks first when the
/// adult-work choice says so (Windows asks at the same point, Android inside its reader).
struct IncognitoGate<Reader: View>: View {
    let content: IosSourceContent
    @ViewBuilder let reader: (Bool) -> Reader
    @Environment(\.dismiss) private var dismiss
    @State private var decision: Bool?
    @State private var dontAskAgain = false
    @State private var showsNotice = false

    init(content: IosSourceContent, @ViewBuilder reader: @escaping (Bool) -> Reader) {
        self.content = content
        self.reader = reader
        let choice = ReadingIncognito.choice(for: content)
        _decision = State(initialValue: choice == .ask ? nil : choice == .enabled)
    }

    var body: some View {
        if let decision {
            reader(decision)
                .overlay(alignment: .top) {
                    if showsNotice {
                        Label("无痕模式：不记录历史、进度与统计", systemImage: "eye.slash")
                            .font(.footnote.weight(.medium))
                            .padding(.horizontal, 14).padding(.vertical, 10)
                            .glassEffect(.regular, in: .capsule)
                            .padding(.top, 64)
                            .transition(.move(edge: .top).combined(with: .opacity))
                            .accessibilityIdentifier("reader.incognitoNotice")
                    }
                }
                .task {
                    guard decision else { return }
                    withAnimation { showsNotice = true }
                    try? await Task.sleep(for: .seconds(2.5))
                    withAnimation { showsNotice = false }
                }
        } else {
            prompt
        }
    }

    private var prompt: some View {
        VStack(spacing: 20) {
            Image(systemName: "eye.slash.circle.fill").font(.system(size: 56)).foregroundStyle(.tint)
            VStack(spacing: 8) {
                Text("以无痕模式阅读？").font(.title3.weight(.semibold))
                Text("“\(content.title)”是成人内容。无痕模式不会记录阅读历史、进度、统计，也不会同步到追踪网站。")
                    .font(.subheadline).foregroundStyle(.secondary).multilineTextAlignment(.center)
            }
            Toggle("不再询问", isOn: $dontAskAgain)
                .padding(.horizontal, 16).padding(.vertical, 10)
                .background(.quaternary, in: RoundedRectangle(cornerRadius: AppShape.card, style: .continuous))
                .accessibilityIdentifier("incognito.dontAsk")
            VStack(spacing: 10) {
                Button { choose(true) } label: { Text("无痕阅读").frame(maxWidth: .infinity) }
                    .buttonStyle(.borderedProminent).controlSize(.large)
                    .accessibilityIdentifier("incognito.enable")
                Button { choose(false) } label: { Text("正常阅读").frame(maxWidth: .infinity) }
                    .buttonStyle(.bordered).controlSize(.large)
                    .accessibilityIdentifier("incognito.disable")
                Button("取消") { dismiss() }
                    .padding(.top, 4)
                    .accessibilityIdentifier("incognito.cancel")
            }
        }
        .padding(28)
        .frame(maxWidth: 420)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(uiColor: .systemGroupedBackground).ignoresSafeArea())
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("incognito.prompt")
    }

    private func choose(_ incognito: Bool) {
        if dontAskAgain { ReadingIncognito.nsfwChoice = incognito ? .enabled : .disabled }
        decision = incognito
    }
}

extension AdultContentFilter {
    static func hides(_ content: IosSourceContent, in target: Target) -> Bool {
        content.isNsfw && UserDefaults.standard.bool(forKey: target.rawValue)
    }
}

/// The stored switches behind `AdultContentVisibility`.
struct AdultContentSwitches: DynamicProperty {
    @AppStorage(AdultContentFilter.showsSourcesKey) private var showsSources = false
    @AppStorage(AdultContentFilter.Target.favourites.rawValue) private var favourites = false
    @AppStorage(AdultContentFilter.Target.history.rawValue) private var history = false
    @AppStorage(AdultContentFilter.Target.feed.rawValue) private var feed = false
    @AppStorage(AdultContentFilter.Target.suggestions.rawValue) private var suggestions = false
    @AppStorage(AdultContentFilter.Target.bookmarks.rawValue) private var bookmarks = false

    var state: AdultContentState {
        get {
            let targets = AdultContentFilter.Target.allCases
            return AdultContentState(showsSources: showsSources,
                                     hidden: Set(targets.filter { isHidden(in: $0).wrappedValue }))
        }
        nonmutating set {
            let former = state
            if newValue.showsSources != former.showsSources { showsSources = newValue.showsSources }
            for target in newValue.hidden.symmetricDifference(former.hidden) {
                isHidden(in: target).wrappedValue = newValue.hidden.contains(target)
            }
        }
    }

    var binding: Binding<AdultContentState> { Binding(get: { state }, set: { state = $0 }) }

    private func isHidden(in target: AdultContentFilter.Target) -> Binding<Bool> {
        switch target {
        case .favourites: $favourites
        case .history: $history
        case .feed: $feed
        case .suggestions: $suggestions
        case .bookmarks: $bookmarks
        }
    }
}

/// Opens the page below and says what is chosen there.
struct AdultContentFilterLink: View {
    private var switches = AdultContentSwitches()

    init() {}

    var body: some View {
        NavigationLink { AdultContentSettingsPage() } label: {
            LabeledContent("成人内容", value: switches.state.visibility.title)
        }
    }
}

/// The settings page: a choice is stored as soon as it is made.
private struct AdultContentSettingsPage: View {
    private var switches = AdultContentSwitches()

    init() {}

    var body: some View { AdultContentFilterView(state: switches.binding) }
}

/// Where adult works appear; the places are listed one by one only for a custom choice.
/// What holds [state] decides when it is stored: the settings page at once, the suggestion preferences on Save.
struct AdultContentFilterView: View {
    @Binding private var state: AdultContentState
    /// Keeps the places open while they are being picked, even when they pass through one of the ready answers.
    @State private var isCustomizing = false

    init(state: Binding<AdultContentState>) { _state = state }

    private var visibility: AdultContentVisibility { isCustomizing ? .custom : state.visibility }

    private func isHidden(in target: AdultContentFilter.Target) -> Binding<Bool> {
        Binding(get: { state.hidden.contains(target) }, set: {
            if $0 { state.hidden.insert(target) } else { state.hidden.remove(target) }
        })
    }

    var body: some View {
        Form {
            Section {
                Picker("成人内容", selection: Binding(get: { visibility }, set: {
                    isCustomizing = $0 == .custom
                    state.apply($0)
                })) {
                    ForEach(AdultContentVisibility.allCases) { choice in
                        Text(choice.title).tag(choice).accessibilityIdentifier("adult.choice.\(choice.id)")
                    }
                }
                .pickerStyle(.inline)
                .labelsHidden()
            } footer: {
                Text(visibility.summary + "\n" +
                    String(localized: "成人作品指成人分级或成人类型来源的作品。隐藏不会删除收藏、记录或笔记。"))
            }
            if visibility == .custom {
                Section {
                    Toggle("显示成人来源", isOn: $state.showsSources)
                        .accessibilityIdentifier("adult.sources")
                }
                Section("在这些地方隐藏成人作品") {
                    // Suggestions come from the sources: nothing to decide while adult sources are hidden.
                    ForEach(AdultContentFilter.Target.allCases.filter { state.showsSources || $0 != .suggestions }) {
                        Toggle($0.title, isOn: isHidden(in: $0))
                            .accessibilityIdentifier("adult.\($0)")
                    }
                }
            }
        }
        .navigationTitle("成人内容")
    }
}
