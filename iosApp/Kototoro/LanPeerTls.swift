import CryptoKit
import Darwin
import Foundation
import Network
import Security

enum LanTlsError: Error {
    case invalidIdentity, invalidPin, nonLocalEndpoint, closed, invalidFrame, busy, timedOut
}

/** Pass a pin from the approved-device store, never from discovery. TLS resumption is disabled. */
final class LanPeerTlsTransport {
    let queue = DispatchQueue(label: "org.kototoro.lan.tls")
    private let identity: sec_identity_t
    private let pin: Data
    private let interface: NWInterface?
    private let loopbackFixture: Bool

    init(identity: SecIdentity, trustedPeerPin: Data, interface: NWInterface) throws {
        guard interface.type == .wifi || interface.type == .wiredEthernet else { throw LanTlsError.nonLocalEndpoint }
        guard let native = sec_identity_create(identity) else { throw LanTlsError.invalidIdentity }
        guard trustedPeerPin.count == 32 else { throw LanTlsError.invalidPin }
        self.identity = native
        self.pin = trustedPeerPin
        self.interface = interface
        self.loopbackFixture = false
    }

    #if LAN_TLS_LOOPBACK_TEST
    init(loopbackIdentity: SecIdentity, trustedPeerPin: Data) throws {
        guard let native = sec_identity_create(loopbackIdentity) else { throw LanTlsError.invalidIdentity }
        guard trustedPeerPin.count == 32 else { throw LanTlsError.invalidPin }
        identity = native
        pin = trustedPeerPin
        interface = nil
        loopbackFixture = true
    }
    #endif

    func connect(to host: NWEndpoint.Host, port: NWEndpoint.Port) throws -> LanProgressTlsChannel {
        guard port != .any, permitsPeer(host) else { throw LanTlsError.nonLocalEndpoint }
        let connection = NWConnection(host: host, port: port, using: parameters())
        return LanProgressTlsChannel(connection, queue: queue)
    }

    /** One explicitly selected paired peer, not a discovery or unpaired socket. */
    func listen(
        on host: NWEndpoint.Host, port: NWEndpoint.Port = .any,
        incoming: @escaping (LanProgressTlsChannel) -> Void
    ) throws -> NWListener {
        guard Self.permits(host, loopbackFixture: loopbackFixture),
              interface.map({ IosLanOnLink.owns(host, on: $0) }) ?? loopbackFixture else { throw LanTlsError.nonLocalEndpoint }
        let config = parameters()
        config.requiredLocalEndpoint = .hostPort(host: host, port: port)
        let listener = try NWListener(using: config)
        listener.newConnectionHandler = { [queue, loopbackFixture, interface] connection in
            guard case .hostPort(let peer, _) = connection.endpoint,
                  Self.permits(peer, loopbackFixture: loopbackFixture),
                  interface.map({ IosLanOnLink.permits(peer, on: $0) }) ?? loopbackFixture else { connection.cancel(); return }
            incoming(LanProgressTlsChannel(connection, queue: queue))
        }
        return listener
    }

    private func permitsPeer(_ host: NWEndpoint.Host) -> Bool {
        Self.permits(host, loopbackFixture: loopbackFixture) &&
            (interface.map { IosLanOnLink.permits(host, on: $0) } ?? loopbackFixture)
    }

    private static func permits(_ host: NWEndpoint.Host, loopbackFixture: Bool) -> Bool {
        switch host {
        case .ipv4(let address):
            let b = Array(address.rawValue)
            if loopbackFixture { return b == [127, 0, 0, 1] }
            return b[0] == 10 || (b[0] == 172 && (16...31).contains(b[1])) ||
                (b[0] == 192 && b[1] == 168) || (b[0] == 169 && b[1] == 254)
        case .ipv6(let address):
            let b = Array(address.rawValue)
            return !loopbackFixture && ((b[0] & 0xfe) == 0xfc || (b[0] == 0xfe && (b[1] & 0xc0) == 0x80))
        default:
            return false // DNS names, mapped addresses and public addresses are not accepted.
        }
    }

    private func parameters() -> NWParameters {
        let tls = NWProtocolTLS.Options()
        let options = tls.securityProtocolOptions
        sec_protocol_options_set_local_identity(options, identity)
        sec_protocol_options_set_min_tls_protocol_version(options, .TLSv13)
        sec_protocol_options_set_peer_authentication_required(options, true)
        sec_protocol_options_set_tls_resumption_enabled(options, false)
        sec_protocol_options_set_verify_block(options, { [pin] _, wrapped, complete in
            let trust = sec_trust_copy_ref(wrapped).takeRetainedValue()
            guard let chain = SecTrustCopyCertificateChain(trust) as? [SecCertificate],
                  let leaf = chain.first, Self.fingerprint(leaf) == pin,
                  let before = SecCertificateCopyNotValidBeforeDate(leaf) as Date?,
                  let after = SecCertificateCopyNotValidAfterDate(leaf) as Date? else {
                complete(false)
                return
            }
            let now = Date()
            guard before <= now && now <= after else { complete(false); return }
            let anchored = SecTrustSetNetworkFetchAllowed(trust, false) == errSecSuccess &&
                SecTrustSetPolicies(trust, SecPolicyCreateBasicX509()) == errSecSuccess &&
                SecTrustSetAnchorCertificates(trust, [leaf] as CFArray) == errSecSuccess &&
                SecTrustSetAnchorCertificatesOnly(trust, true) == errSecSuccess
            complete(anchored && SecTrustEvaluateWithError(trust, nil))
        }, queue)
        let parameters = NWParameters(tls: tls, tcp: NWProtocolTCP.Options())
        parameters.requiredInterface = interface
        parameters.includePeerToPeer = false
        return parameters
    }

    static func fingerprint(_ certificate: SecCertificate) -> Data {
        Data(SHA256.hash(data: SecCertificateCopyData(certificate) as Data))
    }
}

/** Serial request/response framing. Use nil for authenticated end; raw EOF is always an error. */
final class LanProgressTlsChannel {
    static let maxPayload = 512 * 1024
    private let connection: NWConnection
    private let queue: DispatchQueue
    private var readyCallback: ((Result<Void, Error>) -> Void)?
    private var pending: ((Error) -> Void)?
    private var expiry: DispatchWorkItem?
    private var current = 0
    private var started = false
    private var ready = false
    private var closed = false

    fileprivate init(_ connection: NWConnection, queue: DispatchQueue) {
        self.connection = connection
        self.queue = queue
    }

    func start(completion: @escaping (Result<Void, Error>) -> Void) {
        queue.async { [self] in
            guard !self.started && !self.closed else { completion(.failure(LanTlsError.closed)); return }
            self.started = true
            self.readyCallback = completion
            let id = self.begin { completion(.failure($0)) }
            self.connection.stateUpdateHandler = { [weak self] state in
                guard let self else { return }
                switch state {
                case .ready:
                    if self.end(id) {
                        self.ready = true
                        let callback = self.readyCallback
                        self.readyCallback = nil
                        callback?(.success(()))
                    }
                case .failed(let error): self.closeNow(error)
                case .cancelled: self.closeNow(LanTlsError.closed)
                default: break
                }
            }
            self.connection.start(queue: self.queue)
        }
    }

    func send(_ payload: Data?, completion: @escaping (Result<Void, Error>) -> Void) {
        queue.async { [self] in
            guard self.checkOpen(completion) else { return }
            let size = payload?.count ?? 0
            guard size <= Self.maxPayload && (payload == nil || size > 0) else {
                completion(.failure(LanTlsError.invalidFrame)); return
            }
            var frame = Data([(UInt8(truncatingIfNeeded: size >> 24)), UInt8(truncatingIfNeeded: size >> 16),
                              UInt8(truncatingIfNeeded: size >> 8), UInt8(truncatingIfNeeded: size)])
            if let payload { frame.append(payload) }
            let id = self.begin { completion(.failure($0)) }
            self.connection.send(content: frame, completion: .contentProcessed { [weak self] error in
                guard let self, self.isPending(id) else { return }
                if let error { self.closeNow(error) }
                else if self.end(id) { completion(.success(())) }
            })
        }
    }

    func receive(maxPayload: Int, completion: @escaping (Result<Data?, Error>) -> Void) {
        queue.async { [self] in
            guard self.checkOpen(completion) else { return }
            guard (0...Self.maxPayload).contains(maxPayload) else { completion(.failure(LanTlsError.invalidFrame)); return }
            let id = self.begin { completion(.failure($0)) }
            self.receiveExactly(4, id: id) { header in
                let length = header.reduce(0) { ($0 << 8) | Int($1) }
                guard length <= maxPayload else { self.closeNow(LanTlsError.invalidFrame); return }
                if length == 0 {
                    if self.end(id) { completion(.success(nil)) }
                    return
                }
                self.receiveExactly(length, id: id) { frame in
                    if self.end(id) { completion(.success(frame)) }
                }
            }
        }
    }

    func cancel() { queue.async { self.closeNow(LanTlsError.closed) } }

    private func checkOpen<T>(_ completion: (Result<T, Error>) -> Void) -> Bool {
        guard ready && !closed else { completion(.failure(LanTlsError.closed)); return false }
        guard pending == nil else { completion(.failure(LanTlsError.busy)); return false }
        return true
    }

    private func begin(_ onError: @escaping (Error) -> Void) -> Int {
        current += 1
        let id = current
        pending = onError
        let timer = DispatchWorkItem { [weak self] in
            if let self, self.isPending(id) { self.closeNow(LanTlsError.timedOut) }
        }
        expiry = timer
        queue.asyncAfter(deadline: .now() + 12, execute: timer)
        return id
    }

    private func isPending(_ id: Int) -> Bool { pending != nil && id == current && !closed }

    private func end(_ id: Int) -> Bool {
        guard isPending(id) else { return false }
        expiry?.cancel()
        expiry = nil
        pending = nil
        return true
    }

    private func closeNow(_ error: Error) {
        guard !closed else { return }
        closed = true
        expiry?.cancel()
        expiry = nil
        readyCallback = nil
        let callback = pending
        pending = nil
        connection.stateUpdateHandler = nil
        connection.cancel()
        callback?(error)
    }

    private func receiveExactly(_ count: Int, id: Int, success: @escaping (Data) -> Void) {
        connection.receive(minimumIncompleteLength: count, maximumLength: count) { [weak self] data, _, _, error in
            guard let self, self.isPending(id) else { return }
            if let error { self.closeNow(error); return }
            guard let data, data.count == count else { self.closeNow(LanTlsError.closed); return }
            success(data)
        }
    }

    deinit { connection.cancel() }
}

/** Apply address policy without opening sockets; recheck it when starting a dial. */
enum IosLanOnLink {
    static func localHost(on interface: NWInterface) -> NWEndpoint.Host? {
        guard interface.type == .wifi || interface.type == .wiredEthernet,
              let entries = interfaceAddresses(interface) else { return nil }
        // Prefer IPv4 so the advertised address is also usable by the manual fallback.
        for entry in entries where entry.address.count == 4 {
            let b = entry.address
            let local = b[0] == 10 || (b[0] == 172 && (16...31).contains(b[1])) ||
                (b[0] == 192 && b[1] == 168) || (b[0] == 169 && b[1] == 254)
            if local, let ip = IPv4Address(b) { return .ipv4(ip) }
        }
        for entry in entries where entry.address.count == 16 {
            if let ip = IPv6Address(entry.address, interface), ip.isUniqueLocal || ip.isLinkLocal { return .ipv6(ip) }
        }
        return nil
    }

    static func owns(_ host: NWEndpoint.Host, on interface: NWInterface) -> Bool {
        guard let target = bytes(host), !target.allSatisfy({ $0 == 0 }),
              let addresses = interfaceAddresses(interface) else { return false }
        if case .ipv6(let ip) = host, let scope = ip.interface, scope != interface { return false }
        return addresses.contains { $0.address == target }
    }

    static func permits(_ host: NWEndpoint.Host, on interface: NWInterface) -> Bool {
        if case .ipv6(let ip) = host {
            if let scope = ip.interface, scope != interface { return false }
            if ip.isLinkLocal && ip.interface != interface { return false }
        }
        guard interface.type == .wifi || interface.type == .wiredEthernet,
              let target = bytes(host),
              let entries = interfaceAddresses(interface),
              !entries.contains(where: { $0.address == target }) else { return false }
        return entries.contains { permits(target: target, origin: $0.address, mask: $0.mask) }
    }

    static func permits(target: Data, origin: Data, mask: Data) -> Bool {
        guard (target.count == 4 || target.count == 16), origin.count == target.count,
              mask.count == target.count, target != origin,
              mask.contains(where: { $0 != 0 }) else { return false }
        if target.count == 4 {
            guard target[0] == 10 || (target[0] == 172 && (16...31).contains(target[1])) ||
                (target[0] == 192 && target[1] == 168) || (target[0] == 169 && target[1] == 254) else { return false }
        } else {
            guard (target[0] & 0xfe) == 0xfc || (target[0] == 0xfe && (target[1] & 0xc0) == 0x80) else { return false }
        }
        guard target.indices.allSatisfy({ ((target[$0] ^ origin[$0]) & mask[$0]) == 0 }) else { return false }
        if target.count == 4 && mask.reduce(0, { $0 + $1.nonzeroBitCount }) < 31 {
            return !target.indices.allSatisfy { target[$0] & ~mask[$0] == 0 } &&
                   !target.indices.allSatisfy { target[$0] & ~mask[$0] == ~mask[$0] }
        }
        return true
    }

    static func numeric(_ address: UnsafePointer<sockaddr>, interface: NWInterface) -> NWEndpoint.Host? {
        switch Int32(address.pointee.sa_family) {
        case AF_INET where address.pointee.sa_len >= MemoryLayout<sockaddr_in>.size:
            var raw = UnsafeRawPointer(address).load(as: sockaddr_in.self).sin_addr
            return withUnsafeBytes(of: &raw) { IPv4Address(Data($0)).map { .ipv4($0) } }
        case AF_INET6 where address.pointee.sa_len >= MemoryLayout<sockaddr_in6>.size:
            let v6 = UnsafeRawPointer(address).load(as: sockaddr_in6.self)
            guard v6.sin6_scope_id == 0 || Int(v6.sin6_scope_id) == interface.index else { return nil }
            var raw = v6.sin6_addr
            return withUnsafeBytes(of: &raw) { IPv6Address(Data($0), interface).map { .ipv6($0) } }
        default: return nil
        }
    }

    private static func bytes(_ host: NWEndpoint.Host) -> Data? {
        switch host {
        case .ipv4(let ip): return ip.rawValue
        case .ipv6(let ip): return ip.rawValue
        default: return nil
        }
    }

    private static func netmask(_ mask: UnsafePointer<sockaddr>, size: Int) -> Data? {
        // Darwin may omit the family and trailing zero bytes of a sockaddr netmask.
        let family = size == 4 ? AF_INET : AF_INET6
        let offset = size == 4 ? MemoryLayout<sockaddr_in>.offset(of: \.sin_addr) :
            MemoryLayout<sockaddr_in6>.offset(of: \.sin6_addr)
        guard mask.pointee.sa_family == 0 || Int32(mask.pointee.sa_family) == family,
              let offset, Int(mask.pointee.sa_len) > offset else { return nil }
        let length = min(size, Int(mask.pointee.sa_len) - offset)
        return Data(bytes: UnsafeRawPointer(mask).advanced(by: offset), count: length) +
            Data(repeating: 0, count: size - length)
    }

    private static func interfaceAddresses(_ interface: NWInterface) -> [(address: Data, mask: Data)]? {
        guard Int(if_nametoindex(interface.name)) == interface.index else { return nil }
        var all: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&all) == 0 else { return nil }
        defer { freeifaddrs(all) }
        var result: [(Data, Data)] = []
        var pointer = all
        while let entry = pointer?.pointee {
            pointer = entry.ifa_next
            guard String(cString: entry.ifa_name) == interface.name,
                  entry.ifa_flags & UInt32(IFF_UP) != 0,
                  let address = entry.ifa_addr, let mask = entry.ifa_netmask,
                  let origin = numeric(address, interface: interface).flatMap(bytes),
                  let subnet = netmask(mask, size: origin.count) else { continue }
            result.append((origin, subnet))
        }
        return result
    }
}
