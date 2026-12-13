import CryptoKit
import Darwin
import Foundation
import Network
import Security

private enum FixtureError: Error { case badIdentity, badPin, wrongFrame, timedOut, closed }
private let queue = DispatchQueue(label: "lan.fixture")
private let fixtureMax = 512 * 1024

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
    return (identity, fingerprint(certificate))
}

private func fingerprint(_ certificate: SecCertificate) -> Data {
    Data(SHA256.hash(data: SecCertificateCopyData(certificate) as Data))
}

private func hex(_ bytes: Data) -> String { bytes.map { String(format: "%02x", $0) }.joined() }

private func pinnedParameters(identity: SecIdentity, expected: String) throws -> NWParameters {
    guard expected.utf8.count == 64, expected.utf8.allSatisfy({
        (48...57).contains($0) || (97...102).contains($0)
    }), let secIdentity = sec_identity_create(identity) else { throw FixtureError.badPin }
    let tls = NWProtocolTLS.Options()
    let options = tls.securityProtocolOptions
    sec_protocol_options_set_local_identity(options, secIdentity)
    sec_protocol_options_set_min_tls_protocol_version(options, .TLSv13)
    sec_protocol_options_set_peer_authentication_required(options, true)
    sec_protocol_options_set_verify_block(options, { _, wrappedTrust, complete in
        let trust = sec_trust_copy_ref(wrappedTrust).takeRetainedValue()
        guard let chain = SecTrustCopyCertificateChain(trust) as? [SecCertificate],
              let leaf = chain.first, hex(fingerprint(leaf)) == expected else {
            output("REJECT client pin")
            complete(false)
            return
        }
        let anchored = SecTrustSetPolicies(trust, SecPolicyCreateBasicX509()) == errSecSuccess &&
            SecTrustSetAnchorCertificates(trust, [leaf] as CFArray) == errSecSuccess &&
            SecTrustSetAnchorCertificatesOnly(trust, true) == errSecSuccess
        complete(anchored && SecTrustEvaluateWithError(trust, nil))
    }, queue)
    let parameters = NWParameters(tls: tls, tcp: NWProtocolTCP.Options())
    parameters.requiredLocalEndpoint = .hostPort(host: .ipv4(.loopback), port: .any)
    return parameters
}

private func receive(_ count: Int, _ connection: NWConnection, _ complete: @escaping (Result<Data, Error>) -> Void) {
    connection.receive(minimumIncompleteLength: count, maximumLength: count) { data, _, _, error in
        if let error { complete(.failure(error)); return }
        guard let data, data.count == count else { complete(.failure(FixtureError.closed)); return }
        complete(.success(data))
    }
}

private func receiveFrame(_ connection: NWConnection, _ completion: @escaping (Result<Data, Error>) -> Void) {
    receive(4, connection) { result in
        do {
            let length = try result.get().reduce(0) { ($0 << 8) | Int($1) }
            guard length <= fixtureMax else { throw FixtureError.wrongFrame }
            if length == 0 { completion(.success(Data())); return }
            receive(length, connection, completion)
        } catch { completion(.failure(error)) }
    }
}

private func serve(_ connection: NWConnection, done: @escaping (Error?) -> Void) {
    receiveFrame(connection) { data in
        do {
            guard try data.get() == Data([1, 2, 3]) else { throw FixtureError.wrongFrame }
            receiveFrame(connection) { end in
                do {
                    guard try end.get().isEmpty else { throw FixtureError.wrongFrame }
                    connection.send(content: Data([0, 0, 0, 3, 4, 5, 6, 0, 0, 0, 0]), completion: .contentProcessed(done))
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
        guard args.count == 3 else { throw FixtureError.badIdentity }
        let (identity, pin) = try readIdentity(at: args[1])
        let listener = try NWListener(using: pinnedParameters(identity: identity, expected: args[2]))
        var done = false
        let semaphore = DispatchSemaphore(value: 0)
        var accepted: NWConnection?
        var valid = false
        let finish: (Error?) -> Void = { error in
            if done { return }
            done = true
            valid = error == nil
            if let error { output("FAIL \(error)") } else { output("PASS Apple TLS frames") }
            accepted?.cancel()
            listener.cancel()
            semaphore.signal()
        }
        listener.stateUpdateHandler = { status in
            switch status {
            case .ready:
                if let port = listener.port { output("READY \(port.rawValue) \(hex(pin))") }
                else { finish(FixtureError.closed) }
            case .failed(let error): finish(error)
            default: break
            }
        }
        listener.newConnectionHandler = { connection in
            guard accepted == nil else { connection.cancel(); return }
            accepted = connection
            connection.stateUpdateHandler = { status in
                switch status {
                case .ready: serve(connection, done: finish)
                case .failed(let error): finish(error)
                default: break
                }
            }
            connection.start(queue: queue)
        }
        listener.start(queue: queue)
        if semaphore.wait(timeout: .now() + 20) == .timedOut { throw FixtureError.timedOut }
        if !valid { exit(1) }
    }
}
