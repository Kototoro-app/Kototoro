import Darwin
import Foundation
import Network
import KototoroShared

private enum FixtureError: Error { case invalidParameters, noGrant }
private final class TestConsent: IosLanPairingConsent {
    func approve(peer: IosLanPairIdentity, reply: IosLanPairingReply) {
        reply.accepted(approved: peer.name == "Mac fixture" && peer.certificateSha256 == String(repeating: "b", count: 64))
    }
}

@main @MainActor
struct IosLanConsentFixture {
    static func main() async throws {
        let args = CommandLine.arguments
        guard args.count == 4, let port = NWEndpoint.Port(args[1]) else { throw FixtureError.invalidParameters }
        let mode = args[2]
        let expected = args[3] == "grant"
        guard let input = try FileHandle.standardInput.readToEnd(),
              let testSecret = String(data: input, encoding: .ascii), !testSecret.isEmpty else {
            throw FixtureError.invalidParameters
        }
        let id = String(repeating: "a", count: 32)
        let local = IosLanPairIdentity(name: "iOS fixture", certificateSha256: id + id)
        let pipe = IosNativeLanPairingPipe(IosNativeLanPairing.loopbackDial(port: port))
        let service = IosLanPairing()
        let consent = TestConsent()
        let grant = try await withCheckedThrowingContinuation { (done: CheckedContinuation<IosLanPeerGrant?, Error>) in
            let finish: @Sendable (IosLanPeerGrant?, Error?) -> Void = { result, error in
                if let error { done.resume(throwing: error) }
                else { done.resume(returning: result) }
            }
            if mode == "CODE" {
                service.pairWithCode(discoveryId: id, code: testSecret, local: local, pipe: pipe, consent: consent,
                    completionHandler: finish)
            } else {
                service.pairWithQr(text: "kototoro-lan:v1:\(id):\(testSecret)", local: local, pipe: pipe, consent: consent,
                    completionHandler: finish)
            }
        }
        if expected {
            guard let grant, grant.localCertificateSha256 == local.certificateSha256,
                  grant.peer.name == "Mac fixture", grant.peer.certificateSha256 == String(repeating: "b", count: 64)
            else { throw FixtureError.noGrant }
        } else if grant != nil {
            throw FixtureError.noGrant
        }
        print(expected ? "PASS grant" : "PASS no grant")
    }
}
