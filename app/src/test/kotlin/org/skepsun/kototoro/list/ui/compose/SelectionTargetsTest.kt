package org.skepsun.kototoro.list.ui.compose

import androidx.paging.LoadState
import com.google.android.material.checkbox.MaterialCheckBox
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.favourites.ui.categories.select.compose.setCategoryChoice
import org.skepsun.kototoro.list.ui.model.ContentGridModel
import org.skepsun.kototoro.list.ui.model.LoadingState
import org.skepsun.kototoro.local.domain.deleteSelectedFiles
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.tracker.ui.updates.countClearedGroups
import java.io.IOException

class SelectionTargetsTest {
    @Test
    fun restoredKeysSurvivePlaceholdersUntilTheFirstResult() {
        assertFalse(canReconcileSelection(false, listOf(LoadingState)))
        assertFalse(canReconcileSelection(false, emptyList(), LoadState.Loading))
        assertFalse(canReconcileSelection(false, emptyList(), LoadState.Error(IOException())))
        assertTrue(canReconcileSelection(true, listOf(LoadingState), LoadState.Loading))
        assertTrue(canReconcileSelection(false, emptyList(), LoadState.NotLoading(endOfPaginationReached = true)))
        assertTrue(canReconcileSelection(false, emptyList()))
    }

    @Test
    fun categoryChoicesCollapseRapidTogglesAndRetainMixedEdits() {
        val changes = mutableMapOf<Long, Boolean>()
        changes.setCategoryChoice(1, MaterialCheckBox.STATE_UNCHECKED, true)
        changes.setCategoryChoice(2, MaterialCheckBox.STATE_CHECKED, false)
        assertEquals(mapOf(1L to true, 2L to false), changes)
        changes.setCategoryChoice(2, MaterialCheckBox.STATE_CHECKED, true)
        changes.setCategoryChoice(1, MaterialCheckBox.STATE_UNCHECKED, false)
        assertTrue(changes.isEmpty())
        changes.setCategoryChoice(3, MaterialCheckBox.STATE_INDETERMINATE, true)
        changes.setCategoryChoice(3, MaterialCheckBox.STATE_INDETERMINATE, false)
        assertEquals(mapOf(3L to false), changes)
    }

    @Test
    fun historyUsesStoredIdentitiesOncePerTitle() {
        val source = object : ContentSource {
            override val name = "test"
            override val locale = "en"
            override val contentType = ContentType.MANGA
        }
        fun row(uiId: Long, id: Long): ContentGridModel {
            val book = Content(id, "Book $id", emptySet(), "", "", 0f, null, null, emptySet(), null,
                emptySet(), source = source)
            return ContentGridModel(book, null, id = uiId, counter = 0, progress = null,
                isFavorite = false, isSaved = false)
        }
        val selected = listOf(row(-257, 8), row(-513, 25), row(-769, 8))
        assertArrayEquals(longArrayOf(8, 25), selected.storedContentIds())
    }

    @Test
    fun clearAllDoesNotIntroduceDownloadOnLocalLists() {
        assertFalse(hasOnlyRemoteTargets(2, setOf(1L, 2L), emptySet()))
        assertFalse(hasOnlyRemoteTargets(0, emptySet(), emptySet()))
        assertTrue(hasOnlyRemoteTargets(2, emptySet(), emptySet()))
        assertFalse(hasOnlyRemoteTargets(2, setOf(1L), setOf(1L, 2L)))
        assertTrue(hasOnlyRemoteTargets(2, setOf(1L), setOf(2L)))
    }

    @Test
    fun updatesCountOnlyGroupsWithAtLeastOneChangedTrack() {
        val groups = listOf(setOf(1L, 2L, 3L), setOf(4L), setOf(5L, 6L))
        assertEquals(0, countClearedGroups(groups, emptySet()))
        assertEquals(1, countClearedGroups(groups, setOf(1L, 2L, 3L)))
        assertEquals(2, countClearedGroups(groups, setOf(3L, 6L)))
    }

    @Test
    fun localDeletionReportsActualProgressAndPropagatesFailure() = runTest {
        val counts = mutableListOf<Int>()
        val files = mapOf(1L to "a", 2L to "b", 3L to "c")
        val failure = runCatching {
            deleteSelectedFiles(files.keys, files, { counts += it }) { if (it == "b") throw IOException() }
        }
        assertTrue(failure.exceptionOrNull() is IOException)
        assertEquals(listOf(1), counts)
        val missing = runCatching {
            deleteSelectedFiles(setOf(1L, 3L, 4L), files, { counts += it }) { }
        }
        assertTrue(missing.exceptionOrNull() is IllegalStateException)
        assertEquals(listOf(1, 2), counts)
    }
}
