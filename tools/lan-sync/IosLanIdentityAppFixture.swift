import Foundation
import Network
import Security
import SwiftUI

// Build only in a separate iOS simulator fixture app with LAN_TLS_LOOPBACK_TEST. Do not ship.
@main @MainActor
struct IosLanIdentityAppFixture: App {
    @State private var probe = IdentityAppProbe()

    var body: some Scene {
        WindowGroup { Text("Kototoro LAN identity fixture").task { probe.test() } }
    }
}

@MainActor
private final class IdentityAppProbe {
    private var listener: NWListener?
    private var ran = false

    func test() {
        guard !ran else { return }
        ran = true
        let args = CommandLine.arguments
        guard args.count >= 2, let bundle = Bundle.main.bundleIdentifier,
              bundle.hasPrefix("org.kototoro.lanidentityfixture"), ["write", "read"].contains(args[1]) else { return }
        let phase = args[1]
        do {
            let identity = try IosLanDeviceIdentity.loadOrCreate()
            let trust = try IosLanPeerTrust(identity: identity)
            let pin = trust.pairingIdentity(name: "Fixture").certificateSha256
            if phase == "read", args.count == 3 {
                try serve(identity: identity, fixtureClientPin: args[2])
            }
            output("PASS \(phase) \(pin)", to: phase)
        } catch { output("FAIL " + String(describing: error), to: phase) }
    }

    private func serve(identity: SecIdentity, fixtureClientPin: String) throws {
        var pin = Data()
        let chars = Array(fixtureClientPin)
        guard chars.count == 64 else { throw LanTlsError.invalidPin }
        for i in stride(from: 0, to: 64, by: 2) {
            guard let byte = UInt8(String(chars[i...i+1]), radix: 16) else { throw LanTlsError.invalidPin }
            pin.append(byte)
        }
        let transport = try LanPeerTlsTransport(loopbackIdentity: identity, trustedPeerPin: pin)
        let listener = try transport.listen(on: .ipv4(.loopback)) { channel in
            channel.start { start in
                guard case .success = start else { channel.cancel(); return }
                channel.receive(maxPayload: 3) { payload in
                    guard case .success(Data([1, 2, 3])) = payload else { channel.cancel(); return }
                    channel.receive(maxPayload: 0) { end in
                        guard case .success(nil) = end else { channel.cancel(); return }
                        channel.send(Data([4, 5, 6])) { sent in
                            guard case .success = sent else { channel.cancel(); return }
                            channel.send(nil) { _ in channel.cancel() }
                        }
                    }
                }
            }
        }
        self.listener = listener
        listener.stateUpdateHandler = { state in
            if case .ready = state, let port = listener.port {
                Task { @MainActor in self.output(String(port.rawValue), to: "port") }
            }
        }
        listener.start(queue: transport.queue)
    }

    private func output(_ result: String, to name: String) {
        try? result.write(to: URL.documentsDirectory.appendingPathComponent("trust-probe-" + name),
                          atomically: true, encoding: .utf8)
    }
}
