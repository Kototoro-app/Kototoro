#if canImport(KototoroLanPakeNative)
import CryptoKit
import Darwin
import dnssd
import Foundation
import Network
import KototoroShared

/** Untrusted and ephemeral. Consumers must resolve to an allowed numeric host and complete PAKE or pinned TLS. */
struct IosLanNearbyInvite: Sendable {
    let id: String
    let endpoint: NWEndpoint
    let interface: NWInterface
}

/** An explicitly selected interface only; no listener or browser is started automatically. */
enum IosLanBonjourDiscovery {
    static func advertisedListener(
        invitationId: String, host: NWEndpoint.Host, interface: NWInterface,
        incoming: @escaping (IosNativeLanPairing) -> Void
    ) throws -> NWListener {
        let shared = IosLanPairing()
        guard let fields = shared.discoveryAdvertisement(discoveryId: invitationId) else {
            throw IosNativePakeError.invalidFrame
        }
        let listener = try IosNativeLanPairing.listener(host: host, interface: interface, incoming: incoming)
        listener.service = NWListener.Service(
            name: "Kototoro-" + String(invitationId.prefix(12)),
            type: shared.discoveryServiceType,
            domain: "local.",
            txtRecord: NWTXTRecord(fields)
        )
        return listener
    }

    static func browser(
        interface: NWInterface, sync: Bool = false,
        found: @escaping @Sendable ([IosLanNearbyInvite]) -> Void,
        state: @escaping @Sendable (NWBrowser.State) -> Void
    ) throws -> NWBrowser {
        guard interface.type == .wifi || interface.type == .wiredEthernet else {
            throw IosNativePakeError.nonLocalEndpoint
        }
        let service = sync ? IosNearbySync.service : IosLanPairing().discoveryServiceType
        let parameters = NWParameters.tcp
        parameters.requiredInterface = interface
        parameters.includePeerToPeer = false
        let browser = NWBrowser(for: .bonjourWithTXTRecord(type: service, domain: "local."), using: parameters)
        browser.stateUpdateHandler = state
        browser.browseResultsChangedHandler = { results, _ in
            var unique: [String: IosLanNearbyInvite] = [:]
            var ambiguous = Set<String>()
            // Large unsolicited result sets do not seed a queue of socket attempts.
            guard results.count <= 128 else { found([]); return }
            for result in results {
                guard case .service(_, let type, let domain, let endInterface) = result.endpoint,
                      type.trimmingCharacters(in: CharacterSet(charactersIn: ".")) == service,
                      domain == "local." || domain == "local",
                      endInterface == interface || result.interfaces.contains(interface),
                      case .bonjour(let record) = result.metadata, let id = invitationId(from: record.data) else { continue }
                if unique[id] != nil { ambiguous.insert(id) }
                else { unique[id] = IosLanNearbyInvite(id: id, endpoint: result.endpoint, interface: interface) }
            }
            found(unique.values.filter { !ambiguous.contains($0.id) }.sorted { $0.id < $1.id })
        }
        return browser
    }

    /** Decode the raw length-prefixed TXT entries so duplicate/unknown/binary attributes cannot be lost. */
    static func invitationId(from txt: Data) -> String? {
        guard !txt.isEmpty && txt.count <= 64 else { return nil }
        let bytes = Array(txt)
        var fields = [String: String]()
        var cursor = 0
        while cursor < bytes.count {
            let length = Int(bytes[cursor])
            cursor += 1
            guard length > 0 && cursor + length <= bytes.count else { return nil }
            let field = bytes[cursor..<(cursor + length)]
            guard field.allSatisfy({ (32...126).contains($0) }),
                  let record = String(bytes: field, encoding: .ascii) else { return nil }
            let parts = record.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
            guard parts.count == 2, parts[0] == "v" || parts[0] == "id",
                  fields.updateValue(String(parts[1]), forKey: String(parts[0])) == nil else { return nil }
            cursor += length
        }
        return IosLanPairing().parseDiscovery(fields: fields)
    }
}
/** Untrusted, short-lived routing hints only. Mutual TLS still uses the independently approved pin. */
enum IosNearbySync {
    static let service = "_kototoro-sync._tcp"

    static func advertise(listener: String, client: String, now: Date = Date()) -> NWListener.Service {
        let nonce = String(format: "%016llx", UInt64.random(in: UInt64.min...UInt64.max))
        let id = nonce + tag(listener, client, nonce, Int64(now.timeIntervalSince1970) / 120)
        return NWListener.Service(name: "Kototoro-" + String(id.prefix(12)), type: service, domain: "local.",
                                  txtRecord: NWTXTRecord(["v": "1", "id": id]))
    }

    static func matches(_ id: String, listener: String, client: String, now: Date = Date()) -> Bool {
        guard id.utf8.count == 32, id.utf8.allSatisfy({ (48...57).contains($0) || (97...102).contains($0) }) else { return false }
        let bucket = Int64(now.timeIntervalSince1970) / 120
        return ((bucket - 1)...(bucket + 1)).contains { value in
            tag(listener, client, String(id.prefix(16)), value) == String(id.suffix(16))
        }
    }

    private static func tag(_ listener: String, _ client: String, _ nonce: String, _ bucket: Int64) -> String {
        let data = Data("Kototoro:sync:1:\(listener):\(client):\(nonce):\(bucket)".utf8)
        return SHA256.hash(data: data).prefix(8).map { String(format: "%02x", $0) }.joined()
    }

    static func find(listener: String, client: String, interface: NWInterface) async throws -> IosLanResolvedInvite {
        let (updates, queue) = AsyncStream<[IosLanNearbyInvite]>.makeStream(bufferingPolicy: .bufferingNewest(1))
        let browser = try IosLanBonjourDiscovery.browser(interface: interface, sync: true, found: { rows in
            queue.yield(rows)
        }, state: { state in
            if case .failed = state { queue.finish() }
        })
        defer { browser.cancel(); queue.finish() }
        browser.start(queue: DispatchQueue(label: "org.kototoro.lan.sync.browse"))
        try await Task.sleep(for: .milliseconds(3000))
        queue.finish()
        var iterator = updates.makeAsyncIterator()
        let candidates = await iterator.next() ?? []
        let matched = candidates.filter { matches($0.id, listener: listener, client: client) }
        guard matched.count == 1, let selected = matched.first else { throw IosNativePakeError.closed }
        try Task.checkCancellation()
        return try await IosLanSelectedService(selected, sync: true).resolve()
    }
}

/** A fresh address, not a trusted identity. Never save an mDNS address to the trust store. */
struct IosLanResolvedInvite: Sendable {
    let id: String
    let host: NWEndpoint.Host
    let port: NWEndpoint.Port
    let interface: NWInterface
}

extension IosLanBonjourDiscovery {
    static func resolve(_ selected: IosLanNearbyInvite) async throws -> IosLanResolvedInvite {
        try await IosLanSelectedService(selected, sync: false).resolve()
    }

    static func manual(id: String, address: String, port: UInt16, interface: NWInterface) -> IosLanResolvedInvite? {
        guard IosLanPairing().parseDiscovery(fields: ["v": "1", "id": id]) == id,
              port != 0, let port = NWEndpoint.Port(rawValue: port),
              let ip = IPv4Address(address), ip.rawValue.map(String.init).joined(separator: ".") == address,
              IosLanOnLink.permits(.ipv4(ip), on: interface) else { return nil }
        return IosLanResolvedInvite(id: id, host: .ipv4(ip), port: port, interface: interface)
    }
}

/** mDNS-only queries on the selected interface. No TCP probe or ordinary DNS resolver. */
private final class IosLanSelectedService: @unchecked Sendable {
    private let queue = DispatchQueue(label: "org.kototoro.lan.resolve")
    private let selected: IosLanNearbyInvite
    private let sync: Bool
    private var request: DNSServiceRef?
    private var continuation: CheckedContinuation<IosLanResolvedInvite, Error>?
    private var timer: DispatchWorkItem?
    private var cancelled = false
    private var port: NWEndpoint.Port?
    private var rejectedAddress = false

    init(_ selected: IosLanNearbyInvite, sync: Bool) { self.selected = selected; self.sync = sync }

    func resolve() async throws -> IosLanResolvedInvite {
        let endpoint = try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<IosLanResolvedInvite, Error>) in
                queue.async { self.start(continuation) }
            }
        } onCancel: {
            queue.async {
                self.cancelled = true
                self.finish(.failure(CancellationError()))
            }
        }
        try Task.checkCancellation()
        return endpoint
    }

    private func start(_ continuation: CheckedContinuation<IosLanResolvedInvite, Error>) {
        self.continuation = continuation
        guard !cancelled else { finish(.failure(CancellationError())); return }
        guard case let .service(name, type, domain, scope) = selected.endpoint,
              name.utf8.count <= 63, name.hasPrefix("Kototoro-" + selected.id.prefix(12)),
              type.trimmingCharacters(in: CharacterSet(charactersIn: ".")) == (sync ? IosNearbySync.service : IosLanPairing().discoveryServiceType),
              domain == "local." || domain == "local",
              scope == nil || scope == selected.interface,
              selected.interface.type == .wifi || selected.interface.type == .wiredEthernet,
              let index = UInt32(exactly: selected.interface.index), index > 0 else {
            finish(.failure(IosNativePakeError.nonLocalEndpoint)); return
        }

        let context = Unmanaged.passUnretained(self).toOpaque()
        var service: DNSServiceRef?
        let error = DNSServiceResolve(&service, DNSServiceFlags(kDNSServiceFlagsForceMulticast),
                                      index, name, type, "local.", { _, _, index, error, _, host, port, length, txt, ctx in
            guard let ctx else { return }
            let owner = Unmanaged<IosLanSelectedService>.fromOpaque(ctx).takeUnretainedValue()
            owner.serviceFound(index: index, error: error, host: host, networkPort: port, length: length, txt: txt)
        }, context)
        activate(service, error: error)
        guard request != nil else { return }
        let timeout = DispatchWorkItem { [weak self] in
            guard let self else { return }
            self.finish(.failure(self.rejectedAddress ? IosNativePakeError.nonLocalEndpoint : IosNativePakeError.closed))
        }
        timer = timeout
        queue.asyncAfter(deadline: .now() + 5, execute: timeout)
    }

    private func serviceFound(index: UInt32, error: DNSServiceErrorType, host: UnsafePointer<CChar>?,
                              networkPort: UInt16, length: UInt16, txt: UnsafePointer<UInt8>?) {
        guard port == nil else { return }
        guard error == kDNSServiceErr_NoError, Int(index) == selected.interface.index,
              length > 0, length <= 64, let txt, let host,
              IosLanBonjourDiscovery.invitationId(from: Data(bytes: txt, count: Int(length))) == selected.id,
              let hostname = String(validatingUTF8: host), hostname.utf8.count <= 255,
              hostname.lowercased().hasSuffix(".local."),
              UInt16(bigEndian: networkPort) != 0, let port = NWEndpoint.Port(rawValue: UInt16(bigEndian: networkPort)) else {
            queue.async { self.finish(.failure(IosNativePakeError.rejected)) }; return
        }
        self.port = port
        // Leave the DNS-SD callback before replacing/deallocating its reference.
        queue.async {
            guard self.continuation != nil else { return }
            self.releaseRequest()
            var addresses: DNSServiceRef?
            let error = DNSServiceGetAddrInfo(&addresses, DNSServiceFlags(kDNSServiceFlagsForceMulticast), index,
                DNSServiceProtocol(self.sync ? kDNSServiceProtocol_IPv4 : (kDNSServiceProtocol_IPv4 | kDNSServiceProtocol_IPv6)), hostname,
                { _, flags, index, error, _, address, _, ctx in
                    guard let ctx else { return }
                    let owner = Unmanaged<IosLanSelectedService>.fromOpaque(ctx).takeUnretainedValue()
                    owner.addressFound(flags: flags, index: index, error: error, address: address)
                }, Unmanaged.passUnretained(self).toOpaque())
            self.activate(addresses, error: error)
        }
    }

    private func addressFound(flags: DNSServiceFlags, index: UInt32, error: DNSServiceErrorType,
                              address: UnsafePointer<sockaddr>?) {
        guard error == kDNSServiceErr_NoError, flags & DNSServiceFlags(kDNSServiceFlagsAdd) != 0,
              Int(index) == selected.interface.index, let address, let port,
              let host = IosLanOnLink.numeric(address, interface: selected.interface) else { return }
        guard IosLanOnLink.permits(host, on: selected.interface) else { rejectedAddress = true; return }
        let result = IosLanResolvedInvite(id: selected.id, host: host, port: port, interface: selected.interface)
        queue.async { self.finish(.success(result)) }
    }

    private func activate(_ ref: DNSServiceRef?, error: DNSServiceErrorType) {
        guard error == kDNSServiceErr_NoError, let ref else {
            finish(.failure(IosNativePakeError.closed)); return
        }
        request = ref
        guard DNSServiceSetDispatchQueue(ref, queue) == kDNSServiceErr_NoError else {
            finish(.failure(IosNativePakeError.closed)); return
        }
    }

    private func releaseRequest() {
        if let request { DNSServiceRefDeallocate(request); self.request = nil }
    }

    private func finish(_ result: Result<IosLanResolvedInvite, Error>) {
        releaseRequest()
        timer?.cancel()
        timer = nil
        let pending = continuation
        continuation = nil
        pending?.resume(with: result)
    }
}

#endif
