#if canImport(KototoroLanPakeNative)
import Foundation
import Network
import KototoroShared

/** Untrusted and ephemeral. Consumers must resolve to an allowed numeric host and complete PAKE. */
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
        interface: NWInterface,
        found: @escaping @Sendable ([IosLanNearbyInvite]) -> Void,
        state: @escaping @Sendable (NWBrowser.State) -> Void
    ) throws -> NWBrowser {
        guard interface.type == .wifi || interface.type == .wiredEthernet else {
            throw IosNativePakeError.nonLocalEndpoint
        }
        let service = IosLanPairing().discoveryServiceType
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
#endif
