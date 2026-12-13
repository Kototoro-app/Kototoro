#if canImport(KototoroLanPakeNative)
import Combine
import Foundation
@preconcurrency import KototoroShared
import Network

/** One foreground pairing screen owns this object. Discovery never approves or starts a sync. */
@MainActor
final class IosLanPairingFlow: ObservableObject {
    enum Stage: Equatable {
        case idle, browsing, preparing, inviting, connecting, confirm, paired, failed, expired
    }

    @Published private(set) var stage: Stage = .idle
    @Published private(set) var nearby: [IosLanNearbyInvite] = []
    @Published private(set) var invitation: IosLanInvitation?
    @Published private(set) var invitationPort: NWEndpoint.Port?
    @Published private(set) var peerToConfirm: IosLanPairIdentity?
    @Published private(set) var approvedPins: [String] = []
    @Published private(set) var savedPeer: IosLanPairIdentity?
    @Published private(set) var inviteAttemptFailed = false

    private let trust: IosLanPeerTrust
    private let local: IosLanPairIdentity
    private let queue = DispatchQueue(label: "org.kototoro.lan.foreground.pairing")
    private var generation = UUID()
    private var service: IosLanPairing?
    private var browser: NWBrowser?
    private var listener: NWListener?
    private var connection: IosNativeLanPairing?
    private var operation: Task<Void, Never>?
    private var expiry: Task<Void, Never>?
    private var reply: IosLanPairingReply?

    init(trust: IosLanPeerTrust, deviceLabel: String) throws {
        self.trust = trust
        local = trust.pairingIdentity(name: deviceLabel)
        approvedPins = try trust.approvedPeers()
    }

    func startBrowsing(on interface: NWInterface) {
        close(to: .browsing)
        let current = generation
        do {
            let found = try IosLanBonjourDiscovery.browser(interface: interface, found: { [weak self] items in
                Task { @MainActor in
                    guard let self, self.generation == current, self.stage == .browsing else { return }
                    self.nearby = items
                }
            }, state: { [weak self] state in
                if case .failed = state {
                    Task { @MainActor in
                        guard let self, self.generation == current else { return }
                        self.close(to: .failed)
                    }
                }
            })
            browser = found
            found.start(queue: queue)
            expiry = Task { [weak self] in
                do { try await Task.sleep(for: .seconds(60)) } catch { return }
                guard let self, self.generation == current, self.stage == .browsing else { return }
                self.close(to: .expired)
            }
        } catch { close(to: .failed) }
    }

    func showInvitation(host: NWEndpoint.Host, interface: NWInterface) {
        close(to: .preparing)
        guard IosLanOnLink.owns(host, on: interface) else { close(to: .failed); return }
        let current = generation
        let pending = IosLanPairing()
        service = pending
        operation = Task { [weak self] in
            do {
                let invite = try await pending.invitation()
                guard let self, self.generation == current, !Task.isCancelled else {
                    try? await pending.dismissInvitation()
                    return
                }
                let socket = try IosLanBonjourDiscovery.advertisedListener(
                    invitationId: invite.discoveryId, host: host, interface: interface
                ) { [weak self] connection in
                    Task { @MainActor in
                        guard let self, self.generation == current, self.stage == .inviting,
                              self.connection == nil else { connection.cancel(); return }
                        self.respond(on: connection, with: pending, current: current)
                    }
                }
                socket.stateUpdateHandler = { [weak self, weak socket] state in
                    Task { @MainActor in
                        guard let self, self.generation == current else { return }
                        switch state {
                        case .ready:
                            guard let port = socket?.port, port != .any else { self.close(to: .failed); return }
                            self.invitation = invite
                            self.invitationPort = port
                            self.stage = .inviting
                        case .failed: self.close(to: .failed)
                        default: break
                        }
                    }
                }
                self.listener = socket
                socket.start(queue: self.queue)
                self.expiry = Task { [weak self] in
                    do { try await Task.sleep(for: .seconds(300)) } catch { return }
                    guard let self, self.generation == current else { return }
                    self.close(to: .expired)
                }
            } catch {
                guard let self, self.generation == current else { return }
                self.close(to: .failed)
            }
        }
    }

    func pair(_ selected: IosLanNearbyInvite, code: String) {
        guard Self.valid(code: code), stage == .browsing,
              nearby.contains(where: { $0.id == selected.id && $0.endpoint == selected.endpoint &&
                  $0.interface == selected.interface }) else { return }
        initiate(.code(id: selected.id, digits: code)) { try await IosLanBonjourDiscovery.resolve(selected) }
    }

    /** Use this after the caller obtains the invitation text. It must match a discovered or manual ID. */
    func pair(_ selected: IosLanNearbyInvite, qrText: String) {
        guard Self.qrId(qrText) == selected.id, stage == .browsing,
              nearby.contains(where: { $0.id == selected.id && $0.endpoint == selected.endpoint &&
                  $0.interface == selected.interface }) else { return }
        initiate(.qr(qrText)) { try await IosLanBonjourDiscovery.resolve(selected) }
    }

    func pairManually(id: String, code: String, address: String, port: UInt16, interface: NWInterface) {
        guard Self.valid(code: code), let endpoint = IosLanBonjourDiscovery.manual(
            id: id, address: address, port: port, interface: interface
        ) else { close(to: .failed); return }
        initiate(.code(id: id, digits: code)) { endpoint }
    }

    func decide(approve: Bool) {
        guard stage == .confirm, let reply else { return }
        self.reply = nil
        peerToConfirm = nil
        stage = .connecting
        reply.accepted(approved: approve)
    }

    func stop() { close(to: .idle) }

    func forget(_ peer: String) throws {
        try trust.forget(peer)
        approvedPins = try trust.approvedPeers()
    }

    private enum Credential {
        case code(id: String, digits: String), qr(String)
    }

    private func initiate(_ credential: Credential,
                          endpoint: @escaping () async throws -> IosLanResolvedInvite) {
        close(to: .connecting)
        let current = generation
        operation = Task { [weak self] in
            do {
                let address = try await endpoint()
                guard let self, self.generation == current, !Task.isCancelled else { return }
                let connection = try IosNativeLanPairing.dial(host: address.host, port: address.port,
                                                              interface: address.interface)
                try await self.exchange(credential, on: connection, current: current)
            } catch {
                guard let self, self.generation == current else { return }
                self.close(to: .failed)
            }
        }
    }

    private func exchange(_ credential: Credential, on connection: IosNativeLanPairing, current: UUID) async throws {
        self.connection = connection
        let pending = IosLanPairing()
        let pipe = IosNativeLanPairingPipe(connection)
        let consent = consent(for: current)
        let grant: IosLanPeerGrant?
        switch credential {
        case let .code(id, digits):
            grant = try await pending.pairWithCode(discoveryId: id, code: digits, local: local, pipe: pipe, consent: consent)
        case .qr(let text):
            grant = try await pending.pairWithQr(text: text, local: local, pipe: pipe, consent: consent)
        }
        guard generation == current, !Task.isCancelled else { return }
        try finish(grant)
    }

    private func respond(on connection: IosNativeLanPairing, with pending: IosLanPairing, current: UUID) {
        self.connection = connection
        inviteAttemptFailed = false
        stage = .connecting
        operation = Task { [weak self] in
            guard let self else { connection.cancel(); return }
            let grant: IosLanPeerGrant?
            do {
                grant = try await pending.respond(local: self.local, pipe: IosNativeLanPairingPipe(connection),
                                                  consent: self.consent(for: current))
            } catch { grant = nil }
            guard self.generation == current, !Task.isCancelled else { return }
            if let grant {
                do { try self.finish(grant) }
                catch { self.close(to: .failed) }
            } else {
                self.connection = nil
                self.reply?.accepted(approved: false)
                self.reply = nil
                self.peerToConfirm = nil
                self.inviteAttemptFailed = true
                self.stage = .inviting
            }
        }
    }

    private func finish(_ grant: IosLanPeerGrant?) throws {
        guard let grant else { close(to: .failed); return }
        try trust.approve(grant)
        approvedPins = try trust.approvedPeers()
        close(to: .paired)
        savedPeer = grant.peer
    }

    private func consent(for generation: UUID) -> IosLanPairingConsent {
        ForegroundLanConsent { [weak self] peer, reply in
            guard let self, self.generation == generation, self.stage == .connecting, self.reply == nil else {
                reply.accepted(approved: false); return
            }
            self.peerToConfirm = peer
            self.reply = reply
            self.stage = .confirm
        }
    }

    private func close(to final: Stage) {
        generation = UUID() // Disqualify all late browser, socket and Kotlin callbacks.
        operation?.cancel()
        operation = nil
        expiry?.cancel()
        expiry = nil
        browser?.cancel()
        browser = nil
        listener?.cancel()
        listener = nil
        connection?.cancel()
        connection = nil
        reply?.accepted(approved: false)
        reply = nil
        if let service { Task { try? await service.dismissInvitation() } }
        service = nil
        nearby = []
        invitation = nil
        invitationPort = nil
        peerToConfirm = nil
        savedPeer = nil
        inviteAttemptFailed = false
        stage = final
    }

    private static func valid(code: String) -> Bool {
        code.utf8.count == 6 && code.utf8.allSatisfy { (48...57).contains($0) }
    }

    static func qrId(_ text: String) -> String? {
        let prefix = "kototoro-lan:v1:"
        guard text.utf8.count == prefix.utf8.count + 65, text.hasPrefix(prefix) else { return nil }
        let fields = text.dropFirst(prefix.count).split(separator: ":")
        guard fields.count == 2, fields.allSatisfy({ $0.utf8.count == 32 &&
              $0.utf8.allSatisfy { (48...57).contains($0) || (97...102).contains($0) } }) else { return nil }
        return String(fields[0])
    }

    #if LAN_TLS_LOOPBACK_TEST
    func fixturePair(port: NWEndpoint.Port, id: String, method: String, input: String) {
        close(to: .connecting)
        let current = generation
        operation = Task { [weak self] in
            guard let self else { return }
            do {
                let credential: Credential = method == "QR" ? .qr("kototoro-lan:v1:\(id):\(input)") :
                    .code(id: id, digits: input)
                try await self.exchange(credential, on: .loopbackDial(port: port), current: current)
            } catch {
                guard self.generation == current else { return }
                self.close(to: .failed)
            }
        }
    }
    #endif
}

private final class ForegroundLanConsent: IosLanPairingConsent {
    private let show: @MainActor (IosLanPairIdentity, IosLanPairingReply) -> Void
    init(show: @escaping @MainActor (IosLanPairIdentity, IosLanPairingReply) -> Void) { self.show = show }

    func approve(peer: IosLanPairIdentity, reply: IosLanPairingReply) {
        Task { @MainActor in show(peer, reply) }
    }
}
#endif
