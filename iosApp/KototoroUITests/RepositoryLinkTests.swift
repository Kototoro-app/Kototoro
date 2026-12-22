import XCTest

final class RepositoryLinkTests: XCTestCase {
    func testSupportedHubLinksPreserveEncodedRepositoryAddress() throws {
        let addresses = [
            "MIHON": "https://github.com/keiyoushi/extensions/raw/repo/index.pb",
            "ANIYOMI": "https://raw.githubusercontent.com/aniyomiorg/aniyomi-extensions/repo/index.min.json",
            "TSUNDOKU": "https://github.com/NovelSourcery/extensions/raw/repo/index.pb",
            "JAR": "https://github.com/InvalidDavid/UMA",
            "CLOUDSTREAM": "https://raw.githubusercontent.com/recloudstream/extensions/builds/repo.json",
            "TVBOX": "https://cj.rycjapi.com/api.php/provide/vod/at/xml/",
        ]
        for (kind, address) in addresses {
            var link = URLComponents(string: "kototoro://add-repo")!
            link.queryItems = [URLQueryItem(name: "url", value: address), URLQueryItem(name: "kind", value: kind)]
            let parsed = try RepositoryLink.parse(link.string!, defaultKind: "MIHON")
            XCTAssertEqual(parsed.kind, kind)
            XCTAssertEqual(parsed.url.absoluteString, address)
        }
        let parsed = try RepositoryLink.parse(
            "kototoro://add-repo?url=https%3A%2F%2Fexample.org%2Ffeed%3Fa%3D1%26b%3D%252F&kind=JAR", defaultKind: "MIHON")
        XCTAssertEqual(parsed.url.absoluteString, "https://example.org/feed?a=1&b=%2F")
    }

    /// Repositories' own pages still link with the Tachiyomi/Aniyomi schemes; Android infers the kind from them.
    func testLegacySchemesImplyTheirKind() throws {
        let address = "https://raw.githubusercontent.com/LittleSurvival/copymanga-copy20/repo/index.min.json"
        let encoded = address.addingPercentEncoding(withAllowedCharacters: .alphanumerics)!
        for (scheme, kind) in [("tachiyomi", "MIHON"), ("aniyomi", "ANIYOMI"), ("anikku", "ANIYOMI")] {
            let parsed = try RepositoryLink.parse("\(scheme)://add-repo?url=\(encoded)", defaultKind: "JAR")
            XCTAssertEqual(parsed.kind, kind, scheme)
            XCTAssertEqual(parsed.url.absoluteString, address)
        }
        // An explicit kind still wins over the scheme.
        XCTAssertEqual(try RepositoryLink.parse("tachiyomi://add-repo?url=\(encoded)&kind=tsundoku", defaultKind: "MIHON").kind,
                       "TSUNDOKU")
    }

    func testBareAndUntypedLinksUseAutomaticOrManualChoice() throws {
        let address = "https://example.org/index.json?key=a%2Fb&x=1"
        var link = URLComponents(string: "kototoro://add-repo")!
        link.queryItems = [URLQueryItem(name: "url", value: address)]
        for value in [address, link.string!] {
            for choice in [RepositoryLink.automatic, "JAR"] {
                let parsed = try RepositoryLink.parse(value, defaultKind: choice)
                XCTAssertEqual(parsed.kind, choice)
                XCTAssertEqual(parsed.url.absoluteString, address)
                XCTAssertEqual(parsed.indexCandidates, [parsed.url])
            }
        }
        XCTAssertFalse(RepositoryLink.kinds.contains(RepositoryLink.automatic))
    }

    func testAutomaticFolderDiscoveryAndDirectDocument() throws {
        let folder = try RepositoryLink.parse("https://example.org/repo/", defaultKind: RepositoryLink.automatic)
        XCTAssertEqual(folder.indexCandidates.map { $0.lastPathComponent }, ["index.pb", "repo.json", "index.json", "index.min.json"])
        let document = try RepositoryLink.parse("https://example.org/tv.txt", defaultKind: RepositoryLink.automatic)
        XCTAssertEqual(document.indexCandidates, [document.url])
    }

    func testExtensionlessEndpointsKeepQueryAndTryBarePathLast() throws {
        for kind in [RepositoryLink.automatic, "ANIYOMI"] {
            let api = try RepositoryLink.parse("https://example.org/api?key=a%2Fb&v=2", defaultKind: kind)
            XCTAssertEqual(api.indexCandidates, [api.url])
            let bare = try RepositoryLink.parse("https://example.org/feed", defaultKind: kind)
            XCTAssertEqual(bare.indexCandidates.map { $0.lastPathComponent },
                           ["index.pb", "repo.json", "index.json", "index.min.json", "feed"])
        }
    }

    /// Cloudstream repositories saved by folder are found again by `repo.json`, or by a lone `plugins.json` list.
    func testCloudstreamFolderTriesItsPluginList() throws {
        let link = try RepositoryLink.parse("https://example.org/builds", defaultKind: "CLOUDSTREAM")
        XCTAssertEqual(link.indexCandidates.map { $0.lastPathComponent },
                       ["index.pb", "repo.json", "index.json", "index.min.json", "plugins.json", "builds"])
        let mihon = try RepositoryLink.parse("https://example.org/builds", defaultKind: "MIHON")
        XCTAssertFalse(mihon.indexCandidates.contains { $0.lastPathComponent == "plugins.json" })
    }

    /// Cloudstream's own links name the repository without a kind, and shortcodes are told apart from addresses.
    func testCloudstreamRepositoryLinks() throws {
        let scheme = try RepositoryLink.parse("cloudstreamrepo://raw.githubusercontent.com/a/b/builds/repo.json",
                                              defaultKind: "MIHON")
        XCTAssertEqual(scheme.kind, "CLOUDSTREAM")
        XCTAssertEqual(scheme.url.absoluteString, "https://raw.githubusercontent.com/a/b/builds/repo.json")
        let share = try RepositoryLink.parse("https://cs.repo/?https://example.org/repo.json", defaultKind: "AUTO")
        XCTAssertEqual(share.kind, "CLOUDSTREAM")
        XCTAssertEqual(share.url.absoluteString, "https://example.org/repo.json")
        XCTAssertTrue(RepositoryLink.isCloudstreamShortcode("megarepo"))
        XCTAssertFalse(RepositoryLink.isCloudstreamShortcode("https://example.org"))
        XCTAssertFalse(RepositoryLink.isCloudstreamShortcode("two words"))
        XCTAssertFalse(RepositoryLink.isCloudstreamShortcode("not-a-repository"))
    }

    /// Shortcodes reach the third-party shorteners only when the user picked the Cloudstream type.
    func testCloudstreamShortcodesResolveOnlyForTheCloudstreamType() {
        XCTAssertTrue(RepositoryLink.resolvesCloudstreamShortcode("megarepo", kind: "CLOUDSTREAM"))
        XCTAssertTrue(RepositoryLink.resolvesCloudstreamShortcode(" megarepo ", kind: "CLOUDSTREAM"))
        XCTAssertFalse(RepositoryLink.resolvesCloudstreamShortcode("megarepo", kind: RepositoryLink.automatic))
        XCTAssertFalse(RepositoryLink.resolvesCloudstreamShortcode("keiyoushi", kind: "MIHON"))
        XCTAssertFalse(RepositoryLink.resolvesCloudstreamShortcode("https://example.org/repo.json", kind: "CLOUDSTREAM"))
    }

    func testMalformedAndUnsupportedLinksFailBeforeImport() {
        for link in [
            "kototoro://add-repo?url=https://example.org&kind=MIHON&kind=JAR",
            "kototoro://add-repo?url=https://example.org&url=https://other.org&kind=MIHON",
            "kototoro://add-repo?url=https://example.org&kind=AUTO",
            "kototoro://add-repo?url=https://example.org&kind",
            "kototoro://other?url=https://example.org&kind=MIHON",
            "kototoro://add-repo?url=file:///private/data&kind=MIHON",
            "https://user:secret@example.org/index.json",
        ] { XCTAssertThrowsError(try RepositoryLink.parse(link, defaultKind: "MIHON"), link) }
    }
}
