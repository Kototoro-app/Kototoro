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
        case .offline: OfflineTranslator()
        }
    }

    /// A value that changes when anything affecting the translations does.
    static var signature: String {
        engine == .offline ? "offline|\(OfflineTranslationModel.id)" : AITranslationSettings.signature
    }

    /// A short, stable tag for cache keys; empty for the system translator.
    static var cacheTag: String {
        engine == .offline ? "offline-\(OfflineTranslationModel.id)" : AITranslationSettings.cacheTag
    }
}

/// The reader panel's choice between the translators that are set up in Settings.
struct TranslationEngineControls: View {
    @AppStorage(AITranslationSettings.enabledKey) private var aiEnabled = false
    @AppStorage(AITranslationSettings.consentKey) private var consented = false
    @AppStorage(OfflineTranslationSettings.enabledKey) private var offlineEnabled = false
    @AppStorage(AITranslationSettings.styleKey) private var styleID = AITranslationStyle.standardID
    @AppStorage(AITranslationSettings.customStylesKey) private var customStyles = Data()

    var body: some View {
        let hasAPI = consented && AITranslationSettings.configuration != nil
        let hasOffline = OfflineTranslationModel.isInstalled
        if hasAPI || hasOffline {
            LabeledContent("翻译引擎") {
                Picker("翻译引擎", selection: Binding(
                    get: { ModelTranslation.engine }, set: { ModelTranslation.engine = $0 })) {
                    Text("系统翻译").tag(ModelTranslation.Engine.system)
                    if hasAPI { Text("AI 接口").tag(ModelTranslation.Engine.api) }
                    if hasOffline { Text("离线模型").tag(ModelTranslation.Engine.offline) }
                }
                .labelsHidden()
                .accessibilityIdentifier("reader.translation.engine")
            }
            if ModelTranslation.engine == .api {
                Picker("提示词风格", selection: $styleID) {
                    ForEach(AITranslationSettings.allStyles) { Text($0.displayName).tag($0.id) }
                }
                .accessibilityIdentifier("reader.translation.ai.style")
            }
        } else {
            Text("在「设置 → 翻译」配置 AI 接口或下载离线模型后，可以改用它们翻译。")
                .font(.caption).foregroundStyle(.secondary)
        }
    }
}

/// Settings → Translation → Offline model: the language model that translates on the device.
struct OfflineTranslationSettingsView: View {
    @AppStorage(OfflineTranslationSettings.enabledKey) private var enabled = false
    @ObservedObject private var store = DownloadedModelStore.translation
    @State private var deleting = false

    var body: some View {
        Form {
            Section {
                Toggle("使用离线模型翻译", isOn: Binding(
                    get: { enabled && store.state == .installed },
                    set: { on in
                        if on { OfflineLanguageModel.shared.forgetFailures() }
                        ModelTranslation.engine = on ? .offline : .system
                    }))
                    .disabled(store.state != .installed)
                    .accessibilityIdentifier("settings.translation.offline.enabled")
            } footer: {
                Text("漫画和小说的文字只在本机翻译，不会发送到网络。开启后不再使用系统翻译或 AI 接口；作品词库同样生效。")
            }
            DownloadedModelSection(store: store, identifier: "settings.translation.offline",
                                   isSupported: OfflineTranslationModel.isSupported, deleting: $deleting) {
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
    }
}

/// The settings section of a model: its size and page, and its download or removal. [deleting] asks to confirm.
struct DownloadedModelSection<Footer: View>: View {
    @ObservedObject var store: DownloadedModelStore
    let identifier: String
    var isSupported = true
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
                    Button("从 \(host.rawValue) 下载", systemImage: "arrow.down.circle") { store.download(from: host) }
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
            Label("已下载", systemImage: "checkmark.circle").foregroundStyle(.green)
            Button("删除模型", role: .destructive) { deleting = true }
                .accessibilityIdentifier("\(identifier).delete")
        }
    }
}
