package org.skepsun.kototoro.favourites.ui.categories.select

import androidx.collection.MutableLongObjectMap
import androidx.collection.MutableLongSet
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.google.android.material.checkbox.MaterialCheckBox
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.favourites.domain.FavouriteSelectionChange
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.FavouriteCategory
import org.skepsun.kototoro.core.model.ids
import org.skepsun.kototoro.core.model.parcelable.ParcelableContent
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsFlow
import org.skepsun.kototoro.core.ui.BaseViewModel
import org.skepsun.kototoro.core.LocalizedAppContext
import org.skepsun.kototoro.favourites.data.FavouriteCategoryDisplayPreferences
import org.skepsun.kototoro.favourites.domain.FavouritesRepository
import org.skepsun.kototoro.favourites.domain.filterCategoriesForSpace
import org.skepsun.kototoro.favourites.ui.categories.select.model.ContentCategoryItem
import org.skepsun.kototoro.list.ui.model.EmptyState
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.list.ui.model.LoadingState
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.space.ui.SpaceBrowseScope
import javax.inject.Inject

@HiltViewModel
class FavoriteDialogViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val favouritesRepository: FavouritesRepository,
    private val contentDataRepository: ContentDataRepository,
    settings: AppSettings,
    categoryDisplayPreferences: FavouriteCategoryDisplayPreferences,
    spaceBrowseScope: SpaceBrowseScope,
    @LocalizedAppContext private val context: Context,
) : BaseViewModel() {

    private val initialManga = savedStateHandle.get<List<ParcelableContent>>(AppRouter.KEY_MANGA_LIST)?.map { it.manga }.orEmpty()
    private val initialMangaIds = savedStateHandle.get<LongArray>(AppRouter.KEY_ID)?.toList().orEmpty()
    private val mangaState = MutableStateFlow(
        initialManga,
    )

    /** Categories hidden by the Space the dialog was opened from; empty outside a Space. */
    private val hiddenCategoryIds: Flow<Set<Long>> = spaceBrowseScope.currentSpaceId?.let {
        categoryDisplayPreferences.observeHiddenCategoryIds(it)
    } ?: flowOf(emptySet())

    private val showAllCategories = MutableStateFlow(false)

    val manga: List<Content>
        get() = mangaState.value

    data class FavoriteDialogContent(
        val items: List<ListModel> = listOf(LoadingState),
        val hasHiddenCategories: Boolean = false,
    )

    val content = mangaState.flatMapLatest { currentManga ->
        if (currentManga.isEmpty()) {
            flowOf(FavoriteDialogContent())
        } else {
            combine(
                favouritesRepository.observeCategories(),
                contentDataRepository.observeFavoritesTrigger(emitInitialState = true),
                hiddenCategoryIds,
                showAllCategories,
                settings.observeAsFlow(AppSettings.KEY_TRACKER_ENABLED) { isTrackerEnabled },
            ) { categories, _, hidden, showAll, tracker ->
                mapList(
                    manga = currentManga,
                    categories = categories,
                    tracker = tracker,
                    hiddenIds = if (showAll) emptySet() else hidden,
                    showAll = showAll,
                )
            }
        }
    }.withErrorHandling()
        // Activity-scoped dialog models survive dismissal. Stop querying for closed dialogs
        // and never replay checkmarks from before a removal or Undo when reopening one.
        .stateIn(
            viewModelScope + Dispatchers.Default,
            SharingStarted.WhileSubscribed(replayExpirationMillis = 0),
            FavoriteDialogContent(),
        )

    init {
        launchJob(Dispatchers.Default) {
            if (initialMangaIds.isEmpty()) return@launchJob
            val resolved = initialMangaIds.mapNotNull { id ->
                contentDataRepository.findContentById(id, withChapters = false)
                    ?: contentDataRepository.findPreferredLocalContentById(id, withChapters = false)
                    ?: initialManga.firstOrNull { it.id == id }
            }
            if (resolved.isNotEmpty()) {
                mangaState.value = resolved
            }
        }
    }

    fun initialize(manga: Collection<Content>) {
        if (manga.isEmpty() || mangaState.value == manga) {
            return
        }
        mangaState.value = manga.toList()
    }

    /** Reveals the categories this Space hides, without changing the Space preference. */
    fun setShowAllCategories(value: Boolean) {
        showAllCategories.value = value
    }

    private val writes = Mutex()

    fun applySelection(manga: List<Content>, choices: Map<Long, Boolean>, feedback: (FavouriteSelectionChange) -> Unit) {
        launchJob {
            val change = writes.withLock {
                withContext(Dispatchers.Default) { favouritesRepository.applySelectionCategories(manga, choices) }
            }
            feedback(change)
        }
    }

    fun setChecked(categoryId: Long, isChecked: Boolean) {
        val snapshot = mangaState.value
        if (snapshot.isEmpty()) {
            return
        }
        launchJob {
            writes.withLock {
                withContext(Dispatchers.Default) {
                    if (isChecked) favouritesRepository.addToCategory(categoryId, snapshot)
                    else favouritesRepository.removeFromCategory(categoryId, snapshot.ids())
                }
            }
        }
    }

    private suspend fun mapList(
        manga: List<Content>,
        categories: List<FavouriteCategory>,
        tracker: Boolean,
        hiddenIds: Set<Long>,
        showAll: Boolean,
    ): FavoriteDialogContent {
        if (categories.isEmpty()) {
            return FavoriteDialogContent(
                items = listOf(
                    EmptyState(
                        icon = 0,
                        textPrimary = R.string.empty_favourite_categories,
                        textSecondary = 0,
                        actionStringRes = 0,
                    ),
                ),
            )
        }
        val cats = MutableLongObjectMap<MutableLongSet>(categories.size)
        categories.forEach { cats[it.id] = MutableLongSet(manga.size) }
        for (batch in manga.chunked(900)) {
            for ((mangaId, categoriesForTitle) in favouritesRepository.getCategoriesIds(batch.ids())) {
                categoriesForTitle.forEach { id -> cats[id]?.add(mangaId) }
            }
        }
        // Categories this content already belongs to stay listed so they can be unchecked.
        val memberCategoryIds = buildSet(categories.size) {
            for (category in categories) {
                if ((cats[category.id]?.size ?: 0) > 0) {
                    add(category.id)
                }
            }
        }
        return FavoriteDialogContent(
            items = filterCategoriesForSpace(categories, hiddenIds, memberCategoryIds).map { cat ->
                ContentCategoryItem(
                    category = cat,
                    checkedState = when (cats[cat.id]?.size ?: 0) {
                        0 -> MaterialCheckBox.STATE_UNCHECKED
                        manga.size -> MaterialCheckBox.STATE_CHECKED
                        else -> MaterialCheckBox.STATE_INDETERMINATE
                    },
                    isTrackerEnabled = tracker,
                )
            },
            hasHiddenCategories = !showAll && categories.any { it.id in hiddenIds },
        )
    }
}
