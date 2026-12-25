import SwiftUI

/// Settings → Translation → AI interface: the provider, key and model of the chat API that translates manga pages and
/// novels instead of the system translator.
struct AITranslationSettingsView: View {
    @AppStorage(AITranslationSettings.enabledKey) private var enabled = false
    @AppStorage(AITranslationSettings.consentKey) private var consented = false
    @AppStorage(AITranslationSettings.providerKey) private var provider = AITranslationSettings.defaultProvider
    @AppStorage(AITranslationSettings.customEndpointKey) private var endpoint = ""
    @AppStorage(AITranslationSettings.retryKey) private var retryEnabled = false
    @AppStorage(AITranslationSettings.headersKey) private var headers = ""
    @AppStorage(AITranslationSettings.styleKey) private var styleID = AITranslationStyle.standardID
    @State private var confirming = false
    @State private var test: TestState = .idle
    @State private var models: [String] = []
    @State private var fetchingModels = false
    @State private var modelError: String?

    private enum TestState: Equatable {
        case idle, running, ok(String), failed(String)
    }

    private var isCustom: Bool { provider == AITranslationProvider.custom }

    var body: some View {
        Form {
            Section {
                Toggle("使用 AI 接口翻译", isOn: Binding(
                    get: { enabled && consented },
                    set: { on in
                        if on && !consented { confirming = true } else { enabled = on }
                    }))
                    .accessibilityIdentifier("settings.translation.ai.enabled")
            } footer: {
                Text("开启后，漫画页面识别出的文字和小说章节正文会发送到下方配置的接口翻译，不再使用系统翻译。")
            }
            Section {
                Picker("提供商", selection: $provider) {
                    ForEach(AITranslationProvider.all) { Text($0.name).tag($0.id) }
                    Text("自定义").tag(AITranslationProvider.custom)
                }
                .accessibilityIdentifier("settings.translation.ai.provider")
                if isCustom {
                    TextField("接口地址", text: $endpoint, prompt: Text("https://example.com/v1"))
                        .textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
                        .accessibilityIdentifier("settings.translation.ai.endpoint")
                } else if let preset = AITranslationProvider.find(provider) {
                    LabeledContent("接口") { Text(preset.chatURL).font(.caption).foregroundStyle(.secondary) }
                    if let url = URL(string: preset.keyURL) { Link("获取 API Key", destination: url) }
                }
                // Keyed by provider so each keeps its own key and model.
                ProviderFields(provider: provider, models: $models, fetchingModels: $fetchingModels,
                               modelError: $modelError, endpoint: endpoint, headers: headers)
                    .id(provider)
                if isCustom {
                    TextField("自定义请求头", text: $headers, prompt: Text("Name: value，每行一个"), axis: .vertical)
                        .lineLimit(1...4).textInputAutocapitalization(.never).autocorrectionDisabled()
                        .accessibilityIdentifier("settings.translation.ai.headers")
                }
            } header: {
                Text("接口")
            } footer: {
                Text("支持 OpenAI 兼容的 chat/completions 接口。API Key 只保存在本机钥匙串里。")
            }
            Section {
                Toggle("自动重试翻译", isOn: $retryEnabled)
                    .accessibilityIdentifier("settings.translation.ai.retry")
            } footer: {
                Text("遇到临时故障时最多重试两次。服务商可能会对每次请求计费。")
            }
            Section {
                NavigationLink {
                    AITranslationStylePage()
                } label: {
                    LabeledContent("提示词风格") { Text(AITranslationSettings.style.displayName) }
                }
                .accessibilityIdentifier("settings.translation.ai.style")
            } footer: {
                Text("风格决定译文的语气，对漫画和小说都生效；可以保存自己的模板。")
            }
            Section {
                Button { runTest() } label: {
                    HStack {
                        Text("测试连接")
                        if test == .running { Spacer(); ProgressView() }
                    }
                }
                .disabled(AITranslationSettings.configuration == nil || test == .running)
                .accessibilityIdentifier("settings.translation.ai.test")
                switch test {
                case .ok(let text): Label(text, systemImage: "checkmark.circle").foregroundStyle(.green)
                case .failed(let message): Label(message, systemImage: "exclamationmark.triangle").foregroundStyle(.red)
                default: EmptyView()
                }
            }
        }
        .navigationTitle("AI 接口")
        .navigationBarTitleDisplayMode(.inline)
        .alert("发送文字到第三方接口？", isPresented: $confirming) {
            Button("取消", role: .cancel) {}
            Button("同意并开启") { consented = true; enabled = true }
        } message: {
            Text("翻译时，页面上识别出的文字或章节正文，以及作品词库中的相关词条，会发送到你所配置的接口，由其服务商按其条款处理。")
        }
    }

    private func runTest() {
        guard let configuration = AITranslationSettings.configuration else { return }
        test = .running
        Task {
            do {
                let target = NovelTranslationSettings.target(
                    UserDefaults.standard.string(forKey: NovelTranslationSettings.targetKey) ?? "")
                let text = try await AITranslationClient(configuration: configuration).test(target: target)
                test = .ok(text.isEmpty ? String(localized: "连接成功") : text)
            } catch {
                test = .failed(error.localizedDescription)
            }
        }
    }
}

/// The key and model of one provider.
private struct ProviderFields: View {
    let provider: String
    @Binding var models: [String]
    @Binding var fetchingModels: Bool
    @Binding var modelError: String?
    let endpoint: String
    let headers: String
    @AppStorage private var model: String
    @State private var apiKey: String

    init(provider: String, models: Binding<[String]>, fetchingModels: Binding<Bool>, modelError: Binding<String?>,
         endpoint: String, headers: String) {
        self.provider = provider
        _models = models; _fetchingModels = fetchingModels; _modelError = modelError
        self.endpoint = endpoint; self.headers = headers
        AITranslationSettings.replaceRetiredModel(provider)
        _model = AppStorage(wrappedValue: AITranslationProvider.find(provider)?.model ?? "",
                            AITranslationSettings.modelKey(provider))
        _apiKey = State(initialValue: AITranslationSettings.apiKey(provider))
    }

    var body: some View {
        SecureField("API Key", text: $apiKey)
            .textInputAutocapitalization(.never).autocorrectionDisabled()
            .onChange(of: apiKey) { _, key in AITranslationSettings.setAPIKey(key, provider: provider) }
            .accessibilityIdentifier("settings.translation.ai.key")
        TextField("模型", text: $model, prompt: Text("模型名称"))
            .textInputAutocapitalization(.never).autocorrectionDisabled()
            .accessibilityIdentifier("settings.translation.ai.model")
        HStack {
            Button { Task { await fetch() } } label: { Text(fetchingModels ? "正在获取…" : "获取模型列表") }
                .disabled(fetchingModels || AITranslationSettings.modelsURL(provider: provider, custom: endpoint) == nil)
            if !models.isEmpty {
                Spacer()
                Menu("选择") {
                    ForEach(models, id: \.self) { id in Button(id) { model = id } }
                }
            }
        }
        if let modelError { Text(modelError).font(.caption).foregroundStyle(.red) }
    }

    private func fetch() async {
        guard let url = AITranslationSettings.modelsURL(provider: provider, custom: endpoint) else { return }
        fetchingModels = true; modelError = nil
        defer { fetchingModels = false }
        do {
            models = try await AITranslationClient.models(
                url: url, apiKey: apiKey.trimmingCharacters(in: .whitespacesAndNewlines),
                headers: AITranslationSettings.headers(headers),
                bearerOnly: AITranslationProvider.find(provider) != nil)
            if models.isEmpty { modelError = String(localized: "接口没有返回模型") }
        } catch {
            modelError = error.localizedDescription
        }
    }
}

extension AITranslationStyle {
    /// Built-in names are localized; a reader's own keep what they typed.
    var displayName: String { builtIn ? String(localized: String.LocalizationValue(name)) : name }
}

/// The prompt styles: the built-in ones and any number of the reader's own templates.
struct AITranslationStylePage: View {
    @AppStorage(AITranslationSettings.styleKey) private var styleID = AITranslationStyle.standardID
    @State private var custom = AITranslationSettings.customStyles
    @State private var editing: AITranslationStyle?

    var body: some View {
        List {
            Section("预设") {
                ForEach(AITranslationStyle.builtIns) { row($0) }
            }
            Section {
                ForEach(custom) { style in
                    row(style)
                        .swipeActions {
                            Button("删除", role: .destructive) { remove(style) }
                            Button("编辑") { editing = style }.tint(.blue)
                        }
                }
                Button("新建模板", systemImage: "plus") {
                    editing = AITranslationStyle(id: UUID().uuidString, name: "", instructions: "", temperature: 0.3)
                }
                .accessibilityIdentifier("settings.translation.ai.newStyle")
            } header: {
                Text("我的模板")
            } footer: {
                Text("模板写给模型的翻译要求，例如语气、称呼、术语。输出格式的规则会自动补上。")
            }
        }
        .navigationTitle("提示词风格")
        .navigationBarTitleDisplayMode(.inline)
        .sheet(item: $editing) { style in
            AITranslationStyleEditor(style: style) { saved in
                if let index = custom.firstIndex(where: { $0.id == saved.id }) { custom[index] = saved } else { custom.append(saved) }
                AITranslationSettings.customStyles = custom
                styleID = saved.id
            }
        }
    }

    private func row(_ style: AITranslationStyle) -> some View {
        Button {
            styleID = style.id
        } label: {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(style.displayName).foregroundStyle(.primary)
                    Text(style.instructions.trimmingCharacters(in: .whitespacesAndNewlines))
                        .font(.caption).foregroundStyle(.secondary).lineLimit(2)
                }
                Spacer()
                if styleID == style.id { Image(systemName: "checkmark").foregroundStyle(.tint) }
            }
        }
        .accessibilityIdentifier("settings.translation.ai.style.\(style.id)")
    }

    private func remove(_ style: AITranslationStyle) {
        custom.removeAll { $0.id == style.id }
        AITranslationSettings.customStyles = custom
        if styleID == style.id { styleID = AITranslationStyle.standardID }
    }
}

private struct AITranslationStyleEditor: View {
    @State var style: AITranslationStyle
    var onSave: (AITranslationStyle) -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("名称", text: $style.name)
                        .accessibilityIdentifier("settings.translation.ai.style.name")
                }
                Section {
                    TextEditor(text: $style.instructions)
                        .frame(minHeight: 160)
                        .accessibilityIdentifier("settings.translation.ai.style.prompt")
                } header: {
                    Text("翻译要求")
                } footer: {
                    Text("留空时按「标准」翻译。")
                }
                Section {
                    LabeledContent("随机度") { Text(style.temperature.formatted(.number.precision(.fractionLength(1)))) }
                    Slider(value: $style.temperature, in: 0...1, step: 0.1)
                } footer: {
                    Text("越低越贴近原文，越高译文越灵活。")
                }
            }
            .navigationTitle("模板")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        var saved = style
                        saved.name = saved.name.trimmingCharacters(in: .whitespacesAndNewlines)
                        if saved.name.isEmpty { saved.name = String(localized: "自定义模板") }
                        onSave(saved)
                        dismiss()
                    }
                }
            }
        }
    }
}

/// The reader panel's share of the AI settings: the engine switch and the style, once the API is set up in Settings.
struct AITranslationReaderControls: View {
    @AppStorage(AITranslationSettings.enabledKey) private var enabled = false
    @AppStorage(AITranslationSettings.consentKey) private var consented = false
    @AppStorage(AITranslationSettings.styleKey) private var styleID = AITranslationStyle.standardID
    @AppStorage(AITranslationSettings.customStylesKey) private var customStyles = Data()

    var body: some View {
        if AITranslationSettings.configuration != nil, consented {
            Toggle("使用 AI 接口翻译", isOn: $enabled).accessibilityIdentifier("reader.translation.ai")
            if enabled {
                Picker("提示词风格", selection: $styleID) {
                    ForEach(AITranslationSettings.allStyles) { Text($0.displayName).tag($0.id) }
                }
                .accessibilityIdentifier("reader.translation.ai.style")
            }
        } else {
            Text("在「设置 → 翻译 → AI 接口」配置后，可以用 AI 翻译。")
                .font(.caption).foregroundStyle(.secondary)
        }
    }
}
