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
                    LabeledContent("设备指纹", value: "…\(pin.suffix(12))")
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
