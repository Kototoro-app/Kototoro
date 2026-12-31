package org.skepsun.kototoro.lnreader

import kotlin.test.Test
import kotlin.test.assertEquals

/** The real pinned packages must run in the same engine/context used to load LNReader plugins. */
class LNReaderRealLibrariesTest {
    private fun assertScript(expected: String, script: String) = runBlockingTest {
        val context = LNReaderPluginContext.load(createTestEngine(), "", "libraries", FakeHttp(emptyMap()), InMemoryLNReaderStorage())
        try {
            assertEquals(expected, context.evaluate("(function() {$script})()"))
        } finally {
            context.close()
        }
    }

    @Test
    fun dayjsFollowsUpstreamFormattingAndImmutableCalendarArithmetic() = assertScript(
        expected = "2024-03-31|2024-02-29|Feb 29 2024|false|Invalid Date",
        script = """
            const dayjs = require('dayjs');
            const date = dayjs('2024-03-31');
            const prior = date.subtract(1, 'month');
            const invalid = dayjs('garbage-date');
            return [date.format('YYYY-MM-DD'), prior.format('YYYY-MM-DD'),
                prior.format('MMM D YYYY'), invalid.isValid(), invalid.format()].join('|');
        """,
    )

    @Test
    fun upstreamParserHandlesSplitTagsAndHtmlEntities() = assertScript(
        expected = "div:x,em:|em,div|A & B ∳|true",
        script = """
            const open = [], close = [];
            let text = '', ended = false;
            const parser = new (require('htmlparser2').Parser)({
                onopentag: (name, attrs) => open.push(name + ':' + (attrs.id || '')),
                onclosetag: name => close.push(name),
                ontext: value => { text += value; },
                onend: () => { ended = true; }
            });
            parser.write('<di');
            parser.write('v id="x">A &am');
            parser.write('p; <em>B</e');
            parser.end('m> &CounterClockwiseContourIntegral;</div>');
            return [open.join(','), close.join(','), text, ended].join('|');
        """,
    )

    @Test
    fun urlencodeSupportsLegacyCharsetsWithoutNodeGlobals() = assertScript(
        expected = "%B2%E2%CA%D4|测试|%E6%B5%8B%E8%AF%95|true|undefined|undefined",
        script = """
            const encoding = require('urlencode');
            let malformed = false;
            try { encoding.decode('%E6'); } catch (err) { malformed = err.name === 'URIError'; }
            return [encoding.encode('测试', 'gbk'), encoding.decode('%B2%E2%CA%D4', 'gbk'),
                encoding.encode('测试'), malformed, typeof Buffer, typeof process].join('|');
        """,
    )

    @Test
    fun unsupportedRequirePreservesOptionalAbsenceAndFailsOnUse() = assertScript(
        expected = "true|true",
        script = """
            const optionalAbsent = typeof require('fs') === 'undefined';
            let failed = false;
            try { require('fs').readFile('anything'); } catch (err) { failed = err.name === 'TypeError'; }
            return [optionalAbsent, failed].join('|');
        """,
    )
}
