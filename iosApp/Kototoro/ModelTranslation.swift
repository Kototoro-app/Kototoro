import Foundation
import SwiftUI

/// A language model that translates instead of the system: the AI interface or the model on the device.
protocol ModelTranslator {
    /// Translations of [texts], in the same order; a text without one comes back empty. [before] is what was said
    /// before them, and [terms] gives the fixed translations for a request's texts.
    func translate(_ texts: [String], source: Locale.Language?, target: Locale.Language, kind: AITranslationKind,
                   terms: AITranslationTerms?, before: [String]) async throws -> [String]
}

extension AITranslationClient: ModelTranslator {
    func translate(_ texts: [String], source: Locale.Language?, target: Locale.Language, kind: AITranslationKind,
                   terms: AITranslationTerms?, before: [String]) async throws -> [String] {
        try await translate(texts, source: source, target: target, kind: kind, terms: terms)
    }
}

/// What manga pages and novels are translated with. One that is chosen but not ready falls back to the system.
enum ModelTranslation {
    enum Engine: String { case system, api, offline }

    static var engine: Engine {
        get {
            if OfflineTranslationSettings.isActive { return .offline }
            return AITranslationSettings.isActive ? .api : .system
        }
        set {
            UserDefaults.standard.set(newValue == .offline, forKey: OfflineTranslationSettings.enabledKey)
            UserDefaults.standard.set(newValue == .api, forKey: AITranslationSettings.enabledKey)
        }
    }

    static var isActive: Bool { engine != .system }

    static var current: ModelTranslator? {
        switch engine {
        case .system: nil
        case .api: AITranslationSettings.configuration.map { AITranslationClient(configuration: $0) }
        case .offline:
            OfflineTranslationModel.selected.isPlamo ? PlamoTranslator(choice: .selected) : OfflineTranslator()
        }
    }

    /// A value that changes when anything affecting the translations does.
    static var signature: String {
        engine == .offline ? "offline|\(OfflineTranslationModel.selected.id)" : AITranslationSettings.signature
    }

    /// A short, stable tag for cache keys; empty for the system translator.
    static var cacheTag: String {
        engine == .offline ? "offline-\(OfflineTranslationModel.selected.id)" : AITranslationSettings.cacheTag
    }
}

extension OfflineTranslationModel {
    /// Lets the engine finish its current answer on its own queue, then frees it before the next model loads.
    func releaseEngine() {
        Task {
            if isPlamo {
                await LlamaLanguageModel.shared.release()
            } else {
                await OfflineLanguageModel.shared.release()
            }
        }
    }
}

/// The reader panel's choice of the translator and its model. What is not set up yet opens its settings page.
struct TranslationEngineControls: View {
    @AppStorage(AITranslationSettings.enabledKey) private var aiEnabled = false
    @AppStorage(AITranslationSettings.consentKey) private var consented = false
    @AppStorage(AITranslationSettings.providerKey) private var provider = AITranslationSettings.defaultProvider
    @AppStorage(OfflineTranslationSettings.enabledKey) private var offlineEnabled = false
    @AppStorage(OfflineTranslationModel.selectedKey) private var selected = OfflineTranslationModel.gemma.rawValue
    @AppStorage(AITranslationSettings.styleKey) private var styleID = AITranslationStyle.standardID
    @AppStorage(AITranslationSettings.customStylesKey) private var customStyles = Data()
    // Redraws the choices when a download ends.
    @ObservedObject private var gemma = DownloadedModelStore.translation
    @ObservedObject private var plamoSmall = DownloadedModelStore.plamoSmall
    @ObservedObject private var plamoLarge = DownloadedModelStore.plamoLarge
    @State private var sheet: TranslationModelSheet?
    /// The model to go back to when the one that was chosen instead is not downloaded after all.
    @State private var previous: OfflineTranslationModel?

    private var choice: OfflineTranslationModel { OfflineTranslationModel(rawValue: selected) ?? .gemma }

    var body: some View {
        // Read here so that a change in the settings page draws the choices again.
        let _ = (aiEnabled, consented, provider, offlineEnabled, customStyles)
        LabeledContent("翻译引擎") {
            Picker("翻译引擎", selection: Binding(get: { ModelTranslation.engine }, set: { chooseEngine($0) })) {
                Text("系统翻译").tag(ModelTranslation.Engine.system)
                Text("AI 接口").tag(ModelTranslation.Engine.api)
                Text("离线模型").tag(ModelTranslation.Engine.offline)
            }
            .labelsHidden()
            .accessibilityIdentifier("reader.translation.engine")
        }
        .sheet(item: $sheet, onDismiss: restore) { TranslationModelSheetView(page: $0) }
        switch ModelTranslation.engine {
        case .system: EmptyView()
        case .api:
            Picker("提示词风格", selection: $styleID) {
                ForEach(AITranslationSettings.allStyles) { Text($0.displayName).tag($0.id) }
            }
            .accessibilityIdentifier("reader.translation.ai.style")
            Button { sheet = .api } label: {
                PanelLinkLabel(title: "接口与模型", value: AITranslationSettings.configuration?.model ?? "")
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("reader.translation.ai.settings")
        case .offline: EmptyView()
        }
        LabeledContent("离线模型") {
            Picker("离线模型", selection: Binding(get: { choice }, set: { chooseModel($0) })) {
                ForEach(OfflineTranslationModel.allCases) { model in
                    Text(verbatim: DownloadedModelStore.title(model.model)).tag(model)
                }
            }
            .labelsHidden()
            .accessibilityIdentifier("reader.translation.offline.model")
        }
        Button { sheet = .offline } label: { PanelLinkLabel(title: "下载与管理离线模型") }
            .buttonStyle(.plain)
            .accessibilityIdentifier("reader.translation.offline.settings")
    }

    private func chooseEngine(_ engine: ModelTranslation.Engine) {
        switch engine {
        case .system: ModelTranslation.engine = .system
        case .api:
            if consented && AITranslationSettings.configuration != nil { ModelTranslation.engine = .api } else { sheet = .api }
        case .offline:
            if choice.isInstalled { useOffline() } else { sheet = .offline }
        }
    }

    /// Choosing a model that is there also translates with it.
    private func chooseModel(_ model: OfflineTranslationModel) {
        guard model != choice else { return }
        let former = choice
        selected = model.rawValue
        former.releaseEngine()
        if model.isInstalled {
            useOffline()
        } else {
            previous = former
            sheet = .offline
        }
    }

    private func useOffline() {
        if !choice.isPlamo { OfflineLanguageModel.shared.forgetFailures() }
        ModelTranslation.engine = .offline
    }

    private func restore() {
        if let previous, previous.isInstalled, choice.store.state == .missing { selected = previous.rawValue }
        previous = nil
    }
}

/// A row of the reader's options that opens a page.
struct PanelLinkLabel: View {
    let title: LocalizedStringKey
    var value = ""

    var body: some View {
        LabeledContent(title) {
            HStack(spacing: 6) {
                Text(verbatim: value).lineLimit(1).truncationMode(.middle)
                Image(systemName: "chevron.right").font(.caption.weight(.semibold)).accessibilityHidden(true)
            }
        }
        .contentShape(.rect)
    }
}

/// The settings pages that the reader's translation options open.
enum TranslationModelSheet: String, Identifiable {
    case api, offline, comicText, hayaiText
    var id: String { rawValue }
}

struct TranslationModelSheetView: View {
    let page: TranslationModelSheet
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Group {
                switch page {
                case .api: AITranslationSettingsView()
                case .offline: OfflineTranslationSettingsView()
                case .comicText: ComicTextSettingsView()
                case .hayaiText: HayaiTextSettingsView()
                }
            }
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } }
            }
        }
    }
}

/// The reader panel's choice of what reads the pages of some languages: the system or a downloaded model. Choosing a
/// model that is not there opens its download.
struct RecognitionModelPicker: View {
    let title: LocalizedStringKey
    let identifier: String
    let page: TranslationModelSheet
    @Binding var enabled: Bool
    @ObservedObject var store: DownloadedModelStore
    @State private var sheet: TranslationModelSheet?

    var body: some View {
        LabeledContent(title) {
            Picker(title, selection: Binding(
                get: { enabled && store.state == .installed },
                set: { on in
                    enabled = on
                    if on, store.state != .installed { sheet = page }
                })) {
                Text("系统识别").tag(false)
                Text(verbatim: DownloadedModelStore.title(store.model)).tag(true)
            }
            .labelsHidden()
            .accessibilityIdentifier(identifier)
        }
        .sheet(item: $sheet) { TranslationModelSheetView(page: $0) }
    }
}

/// Settings → Translation → Offline model: the language models that translate on the device, one of them at a time.
struct OfflineTranslationSettingsView: View {
    @AppStorage(OfflineTranslationModel.selectedKey) private var selected = OfflineTranslationModel.gemma.rawValue

    var body: some View {
        let choice = OfflineTranslationModel(rawValue: selected) ?? .gemma
        OfflineModelForm(choice: choice, selection: $selected).id(choice)
            .onChange(of: selected) { oldValue, newValue in
                let old = OfflineTranslationModel(rawValue: oldValue) ?? .gemma
                let new = OfflineTranslationModel(rawValue: newValue) ?? .gemma
                if old != new { old.releaseEngine() }
            }
    }
}

/// The page for the chosen model, whose download it watches.
private struct OfflineModelForm: View {
    let choice: OfflineTranslationModel
    @Binding var selection: String
    @AppStorage(OfflineTranslationSettings.enabledKey) private var enabled = false
    @ObservedObject private var store: DownloadedModelStore
    @State private var deleting = false
    @State private var licensing: DownloadedModel.Host?

    init(choice: OfflineTranslationModel, selection: Binding<String>) {
        self.choice = choice
        _selection = selection
        store = choice.store
    }

    var body: some View {
        Form {
            Section {
                Toggle("使用离线模型翻译", isOn: Binding(
                    get: { enabled && store.state == .installed },
                    set: { on in
                        if on, !choice.isPlamo { OfflineLanguageModel.shared.forgetFailures() }
                        ModelTranslation.engine = on ? .offline : .system
                    }))
                    .disabled(store.state != .installed)
                    .accessibilityIdentifier("settings.translation.offline.enabled")
            } footer: {
                Text("漫画和小说的文字只在本机翻译，不会发送到网络。开启后不再使用系统翻译或 AI 接口；作品词库同样生效。")
            }
            Section {
                Picker("离线模型", selection: $selection) {
                    ForEach(OfflineTranslationModel.allCases) { model in
                        Text(verbatim: model.model.name).tag(model.rawValue)
                    }
                }
                .pickerStyle(.inline)
                .labelsHidden()
                .accessibilityIdentifier("settings.translation.offline.model")
            } header: {
                Text("选择模型")
            } footer: {
                if choice.isPlamo {
                    Text("Built with PLaMo。整页一起翻译，体积比 Gemma 4 小。个人与非商业用途免费。")
                } else {
                    Text("通用语言模型，整页一起翻译，并参考前文。")
                }
            }
            DownloadedModelSection(store: store, identifier: "settings.translation.offline",
                                   isSupported: choice.isSupported,
                                   beforeDownload: choice.isPlamo ? { licensing = $0 } : nil,
                                   deleting: $deleting) {
                Text("只在 Wi-Fi 下下载，离开应用后会继续。翻译时会占用较多内存并增加耗电，应用退到后台时暂停。")
            }
        }
        .navigationTitle("离线模型")
        .navigationBarTitleDisplayMode(.inline)
        .alert("删除离线模型？", isPresented: $deleting) {
            Button("取消", role: .cancel) {}
            Button("删除", role: .destructive) { store.delete() }
        } message: {
            Text("之后需要重新下载才能离线翻译。已翻译的小说章节会保留。")
        }
        .sheet(item: $licensing) { host in
            ModelLicenseSheet(name: choice.model.name) { store.download(from: host) }
        }
    }
}

/// PLaMo's license, which has to be accepted before the download, as on Android.
private struct ModelLicenseSheet: View {
    let name: String
    let accept: () -> Void
    @Environment(\.dismiss) private var dismiss

    private static let license = Bundle.main.url(forResource: "PLAMO_COMMUNITY_LICENSE", withExtension: "txt")
        .flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? ""

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    Text("请阅读该模型的许可协议。下载即表示同意遵守这些条款；商业用途另有条件，例如须事先登记。")
                    Text(verbatim: Self.license).font(.footnote).textSelection(.enabled)
                }
                .padding()
            }
            .navigationTitle(Text(verbatim: name))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("同意并下载") {
                        dismiss()
                        accept()
                    }
                    .disabled(Self.license.isEmpty)
                    .accessibilityIdentifier("settings.translation.offline.license.accept")
                }
            }
        }
    }
}

/// The settings section of a model: its size and page, and its download or removal. [deleting] asks to confirm.
struct DownloadedModelSection<Footer: View>: View {
    @ObservedObject var store: DownloadedModelStore
    let identifier: String
    var isSupported = true
    /// Called instead of the download, which it starts itself, such as after a license is accepted.
    var beforeDownload: ((DownloadedModel.Host) -> Void)?
    @Binding var deleting: Bool
    @ViewBuilder let footer: Footer

    var body: some View {
        Section {
            LabeledContent(store.model.name) { Text(DownloadedModelStore.format(store.model.size)) }
            status
            if let error = store.error {
                Label(error, systemImage: "exclamationmark.triangle").font(.footnote).foregroundStyle(.red)
            }
            ForEach(store.model.pages, id: \.url) { page in
                Link(destination: page.url) { Text("模型说明：\(page.title)") }
            }
        } header: {
            Text("模型")
        } footer: {
            footer
        }
    }

    @ViewBuilder private var status: some View {
        switch store.state {
        case .missing:
            if isSupported {
                ForEach(DownloadedModel.Host.allCases) { host in
                    Button("从 \(host.rawValue) 下载", systemImage: "arrow.down.circle") {
                        if let beforeDownload { beforeDownload(host) } else { store.download(from: host) }
                    }
                        .accessibilityIdentifier("\(identifier).download.\(host.rawValue)")
                }
            } else {
                Text("此设备内存不足，无法运行离线模型。").foregroundStyle(.secondary)
            }
        case .downloading(let percent):
            VStack(alignment: .leading, spacing: 8) {
                Text("正在下载 \(percent)%")
                ProgressView(value: Double(percent), total: 100)
            }
            Button("取消下载", role: .destructive) { store.cancel() }
        case .verifying:
            HStack {
                Text("正在校验…")
                Spacer()
                ProgressView()
            }
        case .installed:
            Label("已下载", systemImage: ChapterOfflineMark.downloaded.icon).foregroundStyle(.secondary)
            Button("删除模型", role: .destructive) { deleting = true }
                .accessibilityIdentifier("\(identifier).delete")
        }
    }
}
