import Foundation
import Network

@main
struct IosLanBonjourRecordFixture {
    private static func raw(_ fields: [String]) -> Data {
        fields.reduce(into: Data()) { out, field in
            let bytes = Data(field.utf8)
            out.append(UInt8(bytes.count))
            out.append(bytes)
        }
    }

    static func main() {
        let a = String(repeating: "a", count: 64)
        let b = String(repeating: "b", count: 64)
        let hint = "00112233445566778a856da94e47c420"
        let now = Date(timeIntervalSince1970: 1_799.999)
        guard IosNearbySync.matches(hint, listener: a, client: b, now: now),
              !IosNearbySync.matches(hint, listener: b, client: a, now: now),
              !IosNearbySync.matches(hint, listener: a, client: b, now: now.addingTimeInterval(360)) else {
            fatalError("JVM sync hint fixture mismatch")
        }
        let id = "0123456789abcdef0123456789abcdef"
        let valid = NWTXTRecord(["v": "1", "id": id]).data
        guard IosLanBonjourDiscovery.invitationId(from: valid) == id,
              IosLanBonjourDiscovery.invitationId(from: raw(["id=\(id)", "v=1"])) == id else {
            fatalError("Canonical TXT record not recognized")
        }
        let invalid = [
            raw(["v=1", "id=\(id)", "id=\(id)"]),
            raw(["v=1", "id=\(id)", "code=000123"]),
            raw(["v=2", "id=\(id)"]),
            raw(["v=1", "id=\(id.uppercased())"]),
            raw(["v=1", "id=\(id)"]).dropLast(),
            raw(["v=1", "id=\(id)"]) + Data([0]),
            Data(repeating: 0, count: 65),
        ]
        guard invalid.allSatisfy({ IosLanBonjourDiscovery.invitationId(from: $0) == nil }) else {
            fatalError("Malformed TXT was accepted")
        }
        print("PASS iOS Bonjour record: canonical and seven malformed cases")
    }
}
