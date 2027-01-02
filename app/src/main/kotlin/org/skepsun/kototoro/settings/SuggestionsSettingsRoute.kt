package org.skepsun.kototoro.settings

import android.content.SharedPreferences
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.jsonsource.SourceType
import org.skepsun.kototoro.core.jsonsource.SourceTypeIdentifier
import org.skepsun.kototoro.core.model.ContentSource
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.model.getTitle
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.model.unwrap
import org.skepsun.kototoro.core.model.withNsfwFlag
import org.skepsun.kototoro.core.parser.external.ExternalContentSource
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import org.skepsun.kototoro.core.ui.theme.KototoroTheme
import org.skepsun.kototoro.core.ui.suggestions.SuggestionSourceOption
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.settings.compose.SuggestionSourceUsage
import org.skepsun.kototoro.settings.compose.SuggestionSourceUsageRow
import org.skepsun.kototoro.suggestions.domain.SuggestionLimits
import org.skepsun.kototoro.suggestions.domain.SuggestionProfile
import org.skepsun.kototoro.settings.compose.SuggestionsSettingsScreen
import org.skepsun.kototoro.suggestions.domain.SuggestionRepository
import org.skepsun.kototoro.suggestions.ui.SuggestionsWorker
import javax.inject.Inject

@Composable
fun SuggestionsSettingsRoute(
    settings: AppSettings,
    suggestionsScheduler: SuggestionsWorker.Scheduler,
    contentSourcesRepository: ContentSourcesRepository,
    suggestionRepository: SuggestionRepository,
    excludeTagsFlow: MutableStateFlow<String>,
    preferredTagsFlow: MutableStateFlow<String>,
    /** Opens the page that decides where adult works are hidden, the suggestions among them. */
    onAdultContentClick: () -> Unit,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val listener = remember(settings, suggestionsScheduler, coroutineScope) {
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == AppSettings.KEY_SUGGESTIONS_EXCLUDE_TAGS || key == AppSettings.KEY_SUGGESTIONS_PREFERRED_TAGS) {
                excludeTagsFlow.value = settings.prefs.getString(AppSettings.KEY_SUGGESTIONS_EXCLUDE_TAGS, "") ?: ""
                preferredTagsFlow.value = settings.prefs.getString(AppSettings.KEY_SUGGESTIONS_PREFERRED_TAGS, "") ?: ""
            }
            if (settings.isSuggestionsEnabled && (
                    key == AppSettings.KEY_SUGGESTIONS ||
                        key == AppSettings.KEY_SUGGESTIONS_EXCLUDE_TAGS ||
                        key == AppSettings.KEY_SUGGESTIONS_PREFERRED_TAGS ||
                        key == AppSettings.KEY_SUGGESTIONS_PREFERRED_SOURCES ||
                        key == AppSettings.KEY_SUGGESTIONS_EXCLUDED_SOURCES ||
                        key == AppSettings.KEY_SUGGESTIONS_WEIGH_SOURCES ||
                        key == AppSettings.KEY_SUGGESTIONS_EXCLUDE_NSFW
                    )
            ) {
                coroutineScope.launch(Dispatchers.Default) {
                    suggestionsScheduler.startNow()
                }
            }
        }
    }
    DisposableEffect(settings, listener) {
        settings.prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            settings.prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }
    val excludeTags by excludeTagsFlow.collectAsStateWithLifecycle()
    val preferredTags by preferredTagsFlow.collectAsStateWithLifecycle()
    val sourceTypeIdentifier = remember { SourceTypeIdentifier() }
    val sourceOptions by produceState<List<SuggestionSourceOption<ContentType, SourceType>>>(emptyList(), contentSourcesRepository, context) {
        value = kotlinx.coroutines.withContext(Dispatchers.IO) {
            contentSourcesRepository.getAllAvailableSourcesUnfiltered()
                .distinctBy { it.name }
                .map {
                    SuggestionSourceOption(
                        id = it.name,
                        title = it.getTitle(context),
                        contentType = it.getContentType().withNsfwFlag(false),
                        sourceType = if (it.unwrap() is ExternalContentSource) {
                            SourceType.EXTERNAL
                        } else {
                            sourceTypeIdentifier.getSourceType(it.name)
                        },
                        isAdult = it.isNsfw(),
                    )
                }
                .sortedBy { it.title.lowercase() }
        }
    }
    val sourceUsage by produceState(SuggestionSourceUsage(), suggestionRepository, contentSourcesRepository, context) {
        value = kotlinx.coroutines.withContext(Dispatchers.IO) {
            val profile = SuggestionProfile.of(
                suggestionRepository.getLibraryWorks(SuggestionLimits().libraryHistory),
                System.currentTimeMillis(),
            )
            val usage = profile.sourceUsage()
            val total = usage.sumOf { it.second }.coerceAtLeast(1)
            SuggestionSourceUsage(
                rows = usage.take(30).map { (name, works) ->
                    SuggestionSourceUsageRow(
                        source = ContentSource(name),
                        type = sourceTypeIdentifier.getSourceType(name),
                        works = works,
                        share = works.toFloat() / total,
                        weight = profile.sourceWeight(name),
                    )
                },
                totalWorks = usage.sumOf { it.second },
                sourceCount = usage.size,
                equalShares = !profile.weighsSources,
            )
        }
    }
    val preferredSources by settings.observeAsState(AppSettings.KEY_SUGGESTIONS_PREFERRED_SOURCES) {
        suggestionsPreferredSources
    }
    val excludedSources by settings.observeAsState(AppSettings.KEY_SUGGESTIONS_EXCLUDED_SOURCES) {
        suggestionsExcludedSources
    }
    SuggestionsSettingsScreen(
        settings = settings,
        excludeTags = excludeTags,
        preferredTags = preferredTags,
        sourceOptions = sourceOptions,
        preferredSources = preferredSources,
        excludedSources = excludedSources,
        sourceUsage = sourceUsage,
        onExcludeTagsChanged = { value ->
            settings.prefs.edit().putString(AppSettings.KEY_SUGGESTIONS_EXCLUDE_TAGS, value).apply()
        },
        onPreferredTagsChanged = { value ->
            settings.prefs.edit().putString(AppSettings.KEY_SUGGESTIONS_PREFERRED_TAGS, value).apply()
        },
        onPreferredSourcesChanged = { sourceIds ->
            settings.prefs.edit().putStringSet(AppSettings.KEY_SUGGESTIONS_PREFERRED_SOURCES, sourceIds).apply()
        },
        onExcludedSourcesChanged = { sourceIds ->
            settings.prefs.edit().putStringSet(AppSettings.KEY_SUGGESTIONS_EXCLUDED_SOURCES, sourceIds).apply()
        },
        onAdultContentClick = onAdultContentClick,
    )
}

