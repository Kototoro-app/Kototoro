import Foundation
import Security

enum IosLanDeviceIdentityError: Error {
    case inconsistentIdentity, invalidCertificate, unsupportedKey
    case security(OSStatus)
}

/** A unique, device-local identity, created only on explicit LAN setup. */
@MainActor
enum IosLanDeviceIdentity {
    private static let keyTag = Data("org.kototoro.lan.device-key.v1".utf8)
    private static let certName = "lan-device-certificate"
    private static let certStore = IosLanTrustKeychain(service: "org.kototoro.lan.device-identity.v1")

    static func loadOrCreate() throws -> SecIdentity {
        let certificate = try certStore.load(account: certName)
        if let key = try loadKey() {
            if let certificate {
                return try bind(certificate, to: key)
            }
            // Recover an interrupted initial creation; no certificate/pin was published.
            return try createCertificate(for: key)
        }
        // A saved certificate with no key is not a reason to silently change peer identity.
        guard certificate == nil else { throw IosLanDeviceIdentityError.inconsistentIdentity }
        let settings: [String: Any] = [
            kSecAttrKeyType as String: kSecAttrKeyTypeECSECPrimeRandom,
            kSecAttrKeySizeInBits as String: 256,
            kSecPrivateKeyAttrs as String: [
                kSecAttrIsPermanent as String: true,
                kSecAttrApplicationTag as String: keyTag,
                kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly,
                kSecAttrSynchronizable as String: false,
            ],
        ]
        var error: Unmanaged<CFError>?
        guard let key = SecKeyCreateRandomKey(settings as CFDictionary, &error) else {
            if let error { throw error.takeRetainedValue() as Error }
            throw IosLanDeviceIdentityError.unsupportedKey
        }
        return try createCertificate(for: key)
    }

    private static func loadKey() throws -> SecKey? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassKey,
            kSecAttrKeyClass as String: kSecAttrKeyClassPrivate,
            kSecAttrKeyType as String: kSecAttrKeyTypeECSECPrimeRandom,
            kSecAttrApplicationTag as String: keyTag,
            kSecAttrSynchronizable as String: false,
            kSecReturnRef as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess else { throw IosLanDeviceIdentityError.security(status) }
        guard let result, CFGetTypeID(result) == SecKeyGetTypeID() else {
            throw IosLanDeviceIdentityError.inconsistentIdentity
        }
        return (result as! SecKey)
    }

    private static func createCertificate(for key: SecKey) throws -> SecIdentity {
        let certificate = try IosLanLocalCertificate.make(key: key)
        let identity = try bind(certificate, to: key)
        try certStore.save(certificate, account: certName)
        return identity
    }

    nonisolated static func bind(_ der: Data, to key: SecKey, at now: Date = Date()) throws -> SecIdentity {
        guard der.count <= 1024, let certificate = SecCertificateCreateWithData(nil, der as CFData),
              let from = SecCertificateCopyNotValidBeforeDate(certificate) as Date?,
              let to = SecCertificateCopyNotValidAfterDate(certificate) as Date?,
              from <= now, now < to,
              let identity = SecIdentityCreate(nil, certificate, key) else {
            throw IosLanDeviceIdentityError.invalidCertificate
        }
        return identity
    }
}

/** Encodes a single fixed RFC 5280 leaf profile; all key generation and signing use Security.framework. */
enum IosLanLocalCertificate {
    static func make(key: SecKey, at now: Date = Date()) throws -> Data {
        guard let publicKey = SecKeyCopyPublicKey(key),
              let publicPoint = SecKeyCopyExternalRepresentation(publicKey, nil) as Data?,
              publicPoint.count == 65, publicPoint.first == 4,
              SecKeyIsAlgorithmSupported(key, .sign, .ecdsaSignatureMessageX962SHA256) else {
            throw IosLanDeviceIdentityError.unsupportedKey
        }

        var serial = [UInt8](repeating: 0, count: 16)
        let status = serial.withUnsafeMutableBytes { bytes -> OSStatus in
            guard let base = bytes.baseAddress else { return errSecAllocate }
            return SecRandomCopyBytes(kSecRandomDefault, bytes.count, base)
        }
        guard status == errSecSuccess else { throw IosLanDeviceIdentityError.security(status) }
        serial[0] = (serial[0] & 0x3f) | 0x40 // nonzero, positive, canonical 16-byte integer.

        let ecdsa = sequence(tag(0x06, [0x2a, 0x86, 0x48, 0xce, 0x3d, 0x04, 0x03, 0x02]))
        let cn = sequence(tag(0x31, sequence(tag(0x06, [0x55, 0x04, 0x03]) +
            tag(0x0c, Data("Kototoro LAN Peer".utf8)))))
        let algorithm = sequence(tag(0x06, [0x2a, 0x86, 0x48, 0xce, 0x3d, 0x02, 0x01]) +
            tag(0x06, [0x2a, 0x86, 0x48, 0xce, 0x3d, 0x03, 0x01, 0x07]))
        let spki = sequence(algorithm + tag(0x03, Data([0]) + publicPoint))
        let constraint = certificateExtension([0x55, 0x1d, 0x13], critical: true, value: sequence(Data()))
        let usage = certificateExtension([0x55, 0x1d, 0x0f], critical: true, value: tag(0x03, [7, 0x80]))
        let ekuBase: [UInt8] = [0x2b, 0x06, 0x01, 0x05, 0x05, 0x07, 0x03]
        let eku = certificateExtension([0x55, 0x1d, 0x25], critical: false,
            value: sequence(tag(0x06, ekuBase + [1]) + tag(0x06, ekuBase + [2])))
        let valid = sequence(date(now.addingTimeInterval(-86_400)) + date(now.addingTimeInterval(3_652 * 86_400)))
        let content = sequence(tag(0xa0, tag(0x02, [2])) + tag(0x02, serial) + ecdsa + cn + valid + cn +
            spki + tag(0xa3, sequence(constraint + usage + eku)))

        var error: Unmanaged<CFError>?
        guard let signature = SecKeyCreateSignature(key, .ecdsaSignatureMessageX962SHA256, content as CFData, &error) as Data? else {
            if let error { throw error.takeRetainedValue() as Error }
            throw IosLanDeviceIdentityError.invalidCertificate
        }
        return sequence(content + ecdsa + tag(0x03, Data([0]) + signature))
    }

    private static func certificateExtension(_ oid: [UInt8], critical: Bool, value: Data) -> Data {
        sequence(tag(0x06, oid) + (critical ? tag(0x01, [255]) : Data()) + tag(0x04, value))
    }

    private static func date(_ date: Date) -> Data {
        let format = DateFormatter()
        format.calendar = Calendar(identifier: .gregorian)
        format.locale = Locale(identifier: "en_US_POSIX")
        format.timeZone = TimeZone(secondsFromGMT: 0)
        format.dateFormat = "yyyyMMddHHmmss'Z'"
        let full = format.string(from: date)
        let year = Int(full.prefix(4)) ?? 0
        if (1950...2049).contains(year) { return tag(0x17, Data(full.dropFirst(2).utf8)) }
        return tag(0x18, Data(full.utf8))
    }

    private static func sequence(_ body: Data) -> Data { tag(0x30, body) }

    private static func tag(_ number: UInt8, _ body: [UInt8]) -> Data { tag(number, Data(body)) }

    private static func tag(_ number: UInt8, _ body: Data) -> Data {
        let length = body.count
        if length < 128 { return Data([number, UInt8(length)]) + body }
        if length < 256 { return Data([number, 0x81, UInt8(length)]) + body }
        // Only the fixed, <1 KiB leaf profile uses this writer.
        return Data([number, 0x82, UInt8(length >> 8), UInt8(length & 0xff)]) + body
    }
}
