import Foundation
import KototoroShared
import Network
import Security

enum IosLanTrustError: Error {
    case invalidGrant, invalidRecord, limitReached, notApproved
    case keychain(OSStatus)
}

/** Nontransferable, independent of Drive/backup. No secret, address or display name is persisted. */
@MainActor
final class IosLanPeerTrust {
    private static let service = "org.kototoro.lan.trust.v1"
    private static let maximum = 32
    // Revocation reaches sessions opened through another instance for the same local identity.
    private static var sessions: [String: [String: [UUID: () -> Void]]] = [:]

    private let identity: SecIdentity
    private let localPin: String
    private let storage: any IosLanTrustPersistence

    convenience init() throws {
        try self.init(identity: IosLanDeviceIdentity.loadOrCreate())
    }

    convenience init(identity: SecIdentity) throws {
        try self.init(identity: identity, storage: IosLanTrustKeychain(service: Self.service))
    }

    private init(identity: SecIdentity, storage: any IosLanTrustPersistence) throws {
        var certificate: SecCertificate?
        guard SecIdentityCopyCertificate(identity, &certificate) == errSecSuccess, let certificate else {
            throw LanTlsError.invalidIdentity
        }
        self.identity = identity
        self.localPin = LanPeerTlsTransport.fingerprint(certificate).map { String(format: "%02x", $0) }.joined()
        self.storage = storage
    }

    func pairingIdentity(name: String) -> IosLanPairIdentity {
        IosLanPairIdentity(name: name, certificateSha256: localPin)
    }

    func approve(_ grant: IosLanPeerGrant) throws {
        let peer = grant.peer.certificateSha256
        guard grant.localCertificateSha256 == localPin, peer != localPin, Self.pinBytes(peer) != nil else {
            throw IosLanTrustError.invalidGrant
        }
        var pins = try read()
        guard !pins.contains(peer) else { return }
        guard pins.count < Self.maximum else { throw IosLanTrustError.limitReached }
        pins.insert(peer)
        try write(pins)
    }

    var localLabel: String { String(localPin.prefix(12)) }

    func approvedPeers() throws -> [String] { try read().sorted() }

    @discardableResult
    func forget(_ peer: String) throws -> Bool {
        guard Self.pinBytes(peer) != nil else { throw IosLanTrustError.invalidGrant }
        // Even if storage fails, close current channels. The UI must surface the error and retry,
        // never tell the user the persistent grant was removed.
        defer { revokeSessions(peer) }
        var pins = try read()
        guard pins.remove(peer) != nil else { return false }
        try write(pins)
        return true
    }

    /** Holds a grant for the complete lifetime of this connection, including TLS setup. */
    func withDialedChannel<Value>(peer: String, host: NWEndpoint.Host, port: NWEndpoint.Port,
                                  interface: NWInterface,
                                  use: (LanProgressTlsChannel) async throws -> Value) async throws -> Value {
        let pin = try requiredPin(peer)
        let transport = try LanPeerTlsTransport(identity: identity, trustedPeerPin: pin, interface: interface)
        let channel = try transport.connect(to: host, port: port)
        return try await withTrackedChannel(peer, channel: channel, use: use)
    }

    private func withTrackedChannel<Value>(_ peer: String, channel: LanProgressTlsChannel,
                                            use: (LanProgressTlsChannel) async throws -> Value) async throws -> Value {
        defer { channel.cancel() }
        let token = try track(peer) { channel.cancel() }
        defer { untrack(peer, token: token) }
        let value = try await withTaskCancellationHandler { try await use(channel) } onCancel: { channel.cancel() }
        try Task.checkCancellation()
        guard Self.sessions[localPin]?[peer]?[token] != nil else { throw IosLanTrustError.notApproved }
        return value
    }

    /** Listen for precisely one already approved peer; forget stops listening and closes its channels. */
    func withPairedListener<Value>(
        peer: String, on host: NWEndpoint.Host, port: NWEndpoint.Port = .any, interface: NWInterface,
        advertiseSync: Bool = false,
        onState: @escaping @MainActor (NWListener.State, NWEndpoint.Port?) -> Void,
        process: @escaping @MainActor (LanProgressTlsChannel) async -> Bool,
        use: (NWListener) async throws -> Value
    ) async throws -> Value {
        let pin = try requiredPin(peer)
        let transport = try LanPeerTlsTransport(identity: identity, trustedPeerPin: pin, interface: interface)
        let window = PairedListenerWindow()
        let listener = try transport.listen(on: host, port: port) { channel in
            Task { @MainActor in
                guard window.acceptsAnother, window.channel == nil else { channel.cancel(); return }
                window.channel = channel
                defer { window.channel = nil }
                // A rejected TLS handshake is not an exchange. Never reopen after stop or authenticated I/O.
                do {
                    let consumed = try await self.withTrackedChannel(peer, channel: channel, use: process)
                    if consumed { window.acceptsAnother = false }
                } catch {
                    window.acceptsAnother = false
                    channel.cancel()
                }
            }
        }
        #if canImport(KototoroLanPakeNative)
        if advertiseSync {
            listener.service = IosNearbySync.advertise(listener: localPin, client: peer)
        }
        #endif
        let stop = {
            window.acceptsAnother = false
            window.channel?.cancel()
            listener.cancel()
        }
        defer { stop() }
        let token = try track(peer, stop)
        defer { untrack(peer, token: token) }
        listener.stateUpdateHandler = { [weak listener] state in
            Task { @MainActor in onState(state, listener?.port) }
        }
        listener.start(queue: transport.queue)
        let value = try await withTaskCancellationHandler { try await use(listener) } onCancel: { listener.cancel() }
        try Task.checkCancellation()
        guard Self.sessions[localPin]?[peer]?[token] != nil else { throw IosLanTrustError.notApproved }
        return value
    }

    private func requiredPin(_ peer: String) throws -> Data {
        guard let bytes = Self.pinBytes(peer), try read().contains(peer) else { throw IosLanTrustError.notApproved }
        return bytes
    }

    private func track(_ peer: String, _ cancel: @escaping () -> Void) throws -> UUID {
        _ = try requiredPin(peer)
        let token = UUID()
        Self.sessions[localPin, default: [:]][peer, default: [:]][token] = cancel
        return token
    }

    private func untrack(_ peer: String, token: UUID) {
        Self.sessions[localPin]?[peer]?.removeValue(forKey: token)
        if Self.sessions[localPin]?[peer]?.isEmpty == true { Self.sessions[localPin]?.removeValue(forKey: peer) }
        if Self.sessions[localPin]?.isEmpty == true { Self.sessions.removeValue(forKey: localPin) }
    }

    private func revokeSessions(_ peer: String) {
        let removed = Self.sessions[localPin]?.removeValue(forKey: peer)
        if Self.sessions[localPin]?.isEmpty == true { Self.sessions.removeValue(forKey: localPin) }
        removed?.values.forEach { $0() }
    }

    private func read() throws -> Set<String> {
        guard let data = try storage.load(account: localPin) else { return [] }
        guard data.count <= Self.maximum * 65,
              let text = String(data: data, encoding: .ascii) else { throw IosLanTrustError.invalidRecord }
        if text.isEmpty { return [] }
        guard text.utf8.last == 10 else { throw IosLanTrustError.invalidRecord }
        let pins = text.dropLast().split(separator: "\n", omittingEmptySubsequences: false).map(String.init)
        guard pins.count <= Self.maximum, pins.count == Set(pins).count,
              pins.allSatisfy({ $0 != localPin && Self.pinBytes($0) != nil }) else { throw IosLanTrustError.invalidRecord }
        return Set(pins)
    }

    private func write(_ pins: Set<String>) throws {
        try storage.save(Data(pins.sorted().map { $0 + "\n" }.joined().utf8), account: localPin)
    }

    private static func pinBytes(_ pin: String) -> Data? {
        guard pin.utf8.count == 64, pin.utf8.allSatisfy({ (48...57).contains($0) || (97...102).contains($0) }) else { return nil }
        let chars = Array(pin.utf8)
        func nibble(_ char: UInt8) -> UInt8 { char <= 57 ? char - 48 : char - 87 }
        return Data(stride(from: 0, to: 64, by: 2).map { (nibble(chars[$0]) << 4) | nibble(chars[$0 + 1]) })
    }

    #if LAN_TLS_LOOPBACK_TEST
    convenience init(fixtureIdentity: SecIdentity, storage: any IosLanTrustPersistence) throws {
        try self.init(identity: fixtureIdentity, storage: storage)
    }

    func fixtureTrack(peer: String, cancel: @escaping () -> Void) throws { _ = try track(peer, cancel) }
    #endif
}

@MainActor
private final class PairedListenerWindow {
    var acceptsAnother = true
    var channel: LanProgressTlsChannel?
}

@MainActor
protocol IosLanTrustPersistence {
    func load(account: String) throws -> Data?
    func save(_ data: Data, account: String) throws
}

@MainActor
struct IosLanTrustKeychain: IosLanTrustPersistence {
    let service: String

    func load(account: String) throws -> Data? {
        var query = selector(account)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess else { throw IosLanTrustError.keychain(status) }
        guard let data = result as? Data else { throw IosLanTrustError.invalidRecord }
        return data
    }

    func save(_ data: Data, account: String) throws {
        let query = selector(account)
        let value = [kSecValueData as String: data]
        let updated = SecItemUpdate(query as CFDictionary, value as CFDictionary)
        if updated == errSecSuccess { return }
        guard updated == errSecItemNotFound else { throw IosLanTrustError.keychain(updated) }
        var creation = query
        creation[kSecValueData as String] = data
        creation[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        let added = SecItemAdd(creation as CFDictionary, nil)
        guard added == errSecSuccess else { throw IosLanTrustError.keychain(added) }
    }

    private func selector(_ account: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service,
         kSecAttrAccount as String: account, kSecAttrSynchronizable as String: false]
    }
}
