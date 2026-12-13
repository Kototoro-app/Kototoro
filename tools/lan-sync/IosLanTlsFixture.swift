import Darwin
import Foundation
import Network
import Security

private enum FixtureError: Error { case badIdentity, badPin, wrongFrame, timedOut, closed }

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

#if LAN_GENERATED_IDENTITY_FIXTURE
private func generatedIdentity() throws -> (SecIdentity, Data) {
    let attrs: [String: Any] = [kSecAttrKeyType as String: kSecAttrKeyTypeECSECPrimeRandom,
                                kSecAttrKeySizeInBits as String: 256]
    guard let key = SecKeyCreateRandomKey(attrs as CFDictionary, nil),
          let other = SecKeyCreateRandomKey(attrs as CFDictionary, nil) else { throw FixtureError.badIdentity }
    let der = try IosLanLocalCertificate.make(key: key)
    let identity = try IosLanDeviceIdentity.bind(der, to: key)
    let reopened = try IosLanDeviceIdentity.bind(der, to: key)
    var cert: SecCertificate?
    guard SecIdentityCopyCertificate(reopened, &cert) == errSecSuccess, let cert,
          SecCertificateCopyData(cert) as Data == der else { throw FixtureError.badIdentity }
    do {
        _ = try IosLanDeviceIdentity.bind(der, to: other)
        throw FixtureError.badIdentity
    } catch IosLanDeviceIdentityError.invalidCertificate {}
    do {
        _ = try IosLanDeviceIdentity.bind(Data(der.prefix(8)), to: key)
        throw FixtureError.badIdentity
    } catch IosLanDeviceIdentityError.invalidCertificate {}
    let expired = Date(timeIntervalSinceNow: -4_000 * 86_400)
    do {
        let old = try IosLanLocalCertificate.make(key: key, at: expired)
        _ = try IosLanDeviceIdentity.bind(old, to: key)
        throw FixtureError.badIdentity
    } catch IosLanDeviceIdentityError.invalidCertificate {}
    return (identity, LanPeerTlsTransport.fingerprint(cert))
}
#endif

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

private func serve(_ channel: LanProgressTlsChannel, done: @escaping (Error?) -> Void) {
    channel.receive(maxPayload: 3) { data in
        do {
            guard try data.get() == Data([1, 2, 3]) else { throw FixtureError.wrongFrame }
            channel.receive(maxPayload: 0) { end in
                do {
                    guard try end.get() == nil else { throw FixtureError.wrongFrame }
                    channel.send(Data([4, 5, 6])) { frame in
                        do {
                            try frame.get()
                            channel.send(nil) { sent in
                                do { try sent.get(); done(nil) } catch { done(error) }
                            }
                        } catch { done(error) }
                    }
                } catch { done(error) }
            }
        } catch { done(error) }
    }
}

private func output(_ line: String) {
    FileHandle.standardOutput.write(Data((line + "\n").utf8))
}

@main
struct IosLanTlsFixture {
    static func main() throws {
        let args = CommandLine.arguments
        guard args.count == 3 || (args.count == 4 && args[3] == "cancel") else { throw FixtureError.badIdentity }
        #if LAN_GENERATED_IDENTITY_FIXTURE
        let (identity, pin) = try args[1] == "generate" ? generatedIdentity() : readIdentity(at: args[1])
        #else
        let (identity, pin) = try readIdentity(at: args[1])
        #endif
        guard let clientPin = decodePin(args[2]) else { throw FixtureError.badPin }
        let transport = try LanPeerTlsTransport(loopbackIdentity: identity, trustedPeerPin: clientPin)
        var done = false
        let semaphore = DispatchSemaphore(value: 0)
        var accepted: LanProgressTlsChannel?
        var listener: NWListener?
        var valid = false
        let finish: (Error?) -> Void = { error in
            if done { return }
            done = true
            valid = error == nil
            if let error { output("FAIL \(error)") } else { output("PASS Apple TLS frames") }
            accepted?.cancel()
            listener?.cancel()
            semaphore.signal()
        }
        let boundListener = try transport.listen(on: .ipv4(.loopback)) { channel in
            guard accepted == nil else { channel.cancel(); return }
            accepted = channel
            channel.start { result in
                do {
                    try result.get()
                    serve(channel, done: finish)
                    if args.count == 4 {
                        transport.queue.asyncAfter(deadline: .now() + .milliseconds(200)) { channel.cancel() }
                    }
                }
                catch { finish(error) }
            }
        }
        listener = boundListener
        boundListener.stateUpdateHandler = { status in
            switch status {
            case .ready:
                if let port = boundListener.port { output("READY \(port.rawValue) \(hex(pin))") }
                else { finish(FixtureError.closed) }
            case .failed(let error): finish(error)
            default: break
            }
        }
        boundListener.start(queue: transport.queue)
        if semaphore.wait(timeout: .now() + 20) == .timedOut { throw FixtureError.timedOut }
        if !valid { exit(1) }
    }
}
