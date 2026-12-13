package org.skepsun.kototoro.list.ui.compose

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.skepsun.kototoro.R
import org.skepsun.kototoro.favourites.ui.compose.remainingCountDirection
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.list.domain.titleResId

class ListSortOptionTest : FunSpec({
    test("video menus preserve every direction and group the same orders as reading menus") {
        val orders = ListSortOrder.FAVORITES.toList()
        val reading = listSortOptions(orders)
        val video = listSortOptions(orders, videoSortLabels = true)
        video.map { it.ascending to it.descending } shouldBe reading.map { it.ascending to it.descending }
        video.single { it.contains(ListSortOrder.LAST_READ) }.titleResId shouldBe R.string.favourites_last_watched
        video.single { it.contains(ListSortOrder.NEW_CHAPTERS) }.titleResId shouldBe R.string.favourites_new_episodes
        video.single { it.contains(ListSortOrder.UNREAD_CHAPTERS) }.titleResId shouldBe R.string.favourites_episodes_left
        reading.single { it.contains(ListSortOrder.LAST_READ) }.titleResId shouldBe R.string.sort_by_last_read
        orders.forEach { it.sortTitleResId(false) shouldBe it.titleResId }
    }

    test("folder labels distinguish remaining count directions without hiding either saved order") {
        ListSortOrder.UNREAD.sortTitleResId(true) shouldBe R.string.favourites_unwatched
        ListSortOrder.LONG_AGO_READ.sortTitleResId(true) shouldBe R.string.favourites_previously_watched
        ListSortOrder.LAST_READ.sortTitleResId(true) shouldBe R.string.favourites_last_watched
        ListSortOrder.UNREAD_CHAPTERS.remainingCountDirection() shouldBe R.string.sort_order_desc
        ListSortOrder.UNREAD_CHAPTERS_ASC.remainingCountDirection() shouldBe R.string.sort_order_asc
        ListSortOrder.MANUAL.remainingCountDirection() shouldBe null
    }

    test("favorites exposes nine criteria while preserving every saved order") {
        val options = listSortOptions(ListSortOrder.FAVORITES.toList())
        options.size shouldBe 9
        ListSortOrder.FAVORITES.forEach { order ->
            val option = options.single { it.contains(order) }
            option.orderFor(option.descending == order) shouldBe order
        }
    }

    test("all favourites omits the manual criterion") {
        val options = listSortOptions(ListSortOrder.favourites(-1L))
        options.size shouldBe 8
        options.none { it.contains(ListSortOrder.MANUAL) } shouldBe true
        listSortOptions(ListSortOrder.favourites(1L)).single { it.contains(ListSortOrder.MANUAL) }
            .orderFor(false) shouldBe ListSortOrder.MANUAL
    }

    test("changing criterion keeps direction when supported") {
        val options = listSortOptions(ListSortOrder.FAVORITES.toList())
        options.single { it.contains(ListSortOrder.NEWEST) }.orderFor(false) shouldBe ListSortOrder.OLDEST
        options.single { it.contains(ListSortOrder.PROGRESS) }.orderFor(false) shouldBe ListSortOrder.UNREAD
        options.single { it.contains(ListSortOrder.LAST_READ) }.orderFor(false) shouldBe ListSortOrder.LONG_AGO_READ
        options.single { it.contains(ListSortOrder.ALPHABETIC) }.orderFor(true) shouldBe
            ListSortOrder.ALPHABETIC_REVERSE
    }

    test("favourites and history offer both directions of remaining chapter count") {
        for (orders in listOf(ListSortOrder.FAVORITES, ListSortOrder.HISTORY)) {
            val option = listSortOptions(orders.toList()).single { it.contains(ListSortOrder.UNREAD_CHAPTERS) }
            option.orderFor(false) shouldBe ListSortOrder.UNREAD_CHAPTERS_ASC
            option.orderFor(true) shouldBe ListSortOrder.UNREAD_CHAPTERS
        }
    }

    test("single direction criteria fall back to their supported order") {
        val options = listSortOptions(ListSortOrder.FAVORITES.toList())
        options.single { it.contains(ListSortOrder.RATING) }.orderFor(false) shouldBe ListSortOrder.RATING
        options.single { it.contains(ListSortOrder.UPDATED) }.orderFor(false) shouldBe ListSortOrder.UPDATED
    }

    test("restricted lists do not introduce unavailable orders") {
        val options = listSortOptions(listOf(ListSortOrder.ALPHABETIC_REVERSE, ListSortOrder.RELEVANCE))
        options.size shouldBe 2
        options.first().ascending shouldBe null
        options.first().orderFor(false) shouldBe ListSortOrder.ALPHABETIC_REVERSE
        listSortOptions(emptyList()) shouldBe emptyList()
    }
})
