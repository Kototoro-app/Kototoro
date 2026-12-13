#if canImport(KototoroLanPakeNative)
import Darwin
import Foundation
import Network
import KototoroLanPakeNative

enum IosNativePakeError: Error { case closed, rejected, invalidFrame, nonLocalEndpoint }

/** Owns a fresh, scoped TCP connection. Only the C PAKE can read or write its bytes. */
// The native handle and its operation state are confined to worker; cancellation only closes Network.framework.
final class IosNativeLanPairing: @unchecked Sendable {
    static let identityMessage: Int32 = 1
    static let decisionMessage: Int32 = 2
    private let io: PairingByteIO
    private let worker = DispatchQueue(label: "org.kototoro.lan.pake.native")
    private var handle: OpaquePointer?
    private var attempted = false
    private var selected = false

    private init(_ connection: NWConnection) { io = PairingByteIO(connection) }

    static func dial(host: NWEndpoint.Host, port: NWEndpoint.Port, interface: NWInterface) throws -> IosNativeLanPairing {
        guard port != .any, IosLanOnLink.permits(host, on: interface) else { throw IosNativePakeError.nonLocalEndpoint }
        let p = try localParameters(interface)
        return IosNativeLanPairing(NWConnection(host: host, port: port, using: p))
    }

    static func listener(
        host: NWEndpoint.Host, interface: NWInterface,
        incoming: @escaping (IosNativeLanPairing) -> Void
    ) throws -> NWListener {
        guard isLocal(host) else { throw IosNativePakeError.nonLocalEndpoint }
        let p = try localParameters(interface)
        p.requiredLocalEndpoint = .hostPort(host: host, port: .any)
        return try listener(parameters: p, allow: isLocal, incoming: incoming)
    }

    #if LAN_TLS_LOOPBACK_TEST
    static func loopbackDial(port: NWEndpoint.Port) -> IosNativeLanPairing {
        IosNativeLanPairing(NWConnection(host: .ipv4(.loopback), port: port, using: .tcp))
    }

    static func loopbackListener(incoming: @escaping (IosNativeLanPairing) -> Void) throws -> NWListener {
        let p = NWParameters.tcp
        p.requiredLocalEndpoint = .hostPort(host: .ipv4(.loopback), port: .any)
        return try listener(parameters: p, allow: { $0 == .ipv4(.loopback) }, incoming: incoming)
    }
    #endif

    private static func localParameters(_ interface: NWInterface) throws -> NWParameters {
        guard interface.type == .wifi || interface.type == .wiredEthernet else { throw IosNativePakeError.nonLocalEndpoint }
        let p = NWParameters.tcp
        p.requiredInterface = interface
        p.includePeerToPeer = false
        return p
    }

    private static func isLocal(_ host: NWEndpoint.Host) -> Bool {
        switch host {
        case .ipv4(let address):
            let b = Array(address.rawValue)
            return b[0] == 10 || (b[0] == 172 && (16...31).contains(b[1])) ||
                (b[0] == 192 && b[1] == 168) || (b[0] == 169 && b[1] == 254)
        case .ipv6(let address):
            let b = Array(address.rawValue)
            return (b[0] & 0xfe) == 0xfc || (b[0] == 0xfe && (b[1] & 0xc0) == 0x80)
        default: return false
        }
    }

    private static func listener(
        parameters: NWParameters, allow: @escaping (NWEndpoint.Host) -> Bool,
        incoming: @escaping (IosNativeLanPairing) -> Void
    ) throws -> NWListener {
        let result = try NWListener(using: parameters)
        result.newConnectionHandler = { connection in
            guard case .hostPort(let peer, _) = connection.endpoint, allow(peer) else { connection.cancel(); return }
            incoming(IosNativeLanPairing(connection))
        }
        return result
    }

    func writeSelector(_ bytes: Data) async throws {
        try await operation(timeoutMs: 3_000) {
            guard !self.selected && !self.attempted, bytes.count == 21,
                  bytes.prefix(4).elementsEqual([75, 76, 80, 1]),
                  bytes[4] == 1 || bytes[4] == 2 else { throw IosNativePakeError.invalidFrame }
            self.selected = true
            try self.io.start()
            guard self.io.send(bytes) == bytes.count else { throw IosNativePakeError.closed }
        }
    }

    func readSelector() async throws -> Data {
        try await operation(timeoutMs: 3_000) {
            guard !self.selected && !self.attempted else { throw IosNativePakeError.invalidFrame }
            self.selected = true
            try self.io.start()
            var selector = Data()
            while selector.count < 21 {
                guard let part = self.io.receive(21 - selector.count), !part.isEmpty else {
                    throw IosNativePakeError.closed
                }
                selector.append(part)
            }
            return selector
        }
    }

    func authenticate(initiator: Bool, discoveryID: String, method: Int32, secret: Data) async throws {
        do {
            try await operation {
                guard !self.attempted else { throw IosNativePakeError.rejected }
                self.attempted = true
                try self.io.start()
                let mode = method == 1 ? KOTO_LAN_CODE : KOTO_LAN_QR
                guard method == 1 || method == 2 else { throw IosNativePakeError.rejected }
                let handle = secret.withUnsafeBytes { bytes in
                    discoveryID.withCString { name in
                        koto_lan_pake_create(initiator ? 1 : 0, mode, name,
                            bytes.bindMemory(to: UInt8.self).baseAddress, bytes.count,
                            iosPakeSend, iosPakeReceive, Unmanaged.passUnretained(self.io).toOpaque())
                    }
                }
                guard let handle else { throw IosNativePakeError.rejected }
                self.handle = handle
                guard koto_lan_pake_handshake(handle) == 0 else { throw IosNativePakeError.rejected }
            }
        } catch {
            cancel()
            throw error
        }
    }

    func send(type: Int32, bytes: Data) async throws {
        try await operation {
            guard let handle = self.handle, let kind = Self.kind(type) else { throw IosNativePakeError.invalidFrame }
            let status = bytes.withUnsafeBytes {
                koto_lan_pake_write(handle, kind, $0.bindMemory(to: UInt8.self).baseAddress, $0.count)
            }
            guard status == 0 else { throw IosNativePakeError.invalidFrame }
        }
    }

    func receive(type: Int32, maxLength: Int) async throws -> Data {
        try await operation {
            guard let handle = self.handle, let kind = Self.kind(type), (1...1024).contains(maxLength) else {
                throw IosNativePakeError.invalidFrame
            }
            var bytes = Data(count: maxLength)
            let size = bytes.withUnsafeMutableBytes {
                koto_lan_pake_read(handle, kind, $0.bindMemory(to: UInt8.self).baseAddress, $0.count)
            }
            guard size > 0 else { throw IosNativePakeError.invalidFrame }
            return Data(bytes.prefix(Int(size)))
        }
    }

    private static func kind(_ type: Int32) -> koto_lan_message? {
        switch type {
        case identityMessage: return KOTO_LAN_IDENTITY
        case decisionMessage: return KOTO_LAN_DECISION
        default: return nil
        }
    }

    private func operation<T: Sendable>(timeoutMs: Int = 12_000, _ action: @escaping @Sendable () throws -> T) async throws -> T {
        try await withTaskCancellationHandler {
            try Task.checkCancellation()
            let result: T = try await withCheckedThrowingContinuation { continuation in
                worker.async { [self] in
                    io.beginOperation(timeoutMs: timeoutMs)
                    continuation.resume(with: Result(catching: action))
                }
            }
            try Task.checkCancellation()
            return result
        } onCancel: { io.close() }
    }

    func cancel() {
        io.close()
        worker.async { [self] in
            if let handle {
                koto_lan_pake_destroy(handle)
                self.handle = nil
            }
        }
    }

    deinit {
        io.close()
        if let handle { koto_lan_pake_destroy(handle) }
    }
}

private func iosPakeSend(_ opaque: UnsafeMutableRawPointer?, _ bytes: UnsafePointer<UInt8>?, _ length: Int) -> Int32 {
    guard let opaque, let bytes, (1...65536).contains(length) else { return -1 }
    return Unmanaged<PairingByteIO>.fromOpaque(opaque).takeUnretainedValue().send(
        Data(bytes: bytes, count: length)
    )
}

private func iosPakeReceive(_ opaque: UnsafeMutableRawPointer?, _ bytes: UnsafeMutablePointer<UInt8>?, _ length: Int) -> Int32 {
    guard let opaque, let bytes, (1...65536).contains(length) else { return -1 }
    guard let incoming = Unmanaged<PairingByteIO>.fromOpaque(opaque).takeUnretainedValue().receive(length) else {
        return -1
    }
    guard incoming.count <= length else { return -1 }
    incoming.copyBytes(to: bytes, count: incoming.count)
    return Int32(incoming.count)
}

/** The native worker blocks for a bounded Network.framework callback on a different queue. */
private final class PairingByteIO {
    private let connection: NWConnection
    private let callbackQueue = DispatchQueue(label: "org.kototoro.lan.pake.network")
    private let closeLock = NSLock()
    private var closed = false
    // Accessed only by the serialized native worker, not by Network.framework callbacks.
    private var deadline = DispatchTime.now()
    private var started = false

    init(_ connection: NWConnection) { self.connection = connection }

    func beginOperation(timeoutMs: Int) { deadline = .now() + .milliseconds(timeoutMs) }

    func start() throws {
        if started { return }
        let open = wait { done in
            connection.stateUpdateHandler = { state in
                switch state {
                case .ready: done(true)
                case .failed, .cancelled: done(false)
                default: break
                }
            }
            connection.start(queue: callbackQueue)
        }
        guard open == true else { throw IosNativePakeError.closed }
        started = true
    }

    func send(_ data: Data) -> Int32 {
        let count = wait { done in
            connection.send(content: data, completion: .contentProcessed { error in
                done(error == nil ? Int32(data.count) : -1)
            })
        }
        return count ?? -1
    }

    func receive(_ maxLength: Int) -> Data? {
        let result: Result<Data, Error>? = wait { done in
            connection.receive(minimumIncompleteLength: 1, maximumLength: maxLength) { data, _, eof, error in
                if let error { done(.failure(error)) }
                else if let data { done(.success(data)) }
                else if eof { done(.success(Data())) }
                else { done(.failure(IosNativePakeError.closed)) }
            }
        }
        return try? result?.get()
    }

    private func wait<T>(_ start: (@escaping (T) -> Void) -> Void) -> T? {
        closeLock.lock()
        let reopen = !closed
        closeLock.unlock()
        guard reopen, DispatchTime.now() < deadline else { return nil }
        let semaphore = DispatchSemaphore(value: 0)
        let valueLock = NSLock()
        var value: T?
        start { result in
            valueLock.lock()
            if value == nil { value = result; semaphore.signal() }
            valueLock.unlock()
        }
        guard semaphore.wait(timeout: deadline) == .success else { close(); return nil }
        valueLock.lock()
        defer { valueLock.unlock() }
        return value
    }

    func close() {
        closeLock.lock()
        defer { closeLock.unlock() }
        if !closed {
            closed = true
            connection.cancel()
        }
    }
}
#if canImport(KototoroShared)
@preconcurrency import KototoroShared

/** Used by the shared consent workflow after the caller selects a scoped endpoint. */
final class IosNativeLanPairingPipe: IosLanPairingPipe {
    private let connection: IosNativeLanPairing

    init(_ connection: IosNativeLanPairing) { self.connection = connection }

    func writeSelector(payload: Data, reply: IosLanFrameReply) {
        Task {
            do { try await connection.writeSelector(payload); reply.completed(payload: nil) }
            catch { reply.failed() }
        }
    }

    func readSelector(reply: IosLanFrameReply) {
        Task {
            do { reply.completed(payload: try await connection.readSelector()) }
            catch { reply.failed() }
        }
    }

    func begin(initiator: Bool, discoveryId: String, method: Int32, secret: Data, reply: IosLanFrameReply) {
        Task {
            do {
                try await connection.authenticate(initiator: initiator, discoveryID: discoveryId, method: method, secret: secret)
                reply.completed(payload: nil)
            } catch { reply.failed() }
        }
    }

    func send(type: Int32, payload: Data, reply: IosLanFrameReply) {
        Task {
            do {
                try await connection.send(type: type, bytes: payload)
                reply.completed(payload: nil)
            } catch { reply.failed() }
        }
    }

    func receive(type: Int32, maxLength: Int32, reply: IosLanFrameReply) {
        Task {
            do {
                let payload = try await connection.receive(type: type, maxLength: Int(maxLength))
                reply.completed(payload: payload)
            } catch { reply.failed() }
        }
    }

    func close() { connection.cancel() }
}
#endif

/** Apply address policy without opening sockets; recheck it when starting a dial. */
enum IosLanOnLink {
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
#endif
