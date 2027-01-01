package org.skepsun.kototoro.main.ui.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlin.math.roundToInt
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.adaptive.tvTextInputFocusEscape
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.ui.compose.KototoroSheetSurface
import org.skepsun.kototoro.core.ui.compose.SheetDragHandle
import org.skepsun.kototoro.core.ui.progress.CircularProgressIndicator
import org.skepsun.kototoro.tracking.discovery.domain.MetadataAdultVisibility
import org.skepsun.kototoro.tracking.discovery.domain.MetadataCountry
import org.skepsun.kototoro.tracking.discovery.domain.MetadataFilterCapabilities
import org.skepsun.kototoro.tracking.discovery.domain.MetadataFilterCatalog
import org.skepsun.kototoro.tracking.discovery.domain.MetadataMediaFormat
import org.skepsun.kototoro.tracking.discovery.domain.MetadataMyListFilter
import org.skepsun.kototoro.tracking.discovery.domain.MetadataPublishingStatus
import org.skepsun.kototoro.tracking.discovery.domain.MetadataSearchFilter
import org.skepsun.kototoro.tracking.discovery.domain.MetadataSeason
import org.skepsun.kototoro.tracking.discovery.domain.MetadataSortOption
import org.skepsun.kototoro.tracking.discovery.domain.MetadataSourceMaterial
import org.skepsun.kototoro.tracking.discovery.domain.resolveTrackingSeason

private enum class TriStateSelection {
    NEUTRAL,
    INCLUDED,
    EXCLUDED,
}

private fun metadataSearchFilterSaver(capabilities: MetadataFilterCapabilities) = listSaver<MetadataSearchFilter, Any?>(
    save = { f ->
        listOf(
            f.sort.name,
            ArrayList(f.includedGenres),
            ArrayList(f.excludedGenres),
            ArrayList(f.includedTags),
            ArrayList(f.excludedTags),
            f.minimumTagRank,
            ArrayList(f.formats.map { it.name }),
            ArrayList(f.statuses.map { it.name }),
            f.countryOfOrigin?.name,
            f.year,
            f.yearMin,
            f.yearMax,
            f.season?.name,
            ArrayList(f.sourceMaterials.map { it.name }),
            f.chaptersMin,
            f.chaptersMax,
            f.volumesMin,
            f.volumesMax,
            f.episodesMin,
            f.episodesMax,
            f.adultVisibility.name,
            f.myListFilter.name,
        )
    },
    restore = { list ->
        @Suppress("UNCHECKED_CAST")
        fun <T : Enum<T>> restoreEnumSet(raw: Any?, parser: (String) -> T?): Set<T> =
            (raw as? List<String>).orEmpty().mapNotNull(parser).toSet()

        @Suppress("UNCHECKED_CAST")
        MetadataSearchFilter(
            sort = (list.getOrNull(0) as? String)?.let { name ->
                MetadataSortOption.entries.firstOrNull { it.name == name }
            } ?: MetadataSortOption.DEFAULT,
            includedGenres = (list.getOrNull(1) as? List<String>).orEmpty().toSet(),
            excludedGenres = (list.getOrNull(2) as? List<String>).orEmpty().toSet(),
            includedTags = (list.getOrNull(3) as? List<String>).orEmpty().toSet(),
            excludedTags = (list.getOrNull(4) as? List<String>).orEmpty().toSet(),
            minimumTagRank = (list.getOrNull(5) as? Int) ?: MetadataSearchFilter.DEFAULT_MIN_TAG_RANK,
            formats = restoreEnumSet(list.getOrNull(6)) { name ->
                MetadataMediaFormat.entries.firstOrNull { it.name == name }
            },
            statuses = restoreEnumSet(list.getOrNull(7)) { name ->
                MetadataPublishingStatus.entries.firstOrNull { it.name == name }
            },
            countryOfOrigin = (list.getOrNull(8) as? String)?.let { name ->
                MetadataCountry.entries.firstOrNull { it.name == name }
            },
            year = list.getOrNull(9) as? Int,
            yearMin = list.getOrNull(10) as? Int,
            yearMax = list.getOrNull(11) as? Int,
            season = (list.getOrNull(12) as? String)?.let { name ->
                MetadataSeason.entries.firstOrNull { it.name == name }
            },
            sourceMaterials = restoreEnumSet(list.getOrNull(13)) { name ->
                MetadataSourceMaterial.entries.firstOrNull { it.name == name }
            },
            chaptersMin = list.getOrNull(14) as? Int,
            chaptersMax = list.getOrNull(15) as? Int,
            volumesMin = list.getOrNull(16) as? Int,
            volumesMax = list.getOrNull(17) as? Int,
            episodesMin = list.getOrNull(18) as? Int,
            episodesMax = list.getOrNull(19) as? Int,
            adultVisibility = (list.getOrNull(20) as? String)?.let { name ->
                MetadataAdultVisibility.entries.firstOrNull { it.name == name }
            } ?: MetadataAdultVisibility.INCLUDE_ALL,
            myListFilter = (list.getOrNull(21) as? String)?.let { name ->
                MetadataMyListFilter.entries.firstOrNull { it.name == name }
            } ?: MetadataMyListFilter.ALL,
        ).let { restored ->
            if (EditionProfile.uiPolicy.mangaOnly) restored.coerceFor(capabilities, ContentType.MANGA) else restored
        }
    },
)

/**
 * Dedicated capability-driven frosted Metadata Filter Sheet (AniList full suite + honest
 * cross-site support for Bangumi, Shikimori, Kitsu, MangaUpdates, MAL, etc.).
 *
 * Uses the same [ContentHuggingBottomSheetHost] and [KototoroSheetSurface] as [SearchFilterSheet]
 * so drag physics, rounded frosted glass styling, and keyboard/TV accessibility stay unified.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MetadataFilterSheet(
    serviceTitle: String,
    filter: MetadataSearchFilter,
    capabilities: MetadataFilterCapabilities,
    catalog: MetadataFilterCatalog,
    isCatalogLoading: Boolean,
    isCatalogError: Boolean = false,
    onRequestCatalog: () -> Unit,
    onApply: (MetadataSearchFilter) -> Unit,
    onDismissRequest: () -> Unit,
) {
    LaunchedEffect(capabilities.supportsGenres, capabilities.supportsTags, catalog.isEmpty, isCatalogError) {
        if ((capabilities.supportsGenres || capabilities.supportsTags) && catalog.isEmpty && !isCatalogError) {
            onRequestCatalog()
        }
    }

    val saver = remember(capabilities) { metadataSearchFilterSaver(capabilities) }
    var draft by rememberSaveable(filter, stateSaver = saver) { mutableStateOf(filter) }
    val today = remember { LocalDate.now() }
    val currentYear = today.year
    val currentSeason = remember(today) {
        val malSeason = resolveTrackingSeason(today).malSeason
        MetadataSeason.entries.firstOrNull { it.name.equals(malSeason, ignoreCase = true) }
            ?: MetadataSeason.WINTER
    }
    val requiresYearForSeason = capabilities.requiresYearForSeason
    val requiresSeasonForYear = capabilities.requiresSeasonForYear
    val showAdultItems = capabilities.supportsAdultVisibility &&
        draft.adultVisibility != MetadataAdultVisibility.HIDE
    val visibleGenres = remember(catalog.genres, showAdultItems) {
        if (showAdultItems) {
            catalog.genres
        } else {
            catalog.genres.filterNot { it.equals(MetadataSearchFilter.ADULT_GENRE_NAME, ignoreCase = true) }
        }
    }
    val adultTagNames = remember(catalog.tags) {
        catalog.tags.mapNotNullTo(HashSet()) { tag -> tag.name.takeIf { tag.isAdult } }
    }
    val isTv = LocalUiPresentationConfig.current.isTv

    ContentHuggingBottomSheetHost(
        onDismissRequest = onDismissRequest,
    ) { sheetModifier, sheetDragModifier, dismissWithAnimation ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
                .padding(horizontal = 12.dp, vertical = SearchFilterSheetVerticalPadding),
            contentAlignment = Alignment.BottomCenter,
        ) {
            KototoroSheetSurface(
                modifier = sheetModifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .pointerInput(Unit) { detectTapGestures {} },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (isTv) Modifier.focusGroup() else Modifier),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(sheetDragModifier)
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        SheetDragHandle()
                    }

                    // Header
                    Row(
                        modifier = sheetDragModifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.metadata_filter_title, serviceTitle),
                            style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, lineHeight = 24.sp),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (draft.activeCount > 0) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ) {
                                Text(
                                    text = draft.activeCount.toString(),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }

                    // Scrollable capability-driven filter sections
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        if (capabilities.supportedSorts.size > 1) {
                            MetadataFilterSection(title = stringResource(R.string.metadata_filter_sort)) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    capabilities.supportedSorts.forEach { option ->
                                        MetadataFilterPill(
                                            text = metadataSortLabel(option),
                                            selected = draft.sort == option,
                                            onClick = { draft = draft.copy(sort = option) },
                                        )
                                    }
                                }
                            }
                        }

                        if (capabilities.supportedFormats.isNotEmpty()) {
                            MetadataFilterSection(title = stringResource(R.string.metadata_filter_format)) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    capabilities.supportedFormats.forEach { fmt ->
                                        MetadataFilterPill(
                                            text = metadataFormatLabel(fmt),
                                            selected = fmt in draft.formats,
                                            onClick = {
                                                val updated = if (fmt in draft.formats) {
                                                    draft.formats - fmt
                                                } else {
                                                    draft.formats + fmt
                                                }
                                                draft = draft.copy(formats = updated)
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        if (capabilities.supportedStatuses.isNotEmpty()) {
                            MetadataFilterSection(title = stringResource(R.string.metadata_filter_status)) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    capabilities.supportedStatuses.forEach { st ->
                                        MetadataFilterPill(
                                            text = metadataStatusLabel(st),
                                            selected = st in draft.statuses,
                                            onClick = {
                                                val updated = if (st in draft.statuses) {
                                                    draft.statuses - st
                                                } else if (capabilities.supportsMultipleStatuses) {
                                                    draft.statuses + st
                                                } else {
                                                    setOf(st)
                                                }
                                                draft = draft.copy(statuses = updated)
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        if (capabilities.supportedCountries.isNotEmpty()) {
                            MetadataFilterSection(title = stringResource(R.string.metadata_filter_country)) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    capabilities.supportedCountries.forEach { country ->
                                        val selected = draft.countryOfOrigin == country
                                        MetadataFilterPill(
                                            text = metadataCountryLabel(country),
                                            selected = selected,
                                            onClick = {
                                                draft = draft.copy(countryOfOrigin = if (selected) null else country)
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        if (capabilities.supportsSeason) {
                            MetadataFilterSection(title = stringResource(R.string.metadata_filter_season)) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    MetadataSeason.entries.forEach { season ->
                                        val selected = draft.season == season
                                        MetadataFilterPill(
                                            text = metadataSeasonLabel(season),
                                            selected = selected,
                                            onClick = {
                                                val nextSeason = if (selected) null else season
                                                draft = when {
                                                    nextSeason != null && requiresYearForSeason -> draft.copy(
                                                        season = nextSeason,
                                                        year = draft.year ?: currentYear,
                                                        yearMin = null,
                                                        yearMax = null,
                                                    )
                                                    nextSeason == null && requiresSeasonForYear -> draft.copy(
                                                        season = null,
                                                        year = null,
                                                        yearMin = null,
                                                        yearMax = null,
                                                    )
                                                    else -> draft.copy(season = nextSeason)
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        if (capabilities.supportsYear || capabilities.supportsYearRange) {
                            YearFilterSection(
                                currentYear = currentYear,
                                supportsRange = capabilities.supportsYearRange,
                                exactYear = draft.year,
                                yearMin = draft.yearMin,
                                yearMax = draft.yearMax,
                                onExactYearChange = { y ->
                                    draft = when {
                                        y == null && requiresYearForSeason -> draft.copy(
                                            year = null,
                                            yearMin = null,
                                            yearMax = null,
                                            season = null,
                                        )
                                        y != null && requiresSeasonForYear -> draft.copy(
                                            year = y,
                                            yearMin = null,
                                            yearMax = null,
                                            season = draft.season ?: currentSeason,
                                        )
                                        else -> draft.copy(year = y, yearMin = null, yearMax = null)
                                    }
                                },
                                onRangeChange = { minY, maxY ->
                                    draft = draft.copy(year = null, yearMin = minY, yearMax = maxY)
                                },
                            )
                        }

                        if (capabilities.supportsGenres) {
                            GenresTriStateSection(
                                genres = visibleGenres,
                                isLoading = isCatalogLoading,
                                isError = isCatalogError,
                                onRetry = onRequestCatalog,
                                supportsExclude = capabilities.supportsExcludeGenres,
                                included = draft.includedGenres,
                                excluded = draft.excludedGenres,
                                onToggle = { genre ->
                                    val (inc, exc) = cycleTriState(
                                        item = genre,
                                        included = draft.includedGenres,
                                        excluded = draft.excludedGenres,
                                        allowExclude = capabilities.supportsExcludeGenres,
                                    )
                                    draft = draft.copy(includedGenres = inc, excludedGenres = exc)
                                },
                            )
                        }

                        if (capabilities.supportedSourceMaterials.isNotEmpty()) {
                            MetadataFilterSection(title = stringResource(R.string.metadata_filter_source_material)) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    capabilities.supportedSourceMaterials.forEach { src ->
                                        MetadataFilterPill(
                                            text = metadataSourceMaterialLabel(src),
                                            selected = src in draft.sourceMaterials,
                                            onClick = {
                                                val updated = if (src in draft.sourceMaterials) {
                                                    draft.sourceMaterials - src
                                                } else {
                                                    draft.sourceMaterials + src
                                                }
                                                draft = draft.copy(sourceMaterials = updated)
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        if (capabilities.supportsChaptersRange) {
                            NumericRangeSection(
                                title = stringResource(R.string.metadata_filter_chapters),
                                minBound = 0,
                                maxBound = MetadataSearchFilter.MAX_CHAPTERS_SLIDER,
                                currentMin = draft.chaptersMin,
                                currentMax = draft.chaptersMax,
                                onChange = { minV, maxV ->
                                    draft = draft.copy(chaptersMin = minV, chaptersMax = maxV)
                                },
                            )
                        }

                        if (capabilities.supportsVolumesRange) {
                            NumericRangeSection(
                                title = stringResource(R.string.metadata_filter_volumes),
                                minBound = 0,
                                maxBound = MetadataSearchFilter.MAX_VOLUMES_SLIDER,
                                currentMin = draft.volumesMin,
                                currentMax = draft.volumesMax,
                                onChange = { minV, maxV ->
                                    draft = draft.copy(volumesMin = minV, volumesMax = maxV)
                                },
                            )
                        }

                        if (capabilities.supportsEpisodesRange) {
                            NumericRangeSection(
                                title = stringResource(R.string.metadata_filter_episodes),
                                minBound = 0,
                                maxBound = MetadataSearchFilter.MAX_EPISODES_SLIDER,
                                currentMin = draft.episodesMin,
                                currentMax = draft.episodesMax,
                                onChange = { minV, maxV ->
                                    draft = draft.copy(episodesMin = minV, episodesMax = maxV)
                                },
                            )
                        }

                        if (capabilities.supportsAdultVisibility) {
                            MetadataFilterSection(title = stringResource(R.string.metadata_filter_adult)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    val options = buildList {
                                        add(MetadataAdultVisibility.HIDE to R.string.metadata_adult_hide)
                                        add(MetadataAdultVisibility.INCLUDE_ALL to R.string.metadata_adult_all)
                                        if (capabilities.supportsAdultOnlyMode) {
                                            add(MetadataAdultVisibility.ADULT_ONLY to R.string.metadata_adult_only)
                                        }
                                    }
                                    options.forEach { (mode, labelRes) ->
                                        MetadataFilterPill(
                                            text = stringResource(labelRes),
                                            selected = draft.adultVisibility == mode,
                                            onClick = {
                                                draft = if (mode == MetadataAdultVisibility.HIDE) {
                                                    draft.copy(
                                                        adultVisibility = mode,
                                                        includedGenres = draft.includedGenres.filterNot {
                                                            it.equals(MetadataSearchFilter.ADULT_GENRE_NAME, ignoreCase = true)
                                                        }.toSet(),
                                                        excludedGenres = draft.excludedGenres.filterNot {
                                                            it.equals(MetadataSearchFilter.ADULT_GENRE_NAME, ignoreCase = true)
                                                        }.toSet(),
                                                        includedTags = draft.includedTags - adultTagNames,
                                                        excludedTags = draft.excludedTags - adultTagNames,
                                                    )
                                                } else {
                                                    draft.copy(adultVisibility = mode)
                                                }
                                            },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }

                        if (capabilities.supportsMyListFilter) {
                            MetadataFilterSection(title = stringResource(R.string.metadata_filter_my_list)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    listOf(
                                        MetadataMyListFilter.ALL to R.string.metadata_my_list_all,
                                        MetadataMyListFilter.HIDE_MY_LIST to R.string.metadata_my_list_hide,
                                        MetadataMyListFilter.ONLY_MY_LIST to R.string.metadata_my_list_only,
                                    ).forEach { (mode, labelRes) ->
                                        MetadataFilterPill(
                                            text = stringResource(labelRes),
                                            selected = draft.myListFilter == mode,
                                            onClick = { draft = draft.copy(myListFilter = mode) },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }

                        if (capabilities.supportsTags) {
                            AdvancedTagsSection(
                                catalog = catalog,
                                isLoading = isCatalogLoading,
                                isError = isCatalogError,
                                onRetry = onRequestCatalog,
                                supportsExclude = capabilities.supportsExcludeTags,
                                supportsMinRank = capabilities.supportsMinimumTagRank,
                                showAdultTags = showAdultItems,
                                minimumTagRank = draft.minimumTagRank,
                                includedTags = draft.includedTags,
                                excludedTags = draft.excludedTags,
                                onMinimumTagRankChange = { rank ->
                                    draft = draft.copy(minimumTagRank = rank)
                                },
                                onToggleTag = { tag ->
                                    val (inc, exc) = cycleTriState(
                                        item = tag,
                                        included = draft.includedTags,
                                        excluded = draft.excludedTags,
                                        allowExclude = capabilities.supportsExcludeTags,
                                    )
                                    draft = draft.copy(includedTags = inc, excludedTags = exc)
                                },
                            )
                        }

                        Spacer(Modifier.height(6.dp))
                    }

                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    )

                    // Footer
                    Row(
                        modifier = sheetDragModifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            onClick = { draft = MetadataSearchFilter() },
                            enabled = !draft.isEmpty,
                        ) {
                            Text(stringResource(R.string.reset))
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(onClick = dismissWithAnimation) {
                                Text(stringResource(android.R.string.cancel))
                            }
                            Button(
                                onClick = {
                                    onApply(draft)
                                    dismissWithAnimation()
                                },
                            ) {
                                Text(stringResource(R.string.apply))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetadataFilterSection(
    title: String,
    subtitle: String? = null,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun YearFilterSection(
    currentYear: Int,
    supportsRange: Boolean,
    exactYear: Int?,
    yearMin: Int?,
    yearMax: Int?,
    onExactYearChange: (Int?) -> Unit,
    onRangeChange: (Int?, Int?) -> Unit,
) {
    val maxYear = currentYear + 1
    val quickYears = remember(currentYear) {
        (0..5).map { currentYear - it }
    }
    val minBound = MetadataSearchFilter.MIN_FILTER_YEAR
    val clampedMin = (yearMin ?: minBound).coerceIn(minBound, maxYear)
    val clampedMax = (yearMax ?: maxYear).coerceIn(clampedMin, maxYear)
    val rangeLabel = when {
        exactYear != null -> exactYear.toString()
        yearMin != null && yearMax == null -> "$yearMin+"
        yearMin == null && yearMax != null -> "≤ $yearMax"
        yearMin != null && yearMax != null && yearMin == yearMax -> yearMin.toString()
        yearMin != null && yearMax != null -> "$yearMin – $yearMax"
        else -> stringResource(R.string.metadata_filter_any)
    }

    MetadataFilterSection(
        title = stringResource(if (supportsRange) R.string.metadata_filter_year_range else R.string.metadata_filter_year),
        subtitle = rangeLabel,
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!supportsRange) {
                MetadataFilterPill(
                    text = stringResource(R.string.metadata_filter_any),
                    selected = exactYear == null,
                    onClick = { onExactYearChange(null) },
                )
            }
            quickYears.forEach { y ->
                val selected = exactYear == y
                MetadataFilterPill(
                    text = y.toString(),
                    selected = selected,
                    onClick = { onExactYearChange(if (selected) null else y) },
                )
            }
        }
        if (supportsRange) {
            RangeSlider(
                value = clampedMin.toFloat()..clampedMax.toFloat(),
                onValueChange = { range ->
                    val lo = range.start.roundToInt().coerceIn(minBound, maxYear)
                    val hi = range.endInclusive.roundToInt().coerceIn(lo, maxYear)
                    val resolvedMin = lo.takeIf { it > minBound }
                    val resolvedMax = hi.takeIf { it < maxYear }
                    onRangeChange(resolvedMin, resolvedMax)
                },
                valueRange = minBound.toFloat()..maxYear.toFloat(),
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            val sliderYear = (exactYear ?: currentYear).coerceIn(minBound, maxYear)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MetadataFilterPill(
                    text = "−",
                    selected = false,
                    contentDescription = stringResource(R.string.metadata_filter_year_prev),
                    onClick = {
                        val next = ((exactYear ?: currentYear) - 1).coerceAtLeast(minBound)
                        onExactYearChange(next)
                    },
                )
                Slider(
                    value = sliderYear.toFloat(),
                    onValueChange = { v ->
                        onExactYearChange(v.roundToInt().coerceIn(minBound, maxYear))
                    },
                    valueRange = minBound.toFloat()..maxYear.toFloat(),
                    modifier = Modifier.weight(1f),
                )
                MetadataFilterPill(
                    text = "+",
                    selected = false,
                    contentDescription = stringResource(R.string.metadata_filter_year_next),
                    onClick = {
                        val next = ((exactYear ?: (currentYear - 1)) + 1).coerceAtMost(maxYear)
                        onExactYearChange(next)
                    },
                )
            }
        }
    }
}

@Composable
private fun NumericRangeSection(
    title: String,
    minBound: Int,
    maxBound: Int,
    currentMin: Int?,
    currentMax: Int?,
    onChange: (Int?, Int?) -> Unit,
) {
    val activeMin = (currentMin ?: minBound).coerceIn(minBound, maxBound)
    val activeMax = (currentMax ?: maxBound).coerceIn(activeMin, maxBound)
    val label = when {
        currentMin == null && currentMax == null -> stringResource(R.string.metadata_filter_any)
        currentMin != null && currentMax == null -> "$currentMin+"
        currentMin == null && currentMax != null -> "≤ $currentMax"
        currentMin == currentMax -> currentMin.toString()
        else -> "$currentMin – $currentMax"
    }
    MetadataFilterSection(title = title, subtitle = label) {
        RangeSlider(
            value = activeMin.toFloat()..activeMax.toFloat(),
            onValueChange = { range ->
                val lo = range.start.roundToInt().coerceIn(minBound, maxBound)
                val hi = range.endInclusive.roundToInt().coerceIn(lo, maxBound)
                onChange(
                    lo.takeIf { it > minBound },
                    hi.takeIf { it < maxBound },
                )
            },
            valueRange = minBound.toFloat()..maxBound.toFloat(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GenresTriStateSection(
    genres: List<String>,
    isLoading: Boolean,
    isError: Boolean,
    onRetry: () -> Unit,
    supportsExclude: Boolean,
    included: Set<String>,
    excluded: Set<String>,
    onToggle: (String) -> Unit,
) {
    MetadataFilterSection(
        title = stringResource(R.string.metadata_filter_genres),
        subtitle = if (supportsExclude) stringResource(R.string.metadata_filter_tri_state_hint) else null,
    ) {
        if (genres.isEmpty() && isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
            }
        } else if (genres.isEmpty() && isError) {
            CatalogLoadErrorRow(onRetry = onRetry)
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                genres.forEach { genre ->
                    val state = when {
                        genre in included -> TriStateSelection.INCLUDED
                        genre in excluded -> TriStateSelection.EXCLUDED
                        else -> TriStateSelection.NEUTRAL
                    }
                    TriStateFilterPill(
                        text = genre,
                        state = state,
                        onClick = { onToggle(genre) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CatalogLoadErrorRow(
    onRetry: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.metadata_filter_catalog_error),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRetry) {
            Text(stringResource(R.string.retry))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdvancedTagsSection(
    catalog: MetadataFilterCatalog,
    isLoading: Boolean,
    isError: Boolean,
    onRetry: () -> Unit,
    supportsExclude: Boolean,
    supportsMinRank: Boolean,
    showAdultTags: Boolean,
    minimumTagRank: Int,
    includedTags: Set<String>,
    excludedTags: Set<String>,
    onMinimumTagRankChange: (Int) -> Unit,
    onToggleTag: (String) -> Unit,
) {
    var expanded by remember {
        mutableStateOf(includedTags.isNotEmpty() || excludedTags.isNotEmpty())
    }
    var tagQuery by remember { mutableStateOf("") }
    val selectedTagCount = includedTags.size + excludedTags.size
    val generalCategoryLabel = stringResource(R.string.metadata_filter_tags_general)
    val expandedLabel = stringResource(R.string.metadata_filter_expanded)
    val collapsedLabel = stringResource(R.string.metadata_filter_collapsed)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .semantics { stateDescription = if (expanded) expandedLabel else collapsedLabel }
                .clickable(role = Role.Button) { expanded = !expanded }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = stringResource(R.string.metadata_filter_tags),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (selectedTagCount > 0) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Text(
                        text = selectedTagCount.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
        }

        if (!expanded) return

        if (supportsMinRank) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.metadata_filter_min_tag_rank, minimumTagRank),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Slider(
                    value = minimumTagRank.toFloat(),
                    onValueChange = { onMinimumTagRankChange(it.roundToInt().coerceIn(0, 100)) },
                    valueRange = 0f..100f,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // Inline tag filter box
        val colorScheme = MaterialTheme.colorScheme
        BasicTextField(
            value = tagQuery,
            onValueChange = { tagQuery = it },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colorScheme.onSurface),
            cursorBrush = SolidColor(colorScheme.primary),
            modifier = Modifier
                .fillMaxWidth()
                .tvTextInputFocusEscape(horizontalWhenIdle = true),
            decorationBox = { innerTextField ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colorScheme.surfaceContainerHigh, RoundedCornerShape(14.dp))
                        .heightIn(min = 40.dp)
                        .padding(start = 12.dp, end = if (tagQuery.isNotEmpty()) 2.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                        tint = colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (tagQuery.isEmpty()) {
                            Text(
                                text = stringResource(R.string.metadata_filter_tags_search_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        }
                        innerTextField()
                    }
                    if (tagQuery.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { tagQuery = "" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.clear),
                                tint = colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            },
        )

        if (catalog.tags.isEmpty() && isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
            }
            return
        }
        if (catalog.tags.isEmpty() && isError) {
            CatalogLoadErrorRow(onRetry = onRetry)
            return
        }

        // Pinned active tags first
        val pinnedTags = remember(includedTags, excludedTags) {
            (includedTags + excludedTags).sorted()
        }
        if (pinnedTags.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                pinnedTags.forEach { tagName ->
                    val state = if (tagName in includedTags) TriStateSelection.INCLUDED else TriStateSelection.EXCLUDED
                    TriStateFilterPill(
                        text = tagName,
                        state = state,
                        onClick = { onToggleTag(tagName) },
                    )
                }
            }
        }

        val normalizedQuery = tagQuery.trim()
        val visibleTags = remember(catalog.tags, showAdultTags, normalizedQuery) {
            catalog.tags.filter { tag ->
                (showAdultTags || !tag.isAdult) &&
                    (normalizedQuery.isEmpty() ||
                        tag.name.contains(normalizedQuery, ignoreCase = true) ||
                        tag.category.contains(normalizedQuery, ignoreCase = true))
            }
        }
        val grouped = remember(visibleTags, generalCategoryLabel) {
            visibleTags.groupBy { it.category.ifBlank { generalCategoryLabel } }
                .entries
                .sortedBy { it.key }
        }
        var expandedCategories by remember { mutableStateOf(emptySet<String>()) }
        if (supportsExclude) {
            Text(
                text = stringResource(R.string.metadata_filter_tri_state_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        grouped.forEach { (category, itemsInCategory) ->
            val selectedInCategory = remember(itemsInCategory, includedTags, excludedTags) {
                itemsInCategory.count { it.name in includedTags || it.name in excludedTags }
            }
            val isCategoryExpanded = normalizedQuery.isNotEmpty() || category in expandedCategories
            val categoryHeaderShape = RoundedCornerShape(10.dp)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(categoryHeaderShape)
                        .semantics { stateDescription = if (isCategoryExpanded) expandedLabel else collapsedLabel }
                        .clickable(role = Role.Button) {
                            expandedCategories = if (category in expandedCategories) {
                                expandedCategories - category
                            } else {
                                expandedCategories + category
                            }
                        }
                        .padding(vertical = 4.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "$category (${itemsInCategory.size})",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (selectedInCategory > 0) {
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                                .background(MaterialTheme.colorScheme.primary, CircleShape)
                                .padding(horizontal = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = selectedInCategory.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    Icon(
                        imageVector = if (isCategoryExpanded) {
                            Icons.Filled.KeyboardArrowUp
                        } else {
                            Icons.Filled.KeyboardArrowDown
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
                if (isCategoryExpanded) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        itemsInCategory.forEach { tag ->
                            val state = when {
                                tag.name in includedTags -> TriStateSelection.INCLUDED
                                tag.name in excludedTags -> TriStateSelection.EXCLUDED
                                else -> TriStateSelection.NEUTRAL
                            }
                            TriStateFilterPill(
                                text = tag.name,
                                state = state,
                                onClick = { onToggleTag(tag.name) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetadataFilterPill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    val colorScheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 40.dp) {
        Surface(
            onClick = onClick,
            modifier = modifier
                .tvFocusable(shape = shape, addFocusTarget = false)
                .semantics {
                    this.selected = selected
                    if (contentDescription != null) {
                        this.contentDescription = contentDescription
                    }
                },
            shape = shape,
            color = if (selected) colorScheme.primaryContainer else colorScheme.surfaceContainerHigh,
            contentColor = if (selected) colorScheme.onPrimaryContainer else colorScheme.onSurfaceVariant,
            border = if (selected) {
                BorderStroke(0.75.dp, colorScheme.primary.copy(alpha = 0.45f))
            } else {
                null
            },
        ) {
            Box(
                modifier = Modifier
                    .height(32.dp)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TriStateFilterPill(
    text: String,
    state: TriStateSelection,
    onClick: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    val bg = when (state) {
        TriStateSelection.INCLUDED -> colorScheme.primaryContainer
        TriStateSelection.EXCLUDED -> colorScheme.errorContainer
        TriStateSelection.NEUTRAL -> colorScheme.surfaceContainerHigh
    }
    val fg = when (state) {
        TriStateSelection.INCLUDED -> colorScheme.onPrimaryContainer
        TriStateSelection.EXCLUDED -> colorScheme.onErrorContainer
        TriStateSelection.NEUTRAL -> colorScheme.onSurfaceVariant
    }
    val border = when (state) {
        TriStateSelection.INCLUDED -> BorderStroke(0.75.dp, colorScheme.primary.copy(alpha = 0.45f))
        TriStateSelection.EXCLUDED -> BorderStroke(0.75.dp, colorScheme.error.copy(alpha = 0.45f))
        TriStateSelection.NEUTRAL -> null
    }
    val stateDesc = stringResource(
        when (state) {
            TriStateSelection.INCLUDED -> R.string.metadata_filter_state_included
            TriStateSelection.EXCLUDED -> R.string.metadata_filter_state_excluded
            TriStateSelection.NEUTRAL -> R.string.metadata_filter_state_off
        },
    )
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 40.dp) {
        Surface(
            onClick = onClick,
            modifier = Modifier
                .tvFocusable(shape = shape, addFocusTarget = false)
                .semantics {
                    this.selected = state != TriStateSelection.NEUTRAL
                    this.stateDescription = stateDesc
                },
            shape = shape,
            color = bg,
            contentColor = fg,
            border = border,
        ) {
            Row(
                modifier = Modifier
                    .height(32.dp)
                    .padding(
                        start = if (state != TriStateSelection.NEUTRAL) 8.dp else 12.dp,
                        end = 12.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (state == TriStateSelection.INCLUDED) {
                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                } else if (state == TriStateSelection.EXCLUDED) {
                    Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(14.dp))
                }
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (state != TriStateSelection.NEUTRAL) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun cycleTriState(
    item: String,
    included: Set<String>,
    excluded: Set<String>,
    allowExclude: Boolean,
): Pair<Set<String>, Set<String>> = when {
    item in included -> if (allowExclude) {
        (included - item) to (excluded + item)
    } else {
        (included - item) to excluded
    }
    item in excluded -> included to (excluded - item)
    else -> (included + item) to excluded
}

@Composable
internal fun metadataFilterSummaryLabels(filter: MetadataSearchFilter): List<String> = buildList {
    if (filter.sort != MetadataSortOption.DEFAULT) {
        add(metadataSortLabel(filter.sort))
    }
    filter.formats.forEach { add(metadataFormatLabel(it)) }
    filter.statuses.forEach { add(metadataStatusLabel(it)) }
    filter.countryOfOrigin?.let { add(metadataCountryLabel(it)) }
    filter.season?.let { add(metadataSeasonLabel(it)) }
    when {
        filter.year != null -> add(filter.year.toString())
        filter.yearMin != null && filter.yearMax != null && filter.yearMin == filter.yearMax ->
            add(filter.yearMin.toString())
        filter.yearMin != null || filter.yearMax != null -> {
            val lo = filter.yearMin?.toString() ?: "…"
            val hi = filter.yearMax?.toString() ?: "…"
            add("$lo–$hi")
        }
    }
    filter.includedGenres.forEach { add(it) }
    filter.excludedGenres.forEach { add("-$it") }
    filter.includedTags.forEach { add("#$it") }
    filter.excludedTags.forEach { add("-#$it") }
    filter.sourceMaterials.forEach { add(metadataSourceMaterialLabel(it)) }
    if (filter.chaptersMin != null || filter.chaptersMax != null) {
        add("${stringResource(R.string.metadata_filter_chapters)}: ${filter.chaptersMin ?: 0}–${filter.chaptersMax ?: "∞"}")
    }
    if (filter.volumesMin != null || filter.volumesMax != null) {
        add("${stringResource(R.string.metadata_filter_volumes)}: ${filter.volumesMin ?: 0}–${filter.volumesMax ?: "∞"}")
    }
    if (filter.episodesMin != null || filter.episodesMax != null) {
        add("${stringResource(R.string.metadata_filter_episodes)}: ${filter.episodesMin ?: 0}–${filter.episodesMax ?: "∞"}")
    }
    if (filter.adultVisibility == MetadataAdultVisibility.HIDE) {
        add(stringResource(R.string.metadata_adult_hide))
    } else if (filter.adultVisibility == MetadataAdultVisibility.ADULT_ONLY) {
        add(stringResource(R.string.metadata_adult_only))
    }
    if (filter.myListFilter == MetadataMyListFilter.HIDE_MY_LIST) {
        add(stringResource(R.string.metadata_my_list_hide))
    } else if (filter.myListFilter == MetadataMyListFilter.ONLY_MY_LIST) {
        add(stringResource(R.string.metadata_my_list_only))
    }
}

@Composable
private fun metadataSortLabel(sort: MetadataSortOption): String = stringResource(
    when (sort) {
        MetadataSortOption.DEFAULT -> R.string.metadata_sort_default
        MetadataSortOption.TRENDING -> R.string.metadata_sort_trending
        MetadataSortOption.POPULARITY -> R.string.metadata_sort_popularity
        MetadataSortOption.SCORE -> R.string.metadata_sort_score
        MetadataSortOption.FAVOURITES -> R.string.metadata_sort_favourites
        MetadataSortOption.NEWEST -> R.string.metadata_sort_newest
        MetadataSortOption.UPDATED -> R.string.metadata_sort_updated
        MetadataSortOption.TITLE -> R.string.metadata_sort_title
    },
)

@Composable
private fun metadataFormatLabel(format: MetadataMediaFormat): String = stringResource(
    when (format) {
        MetadataMediaFormat.MANGA -> R.string.metadata_format_manga
        MetadataMediaFormat.ONE_SHOT -> R.string.metadata_format_one_shot
        MetadataMediaFormat.NOVEL -> R.string.metadata_format_novel
        MetadataMediaFormat.TV -> R.string.metadata_format_tv
        MetadataMediaFormat.TV_SHORT -> R.string.metadata_format_tv_short
        MetadataMediaFormat.MOVIE -> R.string.metadata_format_movie
        MetadataMediaFormat.SPECIAL -> R.string.metadata_format_special
        MetadataMediaFormat.OVA -> R.string.metadata_format_ova
        MetadataMediaFormat.ONA -> R.string.metadata_format_ona
        MetadataMediaFormat.MUSIC -> R.string.metadata_format_music
    },
)

@Composable
private fun metadataStatusLabel(status: MetadataPublishingStatus): String = stringResource(
    when (status) {
        MetadataPublishingStatus.RELEASING -> R.string.metadata_status_releasing
        MetadataPublishingStatus.FINISHED -> R.string.metadata_status_finished
        MetadataPublishingStatus.NOT_YET_RELEASED -> R.string.metadata_status_not_yet_released
        MetadataPublishingStatus.HIATUS -> R.string.metadata_status_hiatus
        MetadataPublishingStatus.CANCELLED -> R.string.metadata_status_cancelled
    },
)

@Composable
private fun metadataCountryLabel(country: MetadataCountry): String = stringResource(
    when (country) {
        MetadataCountry.JP -> R.string.metadata_country_jp
        MetadataCountry.KR -> R.string.metadata_country_kr
        MetadataCountry.CN -> R.string.metadata_country_cn
        MetadataCountry.TW -> R.string.metadata_country_tw
    },
)

@Composable
private fun metadataSeasonLabel(season: MetadataSeason): String = stringResource(
    when (season) {
        MetadataSeason.WINTER -> R.string.metadata_season_winter
        MetadataSeason.SPRING -> R.string.metadata_season_spring
        MetadataSeason.SUMMER -> R.string.metadata_season_summer
        MetadataSeason.FALL -> R.string.metadata_season_fall
    },
)

@Composable
private fun metadataSourceMaterialLabel(source: MetadataSourceMaterial): String = stringResource(
    when (source) {
        MetadataSourceMaterial.ORIGINAL -> R.string.metadata_source_original
        MetadataSourceMaterial.MANGA -> R.string.metadata_source_manga
        MetadataSourceMaterial.LIGHT_NOVEL -> R.string.metadata_source_light_novel
        MetadataSourceMaterial.WEB_NOVEL -> R.string.metadata_source_web_novel
        MetadataSourceMaterial.NOVEL -> R.string.metadata_source_novel
        MetadataSourceMaterial.VISUAL_NOVEL -> R.string.metadata_source_visual_novel
        MetadataSourceMaterial.VIDEO_GAME -> R.string.metadata_source_video_game
        MetadataSourceMaterial.DOUJINSHI -> R.string.metadata_source_doujinshi
        MetadataSourceMaterial.ANIME -> R.string.metadata_source_anime
        MetadataSourceMaterial.COMIC -> R.string.metadata_source_comic
        MetadataSourceMaterial.OTHER -> R.string.metadata_source_other
    },
)
