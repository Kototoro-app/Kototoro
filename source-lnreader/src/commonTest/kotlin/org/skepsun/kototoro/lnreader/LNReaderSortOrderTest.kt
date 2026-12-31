package org.skepsun.kototoro.lnreader

import org.skepsun.kototoro.core.source.SourceFilter
import kotlin.test.Test
import kotlin.test.assertEquals

class LNReaderSortOrderTest {
    @Test
    fun listsForwardLatestFlagAndKeepFiltersAndPagination() = runBlockingTest {
        val plugin = LNReaderInstalledPlugin(
            "JSON_LNREADER_SORT_TEST", "Sort test",
            """
                exports.default = {
                    id: "sort-test",
                    name: "Sort test",
                    site: "https://sort.example/",
                    filters: {
                        genre: {
                            type: "Picker", label: "Genre", value: "all",
                            options: [{ label: "Fantasy", value: "fantasy" }]
                        }
                    },
                    async popularNovels(page, {showLatestNovels, filters}) {
                        if (typeof showLatestNovels !== "boolean") throw new Error("expected boolean");
                        return [{
                            name: (showLatestNovels ? "latest" : "popular") + ":" + page + ":" + filters.genre.value,
                            path: "novel/example"
                        }];
                    },
                    async searchNovels(query, page) {
                        return [{name: "search:" + query + ":" + page, path: "novel/search"}];
                    }
                };
            """.trimIndent(),
        )
        val runtime = LNReaderSourceRuntime(::createTestEngine, FakeHttp(emptyMap()), InMemoryLNReaderStorage(), { listOf(plugin) })
        val filter = SourceFilter(tags = runtime.getFilterOptions(plugin.id).availableTags)
        assertEquals("popular:1:all", runtime.getList(plugin.id, 0, null, null).single().title)
        assertEquals("popular:2:fantasy", runtime.getList(plugin.id, 1, LNReaderSourceRuntime.ORDER_POPULARITY, filter).single().title)
        assertEquals("latest:2:fantasy", runtime.getList(plugin.id, 1, LNReaderSourceRuntime.ORDER_NEWEST, filter).single().title)
        assertEquals("search:story:3", runtime.getList(plugin.id, 2, LNReaderSourceRuntime.ORDER_NEWEST, SourceFilter(query = "story")).single().title)
    }
}
