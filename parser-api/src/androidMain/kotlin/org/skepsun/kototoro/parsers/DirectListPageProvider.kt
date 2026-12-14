package org.skepsun.kototoro.parsers

import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentListFilter
import org.skepsun.kototoro.parsers.model.SortOrder

/** Optional parser capability: fetch any positive, one-based list page without loading earlier pages.
 * The order and filter have the same meaning as in [ContentParser.getList].
 * Implement only for sources whose listing, filters and search support independent numbered requests.
 */
public interface DirectListPageProvider {

    public suspend fun getListPage(page: Int, order: SortOrder, filter: ContentListFilter): List<Content>
}
