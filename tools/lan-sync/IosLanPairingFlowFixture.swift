import Foundation
import Network
import Security

private enum FixtureError: Error { case wrongIdentity, wrongStage, wrongTrust, wrongQrParsing }

@main @MainActor
struct IosLanPairingFlowFixture {
    static func main() async throws {
        try verifyQrEnvelope()
        let args = CommandLine.arguments
        guard args.count == 5, let port = NWEndpoint.Port(args[1]),
              let secret = try FileHandle.standardInput.readToEnd().flatMap({ String(data: $0, encoding: .ascii) })
        else { throw FixtureError.wrongIdentity }
        let storage = FixtureStorage()
        let trust = try readTrust(args[4], storage: storage)
        let coordinator = try IosLanPairingFlow(trust: trust, deviceLabel: "iOS flow fixture")
        coordinator.fixturePair(port: port, id: String(repeating: "a", count: 32), method: args[2], input: secret)
        var confirm = 0
        let peerPin = String(repeating: "b", count: 64)
        for _ in 0..<250 {
            switch coordinator.stage {
            case .confirm:
                guard confirm == 0, coordinator.peerToConfirm?.certificateSha256 == peerPin else {
                    throw FixtureError.wrongTrust
                }
                confirm += 1
                if args[3] == "cancel" {
                    coordinator.stop()
                    try await Task.sleep(for: .milliseconds(300))
                    guard coordinator.stage == .idle, try trust.approvedPeers().isEmpty else {
                        throw FixtureError.wrongTrust
                    }
                    print("PASS cancelled without late grant")
                    return
                }
                coordinator.decide(approve: args[3] != "declined")
            case .paired:
                guard args[3] == "grant", confirm == 1, coordinator.approvedPins == [peerPin],
                      coordinator.savedPeer?.certificateSha256 == peerPin,
                      try trust.approvedPeers() == [peerPin] else { throw FixtureError.wrongTrust }
                try coordinator.forget(peerPin)
                guard coordinator.approvedPins.isEmpty, try trust.approvedPeers().isEmpty else {
                    throw FixtureError.wrongTrust
                }
                print("PASS confirmed, saved and forgotten")
                return
            case .failed:
                guard args[3] != "grant",
                      confirm == (args[3] == "wrong" ? 0 : 1),
                      try trust.approvedPeers().isEmpty else { throw FixtureError.wrongTrust }
                print("PASS refused without grant")
                return
            default: break
            }
            try await Task.sleep(for: .milliseconds(25))
        }
        coordinator.stop()
        throw FixtureError.wrongStage
    }

    private static func verifyQrEnvelope() throws {
        let id = String(repeating: "a", count: 32)
        let secret = String(repeating: "b", count: 32)
        let invalid = [
            "https://example.test/" + id,
            "kototoro-lan:v2:\(id):\(secret)",
            "kototoro-lan:v1:\(id.uppercased()):\(secret)",
            "kototoro-lan:v1:\(id):000123",
            "kototoro-lan:v1:\(id):\(secret):443",
            "kototoro-lan:v1:\(id):\(secret)\n"
        ]
        guard IosLanPairingFlow.qrId("kototoro-lan:v1:\(id):\(secret)") == id,
              invalid.allSatisfy({ IosLanPairingFlow.qrId($0) == nil }) else {
            throw FixtureError.wrongQrParsing
        }
    }

    private static func readTrust(_ path: String, storage: FixtureStorage) throws -> IosLanPeerTrust {
        let p12 = try Data(contentsOf: URL(fileURLWithPath: path))
        let opts = [kSecImportExportPassphrase as String: "testfixture", kSecImportToMemoryOnly as String: true] as [String : Any]
        var entries: CFArray?
        guard SecPKCS12Import(p12 as CFData, opts as CFDictionary, &entries) == errSecSuccess,
              let list = entries as? [[String: Any]], let identity = list.first?[kSecImportItemIdentity as String]
        else { throw FixtureError.wrongIdentity }
        return try IosLanPeerTrust(fixtureIdentity: identity as! SecIdentity, storage: storage)
    }
}

@MainActor
private final class FixtureStorage: IosLanTrustPersistence {
    private var values: [String: Data] = [:]
    func load(account: String) throws -> Data? { values[account] }
    func save(_ data: Data, account: String) throws { values[account] = data }
}
