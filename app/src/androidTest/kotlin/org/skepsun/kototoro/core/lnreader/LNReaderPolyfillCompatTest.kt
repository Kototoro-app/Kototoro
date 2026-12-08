package org.skepsun.kototoro.core.lnreader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The APIs the LNReader AO3 plugin relies on (kototoro-parsers#59), on the real QuickJS engine. */
@RunWith(AndroidJUnit4::class)
class LNReaderPolyfillCompatTest {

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
            // The heading was rewritten from inside the callback: one <br>, no link left.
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
                // Like cheerio, only the first match is read.
                ${'$'}('.g_thumb').attr('data-late'),
                ${'$'}('.missing').attr('title'),
            ].join('|');
        """,
    )

    private fun assertScript(expected: String, script: String) = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = LNReaderEngine(context, LNReaderFetchBridge(OkHttpClient(), "compat"))
        val qjs = engine.createPluginContext("", "compat")
        try {
            assertEquals(expected, qjs.evaluate<String>("(function() {$script})()"))
        } finally {
            qjs.close()
        }
    }
}
