package org.skepsun.kototoro.lnreader

import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Synthetic, deterministic contracts for the packages LNReader's native host actually supplies.
 *
 * The JS programs below use only plugin-visible APIs. Their expected library outputs were independently
 * obtained with Node and the upstream package versions (see contracts/README.md), not this host's
 * emulations. Both QuickJS and JavaScriptCore execute the very same programs through the production bootstrap.
 * The ignored cases describe the upstream result of a known incompatibility; never bless the shim's
 * incorrect result. Enable each when the corresponding library/bridge is fixed.
 */
class LNReaderUpstreamContractTest {
    private fun libraryContract(expected: String, script: String) = runBlockingTest {
        val context = LNReaderPluginContext.load(
            createTestEngine(), "", "upstream-contract", FakeHttp(emptyMap()), InMemoryLNReaderStorage(),
        )
        try {
            assertEquals(expected, context.evaluate("(function() {$script})()"))
        } finally {
            context.close()
        }
    }

    @Test
    fun nodeScopedTraversalAndMutation() = libraryContract(
        """[["/a:Alpha & Beta","/b:Gamma"],"First",1,"New","StartEnd"]""",
        DOM,
    )

    @Test
    fun basicParserEventsAndEntityDecoding() = libraryContract(
        """["div:x","em:","/em","/div","A & B",true]""",
        PARSER_BASIC,
    )

    // The hand-written parser loses tags/entities split across write() calls.
    // Reference result verified with htmlparser2 12.0.0. Enable after replacing the parser.
    @Ignore
    @Test
    fun streamingParserAcrossSplitTagsAndEntities() = libraryContract(
        """["div:x","em:","/em","/div","A & B",true]""",
        PARSER,
    )

    @Test
    fun basicDateAndUtf8UrlEncoding() = libraryContract(
        """["2024-02-03","a%20b%2B%E4%B8%AD%E6%96%87","a b+中文"]""",
        BASIC_LIBS,
    )

    // Cheerio rc.12 returns undefined for absent attributes / get(index), null for html() on an empty selection.
    // The old shim returns empty strings or null in different places. This is a real contract, not a passing
    // characterization of the shim. Enable with the actual Cheerio implementation.
    @Ignore
    @Test
    fun missingValuesAreNotEmptyStrings() = libraryContract(
        """[true,true,true]""",
        DOM_MISSING,
    )

    // Cheerio clones own DOM nodes. The old shim only copies its array of references.
    @Ignore
    @Test
    fun cloningDoesNotMutateTheOriginal() = libraryContract(
        """["Original","Copy"]""",
        DOM_CLONE,
    )

    // Native Day.js honors the requested format and subtract returns a fresh value.
    @Ignore
    @Test
    fun dateFormatAndImmutability() = libraryContract(
        """["02/03/2024","2024-01-31","2024-02-03"]""",
        DATE_FORMAT,
    )

    // LNReader's urlencode package supports legacy site encodings, unlike encodeURIComponent.
    @Ignore
    @Test
    fun legacyGbkPercentEncoding() = libraryContract(
        """["%D6%D0%CE%C4","中文"]""",
        LEGACY_ENCODING,
    )

    @Test
    fun fetchAndPluginErrorFollowHostContracts() = runBlockingTest {
        val requestUrls = mutableListOf<String>()
        val http = object : LNReaderHttp {
            override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse {
                requestUrls += request.url
                val status = when (request.url.substringAfterLast('/')) {
                    "valid" -> 200
                    "search-empty", "missing" -> 404
                    "rate-limit" -> 429
                    else -> error("Unexpected fixture URL: ${request.url}")
                }
                return LNReaderHttpResponse(
                    status, "", request.url, listOf("Content-Type" to "application/json", "X-Site" to "Fixture"),
                    if (status == 200) """{"name":"Synthetic"}""".encodeToByteArray() else "none".encodeToByteArray(),
                )
            }

            override fun decode(bytes: ByteArray, charset: String): String? = null
        }
        val context = LNReaderPluginContext.load(
            createTestEngine(), "", "fetch-contract", http, InMemoryLNReaderStorage(),
        )
        try {
            // checkResponse(), fetchText() and typed errors are specified by upstream's
            // src/plugins/helpers/{fetch,pluginError}.ts. Explicit search 404 is not a chapter error.
            val result = context.runScript(
                """
                const {fetchApi, fetchText} = require('@libs/fetch');
                const {checkResponse, PluginError, isPluginError} = require('@libs/pluginError');
                const base = 'https://contract.example/';
                const valid = checkResponse(await fetchApi(base + 'valid'));
                const search = checkResponse(await fetchApi(base + 'search-empty'), {search: true});
                let missing, rate;
                try {
                    checkResponse(await fetchApi(base + 'missing'), {notFoundCode: PluginError.ChapterNotFound});
                } catch (e) {
                    missing = [isPluginError(e), e.status, e.code === PluginError.ChapterNotFound];
                }
                try {
                    checkResponse(await fetchApi(base + 'rate-limit'));
                } catch (e) {
                    rate = [isPluginError(e), e.status, e.code === PluginError.RateLimited];
                }
                return JSON.stringify([
                    valid.ok, valid.status, valid.headers.get('x-site'), (await valid.json()).name,
                    search.status, missing, rate, await fetchText(base + 'missing')
                ]);
                """.trimIndent(),
            )
            assertEquals("""[true,200,"Fixture","Synthetic",404,[true,404,true],[true,429,true],""]""", result)
            assertEquals(5, requestUrls.size)
            assertTrue(requestUrls.all { it.startsWith("https://contract.example/") })
        } finally {
            context.close()
        }
    }

    // The reference script executes these exact snippets, extracted from this source file,
    // in the real Node packages. Keep each fixture free of Kotlin interpolation.
    private companion object {
        val DOM = """
            const h = require('cheerio').load(
                '<header><h1>First</h1></header><section><article class="card">' +
                '<a href="/a">Alpha &amp; Beta</a></article><article class="card"><a href="/b">Gamma</a></article>' +
                '<p id="mark">Old</p><div id="body">Start<span class="ad">ad</span>End</div></section>'
            );
            const cards = h('.card').map((i, el) => {
                const a = h(el).find('a');
                return a.attr('href') + ':' + a.text();
            }).get();
            h('#mark').text('New');
            h('#body .ad').remove();
            return JSON.stringify([cards, h('h1').text(), h('header').next('section').length,
                h('#mark').text(), h('#body').text()]);
        """

        val PARSER_BASIC = """
            const events = [], text = [];
            let ended = false;
            const parser = new (require('htmlparser2').Parser)({
                onopentag(name, attrs) { events.push(name + ':' + (attrs.id || '')); },
                ontext(value) { text.push(value); },
                onclosetag(name) { events.push('/' + name); },
                onend() { ended = true; },
            });
            parser.write('<div id="x">A &amp; <em>B</em></div>');
            parser.end();
            return JSON.stringify(events.concat([text.join(''), ended]));
        """

        val PARSER = """
            const events = [], text = [];
            let ended = false;
            const parser = new (require('htmlparser2').Parser)({
                onopentag(name, attrs) { events.push(name + ':' + (attrs.id || '')); },
                ontext(value) { text.push(value); },
                onclosetag(name) { events.push('/' + name); },
                onend() { ended = true; },
            });
            parser.write('<di');
            parser.write('v id="x">A &am');
            parser.write('p; <em>B</e');
            parser.end('m></div>');
            return JSON.stringify(events.concat([text.join(''), ended]));
        """

        val BASIC_LIBS = """
            const dayjs = require('dayjs');
            const urlencode = require('urlencode');
            return JSON.stringify([
                dayjs('2024-02-03T12:00:00').format('YYYY-MM-DD'),
                urlencode.encode('a b+中文'),
                urlencode.decode('a%20b%2B%E4%B8%AD%E6%96%87')
            ]);
        """

        val DOM_MISSING = """
            const h = require('cheerio').load('<p>Text</p>');
            return JSON.stringify([h('p').attr('missing') === undefined,
                h('.absent').html() === null, h('p').get(42) === undefined]);
        """

        val DOM_CLONE = """
            const h = require('cheerio').load('<p>Original</p>');
            const copy = h('p').clone();
            copy.text('Copy');
            return JSON.stringify([h('p').text(), copy.text()]);
        """

        val DATE_FORMAT = """
            const date = require('dayjs')('2024-02-03T12:00:00');
            return JSON.stringify([date.format('MM/DD/YYYY'), date.subtract(3, 'day').format('YYYY-MM-DD'),
                date.format('YYYY-MM-DD')]);
        """

        val LEGACY_ENCODING = """
            const urlencode = require('urlencode');
            return JSON.stringify([urlencode.encode('中文', 'gbk'), urlencode.decode('%D6%D0%CE%C4', 'gbk')]);
        """
    }
}
