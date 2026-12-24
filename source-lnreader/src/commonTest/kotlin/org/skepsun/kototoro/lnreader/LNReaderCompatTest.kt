package org.skepsun.kototoro.lnreader

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Cheerio, polyfill and fetch behaviour plugins depend on, on each platform's engine (formerly Android instrumented
 * tests against Android's own copy of these scripts).
 */
class LNReaderCompatTest {
    private suspend fun <T> withContext(http: LNReaderHttp = FakeHttp(emptyMap()), block: suspend (LNReaderPluginContext) -> T): T {
        val context = LNReaderPluginContext.load(createTestEngine(), "", "compat", http, InMemoryLNReaderStorage())
        try {
            return block(context)
        } finally {
            context.close()
        }
    }

    private fun assertScript(expected: String, script: String) = runBlockingTest {
        assertEquals(expected, withContext { it.evaluate("(function() {$script})()") })
    }

    @Test
    fun htmlParserCanStopAtChapterBoundary() = assertScript(
        expected = "chapter text|false",
        script = """
            const Parser = require('htmlparser2').Parser;
            let reading = false;
            let text = '';
            let ended = false;
            const parser = new Parser({
                onopentag(name, attrs) {
                    if (attrs.id === 'chapter-content') reading = true;
                },
                ontext(value) { if (reading) text += value; },
                onclosetag(name) {
                    if (!parser.isVoidElement(name) && name === 'div' && reading) parser.pause();
                },
                onend() { ended = true; }
            });
            parser.write('<div id="chapter-content"><p>chapter text</p></div><p>unrelated footer</p>');
            parser.end();
            return text + '|' + ended;
        """,
    )

    @Test
    fun htmlParserResumesAtTheNextEventAndDefersEnd() = assertScript(
        expected = "+p|text|+br/-br|-p|+b|tail|-b|end",
        script = """
            const Parser = require('htmlparser2').Parser;
            const seen = [];
            const parser = new Parser({
                onopentag(name) {
                    seen.push('+' + name);
                    if (name === 'br') parser.pause();
                },
                ontext(value) { seen.push(value); },
                onclosetag(name) { seen.push('-' + name); },
                onend() { seen.push('end'); }
            });
            parser.write('<p>text<br></p>');
            parser.write('<b>tail</b>');
            parser.end();
            const before = seen.join('|');
            parser.resume();
            parser.resume();
            return before + '/' + seen.slice(3).join('|');
        """,
    )

    @Test
    fun htmlParserWithoutPauseRetainsCallbackOrder() = assertScript(
        expected = "+div|hello|+br|-br|world|-div|end",
        script = """
            const Parser = require('htmlparser2').Parser;
            const seen = [];
            const parser = new Parser({
                onopentag(name) { seen.push('+' + name); },
                ontext(value) { seen.push(value); },
                onclosetag(name) { seen.push('-' + name); },
                onend() { seen.push('end'); }
            });
            parser.write('<div>hello<br>world</div>');
            parser.end();
            return seen.join('|');
        """,
    )

    @Test
    fun contentsPreservesTextCommentsAndOuterHtml() = assertScript(
        expected = "5|text:Hello |<b>world</b>|<br>|comment",
        script = """
            const ${'$'} = require('cheerio').load('<nav>outside</nav><div id="chapter">Hello <b>world</b><br>Next<!--note--></div>');
            const nodes = ${'$'}('#chapter').contents().toArray();
            return [nodes.length, nodes[0].type + ':' + nodes[0].data, ${'$'}.html(nodes[1]), ${'$'}.html(nodes[2]), nodes[4].type].join('|');
        """,
    )

    @Test
    fun chapterNodeSerializationDoesNotRepeatTheWholeDocument() = assertScript(
        expected = "4800",
        script = """
            const ${'$'} = require('cheerio').load('<nav>' + 'x'.repeat(100000) + '</nav><div id="chapter">' + 'line<br>'.repeat(600) + '</div>');
            const nodes = ${'$'}('#chapter').contents().toArray();
            return String(nodes.map(function(node) { return ${'$'}.html(node); }).join('').length);
        """,
    )

    @Test
    fun mutationsFormattingAndProxyFallback() = assertScript(
        expected = """{"summary":"Line 1\n\nLine 2\n\nParagraph 1\n\nParagraph 2","firstPTag":"p","chainedExists":true,"hasPLength":1}""",
        script = """
            const cheerio = require('cheerio');
            const h = cheerio.load('<div>Line 1<br>Line 2<p>Paragraph 1</p><p>Paragraph 2</p></div>');
            h('br').replaceWith('\n');
            h('p').before('\n').after('\n\n');
            const summary = h('div').text().split('\n').map(function(e) { return e.trim(); })
                .filter(function(e) { return e.length > 0; }).join('\n\n').trim();
            const firstP = h('p')[0];
            const chained = h('p').nonExistentCheerioMethod().first();
            return JSON.stringify({ summary: summary, firstPTag: firstP ? firstP.tagName : null,
                chainedExists: chained !== null, hasPLength: h('div').has('p').length });
        """,
    )

    @Test
    fun urlSearchParamsUpdatesTheUrl() = assertScript(
        expected = "https://example.org/works/1?a=1&view_adult=true#top|a+b",
        script = """
            const url = new URL('works/1?a=1#top', 'https://example.org/');
            url.searchParams.set('view_adult', 'true');
            return url.toString() + '|' + new URLSearchParams([['q', 'a b']]).toString().slice(2);
        """,
    )

    @Test
    fun callbackElementsBehaveLikeCheerioNodes() = assertScript(
        expected = "Words: 12,Kudos: 3|: Title|1/0|first\nsecond",
        script = """
            const ${'$'} = require('cheerio').load(
                '<dl><dt>Words:</dt><dd>12</dd><dt>Kudos:</dt><dd>3</dd></dl>' +
                '<h3><a href="/c/1">Chapter 1</a>: Title</h3>' +
                '<blockquote>first<br>second</blockquote>');
            const stats = ${'$'}('dt').map(function(i, el) {
                return ${'$'}(el).text() + ' ' + ${'$'}(el).next('dd').text();
            }).get().join(',');
            let tail = '';
            ${'$'}('h3').each(function(i, el) {
                const heading = ${'$'}(el);
                heading.find('a').removeAttr('href');
                tail = heading.contents().filter(function(j, node) { return node.nodeType === 3; }).text().trim();
                heading.html(heading.find('a').text() + '<br>' + tail);
            });
            const rewritten = ${'$'}('h3 br').length + '/' + ${'$'}('h3 a').length;
            const quote = ${'$'}('blockquote');
            quote.find('br').replaceWith('\n');
            return [stats, tail, rewritten, quote.text()].join('|');
        """,
    )

    /** Query results used to carry only href/src/class/id, so every other attribute read as empty (#873). */
    @Test
    fun attrReadsAnyAttributeOfTheFirstMatch() = assertScript(
        expected = "Name|//img/c.jpg|Alt|desc|Name|Name||",
        script = """
            const ${'$'} = require('cheerio').load(
                '<head><meta property="og:description" content="desc"></head><body><div>' +
                '<a class="g_thumb" title="Name"><img data-original="//img/c.jpg" alt="Alt"></a>' +
                '<a class="g_thumb" data-late="second"></a><p>x</p></div></body>');
            return [
                ${'$'}('.g_thumb').attr('title'),
                ${'$'}('.g_thumb > img').attr('data-original'),
                ${'$'}('.g_thumb img').attr('alt'),
                ${'$'}('meta[property="og:description"]').attr('content'),
                ${'$'}('img').parent().attr('title'),
                ${'$'}('p').siblings().attr('title'),
                ${'$'}('.g_thumb').attr('data-late'),
                ${'$'}('.missing').attr('title'),
            ].join('|');
        """,
    )

    /**
     * Traversal with a selector filters the traversed elements, as cheerio does; Android's old bridge also
     * returned matching descendants of them.
     */
    @Test
    fun traversalSelectorsFilterLikeCheerio() = assertScript(
        expected = "1|1|1|1|1",
        script = """
            const ${'$'} = require('cheerio').load(
                '<ul><li id="a"><span><a>deep</a></span></li><li id="b"><a>direct</a></li><li id="c"></li></ul>');
            return [
                ${'$'}('#a').parent().children('li').filter('#b').length,
                ${'$'}('ul').children('a').length === 0 ? 1 : 0,
                ${'$'}('#a').siblings('#c').length,
                ${'$'}('#a').nextAll('li').filter(function(i, el) { return ${'$'}(el).find('a').length > 0; }).length,
                ${'$'}('#b a').parents('ul').length,
            ].join('|');
        """,
    )

    @Test
    fun promiseAllStartsBothRequestsBeforeEitherResponseCompletes() = runBlockingTest {
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        val http = object : LNReaderHttp {
            override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse {
                val mine = if (request.url.endsWith("first")) first else second
                val other = if (mine === first) second else first
                mine.complete(Unit)
                val concurrent = withTimeoutOrNull(5_000) { other.await() } != null
                return LNReaderHttpResponse(200, "OK", request.url, listOf("Content-Type" to "application/json"),
                    concurrent.toString().encodeToByteArray())
            }

            override fun decode(bytes: ByteArray, charset: String): String? = null
        }
        val result = withContext(http) {
            it.runScript("""
                const fetch_1 = require('@libs/fetch');
                const responses = await Promise.all([
                    fetch_1.fetchApi('https://example.com/first'),
                    fetch_1.fetchApi('https://example.com/second')
                ]);
                return JSON.stringify(await Promise.all(responses.map(function(r) { return r.json(); })));
            """)
        }
        assertEquals("[true,true]", result)
        assertTrue(first.isCompleted && second.isCompleted)
    }

    @Test
    fun resolveUrlUsesPluginMethodWhenDeclaredAndNullOtherwise() = runBlockingTest {
        val withResolveUrl = """
            var exports = {};
            exports.default = {
                id: 'demo',
                name: 'Demo',
                site: 'https://example.com',
                version: '1.0.0',
                resolveUrl: function(path, isNovel) {
                    var clean = String(path).split('~~')[0];
                    return isNovel ? 'https://example.com/novel/' + clean : 'https://example.com/series/' + clean;
                },
                popularNovels: async function() { return []; },
                searchNovels: async function() { return []; },
                parseNovel: async function(path) { return { path: path, name: path, chapters: [] }; },
                parseChapter: async function() { return ''; }
            };
        """.trimIndent()
        val ctxWith = LNReaderPluginContext.load(createTestEngine(), withResolveUrl, "demo", FakeHttp(emptyMap()), InMemoryLNReaderStorage())
        try {
            assertEquals("https://example.com/series/slug/1", ctxWith.resolveUrl("slug/1~~uuid", isNovel = false))
            assertEquals("https://example.com/novel/slug", ctxWith.resolveUrl("slug", isNovel = true))
        } finally {
            ctxWith.close()
        }

        val withoutResolveUrl = """
            var exports = {};
            exports.default = {
                id: 'plain',
                name: 'Plain',
                site: 'https://example.com',
                version: '1.0.0',
                popularNovels: async function() { return []; },
                searchNovels: async function() { return []; },
                parseNovel: async function(path) { return { path: path, name: path, chapters: [] }; },
                parseChapter: async function() { return ''; }
            };
        """.trimIndent()
        val ctxWithout = LNReaderPluginContext.load(createTestEngine(), withoutResolveUrl, "plain", FakeHttp(emptyMap()), InMemoryLNReaderStorage())
        try {
            assertEquals(null, ctxWithout.resolveUrl("slug/1", isNovel = false))
        } finally {
            ctxWithout.close()
        }
    }
}
