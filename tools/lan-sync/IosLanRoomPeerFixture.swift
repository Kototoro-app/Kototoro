import Darwin
import Foundation
import Network
import KototoroShared
import Security
import os

private enum FixtureError: Error { case badIdentity, badPin, wrongFrame, noInterface }

private func readIdentity(at path: String) throws -> (SecIdentity, Data) {
    var result: CFArray?
    var options: [String: Any] = [kSecImportExportPassphrase as String: "testfixture"]
    if #available(iOS 18, macOS 15, *) { options[kSecImportToMemoryOnly as String] = true }
    let encoded = try Data(contentsOf: URL(fileURLWithPath: path))
    let status = SecPKCS12Import(encoded as CFData, options as CFDictionary, &result)
    guard status == errSecSuccess, let entries = result as? [[String: Any]],
          let identityValue = entries.first?[kSecImportItemIdentity as String] else { throw FixtureError.badIdentity }
    let identity = identityValue as! SecIdentity
    var certificate: SecCertificate?
    guard SecIdentityCopyCertificate(identity, &certificate) == errSecSuccess, let certificate else {
        throw FixtureError.badIdentity
    }
    return (identity, LanPeerTlsTransport.fingerprint(certificate))
}

private func hex(_ bytes: Data) -> String { bytes.map { String(format: "%02x", $0) }.joined() }

private func decodePin(_ text: String) -> Data? {
    let chars = Array(text.utf8)
    guard chars.count == 64 else { return nil }
    func hexDigit(_ b: UInt8) -> UInt8? {
        if (48...57).contains(b) { return b - 48 }
        if (97...102).contains(b) { return b - 87 }
        return nil
    }
    var result = Data()
    for i in stride(from: 0, to: chars.count, by: 2) {
        guard let high = hexDigit(chars[i]), let low = hexDigit(chars[i + 1]) else { return nil }
        result.append(high << 4 | low)
    }
    return result
}

private func output(_ line: String) {
    FileHandle.standardOutput.write(Data((line + "\n").utf8))
}

@main @MainActor
struct IosLanRoomPeerFixture {
    static func main() async throws {
        let args = CommandLine.arguments
        if args.count == 3 && args[1] == "init" {
            let library = try IosLibrary(databasePath: args[2])
            defer { library.close() }
            _ = try await library.sourceStates()
            return
        }
        guard args.count == 5 || args.count == 6,
              let expectedChanged = Int32(args[4]) else { throw FixtureError.wrongFrame }
        let (identity, pin) = try readIdentity(at: args[1])
        guard let client = decodePin(args[2]) else { throw FixtureError.badPin }
        let library = try IosLibrary(databasePath: args[3])
        defer { library.close() }
        library.updateSources(sources: [IosSource(name: "LAN_FIXTURE", title: "Test source", locale: "en",
            contentType: "MANGA", kind: "kotatsu", group: "", groupLanguages: 0)])
        let transport: LanPeerTlsTransport
        let host: NWEndpoint.Host
        if args.count == 6 {
            let (interface, selectedHost) = try selectedIPv4(on: args[5])
            transport = try LanPeerTlsTransport(identity: identity, trustedPeerPin: client, interface: interface)
            host = selectedHost
            output("Scoped IPv4 fixture interface ready")
        } else {
            transport = try LanPeerTlsTransport(loopbackIdentity: identity, trustedPeerPin: client)
            host = .ipv4(.loopback)
        }
        let watchdog = Task.detached {
            try? await Task.sleep(nanoseconds: 75_000_000_000)
            if !Task.isCancelled { exit(2) }
        }
        defer { watchdog.cancel() }
        var hold: NWListener?
        var accepted = false
        defer { hold?.cancel() }
        try await withCheckedThrowingContinuation { (done: CheckedContinuation<Void, Error>) in
            do {
                let listener = try transport.listen(on: host) { channel in
                    Task { @MainActor in
                        guard !accepted else { channel.cancel(); return }
                        accepted = true
                        do {
                            let result = try await IosLanPeerSync.exchange(
                                channel: channel, library: library, initiator: false, enabledOnlineSources: ["LAN_FIXTURE"])
                            guard result.changed == expectedChanged && result.skipped == 1 else { throw FixtureError.wrongFrame }
                            output("PASS iOS Room: \(result.changed) changed, \(result.skipped) unmatched")
                            done.resume()
                        } catch { done.resume(throwing: error) }
                    }
                }
                hold = listener
                listener.stateUpdateHandler = { state in
                    if case .ready = state, let port = listener.port {
                        output("READY \(port.rawValue) \(hex(pin))")
                    }
                }
                listener.start(queue: transport.queue)
            } catch { done.resume(throwing: error) }
        }
    }

    private static func selectedIPv4(on name: String) throws -> (NWInterface, NWEndpoint.Host) {
        let queue = DispatchQueue(label: "kototoro.room-fixture.path")
        let ready = DispatchSemaphore(value: 0)
        let monitor = NWPathMonitor()
        let selected = OSAllocatedUnfairLock(initialState: Optional<(NWInterface, NWEndpoint.Host)>.none)
        monitor.pathUpdateHandler = { path in
            if let interface = path.availableInterfaces.first(where: { $0.name == name }),
               case let .ipv4(ip)? = IosLanOnLink.localHost(on: interface) {
                selected.withLock { $0 = (interface, .ipv4(ip)) }
            }
            ready.signal()
        }
        monitor.start(queue: queue)
        let signalled = ready.wait(timeout: .now() + 4) == .success
        let candidate = queue.sync { () -> (NWInterface, NWEndpoint.Host)? in
            monitor.pathUpdateHandler = nil
            monitor.cancel()
            return selected.withLock { $0 }
        }
        guard signalled, let candidate else { throw FixtureError.noInterface }
        return candidate
    }
}
