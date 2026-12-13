import Darwin
import Foundation
import Network
import KototoroShared

private enum FixtureError: Error { case invalidParameters, noGrant }
private final class SingleAccept: @unchecked Sendable {
    private let lock = NSLock()
    private var used = false
    func claim() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if used { return false }
        used = true
        return true
    }
}

private final class TestConsent: IosLanPairingConsent {
    func approve(peer: IosLanPairIdentity, reply: IosLanPairingReply) {
        reply.accepted(approved: peer.name == "Mac fixture" && peer.certificateSha256 == String(repeating: "b", count: 64))
    }
}

@main @MainActor
struct IosLanConsentFixture {
    static func main() async throws {
        let args = CommandLine.arguments
        if args.count == 3 && args[1] == "respond" {
            try await runResponder(expectGrant: args[2] == "grant")
            return
        }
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
        try checkGrant(grant, expected: expected, local: local)
    }

    private static func runResponder(expectGrant: Bool) async throws {
        let service = IosLanPairing()
        let invite = try await withCheckedThrowingContinuation { (reply: CheckedContinuation<IosLanInvitation, Error>) in
            service.invitation { invitation, error in
                if let invitation { reply.resume(returning: invitation) }
                else { reply.resume(throwing: error ?? FixtureError.invalidParameters) }
            }
        }
        let local = IosLanPairIdentity(name: "iOS fixture", certificateSha256: String(repeating: "a", count: 64))
        let consent = TestConsent()
        let accepted = SingleAccept()
        let queue = DispatchQueue(label: "ios-consent-fixture")
        var listener: NWListener?
        defer { listener?.cancel() }
        let grant = try await withCheckedThrowingContinuation { (reply: CheckedContinuation<IosLanPeerGrant?, Error>) in
            do {
                let bound = try IosNativeLanPairing.loopbackListener { channel in
                    guard accepted.claim() else { channel.cancel(); return }
                    Task { @MainActor in
                        respondOnMain(service, local: local, channel: channel, consent: consent, reply: reply)
                    }
                }
                listener = bound
                bound.stateUpdateHandler = { state in
                    switch state {
                    case .ready:
                        if let port = bound.port {
                            // Test-only private stdout. This invitation belongs to a local fixture, not an app.
                            let line = "PORT \(port.rawValue) \(invite.discoveryId) \(invite.code) \(invite.qrText)\n"
                            FileHandle.standardOutput.write(Data(line.utf8))
                        }
                    case .failed(let error):
                        if accepted.claim() { reply.resume(throwing: error) }
                    default: break
                    }
                }
                bound.start(queue: queue)
            } catch { reply.resume(throwing: error) }
        }
        try checkGrant(grant, expected: expectGrant, local: local)
    }

    private static func respondOnMain(
        _ service: IosLanPairing, local: IosLanPairIdentity, channel: IosNativeLanPairing,
        consent: TestConsent, reply: CheckedContinuation<IosLanPeerGrant?, Error>
    ) {
        service.respond(local: local, pipe: IosNativeLanPairingPipe(channel), consent: consent) { result, error in
            if let error { reply.resume(throwing: error) }
            else { reply.resume(returning: result) }
        }
    }

    private static func checkGrant(_ grant: IosLanPeerGrant?, expected: Bool, local: IosLanPairIdentity) throws {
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
