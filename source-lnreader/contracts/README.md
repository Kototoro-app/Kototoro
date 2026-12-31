# LNReader host conformance fixtures

The common tests run the same synthetic plugin-visible JavaScript with QuickJS on the JVM and JavaScriptCore on the iOS simulator. No live novel sites, credentials, extension repositories, chapter recordings, or network-dependent test fixtures are needed. This catches divergence between plugin hosts without requiring a complete app launch. It cannot turn a real source-side block or broken upstream plugin into a host bug.

The target is the module surface of the LNReader native host ([pluginManager.ts](https://github.com/lnreader/lnreader/blob/28b48a4bbb3331dc8fe23676c3adc846fc6bc1f6/src/plugins/pluginManager.ts), [package.json](https://github.com/lnreader/lnreader/blob/28b48a4bbb3331dc8fe23676c3adc846fc6bc1f6/package.json)) and its [fetch](https://github.com/lnreader/lnreader/blob/28b48a4bbb3331dc8fe23676c3adc846fc6bc1f6/src/plugins/helpers/fetch.ts) and [plugin error](https://github.com/lnreader/lnreader/blob/28b48a4bbb3331dc8fe23676c3adc846fc6bc1f6/src/plugins/helpers/pluginError.ts) contracts. The versions used to generate the independent reference outputs were Cheerio 1.0.0-rc.12, htmlparser2 12.0.0, Day.js 1.11.21, and urlencode 2.0.0.

The expected pure-library outputs in `LNReaderUpstreamContractTest.kt` come from the actual upstream libraries, not from the Kotlin/JavaScript host under test. To independently regenerate them (developer only; Node 22 or newer):

```sh
oracle="$(mktemp -d)"
npm --prefix "$oracle" install --save-exact --no-audit --no-fund \
  cheerio@1.0.0-rc.12 htmlparser2@12.0.0 dayjs@1.11.21 urlencode@2.0.0
TZ=UTC node source-lnreader/contracts/upstream-reference.cjs "$oracle"
```

Keep the snippets in the common test as the single source of truth; the oracle reads and executes those exact snippets. Do not update assertions to match an incorrect emulation. The deliberately ignored contract tests record upstream expectations for known compatibility gaps. All five were individually executed once against the existing runtime and failed while the four active tests passed:

| Pending test | Gap to fix |
| --- | --- |
| `missingValuesAreNotEmptyStrings` | Missing attributes and elements must preserve null/undefined distinctions. |
| `cloningDoesNotMutateTheOriginal` | Clone must not share mutable nodes with the original. |
| `streamingParserAcrossSplitTagsAndEntities` | Streaming parser must retain tokens/entities between write calls. |
| `dateFormatAndImmutability` | Date formatting and immutable arithmetic must match Day.js. |
| `legacyGbkPercentEncoding` | urlencode must support explicit legacy encodings, not just UTF-8. |

Remove the ignore when the corresponding implementation conforms on both engines, rather than asserting the wrong behavior.

Run the deterministic suite:

```sh
./gradlew :source-lnreader:jvmTest
# On an Apple Silicon Mac with Xcode and an existing iOS simulator:
./gradlew :source-lnreader:iosSimulatorArm64Test
```

The existing `LNReaderOnlineProbeTest` is separate and opt-in, as are recordings in `LNReaderReplayTest`. CI does not enable any of these network probes. Gradle may fetch build dependencies on a cold runner, but the contract tests themselves do not make real HTTP requests.
