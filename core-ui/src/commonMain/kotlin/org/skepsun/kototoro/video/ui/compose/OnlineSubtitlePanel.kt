package org.skepsun.kototoro.video.ui.compose

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.net.subtitle.SubtitleCandidate
import org.skepsun.kototoro.core.net.subtitle.SubtitleMediaKind
import org.skepsun.kototoro.core.net.subtitle.SubtitleProviderId
import org.skepsun.kototoro.core.net.subtitle.SubtitleProviderResult
import org.skepsun.kototoro.core.net.subtitle.SubtitleSearchQuery
import org.skepsun.kototoro.core.net.subtitle.normalizeSubtitleLanguage
import org.skepsun.kototoro.core.ui.text.uiString

/** One shared search surface for Android/TV and desktop. All network, credentials, cache, and media I/O are host callbacks. */
@Composable
fun OnlineSubtitlePanel(
    initialQuery: SubtitleSearchQuery,
    configuredProviders: Set<SubtitleProviderId>,
    results: List<SubtitleProviderResult>,
    searching: Boolean,
    downloading: Boolean,
    message: String? = null,
    onSearch: (SubtitleSearchQuery) -> Unit,
    onConfigureProvider: (SubtitleProviderId, String) -> Unit,
    onRemoveProvider: (SubtitleProviderId) -> Unit,
    onLoad: (SubtitleCandidate) -> Unit,
    onSave: (SubtitleCandidate) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var title by remember(initialQuery) { mutableStateOf(initialQuery.title) }
    var kind by remember(initialQuery) { mutableStateOf(initialQuery.kind) }
    var season by remember(initialQuery) { mutableStateOf(initialQuery.season?.toString().orEmpty()) }
    var episode by remember(initialQuery) { mutableStateOf(initialQuery.episode?.toString().orEmpty()) }
    var year by remember(initialQuery) { mutableStateOf(initialQuery.year?.toString().orEmpty()) }
    var imdbId by remember(initialQuery) { mutableStateOf(initialQuery.imdbId.orEmpty()) }
    var tmdbId by remember(initialQuery) { mutableStateOf(initialQuery.tmdbId?.toString().orEmpty()) }
    var languageCodes by remember(initialQuery) { mutableStateOf(initialQuery.languages.joinToString(",")) }
    var managingProviders by remember { mutableStateOf(configuredProviders.isEmpty()) }
    var advanced by remember(initialQuery) { mutableStateOf(initialQuery.tmdbId != null || initialQuery.imdbId != null || initialQuery.year != null) }
    var editingProvider by remember { mutableStateOf<SubtitleProviderId?>(null) }
    var keyInput by remember(editingProvider) { mutableStateOf("") }
    var filterProvider by remember { mutableStateOf<SubtitleProviderId?>(null) }
    var hideSdh by remember { mutableStateOf(false) }
    var hideMachine by remember { mutableStateOf(false) }
    fun clearIdentity() {
        year = ""
        imdbId = ""
        tmdbId = ""
    }
    var submitted by remember(initialQuery) { mutableStateOf<SubtitleSearchQuery?>(null) }
    val languageList = languageCodes.split(',').mapNotNull(::normalizeSubtitleLanguage).distinct()
    val validLanguages = languageCodes.isBlank() || languageCodes.split(',').all { normalizeSubtitleLanguage(it) != null }
    val query = SubtitleSearchQuery(
        title = title.trim(), kind = kind, year = year.toIntOrNull(),
        imdbId = imdbId.trim().takeIf(String::isNotBlank), tmdbId = tmdbId.toLongOrNull(),
        season = season.toIntOrNull().takeIf { kind == SubtitleMediaKind.SERIES },
        episode = episode.toIntOrNull().takeIf { kind == SubtitleMediaKind.SERIES },
        languages = languageList,
    )
    val visibleResults = results.takeIf { query == submitted && validLanguages }.orEmpty()
    val canSearch = validLanguages && !searching && !downloading && configuredProviders.isNotEmpty() && title.isNotBlank() &&
        (kind == SubtitleMediaKind.MOVIE || season.toIntOrNull()?.let { it >= 0 } == true &&
            episode.toIntOrNull()?.let { it >= 0 } == true) &&
        (year.isBlank() || year.toIntOrNull()?.let { it in 1870..2200 } == true) &&
        (imdbId.isBlank() || imdbId.trim().matches(Regex("tt[0-9]{5,12}"))) &&
        (tmdbId.isBlank() || tmdbId.toLongOrNull()?.let { it > 0 } == true)
    val uriHandler = LocalUriHandler.current

    LazyColumn(
        modifier = modifier.fillMaxWidth().heightIn(max = 640.dp).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(uiString("video_subtitle_online_search"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onDismiss) { Text(uiString("close")) }
            }
        }
        item {
            TextButton(onClick = { managingProviders = !managingProviders }) {
                Text(uiString("video_subtitle_online_providers") + " (" + configuredProviders.size + ")")
            }
            if (managingProviders) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SubtitleProviderId.entries.forEach { provider ->
                        val configured = provider in configuredProviders
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(subtitleProviderDisplayName(provider))
                                Text(
                                    uiString(if (configured) "video_subtitle_online_configured" else "video_subtitle_online_unconfigured"),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            TextButton(enabled = !searching && !downloading, onClick = { editingProvider = provider }) {
                                Text(uiString("video_subtitle_online_set_key"))
                            }
                            if (configured) {
                                TextButton(enabled = !searching && !downloading, onClick = { onRemoveProvider(provider) }) {
                                    Text(uiString("remove"))
                                }
                            }
                        }
                        if (editingProvider == provider) {
                            OutlinedTextField(
                                value = keyInput,
                                onValueChange = { keyInput = it.take(512) },
                                label = { Text(uiString("video_subtitle_online_api_key")) },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                TextButton(onClick = { keyInput = ""; editingProvider = null }) {
                                    Text(uiString("cancel"))
                                }
                                Button(
                                    enabled = keyInput.isNotBlank() && !searching && !downloading,
                                    onClick = {
                                        onConfigureProvider(provider, keyInput.trim())
                                        keyInput = ""
                                        editingProvider = null
                                    },
                                ) { Text(uiString("save")) }
                            }
                        }
                    }
                    TextButton(onClick = { uriHandler.openUri("https://assrt.net") }) {
                        Text(uiString("video_subtitle_online_assrt_attribution"))
                    }
                }
            }
            if (configuredProviders.isEmpty()) {
                Text(uiString("video_subtitle_online_configure_hint"), style = MaterialTheme.typography.bodySmall)
            }
        }
        item {
            OutlinedTextField(
                title, { if (title != it) clearIdentity(); title = it.take(300) }, label = { Text(uiString("video_subtitle_online_title")) },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = kind == SubtitleMediaKind.MOVIE, onClick = { if (kind != SubtitleMediaKind.MOVIE) clearIdentity(); kind = SubtitleMediaKind.MOVIE },
                    label = { Text(uiString("video_subtitle_online_movie")) },
                )
                FilterChip(
                    selected = kind == SubtitleMediaKind.SERIES, onClick = { if (kind != SubtitleMediaKind.SERIES) clearIdentity(); kind = SubtitleMediaKind.SERIES },
                    label = { Text(uiString("video_subtitle_online_series")) },
                )
            }
            if (kind == SubtitleMediaKind.SERIES) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        season, { season = it.filter(Char::isDigit).take(4) }, Modifier.weight(1f),
                        label = { Text(uiString("video_subtitle_online_season")) }, singleLine = true,
                    )
                    OutlinedTextField(
                        episode, { episode = it.filter(Char::isDigit).take(5) }, Modifier.weight(1f),
                        label = { Text(uiString("video_subtitle_online_episode")) }, singleLine = true,
                    )
                }
                if (season.isBlank() || episode.isBlank()) {
                    Text(uiString("video_subtitle_online_episode_hint"), style = MaterialTheme.typography.bodySmall)
                }
            }
            TextButton(onClick = { advanced = !advanced }) { Text(uiString("video_subtitle_online_match_details")) }
            if (advanced) {
                OutlinedTextField(
                    year, { year = it.filter(Char::isDigit).take(4) }, label = { Text(uiString("video_subtitle_online_year")) },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(imdbId, { imdbId = it.take(20) }, label = { Text("IMDb ID") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                OutlinedTextField(tmdbId, { tmdbId = it.filter(Char::isDigit).take(19) }, label = { Text("TMDB ID") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        }
        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = languageCodes.isBlank(), onClick = { languageCodes = "" },
                    label = { Text(uiString("video_subtitle_online_all_languages")) },
                )
                listOf("zh-Hans", "zh-Hant", "zh+en", "en", "ja", "ar").forEach { tag ->
                    FilterChip(
                        selected = tag in languageList,
                        onClick = {
                            languageCodes = if (tag in languageList) {
                                (languageList - tag).joinToString(",")
                            } else {
                                (languageList + tag).joinToString(",")
                            }
                        },
                        label = { Text(subtitleLanguageLabel(tag)) },
                    )
                }
            }
            OutlinedTextField(
                languageCodes, { languageCodes = it.take(100) },
                label = { Text(uiString("video_subtitle_online_language_codes")) }, isError = !validLanguages,
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            Button(
                enabled = canSearch,
                onClick = {
                    filterProvider = null
                    submitted = query
                    onSearch(query)
                },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) { Text(uiString("search")) }
        }
        if (searching || downloading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        message?.takeIf(String::isNotBlank)?.let { msg ->
            item { Text(msg, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
        if (visibleResults.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = filterProvider == null, onClick = { filterProvider = null },
                        label = { Text(uiString("video_subtitle_online_all_providers")) },
                    )
                    visibleResults.map { it.provider }.distinct().forEach { provider ->
                        FilterChip(
                            selected = filterProvider == provider, onClick = { filterProvider = provider },
                            label = { Text(subtitleProviderDisplayName(provider)) },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    FilterChip(hideSdh, { hideSdh = !hideSdh }, { Text(uiString("video_subtitle_online_hide_sdh")) })
                    FilterChip(hideMachine, { hideMachine = !hideMachine }, { Text(uiString("video_subtitle_online_hide_machine")) })
                }
                visibleResults.filter { filterProvider == null || it.provider == filterProvider }.forEach { result ->
                    val failure = result.failure
                    if (failure != null) {
                        Text(
                            subtitleProviderDisplayName(result.provider) + ": " +
                                uiString("video_subtitle_online_failure_" + failure.name.lowercase()) +
                                (result.retryAfterSeconds?.let { " (" + it + " s)" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
        if (visibleResults.any { it.provider == SubtitleProviderId.ASSRT }) {
            item { TextButton(onClick = { uriHandler.openUri("https://assrt.net") }) {
                Text(uiString("video_subtitle_online_assrt_attribution"))
            } }
        }
        val filtered = visibleResults.asSequence()
            .filter { filterProvider == null || it.provider == filterProvider }
            .flatMap { it.candidates.asSequence() }
            .filterNot { hideSdh && it.hearingImpaired == true || hideMachine && it.machineTranslated == true }
            .sortedWith(compareBy<SubtitleCandidate> { it.machineTranslated == true }.thenByDescending { it.downloadCount ?: 0 })
            .toList()
        if (!searching && visibleResults.any { it.failure == null } && filtered.isEmpty()) {
            item { Text(uiString("video_subtitle_online_no_results"), style = MaterialTheme.typography.bodyMedium) }
        }
        items(filtered, key = { it.provider.name + ":" + it.id }) { candidate ->
            Card {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(candidate.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOf(subtitleLanguageLabel(candidate.language), subtitleProviderDisplayName(candidate.provider),
                            candidate.format.orEmpty().uppercase()).filter(String::isNotBlank).joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    candidate.release?.takeIf(String::isNotBlank)?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    if (kind == SubtitleMediaKind.SERIES) {
                        Text(
                            "S" + (candidate.season?.toString() ?: "?") + " E" + (candidate.episode?.toString() ?: "?"),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    if (candidate.hearingImpaired == true) Text("SDH", style = MaterialTheme.typography.labelSmall)
                    if (candidate.machineTranslated == true) {
                        Text(uiString("video_subtitle_online_machine"), style = MaterialTheme.typography.labelSmall)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(enabled = !downloading, onClick = { onSave(candidate) }) { Text(uiString("save")) }
                        Button(enabled = !downloading, onClick = { onLoad(candidate) }) {
                            Text(uiString("video_subtitle_online_load"))
                        }
                    }
                }
            }
        }
        item { Text("", modifier = Modifier.padding(bottom = 8.dp)) }
    }
}

fun subtitleProviderDisplayName(provider: SubtitleProviderId): String = when (provider) {
    SubtitleProviderId.OPENSUBTITLES -> "OpenSubtitles"
    SubtitleProviderId.ASSRT -> "ASSRT"
    SubtitleProviderId.SUBDL -> "SubDL"
}

@Composable
private fun subtitleLanguageLabel(tag: String?): String = when (tag) {
    "zh-Hans" -> uiString("video_subtitle_online_zh_hans")
    "zh-Hant" -> uiString("video_subtitle_online_zh_hant")
    "zh+en" -> uiString("video_subtitle_online_bilingual")
    "en" -> "English"
    "ja" -> "日本語"
    "ar" -> "العربية"
    null -> uiString("video_subtitle_online_unknown")
    else -> tag
}
