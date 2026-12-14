@file:OptIn(InternalParsersApi::class)

package org.skepsun.kototoro.parsers

import org.skepsun.kototoro.parsers.model.ContentListFilter
import org.skepsun.kototoro.parsers.model.ContentParserSource
import org.skepsun.kototoro.parsers.model.SortOrder
import org.skepsun.kototoro.parsers.site.fixture.FixtureParser

/** Entry point the host detects the Kototoro architecture by (`ContentParserFactoryKt.newParser`). */
fun newParser(source: ContentParserSource, context: ContentLoaderContext): ContentParser {
    val parser = FixtureParser(context, source)
    // Published factories wrap their parser; the wrapper itself does not implement the auth interfaces.
    return if (source.name == "FIXTURE_SHARED") {
        object : ContentParser by parser, DirectListPageProvider {
            override suspend fun getListPage(page: Int, order: SortOrder, filter: ContentListFilter) =
                parser.getList(0, order, filter).map { it.copy(title = "Page $page: ${it.title}") }
        }
    } else {
        object : ContentParser by parser {}
    }
}
