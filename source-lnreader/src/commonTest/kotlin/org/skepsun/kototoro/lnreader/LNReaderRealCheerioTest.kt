package org.skepsun.kototoro.lnreader

import kotlin.test.Test
import kotlin.test.assertEquals

/** Real Cheerio semantics in the shared plugin engine, not just the API shape of the former bridge. */
class LNReaderRealCheerioTest {
    private fun assertScript(expected: String, script: String) = runBlockingTest {
        val context = LNReaderPluginContext.load(createTestEngine(), "", "cheerio", FakeHttp(emptyMap()), InMemoryLNReaderStorage(), resourceBudget = LNReaderResourceBudget(64))
        try {
            assertEquals(expected, context.evaluate("(function() {$script})()"))
        } finally {
            context.close()
        }
    }

    @Test
    fun missingValuesAreUndefinedOrNullAndCloningIsIsolated() = assertScript(
        expected = "true|true|true|Original|Copy",
        script = """
            const h = require('cheerio').load('<p>Original</p>');
            const copy = h('p').clone().text('Copy');
            return [h('p').attr('missing') === undefined, h('.none').get(0) === undefined,
                h('.none').html() === null, h('p').text(), copy.text()].join('|');
        """,
    )

    @Test
    fun madaraSynopsisFallbackDoesNotPromoteEmptySelectionToRoot() = assertScript(
        expected = "A synthetic synopsis.|A synthetic synopsis.|0|0",
        script = """
            const cheerio = require('cheerio');
            const chrome = '<nav><span>Sign in</span><span>Sign up</span></nav>'
                + '<span>Completed</span><span>165 Users bookmarked This</span><span>Read First</span>';
            function summary(h) {
                return h('div.summary__content').text().trim()
                    || h('#tab-manga-about').text().trim()
                    || h('.post-content_item h5:contains("Summary")').next().find('span')
                        .map((i, el) => h(el).text()).get().join('\n\n').trim()
                    || h('.post-content_item h5:contains("Summary")').next().find('p')
                        .map((i, el) => h(el).text()).get().join('\n\n').trim()
                    || h('.manga-excerpt p').map((i, el) => h(el).text()).get().join('\n\n').trim();
            }
            const h = cheerio.load(chrome + '<div class="manga-excerpt"><p>A synthetic synopsis.</p></div>');
            const h2 = cheerio.load(chrome + '<div class="post-content_item"><h5>Summary</h5>'
                + '<div><span>A synthetic synopsis.</span></div></div>');
            return [summary(h), summary(h2), h('.missing').find('span').length,
                h('nav').find('.missing').find('span').length].join('|');
        """,
    )

    @Test
    fun complexSelectorsAndMutationUseActualDomTree() = assertScript(
        expected = "Second|1|1|∳|Sibling|1",
        script = """
            const h = require('cheerio').load('<ul><li class="entry"><p>First</p></li>'
                + '<li class="entry"><p>Second</p><span>Noise</span></li></ul>'
                + '<div class="content"><p>Sibling</p></div><p id="entity">&CounterClockwiseContourIntegral;</p>');
            const second = h('ul > li.entry:eq(1)').find('p');
            const detached = h(second).clone().remove();
            h('ul li').eq(1).children('span').remove();
            const siblings = h('.content p').parent().children().text();
            return [second.text(), detached.length, h('ul li:nth-child(2):has(p)').length,
                h('#entity').text(), siblings, h('li.entry').eq(1).contents().length].join('|');
        """,
    )

}
