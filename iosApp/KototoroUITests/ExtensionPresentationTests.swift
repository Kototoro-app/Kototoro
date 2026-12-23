import XCTest

final class ExtensionPresentationTests: XCTestCase {
    private func catalog(_ package: String = "test.extension", ecosystem: String = "MIHON",
                         code: Int64 = 2, repository: String = "repo-a", adult: Bool = false,
                         languages: [String] = ["zh", "en"]) -> CatalogExtension {
        CatalogExtension(packageName: package, ecosystem: ecosystem, title: "书源组合", version: "1.2",
                         versionCode: code, languages: languages, sourceNames: ["中文漫画", "English Comics"],
                         isAdult: adult, repositoryID: repository, repositoryTitle: "测试仓库", iconURL: nil)
    }

    private func installed(ecosystem: String = "MIHON", code: Int64 = 1,
                           adult: Bool? = nil) -> InstalledExtension {
        InstalledExtension(packageName: "test.extension", versionCode: code, sha256: "hash", ecosystem: ecosystem,
                           bundled: false, displayName: "已安装书源", versionName: "1.1", isAdult: adult)
    }

    func testMarketActionFollowsOnlyTheSelectedSitesEnabledState() {
        let installed = installed(ecosystem: "JAR")
        for enabled in [false, true] {
            let source = ("KOMIIC", installed.packageName, installed.ecosystem, false, enabled)
            XCTAssertEqual(MarketSiteAction.resolve(key: "KOMIIC", installed: installed,
                                                    source: source, showAdult: false),
                           enabled ? .open : .enableAndOpen)
            XCTAssertEqual(MarketSiteAction.resolve(key: "OTHER", installed: installed,
                                                    source: source, showAdult: false), .unavailable)
        }
    }

    func testMissingHiddenAndShadowedMarketSitesNeverOfferToOpen() {
        let installed = installed(ecosystem: "JAR")
        XCTAssertEqual(MarketSiteAction.resolve(key: "A", installed: installed,
                                                source: nil, showAdult: false), .unavailable)
        XCTAssertEqual(MarketSiteAction.resolve(key: "A", installed: installed,
            source: ("A", installed.packageName, "JAR", true, true), showAdult: false), .unavailable)
        XCTAssertEqual(MarketSiteAction.resolve(key: "A", installed: installed,
            source: ("A", installed.packageName, "JAR", true, true), showAdult: true), .open)
        for owner in [("another.package", "JAR"), (installed.packageName, "MIHON")] {
            XCTAssertEqual(MarketSiteAction.resolve(key: "A", installed: installed,
                source: ("A", owner.0, owner.1, false, false), showAdult: false), .otherProvider)
        }
    }

    func testOlderHostReplyRemainsReadableWithoutDisplayMetadata() throws {
        let json = #"{"packageName":"test.extension","versionCode":1,"sha256":"hash","ecosystem":"MIHON","bundled":false}"#
        let local = try JSONDecoder().decode(InstalledExtension.self, from: Data(json.utf8))
        let row = try XCTUnwrap(ExtensionIndex.summaries(installed: [local], available: [catalog()], activeID: nil).first)
        XCTAssertEqual(row.title, "书源组合")
        XCTAssertEqual(row.installedVersion, "构建 1")
        XCTAssertEqual(row.sourceNames, ["中文漫画", "English Comics"])
        XCTAssertEqual(row.state, .update)
    }

    func testSamePackageInDifferentEcosystemsHasIndependentState() throws {
        let rows = ExtensionIndex.summaries(installed: [installed()],
            available: [catalog(), catalog(ecosystem: "ANIYOMI")], activeID: "ANIYOMI:test.extension")
        XCTAssertEqual(rows.count, 2)
        XCTAssertEqual(rows.first { $0.ecosystem == "MIHON" }?.state, .update)
        XCTAssertEqual(rows.first { $0.ecosystem == "ANIYOMI" }?.state, .installing)
        XCTAssertNil(rows.first { $0.ecosystem == "ANIYOMI" }?.installed)
    }

    func testSamePackageInAnotherEcosystemNeverListsThisPackagesSources() {
        var parser = installed(ecosystem: "JAR")
        parser.sourceIds = ["SHARED_SITE", "PARSER_ONLY"]
        let provides = parser.providedSourceMatcher()
        XCTAssertTrue(provides("PARSER_ONLY", "JAR", "test.extension"))
        // The same wire name served by the Cloudstream plugin of the same package is the other package's switch.
        XCTAssertFalse(provides("SHARED_SITE", "CLOUDSTREAM", "test.extension"))
        XCTAssertFalse(provides("PARSER_ONLY", "JAR", "another.package"))
        XCTAssertFalse(provides("NOT_PROVIDED", "JAR", "test.extension"))
        // Older hosts send no source IDs: nothing is listed rather than everything.
        XCTAssertFalse(installed(ecosystem: "JAR").providedSourceMatcher()("PARSER_ONLY", "JAR", "test.extension"))
    }

    func testNewestRepositoryWinsAndEqualVersionsHaveStableSelection() throws {
        let candidates = [catalog(code: 2, repository: "repo-z"), catalog(code: 3, repository: "repo-b"),
                          catalog(code: 3, repository: "repo-a")]
        for values in [candidates, Array(candidates.reversed())] {
            let row = try XCTUnwrap(ExtensionIndex.summaries(installed: [], available: values, activeID: nil).first)
            XCTAssertEqual(row.available?.repositoryID, "repo-a")
            XCTAssertEqual(row.available?.versionCode, 3)
        }
    }

    func testOlderCatalogStillOffersInstallationThroughExistingRuntime() throws {
        let row = try XCTUnwrap(ExtensionIndex.summaries(installed: [installed(code: 5)],
            available: [catalog(code: 2)], activeID: nil).first)
        XCTAssertEqual(row.state, .installed)
        XCTAssertTrue(row.permitsInstallation)
        XCTAssertEqual(row.title, "已安装书源")
    }

    func testReadableSourceNameReplacesTechnicalPackageNameWithoutRepository() throws {
        var local = installed()
        local.displayName = local.packageName
        local.sourceNames = ["再漫画"]
        let row = try XCTUnwrap(ExtensionIndex.summaries(installed: [local], available: [], activeID: nil).first)
        XCTAssertEqual(row.title, "再漫画")
    }

    func testPackageStemAliasUsesReadableSourceName() throws {
        var local = installed()
        local.displayName = "Tachiyomi: Extension"
        local.sourceNames = ["再漫画"]
        let row = try XCTUnwrap(ExtensionIndex.summaries(installed: [local], available: [], activeID: nil).first)
        XCTAssertEqual(row.title, "再漫画")
        local.displayName = "作者命名"
        let named = try XCTUnwrap(ExtensionIndex.summaries(installed: [local], available: [], activeID: nil).first)
        XCTAssertEqual(named.title, "作者命名")
    }

    func testInstalledNameSourcesAndIconSurviveMissingRepositoryWithPersistedMetadata() throws {
        let icon = try XCTUnwrap(URL(string: "https://repo.example/icon/test.png"))
        let metadata = ExtensionDisplayMetadata(title: "Mihon: 再漫画", languages: ["zh"],
                                                sourceNames: ["再漫画"], iconURL: icon)
        let restored = try JSONDecoder().decode([String: ExtensionDisplayMetadata].self,
            from: JSONEncoder().encode(["MIHON:test.extension": metadata]))
        let json = #"{"packageName":"test.extension","versionCode":1,"sha256":"hash","ecosystem":"MIHON","bundled":false}"#
        let local = try JSONDecoder().decode(InstalledExtension.self, from: Data(json.utf8))
        let row = try XCTUnwrap(ExtensionIndex.summaries(installed: [local], available: [],
                                                        activeID: nil, metadata: restored).first)
        XCTAssertEqual(row.title, "再漫画")
        XCTAssertEqual(row.iconURL, icon)
        XCTAssertEqual(row.sourceNames, ["再漫画"])
        XCTAssertEqual(row.languages, ["zh"])
        XCTAssertEqual(row.state, .installed)
        XCTAssertFalse(row.permitsInstallation)
    }

    func testInstalledAdultExtensionRemainsManageableWhenDiscoveryIsHidden() throws {
        let available = try XCTUnwrap(ExtensionIndex.summaries(installed: [],
            available: [catalog(adult: true)], activeID: nil).first)
        let local = try XCTUnwrap(ExtensionIndex.summaries(installed: [installed(adult: true)],
            available: [catalog(adult: true)], activeID: nil).first)
        XCTAssertFalse(ExtensionFilter().matches(available))
        XCTAssertTrue(ExtensionFilter(showAdult: true).matches(available))
        XCTAssertTrue(ExtensionFilter().matches(local))
        XCTAssertTrue(ExtensionFilter(scope: .installed).matches(local))
    }

    func testSearchMatchesContainedSourceRepositoryAndLocalizedLanguage() throws {
        let row = try XCTUnwrap(ExtensionIndex.summaries(installed: [], available: [catalog()], activeID: nil).first)
        for query in ["English Comics", "测试仓库", ExtensionLanguage.title("zh"), "多语言", " TEST.EXTENSION "] {
            XCTAssertTrue(ExtensionFilter(query: query).matches(row), query)
        }
        XCTAssertTrue(ExtensionFilter(ecosystems: ["MIHON", "ANIYOMI"], languages: ["zh"], scope: .available).matches(row))
        XCTAssertTrue(ExtensionFilter(languages: ["all"]).matches(row))
        XCTAssertFalse(ExtensionFilter(ecosystems: ["ANIYOMI", "IREADER"]).matches(row))
        XCTAssertFalse(ExtensionFilter(languages: ["ja"]).matches(row))
        XCTAssertFalse(ExtensionFilter(scope: .installed).matches(row))
    }

    func testLanguageSelectionMatchesAnySelectedLanguageAndClearingRestoresAll() {
        let rows = ExtensionIndex.summaries(installed: [], available: [
            catalog("zh", languages: ["zh"]), catalog("en", languages: ["en"]),
            catalog("ja", languages: ["ja"]), catalog("both"), catalog("unspecified", languages: []),
            catalog("multi", languages: ["multi"]),
        ], activeID: nil)
        func packages(_ filter: ExtensionFilter) -> Set<String> {
            Set(rows.filter(filter.matches).map(\.packageName))
        }
        // Language-agnostic ("multi"/"all") packages stay visible under any language filter.
        var filter = ExtensionFilter(languages: ["zh", "en"])
        XCTAssertEqual(packages(filter), ["zh", "en", "both", "multi"])
        filter.languages.remove("zh")
        XCTAssertEqual(packages(filter), ["en", "both", "multi"])
        filter.languages.removeAll()
        XCTAssertEqual(packages(filter), ["zh", "en", "ja", "both", "unspecified", "multi"])
        filter.languages = ["all", "ja"]
        XCTAssertEqual(packages(filter), ["both", "multi", "ja"])
        filter.ecosystems = ["ANIYOMI"]
        XCTAssertTrue(packages(filter).isEmpty)
        filter.ecosystems = ["MIHON"]
        filter.scope = .installed
        XCTAssertTrue(packages(filter).isEmpty)
    }

    func testUpdateIsIncludedInInstalledScopeAndSourcesSurviveRepositoryRemoval() throws {
        let local = installed()
        let update = try XCTUnwrap(ExtensionIndex.summaries(installed: [local], available: [catalog()], activeID: nil).first)
        XCTAssertTrue(ExtensionFilter(scope: .installed).matches(update))
        XCTAssertTrue(ExtensionFilter(scope: .updates).matches(update))
        XCTAssertFalse(ExtensionFilter(scope: .available).matches(update))
        var metadata = local
        metadata.sourceNames = ["原有来源"]
        metadata.languages = ["zh"]
        let offline = try XCTUnwrap(ExtensionIndex.summaries(installed: [metadata], available: [], activeID: nil).first)
        XCTAssertEqual(offline.title, "已安装书源")
        XCTAssertEqual(offline.sourceNames, ["原有来源"])
        XCTAssertEqual(offline.state, .installed)
        XCTAssertNil(offline.available)
    }
}

extension ExtensionPresentationTests {
    private func rankedParser(_ repository: String = "https://raw.githubusercontent.com/skepsun/k-parsers-r/repo") -> CatalogExtension {
        CatalogExtension(packageName: "org.skepsun.kototoro.parsers.redo", ecosystem: "JAR", title: "Redo",
                         version: "1", versionCode: 1, languages: ["en"], sourceNames: [],
                         isAdult: false, repositoryID: "JAR:" + repository, repositoryTitle: "Redo", iconURL: nil)
    }

    func testRecommendationUsesCanonicalHostAndVerifiesOwnedJarFallback() {
        let original = rankedParser()
        XCTAssertEqual(MarketRecommendationEvidence.match(homeURL: "https://www.mangafire.to/"
            , package: original, key: nil, media: "MANGA")?.siteID, "mangafire")
        XCTAssertEqual(MarketRecommendationEvidence.match(homeURL: "",
            package: original, key: "NOVELPING", media: "NOVEL")?.siteID, "novelping")
        XCTAssertEqual(MarketRecommendationEvidence.match(homeURL: "",
            package: original, key: "MANGABALL_ZH", media: "MANGA")?.siteID, "mangaball")
        XCTAssertNil(MarketRecommendationEvidence.match(homeURL: "",
            package: rankedParser("https://example.test/skepsun/k-parsers-r/repo"), key: "NOVELPING", media: "NOVEL"))
        XCTAssertNil(MarketRecommendationEvidence.match(homeURL: "https://mangafire.to.example.test",
            package: original, key: "MANGAFIRE", media: "MANGA"))
        XCTAssertNil(MarketRecommendationEvidence.match(homeURL: "https://username@mangafire.to",
            package: original, key: nil, media: "MANGA"))
        XCTAssertNil(MarketRecommendationEvidence.match(homeURL: "",
            package: original, key: "NOVELPING", media: "VIDEO"))
    }

    func testAdultPackageWarningDoesNotHideTypedPublicSitesInOwnedJar() {
        let official = rankedParser()
        let thirdParty = rankedParser("https://example.test/skepsun/k-parsers-r/repo")
        func site(_ type: String?, key: String? = "FIXTURE") -> MarketSiteMetadata {
            MarketSiteMetadata(title: "Fixture", locale: "en", homeURL: "", runtimeKey: key, contentType: type)
        }
        XCTAssertFalse(MarketSiteSafety.isAdult(site("NOVEL"), in: official, packageWarning: true))
        XCTAssertTrue(MarketSiteSafety.isAdult(site("NOVEL"), in: thirdParty, packageWarning: true))
        XCTAssertTrue(MarketSiteSafety.isAdult(site("HENTAI_MANGA"), in: official, packageWarning: false))
        XCTAssertTrue(MarketSiteSafety.isAdult(site(nil), in: official, packageWarning: true))
        XCTAssertTrue(MarketSiteSafety.isAdult(site("MANGA", key: nil), in: official, packageWarning: true))
        XCTAssertFalse(MarketSiteSafety.isAdult(site(nil), in: thirdParty, packageWarning: false))
    }

    func testMarketIconLinksStayOnADeclaredOriginAndRejectUnsafeURLs() {
        func resolve(_ value: String?, trusted: Bool = false) -> URL? {
            MarketIconLink.resolve(value, homepage: "https://komiic.cc/",
                repositoryBase: "https://example.org/owner/repo/", allowSiteOrigin: trusted)
        }
        XCTAssertEqual(resolve("icon/site.png")?.absoluteString, "https://example.org/owner/repo/icon/site.png")
        XCTAssertEqual(resolve("https://komiic.cc/apple-touch-icon-180x180.png", trusted: true)?.host, "komiic.cc")
        XCTAssertNil(resolve("https://komiic.cc/apple-touch-icon-180x180.png"))
        XCTAssertNil(resolve("../other/site.png"))
        XCTAssertNil(resolve("https://example.org/other/icon.png"))
        XCTAssertNil(resolve("//komiic.cc/touch.png", trusted: true))
        XCTAssertNil(resolve("http://komiic.cc/touch.png", trusted: true))
        XCTAssertNil(resolve("https://komiic.cc:8443/touch.png", trusted: true))
        XCTAssertNil(resolve("https://user@komiic.cc/touch.png", trusted: true))
        XCTAssertNil(resolve("https://komiic.cc/touch.png?uid=123", trusted: true))
        XCTAssertNil(resolve("https://komiic.cc/touch.svg", trusted: true))
        XCTAssertNil(resolve(nil))
    }

    func testRecommendationDeduplicatesLanguageAndBalancesKinds() {
        typealias Site = (String, String, MarketRecommendationEvidence?)
        let manga = MarketRecommendationEvidence(siteID: "shared", tier: 3, media: "MANGA")
        let tail = MarketRecommendationEvidence(siteID: "manga-low", tier: 1, media: "MANGA")
        let novel = MarketRecommendationEvidence(siteID: "novel", tier: 2, media: "NOVEL")
        let video = MarketRecommendationEvidence(siteID: "video", tier: 1, media: "VIDEO")
        let values: [Site] = [("shared-en", "en", manga), ("shared-zh", "zh", manga),
                             ("manga-low", "en", tail), ("novel", "en", novel),
                             ("video", "en", video), ("unknown", "zh", nil)]
        let actual = MarketRecommendationEvidence.ranked(values, language: "zh-Hans",
            id: { $0.0 }, locale: { $0.1 }, evidence: { $0.2 })
        XCTAssertEqual(actual.map { $0.0 }, ["shared-zh", "novel", "video", "manga-low"])
        XCTAssertTrue(MarketRecommendationEvidence.ranked(Array(values.suffix(1)), language: "zh",
            id: { $0.0 }, locale: { $0.1 }, evidence: { $0.2 }).isEmpty)
    }
}

extension ExtensionPresentationTests {
    func testSharedSitesUseExactOwnerAndVisibleRuntimeKeys() {
        typealias Provider = InstalledSiteIndex.Provider
        func index(_ second: String, ambiguous: Bool = false, version: Int64 = 1) -> InstalledSiteIndex {
            func site(_ key: String, _ url: String) -> MarketSiteMetadata {
                MarketSiteMetadata(title: "Same title", locale: "en", homeURL: url, runtimeKey: key, contentType: nil)
            }
            var a = catalog(code: 1)
            a.sites = [site("A", "https://ExAmple.org/"), site("A2", "https://example.org")]
            var b = catalog(ecosystem: "JAR", code: version)
            b.sites = [site("B", second)]
            if ambiguous { b.sites.append(site("B", "https://another.org")) }
            return InstalledSiteIndex(installed: [installed(), installed(ecosystem: "JAR")], entries: [a, b])
        }
        let a = Provider(packageID: installed().id, key: "A")
        let b = Provider(packageID: installed(ecosystem: "JAR").id, key: "B")
        let matches = index("https://example.org")
        let groups = matches.groups([a, b, b]) { ($0, "MANGA") }
        XCTAssertEqual(groups.map { $0.0.address }, ["example.org"])
        XCTAssertEqual(groups.first?.1.count, 2)
        XCTAssertTrue(matches.groups([a]) { ($0, "MANGA") }.isEmpty)
        XCTAssertTrue(matches.groups([a, b]) { ($0, $0 == a ? "MANGA" : "VIDEO") }.isEmpty)
        for other in [Provider(packageID: a.packageID, key: "A2"), Provider(packageID: "shadow", key: "B")] {
            XCTAssertTrue(matches.groups([a, other]) { ($0, "MANGA") }.isEmpty)
        }
        for url in ["", "https://other.example.org", "https://example.org:88", "https://example.org/reader",
                    "https://user@example.org", "https://example.org/?token=private", "file://example.org"] {
            XCTAssertTrue(index(url).groups([a, b]) { ($0, "MANGA") }.isEmpty)
        }
        XCTAssertTrue(index("https://example.org", ambiguous: true).groups([a, b]) { ($0, "MANGA") }.isEmpty)
        XCTAssertTrue(index("https://example.org", version: 2).groups([a, b]) { ($0, "MANGA") }.isEmpty)
    }
}
