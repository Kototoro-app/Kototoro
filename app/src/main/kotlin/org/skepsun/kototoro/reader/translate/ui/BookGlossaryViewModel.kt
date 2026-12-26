package org.skepsun.kototoro.reader.translate.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.core.dictionary.GlossaryName
import org.skepsun.kototoro.core.dictionary.GlossarySuggestion
import org.skepsun.kototoro.core.dictionary.GlossarySuggestions
import org.skepsun.kototoro.core.dictionary.PresetGlossary
import org.skepsun.kototoro.core.dictionary.TranslationDictionaryRepository
import org.skepsun.kototoro.core.library.CharacterNamesLink
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.reader.translate.data.BookCharacterNames
import org.skepsun.kototoro.reader.translate.data.BookGlossaryAutoFill
import org.skepsun.kototoro.reader.translate.data.BookNameFinder
import org.skepsun.kototoro.reader.translate.domain.OnnxReaderTranslationEngine
import org.skepsun.kototoro.reader.translate.domain.PageTextHistory
import javax.inject.Inject

/** The book whose glossary is edited. */
data class GlossaryBook(val key: String, val mangaId: Long)

@HiltViewModel
class BookGlossaryViewModel @Inject constructor(
    private val dictionary: TranslationDictionaryRepository,
    private val characterNames: BookCharacterNames,
    private val engine: OnnxReaderTranslationEngine,
    private val textHistory: PageTextHistory,
    private val settings: AppSettings,
    private val nameFinder: BookNameFinder,
    autoFill: BookGlossaryAutoFill,
) : ViewModel() {
    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<BookGlossaryState> = _state.asStateFlow()

    private val writes = Mutex()
    private var book: GlossaryBook? = null
    private var links = emptyList<CharacterNamesLink>()
    private var searchJob: Job? = null
    private val targetLang get() = settings.readerTranslationTargetLanguage

    init {
        viewModelScope.launch {
            autoFill.changes.collect { key ->
                if (key != book?.key) return@collect
                val pairs = dictionary.get(key).pairs
                _state.update { it.copy(terms = pairs.toTerms(), isChanged = true) }
            }
        }
        viewModelScope.launch {
            nameFinder.changes.collect { key ->
                if (key == book?.key) showWaitingNames(key, dictionary.get(key).pairs)
            }
        }
    }

    private fun initialState() = BookGlossaryState(
        isAutomatic = settings.isBookGlossaryAutoFillEnabled,
        presets = settings.isPresetGlossaryEnabled.takeIf { PresetGlossary.isAvailableFor(targetLang) },
    )

    fun setAutomatic(value: Boolean) {
        settings.isBookGlossaryAutoFillEnabled = value
        _state.update { it.copy(isAutomatic = value) }
    }

    fun setPresets(value: Boolean) {
        settings.isPresetGlossaryEnabled = value
        _state.update { it.copy(presets = value, isChanged = true) }
    }

    /** Shows the glossary of [book]; what was found or changed for the same book before is kept. */
    fun open(book: GlossaryBook) {
        if (this.book != book) {
            searchJob?.cancel()
            _state.value = initialState()
            links = emptyList()
            this.book = book
        }
        viewModelScope.launch {
            val pairs = dictionary.get(book.key).pairs
            val found = runCatchingCancellable { characterNames.links(book.mangaId) }.getOrDefault(emptyList())
            val canSearch = engine.canFindNames()
            if (this@BookGlossaryViewModel.book != book) return@launch
            links = found
            _state.update {
                it.copy(
                    terms = pairs.toTerms(),
                    trackers = found.map { link -> link.source.site.title },
                    canSearchText = canSearch,
                    notice = null,
                    removed = null,
                )
            }
            showWaitingNames(book.key, pairs)
            propose(book)
        }
    }

    private suspend fun propose(book: GlossaryBook) {
        if (!nameFinder.canPropose(book.key, targetLang)) return
        _state.update { it.copy(isProposing = true) }
        try {
            nameFinder.propose(book.key, targetLang)
        } finally {
            if (this.book == book) _state.update { it.copy(isProposing = false) }
        }
    }

    /**
     * Offers the names found while reading. If other names are being looked at, only translations that were proposed
     * since are filled in.
     */
    private fun showWaitingNames(bookKey: String, pairs: List<DictPair>) {
        val suggestions = GlossarySuggestions.of(nameFinder.waitingNames(bookKey), targetLang, pairs)
        _state.update {
            when {
                it.task != null -> it
                it.suggestions.isEmpty() -> it.copy(suggestions = suggestions)
                else -> it.copy(
                    suggestions = it.suggestions.map { shown ->
                        suggestions.takeIf { shown.translation.isEmpty() }
                            ?.firstOrNull { new -> new.original == shown.original } ?: shown
                    },
                )
            }
        }
    }

    fun defaultTranslation(original: String): String = GlossarySuggestions.defaultTranslation(original, targetLang)

    fun save(previous: GlossaryTerm?, term: GlossaryTerm) = edit { terms ->
        val index = terms.indexOf(previous)
        if (index < 0) listOf(term) + terms else terms.toMutableList().also { it[index] = term }
    }

    fun remove(term: GlossaryTerm) = edit(removed = term) { it - term }

    fun undoRemove() {
        val term = _state.value.removed ?: return
        edit { listOf(term) + it }
    }

    fun toggle(suggestion: GlossarySuggestion) = _state.update {
        val original = suggestion.original
        it.copy(selected = if (original in it.selected) it.selected - original else it.selected + original)
    }

    fun addSelected() {
        val state = _state.value
        val added = state.suggestions.filter { it.original in state.selected }
            .map { GlossaryTerm(it.original, it.translation) }
        closeSuggestions()
        edit { added + it }
    }

    fun dismissSuggestions() {
        book?.let { nameFinder.ignore(it.key, _state.value.suggestions.map(GlossarySuggestion::original)) }
        closeSuggestions()
    }

    private fun closeSuggestions() = _state.update { it.copy(suggestions = emptyList(), selected = emptySet()) }

    /** The pages are being translated again, so the reader need not be reminded of it. */
    fun onRetranslate() = _state.update { it.copy(isChanged = false) }

    fun loadTrackerNames() = search(GlossaryTask.TRACKER_NAMES) { characterNames.load(links, targetLang) }

    fun searchText(pageIds: List<Long>) {
        val texts = textHistory.textsOf(pageIds)
        if (texts.isEmpty()) {
            _state.update { it.copy(notice = GlossaryNotice.NO_TEXT) }
            return
        }
        search(GlossaryTask.NAMES_IN_TEXT) {
            val names = checkNotNull(engine.findNames(texts)) { "The model is not available" }
            val guesses = nameFinder.guess(names, targetLang)
            names.map { GlossaryName(it, guesses[it], isGuess = true) }
        }
    }

    private fun search(task: GlossaryTask, names: suspend () -> List<GlossaryName>) {
        val book = book ?: return
        if (_state.value.task != null) return
        _state.update { it.copy(task = task, notice = null, removed = null) }
        searchJob = viewModelScope.launch {
            val result = runCatchingCancellable {
                GlossarySuggestions.of(names(), targetLang, dictionary.get(book.key).pairs)
            }.onFailure { it.printStackTraceDebug() }
            val suggestions = result.getOrDefault(emptyList())
            _state.update {
                it.copy(
                    task = null,
                    suggestions = suggestions,
                    selected = suggestions.filter(GlossarySuggestion::isRecommended).mapTo(HashSet()) { s -> s.original },
                    notice = when {
                        result.isFailure -> GlossaryNotice.FAILED
                        suggestions.isEmpty() -> GlossaryNotice.NOTHING_NEW
                        else -> null
                    },
                )
            }
        }
    }

    private fun edit(removed: GlossaryTerm? = null, change: (List<GlossaryTerm>) -> List<GlossaryTerm>) {
        val book = book ?: return
        viewModelScope.launch {
            writes.withLock {
                val before = dictionary.get(book.key).pairs.toTerms()
                val after = dictionary.replace(book.key, change(before).map { DictPair(it.original, it.translation) })
                    .pairs.toTerms()
                nameFinder.onAdded(book.key, after.map(GlossaryTerm::original))
                if (this@BookGlossaryViewModel.book != book) return@withLock
                _state.update { state ->
                    val known = after.mapTo(HashSet()) { it.original.lowercase() }
                    val left = state.suggestions.filterNot { it.original.lowercase() in known }
                    state.copy(
                        terms = after,
                        suggestions = left,
                        selected = state.selected.intersect(left.mapTo(HashSet()) { it.original }),
                        notice = null,
                        removed = removed,
                        isChanged = state.isChanged || after.toSet() != before.toSet(),
                    )
                }
            }
        }
    }

    private fun List<DictPair>.toTerms() = filterNot(DictPair::excluded).map { GlossaryTerm(it.original, it.translation) }
}
