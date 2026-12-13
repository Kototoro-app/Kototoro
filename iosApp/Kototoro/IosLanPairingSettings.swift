#if LAN_SYNC_EXPERIMENTAL_UI && canImport(KototoroLanPakeNative)
import CoreImage
import CoreImage.CIFilterBuiltins
import Network
import SwiftUI

/** Opt-in development build only. This does not start LAN sync or modify Drive. */
struct IosLanPairingSettings: View {
    @Environment(\.scenePhase) private var phase
    @State private var coordinator: IosLanPairingFlow?
    @State private var loadFailed = false

    var body: some View {
        Group {
            if let coordinator {
                LanPairingControls(flow: coordinator)
            } else {
                Form {
                    Section {
                        Button("开始配对设置") {
                            do {
                                coordinator = try IosLanPairingFlow(trust: IosLanPeerTrust(), deviceLabel: "Kototoro iOS")
                                loadFailed = false
                            } catch { loadFailed = true }
                        }
                    } footer: {
                        Text(loadFailed ? "无法读取本机设备身份。请确认设备已解锁后再试。" : "在同一局域网配对设备。此功能不需要 Google 账号。")
                    }
                }
            }
        }
        .navigationTitle("局域网配对（实验）")
        .onChange(of: phase) { _, value in
            if value != .active { coordinator?.stop() }
        }
        .onDisappear { coordinator?.stop() }
    }
}

private struct LanPairingControls: View {
    @ObservedObject var flow: IosLanPairingFlow
    @Environment(\.scenePhase) private var phase
    @State private var monitor: NWPathMonitor?
    @State private var interfaces: [NWInterface] = []
    @State private var selected: NWInterface?
    @State private var code = ""
    @State private var qrText = ""
    @State private var manualId = ""
    @State private var manualHost = ""
    @State private var manualPort = ""
    @State private var forgetError = false

    var body: some View {
        Form {
            Section("连接方式") {
                Picker("局域网接口", selection: $selected) {
                    Text("请选择").tag(nil as NWInterface?)
                    ForEach(interfaces, id: \.index) { interface in
                        Text(interface.type == .wifi ? "Wi-Fi（\(interface.name)）" : "以太网（\(interface.name)）")
                            .tag(Optional(interface))
                    }
                }
                if let selected {
                    Button("显示配对码和二维码") {
                        guard let host = IosLanOnLink.localHost(on: selected) else { return }
                        flow.showInvitation(host: host, interface: selected)
                    }
                    Button("查找附近设备") { flow.startBrowsing(on: selected) }
                }
                if flow.stage != .idle { Button("结束配对", role: .cancel) { reset() } }
            }

            if flow.stage == .inviting, let invitation = flow.invitation {
                Section("在另一台设备上输入配对码，或扫描二维码") {
                    Text(invitation.code).font(.system(.largeTitle, design: .monospaced)).textSelection(.disabled).privacySensitive()
                        .accessibilityLabel("配对码 \(invitation.code.map(String.init).joined(separator: " "))")
                    if let image = qrImage(invitation.qrText) {
                        Image(decorative: image, scale: 1)
                            .interpolation(.none).resizable().scaledToFit()
                            .frame(maxWidth: 180, maxHeight: 180)
                            .padding(12).background(.white).privacySensitive().accessibilityHidden(true)
                    }
                    if let pin = flow.invitationPort, let selected,
                       case .ipv4(let ip)? = IosLanOnLink.localHost(on: selected) {
                        DisclosureGroup("手动连接信息") {
                            Text("地址：\(ip.rawValue.map(String.init).joined(separator: ".")):\(pin.rawValue)")
                            Text("邀请编号：\(invitation.discoveryId)").textSelection(.enabled)
                        }
                    }
                    if flow.inviteAttemptFailed { Text("对方未完成本次配对，可以再试。").foregroundStyle(.secondary) }
                }
            }

            if flow.stage == .browsing {
                Section("附近设备") {
                    if flow.nearby.isEmpty { Text("正在查找附近的邀请…").foregroundStyle(.secondary) }
                    TextField("6 位配对码", text: $code)
                        .keyboardType(.numberPad).textContentType(.oneTimeCode)
                    ForEach(flow.nearby, id: \.id) { invite in
                        Button("连接 …\(invite.id.suffix(6))") {
                            flow.pair(invite, code: code)
                            clearSecrets()
                        }
                        .disabled(!validCode)
                    }
                    SecureField("或输入二维码内容", text: $qrText)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                    if let id = IosLanPairingFlow.qrId(qrText), let invite = flow.nearby.first(where: { $0.id == id }) {
                        Button("使用二维码内容配对") {
                            flow.pair(invite, qrText: qrText)
                            clearSecrets()
                        }
                    }
                }
            }

            if let selected, [.idle, .browsing, .failed, .expired].contains(flow.stage) {
                Section("手动连接") {
                    TextField("IPv4 地址", text: $manualHost).keyboardType(.numbersAndPunctuation)
                    TextField("端口", text: $manualPort).keyboardType(.numberPad)
                    TextField("邀请编号", text: $manualId).textInputAutocapitalization(.never).autocorrectionDisabled()
                    if flow.stage != .browsing {
                        TextField("6 位配对码", text: $code)
                            .keyboardType(.numberPad).textContentType(.oneTimeCode)
                    }
                    Button("使用地址配对") {
                        guard let port = UInt16(manualPort) else { return }
                        flow.pairManually(id: manualId, code: code, address: manualHost, port: port, interface: selected)
                        clearSecrets()
                    }
                    .disabled(!validCode || manualId.utf8.count != 32 || UInt16(manualPort) == nil)
                }
            }

            if let peer = flow.peerToConfirm, flow.stage == .confirm {
                Section("确认设备") {
                    Text(peer.name)
                    Text(peer.certificateSha256).font(.system(.caption, design: .monospaced))
                    Button("信任并配对") { flow.decide(approve: true) }
                    Button("拒绝", role: .cancel) { flow.decide(approve: false) }
                }
            }

            Section("已配对设备") {
                if flow.approvedPins.isEmpty { Text("暂无已配对设备").foregroundStyle(.secondary) }
                ForEach(flow.approvedPins, id: \.self) { pin in
                    LabeledContent("设备编号", value: String(pin.prefix(12)))
                        .swipeActions {
                            Button("忘记", role: .destructive) {
                                do { try flow.forget(pin) }
                                catch { forgetError = true }
                            }
                        }
                }
                if forgetError { Text("未能保存撤销，请重试。").foregroundStyle(.secondary) }
            }

            switch flow.stage {
            case .preparing, .connecting:
                ProgressView("正在建立安全连接…")
            case .paired:
                Text("已配对：\(flow.savedPeer?.name ?? "")")
            case .failed:
                Text("未完成配对。请检查验证码、设备网络和系统局域网权限。")
            case .expired:
                Text("本次查找或邀请已结束，请重新开始。")
            default:
                EmptyView()
            }
        }
        .task { startMonitor() }
        .onDisappear { stopMonitor() }
        .onChange(of: selected) { _, _ in reset() }
        .onChange(of: phase) { _, value in
            if value == .active { startMonitor() }
            else { stopMonitor() }
        }
    }

    private var validCode: Bool {
        code.utf8.count == 6 && code.utf8.allSatisfy { (48...57).contains($0) }
    }

    private func clearSecrets() {
        code = ""
        qrText = ""
    }

    private func reset() {
        clearSecrets()
        manualId = ""
        manualHost = ""
        manualPort = ""
        flow.stop()
    }

    private func startMonitor() {
        guard monitor == nil, phase == .active else { return }
        let monitor = NWPathMonitor()
        self.monitor = monitor
        monitor.pathUpdateHandler = { path in
            let usable = path.availableInterfaces.filter { IosLanOnLink.localHost(on: $0) != nil }
            Task { @MainActor in
                guard self.monitor === monitor else { return }
                interfaces = usable
                if let selected, !usable.contains(selected) { self.selected = nil }
            }
        }
        monitor.start(queue: DispatchQueue(label: "org.kototoro.lan.settings.interface"))
    }

    private func stopMonitor() {
        monitor?.cancel()
        monitor = nil
        reset()
    }

    private func qrImage(_ text: String) -> CGImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        guard let image = filter.outputImage else { return nil }
        return CIContext().createCGImage(image, from: image.extent)
    }
}
#endif

#if LAN_SYNC_EXPERIMENTAL_UI
import KototoroShared
import Network
import SwiftUI

/** Foreground reconnect is independent of the optional native pairing module. */
struct IosLanSyncSettings: View {
    @ObservedObject var model: LibraryModel
    @ObservedObject var sources = SourcesModel.shared
    @Environment(\.scenePhase) private var phase

    @State private var trust: IosLanPeerTrust?
    @State private var peers: [String] = []
    @State private var peer: String?
    @State private var confirmingForget = false
    @State private var interfaces: [NWInterface] = []
    @State private var selected: NWInterface?
    @State private var monitor: NWPathMonitor?
    @State private var address = ""
    @State private var port = ""
    @State private var listening: String?
    @State private var job: Task<Void, Never>?
    @State private var generation = UUID()
    @State private var report: IosLanProgressReport?
    @State private var message: String?

    var body: some View {
        Form {
            deviceSection
            if let peer, let trust, let library = model.library {
                connectionSection(peer: peer, trust: trust, library: library)
            }
            if let report {
                Text("同步完成：更新 \(report.changed) 条，未匹配 \(report.skipped) 条。")
            }
            if let message { Text(message).foregroundStyle(.secondary) }
        }
        .navigationTitle("已配对设备（实验）")
        .confirmationDialog("忘记所选设备？", isPresented: $confirmingForget, titleVisibility: .visible) {
            Button("忘记设备", role: .destructive) {
                guard let trust, let peer else { return }
                do {
                    try trust.forget(peer)
                    peers = try trust.approvedPeers()
                    self.peer = nil
                    report = nil
                } catch { message = "无法保存撤销，请重试。" }
            }
        } message: {
            Text("再次同步前，需要重新配对。")
        }
        .task {
            do {
                let current = try IosLanPeerTrust()
                peers = try current.approvedPeers()
                trust = current
            } catch { message = "无法读取设备身份，请确认设备已解锁。" }
            startMonitor()
        }
        .onChange(of: peer) { _, _ in stop(); report = nil; message = nil }
        .onChange(of: selected?.index) { _, _ in stop(); report = nil }
        .onChange(of: phase) { _, value in
            if value == .active { startMonitor() }
            else if value == .background { disappear() }
        }
        .onDisappear { disappear() }
    }

    private var deviceSection: some View {
        Section("已配对设备") {
            if let trust { LabeledContent("本机编号", value: trust.localLabel) }
            if peers.isEmpty {
                Text("暂无已配对设备。请先在「局域网配对」中配对。").foregroundStyle(.secondary)
            } else {
                Picker("选择设备", selection: $peer) {
                    Text("请选择").tag(nil as String?)
                    ForEach(peers, id: \.self) { pin in
                        Text("设备 \(pin.prefix(12))").tag(Optional(pin))
                    }
                }
                .disabled(job != nil)
                if peer != nil && job == nil {
                    Button("忘记设备", role: .destructive) { confirmingForget = true }
                }
            }
        }
    }

    private func connectionSection(peer: String, trust: IosLanPeerTrust, library: IosLibrary) -> some View {
        Section {
            Picker("网络接口", selection: $selected) {
                Text("请选择").tag(nil as NWInterface?)
                ForEach(interfaces, id: \.index) { interface in
                    Text(interface.type == .wifi ? "Wi-Fi（\(interface.name)）" : "以太网（\(interface.name)）")
                        .tag(Optional(interface))
                }
            }
            .disabled(job != nil)

            if job != nil {
                if let listening {
                    LabeledContent("同步地址", value: listening)
                    Text("在另一台设备选择本机，再输入这个地址和端口。").foregroundStyle(.secondary)
                } else {
                    ProgressView("正在连接已配对设备…")
                }
                Button("取消同步", role: .cancel) { stop() }
            } else if let selected {
                Button("显示本机同步地址") {
                    run { ids, token in
                        try await IosLanReconnect.listen(trust: trust, peer: peer, interface: selected,
                            library: library, enabledOnlineSources: ids) { host, port in
                            guard generation == token else { return }
                            listening = "\(host):\(port)"
                        }
                    }
                }
                TextField("局域网 IPv4 地址", text: $address)
                    .keyboardType(.numbersAndPunctuation).textInputAutocapitalization(.never).autocorrectionDisabled()
                TextField("端口", text: $port).keyboardType(.numberPad)
                Button("同步阅读进度") {
                    guard let number = UInt16(port), number != 0 else { return }
                    let host = address
                    run { ids, _ in
                        try await IosLanReconnect.connect(trust: trust, peer: peer, address: host, port: number,
                            interface: selected, library: library, enabledOnlineSources: ids)
                    }
                }
                .disabled(address.isEmpty || UInt16(port) == nil || UInt16(port) == 0)
            } else if interfaces.isEmpty {
                Text("请连接 Wi-Fi 或以太网，再尝试同步。").foregroundStyle(.secondary)
            }
        } header: {
            Text("局域网连接")
        } footer: {
            Text("只与选定的已配对设备同步阅读进度，不需要登录 Google Drive。")
        }
    }

    private func run(
        _ operation: @escaping @MainActor ([String], UUID) async throws -> IosLanProgressReport
    ) {
        guard job == nil else { return }
        let token = UUID()
        let enabled = sources.sources.filter { $0.kind != "local" && sources.isEnabled($0) }.map(\.name)
        generation = token
        report = nil
        message = nil
        job = Task { @MainActor in
            defer {
                if generation == token { job = nil; listening = nil }
            }
            do {
                let result = try await operation(enabled, token)
                guard generation == token, !Task.isCancelled else { return }
                report = result
                if result.changed > 0 { await model.refresh() }
            } catch {
                guard generation == token, !Task.isCancelled else { return }
                message = "同步失败。请确认对方仍在等待、地址正确，并检查系统局域网权限。"
            }
        }
    }

    private func stop() {
        generation = UUID()
        job?.cancel()
        job = nil
        listening = nil
        address = ""
        port = ""
    }

    private func startMonitor() {
        guard phase == .active, monitor == nil else { return }
        let watcher = NWPathMonitor()
        monitor = watcher
        watcher.pathUpdateHandler = { path in
            let eligible = path.availableInterfaces.filter {
                if case .ipv4? = IosLanOnLink.localHost(on: $0) { return true }
                return false
            }
            Task { @MainActor in
                guard monitor === watcher else { return }
                interfaces = eligible
                if let selected, !eligible.contains(selected) { self.selected = nil }
                if selected == nil, eligible.count == 1 { selected = eligible.first }
            }
        }
        watcher.start(queue: DispatchQueue(label: "org.kototoro.lan.sync.interface"))
    }

    private func disappear() {
        monitor?.cancel()
        monitor = nil
        stop()
    }
}
#endif
