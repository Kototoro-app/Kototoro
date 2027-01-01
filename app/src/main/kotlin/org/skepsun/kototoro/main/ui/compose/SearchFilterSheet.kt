package org.skepsun.kototoro.main.ui.compose

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.AnchoredDraggableDefaults
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.jsonsource.SourceType
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.adaptive.tvTextInputFocusEscape
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.ui.compose.KototoroSheetSurface
import org.skepsun.kototoro.core.ui.compose.SheetDragHandle
import org.skepsun.kototoro.core.ui.compose.StableSheetMaxScrimAlpha
import org.skepsun.kototoro.core.ui.compose.rememberSafePainter
import org.skepsun.kototoro.core.ui.glass.GlassPrefs
import org.skepsun.kototoro.core.ui.glass.LocalGlassPrefs
import org.skepsun.kototoro.core.ui.text.LocalUiStrings
import org.skepsun.kototoro.core.ui.text.rememberAndroidUiStrings
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyleTokens
import org.skepsun.kototoro.core.ui.theme.LocalMaterialExpressiveComponentsEnabled
import org.skepsun.kototoro.core.ui.theme.tokens
import org.skepsun.kototoro.explore.data.SourcePreset
import org.skepsun.kototoro.search.domain.searchContentKinds
import org.skepsun.kototoro.search.domain.searchSourceTypes
import org.skepsun.kototoro.search.domain.SEARCH_CONTENT_KIND_OPTIONS
import org.skepsun.kototoro.search.domain.SOURCE_TYPE_OPTIONS
import org.skepsun.kototoro.search.domain.SearchContentKind
import org.skepsun.kototoro.search.domain.SearchFilters
import org.skepsun.kototoro.search.domain.searchContentKindsFromNames
import org.skepsun.kototoro.search.domain.sourceTypesFromNames
import org.skepsun.kototoro.search.ui.compose.SearchAdvancedField
import org.skepsun.kototoro.search.ui.compose.SearchAdvancedValues
import kotlin.math.abs
import kotlin.math.roundToInt

internal val SearchFiltersSaver = listSaver<SearchFilters, Any>(
    save = {
        listOf(
            it.sourceTypes.joinToString(",") { type -> type.name },
            it.contentKinds.joinToString(",") { kind -> kind.name },
            it.pinnedOnly,
            it.hideEmpty,
            it.languagePresetId,
            it.allTvBoxRepositories,
        )
    },
    restore = {
        SearchFilters(
            sourceTypes = sourceTypesFromNames((it[0] as String).split(',')) ?: searchSourceTypes,
            contentKinds = searchContentKindsFromNames((it[1] as String).split(',')) ?: searchContentKinds,
            pinnedOnly = it[2] as Boolean,
            hideEmpty = it[3] as Boolean,
            languagePresetId = it[4] as Long,
            allTvBoxRepositories = it.getOrNull(5) == true,
        ).normalized()
    },
)

private val FilterChipHeight = 34.dp

/** Outer vertical margin around the floating filter card; included in the slide-out distance. */
internal val SearchFilterSheetVerticalPadding = 4.dp

internal enum class ContentHuggingSheetAnchor {
    Expanded,
    Hidden,
}

internal fun resolveContentHuggingSheetTarget(
    offsetPx: Float,
    sheetHeightPx: Float,
    velocityYPxPerSec: Float,
    positionalThresholdPx: Float,
    velocityThresholdPxPerSec: Float,
): ContentHuggingSheetAnchor {
    if (sheetHeightPx <= 0f) return ContentHuggingSheetAnchor.Expanded
    return when {
        velocityYPxPerSec >= velocityThresholdPxPerSec -> ContentHuggingSheetAnchor.Hidden
        velocityYPxPerSec <= -velocityThresholdPxPerSec -> ContentHuggingSheetAnchor.Expanded
        offsetPx >= positionalThresholdPx -> ContentHuggingSheetAnchor.Hidden
        else -> ContentHuggingSheetAnchor.Expanded
    }
}

internal fun contentHuggingSheetScrimAlpha(
    offsetPx: Float,
    sheetHeightPx: Float,
    maxScrimAlpha: Float = StableSheetMaxScrimAlpha,
): Float {
    if (sheetHeightPx <= 0f) return 0f
    val progress = (1f - offsetPx / sheetHeightPx).coerceIn(0f, 1f)
    return maxScrimAlpha * progress
}

private val ContentHuggingSheetAnimationSpec = spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMedium,
)

@OptIn(ExperimentalFoundationApi::class)
@Stable
private class ContentHuggingSheetState(
    private val density: Density,
) {
    val anchoredState = AnchoredDraggableState(initialValue = ContentHuggingSheetAnchor.Hidden)

    var sheetHeightPx by mutableFloatStateOf(0f)
        private set

    private var hasOpened by mutableStateOf(false)
    private var nestedDragInProgress = false
    private var scrollOnlyPointer = false

    fun noteScrollInput() {
        scrollOnlyPointer = true
    }

    fun notePressedInput() {
        scrollOnlyPointer = false
    }

    fun isScrollOnlyPointer(): Boolean = scrollOnlyPointer

    val hasAnchors: Boolean
        get() = anchoredState.anchors.positionOf(ContentHuggingSheetAnchor.Hidden).isFinite()

    val offset: Float
        get() = anchoredState.offset.takeIf(Float::isFinite) ?: sheetHeightPx

    val isHidden: Boolean
        get() {
            val hiddenOffset = anchoredState.anchors.positionOf(ContentHuggingSheetAnchor.Hidden)
            return hasOpened &&
                hiddenOffset.isFinite() &&
                anchoredState.settledValue == ContentHuggingSheetAnchor.Hidden &&
                anchoredState.targetValue == ContentHuggingSheetAnchor.Hidden &&
                !anchoredState.isAnimationRunning &&
                abs(offset - hiddenOffset) < HIDDEN_OFFSET_TOLERANCE_PX
        }

    fun updateSheetHeight(heightPx: Float) {
        if (heightPx <= 0f || sheetHeightPx == heightPx) return
        sheetHeightPx = heightPx
        val target = anchoredState.targetValue
        anchoredState.updateAnchors(
            DraggableAnchors {
                ContentHuggingSheetAnchor.Expanded at 0f
                ContentHuggingSheetAnchor.Hidden at heightPx
            },
            target,
        )
    }

    fun dispatchNestedDelta(deltaY: Float): Float {
        val consumed = anchoredState.dispatchRawDelta(deltaY)
        if (consumed != 0f) nestedDragInProgress = true
        return consumed
    }

    fun hasNestedDrag(): Boolean = nestedDragInProgress

    fun positionalThreshold(distance: Float): Float = minOf(
        distance * POSITIONAL_THRESHOLD_FRACTION,
        with(density) { MAX_POSITIONAL_THRESHOLD.toPx() },
    )

    suspend fun open() {
        if (hasOpened) return
        hasOpened = true
        anchoredState.animateTo(
            ContentHuggingSheetAnchor.Expanded,
            animationSpec = ContentHuggingSheetAnimationSpec,
        )
    }

    suspend fun settle(velocityY: Float): ContentHuggingSheetAnchor {
        nestedDragInProgress = false
        val target = resolveContentHuggingSheetTarget(
            offsetPx = offset,
            sheetHeightPx = sheetHeightPx,
            velocityYPxPerSec = velocityY,
            positionalThresholdPx = positionalThreshold(sheetHeightPx),
            velocityThresholdPxPerSec = with(density) { VELOCITY_THRESHOLD.toPx() },
        )
        anchoredState.animateTo(target, animationSpec = ContentHuggingSheetAnimationSpec)
        return target
    }

    suspend fun dismiss(): Boolean {
        hasOpened = true
        if (!hasAnchors) return false
        anchoredState.animateTo(
            ContentHuggingSheetAnchor.Hidden,
            animationSpec = ContentHuggingSheetAnimationSpec,
        )
        return true
    }

    private companion object {
        const val POSITIONAL_THRESHOLD_FRACTION = 0.28f
        val MAX_POSITIONAL_THRESHOLD = 96.dp
        val VELOCITY_THRESHOLD = 96.dp
        const val HIDDEN_OFFSET_TOLERANCE_PX = 0.5f
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun rememberContentHuggingSheetNestedScrollConnection(
    state: ContentHuggingSheetState,
): NestedScrollConnection = remember(state) {
    object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput || state.isScrollOnlyPointer()) return Offset.Zero
            // When expanded (offset == 0), never intercept scroll so the inner list scrolls immediately.
            // Only intercept once the sheet itself is already being dragged downward.
            if (!state.hasNestedDrag() && state.offset <= 0f) return Offset.Zero
            if (available.y == 0f) return Offset.Zero
            val consumed = state.dispatchNestedDelta(available.y)
            return Offset(0f, if (state.hasNestedDrag() && consumed == 0f) available.y else consumed)
        }

        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource,
        ): Offset {
            if (source != NestedScrollSource.UserInput || state.isScrollOnlyPointer() || available.y <= 0f) {
                return Offset.Zero
            }
            return Offset(0f, state.dispatchNestedDelta(available.y))
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (!state.hasNestedDrag()) return Velocity.Zero
            state.settle(available.y)
            return Velocity(0f, available.y)
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            if (!state.hasNestedDrag()) return Velocity.Zero
            val velocity = available.y.takeIf { it != 0f } ?: consumed.y
            state.settle(velocity)
            return Velocity(0f, velocity)
        }
    }
}

/**
 * Two-state (Expanded / Hidden) content-hugging bottom sheet host.
 *
 * Unlike [org.skepsun.kototoro.core.ui.compose.StableAnchoredBottomSheet], which manages a full-height
 * multi-anchor sheet with bottom padding, this host translates the card itself 1:1 from `0` to its
 * measured height so a bottom-aligned content-hugging card never squishes or steals inner list scroll.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ContentHuggingBottomSheetHost(
    onDismissRequest: () -> Unit,
    scrimColor: Color = Color.Black.copy(alpha = StableSheetMaxScrimAlpha),
    content: @Composable (
        sheetModifier: Modifier,
        dragModifier: Modifier,
        dismissWithAnimation: () -> Unit,
    ) -> Unit,
) {
    val density = LocalDensity.current
    val isTv = LocalUiPresentationConfig.current.isTv
    val receivesNestedScroll = !isTv
    val state = remember(density) { ContentHuggingSheetState(density) }
    val coroutineScope = rememberCoroutineScope()
    val currentOnDismissRequest = rememberUpdatedState(onDismissRequest)
    val nestedScrollConnection = rememberContentHuggingSheetNestedScrollConnection(state)
    val flingBehavior = AnchoredDraggableDefaults.flingBehavior(
        state = state.anchoredState,
        positionalThreshold = state::positionalThreshold,
        animationSpec = ContentHuggingSheetAnimationSpec,
    )
    val sheetDragModifier = Modifier.anchoredDraggable(
        state = state.anchoredState,
        orientation = Orientation.Vertical,
        flingBehavior = flingBehavior,
    )
    val dismissWithAnimation = remember(state, coroutineScope, currentOnDismissRequest) {
        {
            coroutineScope.launch {
                if (!state.dismiss()) currentOnDismissRequest.value()
            }
            Unit
        }
    }
    val bottomMarginPx = with(density) { SearchFilterSheetVerticalPadding.toPx() }

    LaunchedEffect(state) {
        snapshotFlow { state.hasAnchors }.first { it }
        state.open()
    }
    LaunchedEffect(state) {
        snapshotFlow { state.isHidden }
            .filter { it }
            .first()
        currentOnDismissRequest.value()
    }

    Dialog(
        // Back is handled (with the hide animation) by BackHandler below.
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        BackHandler(onBack = dismissWithAnimation)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(state) {
                    awaitPointerEventScope {
                        while (true) {
                            when (awaitPointerEvent(PointerEventPass.Initial).type) {
                                PointerEventType.Scroll -> state.noteScrollInput()
                                PointerEventType.Press -> state.notePressedInput()
                                else -> Unit
                            }
                        }
                    }
                },
        ) {
            val hostHeightPx = constraints.maxHeight.toFloat()
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawRect(
                            scrimColor.copy(
                                alpha = contentHuggingSheetScrimAlpha(
                                    offsetPx = state.offset,
                                    sheetHeightPx = state.sheetHeightPx,
                                    maxScrimAlpha = scrimColor.alpha,
                                ),
                            ),
                        )
                    }
                    .focusProperties { if (isTv) canFocus = false }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = dismissWithAnimation,
                    ),
            )
            val sheetModifier = Modifier
                .offset {
                    val currentOffset = state.anchoredState.offset
                        .takeIf(Float::isFinite)
                        ?.coerceAtLeast(0f)
                        ?: hostHeightPx
                    IntOffset(0, currentOffset.roundToInt())
                }
                .onSizeChanged { size ->
                    state.updateSheetHeight(size.height.toFloat() + bottomMarginPx)
                }
                .then(
                    if (receivesNestedScroll) {
                        Modifier.nestedScroll(nestedScrollConnection)
                    } else {
                        Modifier
                    },
                )
            content(sheetModifier, sheetDragModifier, dismissWithAnimation)
        }
    }
}

/**
 * The search filter panel.
 *
 * The header and footer surround a content-sized body that scrolls if the sheet reaches the system bars.
 *
 * [resolvedLanguagePresetId] is what the language row highlights while the draft still follows the global browsing
 * preset ([SearchFilters.PRESET_FOLLOW_GLOBAL]); tapping any preset pins it for search only.
 *
 * [temporaryScope] marks the panel as the detail page's reading-source scope, which is deliberately not persisted.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
fun SearchFilterSheet(
    sourceTypes: Set<SourceType>,
    contentKinds: Set<SearchContentKind>,
    pinnedOnly: Boolean,
    hideEmpty: Boolean,
    allTvBoxRepositories: Boolean = false,
    languagePresets: List<SourcePreset> = emptyList(),
    activeLanguagePresetId: Long? = null,
    resolvedLanguagePresetId: Long? = null,
    blacklistedTagCount: Int = 0,
    onApply: (SearchFilters) -> Unit,
    onManageLanguagePresets: (() -> Unit)? = null,
    // Null when the host has nowhere to send the viewer: the row then shows the status only, instead
    // of a Manage button that looks active and does nothing (and that a remote focus ring would land on).
    onOpenGlobalTagBlacklist: (() -> Unit)? = null,
    temporaryScope: Boolean = false,
    advancedValues: SearchAdvancedValues? = null,
    onApplyWithAdvanced: ((SearchFilters, SearchAdvancedValues) -> Unit)? = null,
    onDismissRequest: () -> Unit,
) {
    val defaultFilters = SearchFilters()
    var draft by rememberSaveable(stateSaver = SearchFiltersSaver) {
        mutableStateOf(
            SearchFilters(
                sourceTypes = sourceTypes,
                contentKinds = contentKinds,
                pinnedOnly = pinnedOnly,
                hideEmpty = hideEmpty,
                allTvBoxRepositories = allTvBoxRepositories,
                languagePresetId = activeLanguagePresetId ?: SearchFilters.PRESET_FOLLOW_GLOBAL,
            ).normalized(),
        )
    }
    val supportsAdvanced = advancedValues != null && onApplyWithAdvanced != null
    var advancedDraft by rememberSaveable(stateSaver = SearchAdvancedValues.Saver) {
        mutableStateOf(advancedValues ?: SearchAdvancedValues())
    }

    ContentHuggingBottomSheetHost(
        onDismissRequest = onDismissRequest,
    ) { sheetModifier, sheetDragModifier, dismissWithAnimation ->
        SearchFilterSheetScaffold(
            draft = draft,
            onDraftChange = { draft = it },
            showLanguageSection = activeLanguagePresetId != null ||
                languagePresets.isNotEmpty() ||
                onManageLanguagePresets != null,
            resolvedLanguagePresetId = resolvedLanguagePresetId,
            temporaryScope = temporaryScope,
            languagePresets = languagePresets,
            blacklistedTagCount = blacklistedTagCount,
            onManageLanguagePresets = onManageLanguagePresets,
            onOpenGlobalTagBlacklist = onOpenGlobalTagBlacklist,
            advancedDraft = advancedDraft.takeIf { supportsAdvanced },
            onAdvancedDraftChange = { advancedDraft = it },
            dragModifier = sheetDragModifier,
            sheetModifier = sheetModifier,
            onReset = {
                draft = defaultFilters
                if (supportsAdvanced) {
                    advancedDraft = SearchAdvancedValues()
                }
            },
            onCancel = dismissWithAnimation,
            onApply = {
                val normalized = draft.normalized()
                if (supportsAdvanced) {
                    onApplyWithAdvanced(normalized, advancedDraft)
                } else {
                    onApply(normalized)
                }
                dismissWithAnimation()
            },
        )
    }
}

/**
 * The card itself: scrim-free, dialog-free and state-hoisted, so Compose Preview and the headless
 * screenshot renderer can draw the exact panel the app shows without a Window.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
private fun SearchFilterSheetScaffold(
    draft: SearchFilters,
    onDraftChange: (SearchFilters) -> Unit,
    showLanguageSection: Boolean,
    resolvedLanguagePresetId: Long?,
    temporaryScope: Boolean,
    languagePresets: List<SourcePreset>,
    blacklistedTagCount: Int,
    onManageLanguagePresets: (() -> Unit)?,
    onOpenGlobalTagBlacklist: (() -> Unit)?,
    dragModifier: Modifier,
    sheetModifier: Modifier = Modifier,
    advancedDraft: SearchAdvancedValues? = null,
    onAdvancedDraftChange: (SearchAdvancedValues) -> Unit = {},
    onReset: () -> Unit,
    onCancel: () -> Unit,
    onApply: () -> Unit,
) {
    val highlightedPresetId = if (draft.languagePresetId == SearchFilters.PRESET_FOLLOW_GLOBAL) {
        resolvedLanguagePresetId ?: SearchFilters.PRESET_ALL
    } else {
        draft.languagePresetId
    }
    val activeCount = draft.countActiveFilters() + (advancedDraft?.activeFields?.size ?: 0)
    val isDefault = draft == SearchFilters() && (advancedDraft == null || advancedDraft.isBlank)
    val isTv = LocalUiPresentationConfig.current.isTv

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
                        .then(dragModifier)
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    SheetDragHandle()
                }
                FilterSheetHeader(
                    activeCount = activeCount,
                    showTemporaryScope = temporaryScope,
                    modifier = dragModifier,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        // fill = false lets the group column stop at its content, so a short panel does not
                        // stretch and a long one still scrolls inside the bounded height above.
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (SEARCH_CONTENT_KIND_OPTIONS.size > 1) ContentKindSection(
                        selected = draft.contentKinds,
                        onToggle = { kind ->
                            onDraftChange(
                                draft.copy(
                                    contentKinds = draft.contentKinds.toggleOrAll(kind, searchContentKinds),
                                ),
                            )
                        },
                    )
                    if (showLanguageSection) {
                        LanguagePresetSection(
                            presets = languagePresets,
                            highlightedPresetId = highlightedPresetId,
                            onPresetSelected = { presetId ->
                                onDraftChange(draft.copy(languagePresetId = presetId))
                            },
                            onManagePresets = onManageLanguagePresets,
                        )
                    }
                    SourceTypeSection(
                        selected = draft.sourceTypes,
                        onToggle = { type ->
                            onDraftChange(
                                draft.copy(sourceTypes = draft.sourceTypes.toggleOrAll(type, searchSourceTypes)),
                            )
                        },
                        onSelectAll = { onDraftChange(draft.copy(sourceTypes = searchSourceTypes)) },
                    )
                    OptionsSection(
                        showTvBoxScope = !temporaryScope && draft.supportsTvBoxScope,
                        draft = draft,
                        blacklistedTagCount = blacklistedTagCount,
                        onDraftChange = onDraftChange,
                        onOpenGlobalTagBlacklist = onOpenGlobalTagBlacklist,
                    )
                    if (advancedDraft != null) {
                        MergedAdvancedFieldsSection(
                            values = advancedDraft,
                            onValuesChange = onAdvancedDraftChange,
                            onDone = onApply,
                        )
                    }
                }
                FilterSheetFooter(
                    resetEnabled = !isDefault,
                    onReset = onReset,
                    onCancel = onCancel,
                    onApply = onApply,
                    modifier = dragModifier,
                )
            }
        }
    }
}

@Composable
private fun MergedAdvancedFieldsSection(
    values: SearchAdvancedValues,
    onValuesChange: (SearchAdvancedValues) -> Unit,
    onDone: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionTitle(title = stringResource(R.string.search_chip_advanced))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SearchAdvancedField.entries.forEachIndexed { index, field ->
                val shape = RoundedCornerShape(
                    topStart = if (index == 0) 16.dp else 6.dp,
                    topEnd = if (index == 0) 16.dp else 6.dp,
                    bottomStart = if (index == SearchAdvancedField.entries.lastIndex) 16.dp else 6.dp,
                    bottomEnd = if (index == SearchAdvancedField.entries.lastIndex) 16.dp else 6.dp,
                )
                val labelRes = when (field) {
                    SearchAdvancedField.TITLE -> R.string.title
                    SearchAdvancedField.AUTHOR -> R.string.author
                    SearchAdvancedField.TAGS -> R.string.tags
                }
                val hintRes = when (field) {
                    SearchAdvancedField.TITLE -> R.string.search_advanced_title_hint
                    SearchAdvancedField.AUTHOR -> R.string.search_advanced_author_hint
                    SearchAdvancedField.TAGS -> R.string.search_advanced_tags_hint
                }
                val textValue = values[field]
                androidx.compose.foundation.text.BasicTextField(
                    value = textValue,
                    onValueChange = { onValuesChange(values.with(field, it)) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colorScheme.onSurface),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(colorScheme.primary),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        imeAction = if (index == SearchAdvancedField.entries.lastIndex) {
                            androidx.compose.ui.text.input.ImeAction.Done
                        } else {
                            androidx.compose.ui.text.input.ImeAction.Next
                        },
                    ),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                        onDone = { onDone() },
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .tvTextInputFocusEscape(horizontalWhenIdle = true),
                    decorationBox = { innerTextField ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(colorScheme.surfaceContainerHigh, shape)
                                .heightIn(min = 44.dp)
                                .padding(start = 12.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = stringResource(labelRes),
                                style = MaterialTheme.typography.labelMedium,
                                color = colorScheme.onSurfaceVariant,
                                modifier = Modifier.widthIn(min = 56.dp),
                            )
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                if (textValue.isEmpty()) {
                                    Text(
                                        text = stringResource(hintRes),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                innerTextField()
                            }
                            if (textValue.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .clickable(
                                            role = Role.Button,
                                            onClickLabel = stringResource(R.string.clear),
                                            onClick = { onValuesChange(values.with(field, "")) },
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.clear),
                                        tint = colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                Spacer(Modifier.size(8.dp))
                            }
                        }
                    },
                )
            }
        }
        Text(
            text = stringResource(R.string.search_advanced_tags_syntax),
            style = MaterialTheme.typography.labelSmall,
            color = colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FilterSheetHeader(
    activeCount: Int,
    showTemporaryScope: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.filter),
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, lineHeight = 24.sp),
            fontWeight = FontWeight.Bold,
        )
        if (activeCount > 0) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Text(
                    text = activeCount.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        } else {
            Text(
                text = stringResource(R.string.search_filter_default),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (showTemporaryScope) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ) {
                Text(
                    text = stringResource(R.string.search_filter_temporary_scope),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ContentKindSection(
    selected: Set<SearchContentKind>,
    onToggle: (SearchContentKind) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionTitle(title = stringResource(R.string.type))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            SEARCH_CONTENT_KIND_OPTIONS.forEachIndexed { index, option ->
                val start = if (index == 0) 20.dp else 4.dp
                val end = if (index == SEARCH_CONTENT_KIND_OPTIONS.lastIndex) 20.dp else 4.dp
                FilterToggle(
                    text = stringResource(option.titleRes),
                    checked = option.kind in selected,
                    onClick = { onToggle(option.kind) },
                    shape = RoundedCornerShape(topStart = start, bottomStart = start, topEnd = end, bottomEnd = end),
                    leadingIcon = painterResource(option.kind.iconRes()),
                    minHeight = 40.dp,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LanguagePresetSection(
    presets: List<SourcePreset>,
    highlightedPresetId: Long,
    onPresetSelected: (Long) -> Unit,
    onManagePresets: (() -> Unit)?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionTitle(
            title = stringResource(R.string.show_language_preset_filter),
            action = onManagePresets?.let { manage -> { ManagePill(onClick = manage) } },
        )
        val entries = listOf(SearchFilters.PRESET_ALL to stringResource(R.string.all)) +
            presets.map { preset -> preset.id to preset.title }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            entries.forEach { (presetId, title) ->
                FilterToggle(
                    text = title,
                    checked = highlightedPresetId == presetId,
                    onClick = { onPresetSelected(presetId) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
private fun SourceTypeSection(
    selected: Set<SourceType>,
    onToggle: (SourceType) -> Unit,
    onSelectAll: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionTitle(
            title = stringResource(R.string.source_type),
            subtitle = stringResource(
                R.string.search_filter_selected_of_total,
                selected.size,
                SOURCE_TYPE_OPTIONS.size,
            ),
            action = if (selected.size < SOURCE_TYPE_OPTIONS.size) {
                {
                    ManagePill(
                        onClick = onSelectAll,
                        label = stringResource(R.string.select_all),
                    )
                }
            } else {
                null
            },
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SOURCE_TYPE_OPTIONS.forEach { option ->
                val checked = option.type in selected
                FilterToggle(
                    text = stringResource(option.titleRes),
                    checked = checked,
                    onClick = { onToggle(option.type) },
                    // The check occupies the same slot as the source icon in both states.
                    leadingIcon = if (checked) painterResource(R.drawable.ic_check) else rememberSafePainter(option.iconRes),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FilterToggle(
    text: String,
    checked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    leadingIcon: Painter? = null,
    minHeight: Dp = FilterChipHeight,
) {
    // Keep Material's layout reservation compact while Compose still expands the pointer target.
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides minHeight) {
        ToggleButton(
            checked = checked,
            onCheckedChange = { onClick() },
            shapes = ToggleButtonShapes(shape, shape, shape),
            colors = filterToggleColors(),
            contentPadding = PaddingValues(horizontal = 10.dp),
            modifier = modifier
                .widthIn(min = 48.dp)
                .heightIn(min = minHeight)
                .tvFocusable(shape = shape, addFocusTarget = false),
        ) {
            if (leadingIcon != null) {
                Icon(
                    painter = leadingIcon,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium,
                letterSpacing = 0.sp,
                modifier = Modifier.padding(start = if (leadingIcon != null) 4.dp else 0.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OptionsSection(
    showTvBoxScope: Boolean,
    draft: SearchFilters,
    blacklistedTagCount: Int,
    onDraftChange: (SearchFilters) -> Unit,
    onOpenGlobalTagBlacklist: (() -> Unit)?,
) {
    val rowCount = 2 + (if (onOpenGlobalTagBlacklist != null) 1 else 0) + (if (showTvBoxScope) 1 else 0)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        OptionSwitchRow(
            iconRes = R.drawable.ic_pin_small,
            title = stringResource(R.string.pinned_sources_only),
            subtitle = stringResource(R.string.search_filter_pinned_only_hint),
            checked = draft.pinnedOnly,
            onCheckedChange = { onDraftChange(draft.copy(pinnedOnly = it)) },
            shape = optionRowShape(0, rowCount),
        )
        OptionSwitchRow(
            iconRes = R.drawable.ic_filter_menu,
            title = stringResource(R.string.hide_empty_sources),
            subtitle = stringResource(R.string.search_filter_hide_empty_hint),
            checked = draft.hideEmpty,
            onCheckedChange = { onDraftChange(draft.copy(hideEmpty = it)) },
            shape = optionRowShape(1, rowCount),
        )
        if (showTvBoxScope) {
            OptionSwitchRow(
                iconRes = R.drawable.ic_filter_menu,
                title = stringResource(R.string.search_all_tvbox_repositories),
                subtitle = stringResource(R.string.search_all_tvbox_repositories_hint),
                checked = draft.allTvBoxRepositories,
                onCheckedChange = { onDraftChange(draft.copy(allTvBoxRepositories = it)) },
                shape = optionRowShape(2, rowCount),
            )
        }
        if (onOpenGlobalTagBlacklist != null) {
            FilterOptionRow(
                iconRes = R.drawable.ic_tag,
                title = stringResource(R.string.blacklisted_tags),
                subtitle = if (blacklistedTagCount > 0) {
                    stringResource(R.string.global_tag_blacklist_active, blacklistedTagCount)
                } else {
                    stringResource(R.string.global_tag_blacklist_inactive)
                },
                shape = optionRowShape(rowCount - 1, rowCount),
            ) {
                ManagePill(onClick = onOpenGlobalTagBlacklist)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OptionSwitchRow(
    iconRes: Int,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    shape: Shape,
) {
    FilterOptionRow(
        iconRes = iconRes,
        title = title,
        subtitle = subtitle,
        shape = shape,
        rowModifier = Modifier
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .tvFocusable(shape = shape, addFocusTarget = false),
    ) {
        Switch(
            checked = checked,
            onCheckedChange = null,
            thumbContent = {
                Icon(
                    imageVector = if (checked) Icons.Rounded.Check else Icons.Rounded.Close,
                    contentDescription = null,
                    modifier = Modifier.size(SwitchDefaults.IconSize),
                )
            },
        )
    }
}

@Composable
private fun FilterOptionRow(
    iconRes: Int,
    title: String,
    subtitle: String,
    shape: Shape,
    rowModifier: Modifier = Modifier,
    trailingContent: @Composable () -> Unit,
) {
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(rowModifier)
                .heightIn(min = 52.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            trailingContent()
        }
    }
}

@Composable
private fun FilterSheetFooter(
    resetEnabled: Boolean,
    onReset: () -> Unit,
    onCancel: () -> Unit,
    onApply: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 40.dp) {
                TextButton(
                    onClick = onReset,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    enabled = resetEnabled,
                    modifier = Modifier.tvFocusable(enabled = resetEnabled, shape = CircleShape, addFocusTarget = false),
                ) {
                    Text(stringResource(R.string.reset))
                }
                Spacer(modifier = Modifier.weight(1f))
                TextButton(
                    onClick = onCancel,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.tvFocusable(shape = CircleShape, addFocusTarget = false),
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
                Button(
                    onClick = onApply,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier.tvFocusable(shape = CircleShape, addFocusTarget = false),
                ) {
                    Text(stringResource(R.string.apply))
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        action?.invoke()
    }
}

@Composable
private fun ManagePill(
    onClick: () -> Unit,
    label: String = stringResource(R.string.manage),
) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides FilterChipHeight) {
        TextButton(
            onClick = onClick,
            modifier = Modifier
                .heightIn(min = FilterChipHeight)
                .tvFocusable(shape = CircleShape, addFocusTarget = false),
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
            Text(text = label, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun filterToggleColors() = ToggleButtonDefaults.colors(
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
    checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
)

private fun optionRowShape(index: Int, count: Int): Shape {
    val top = if (index == 0) 18.dp else 4.dp
    val bottom = if (index == count - 1) 18.dp else 4.dp
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

internal fun SearchFilters.countActiveFilters(): Int {
    var count = 0
    if (sourceTypes != searchSourceTypes) count++
    if (contentKinds != searchContentKinds) count++
    if (pinnedOnly) count++
    if (searchesAllTvBoxRepositories) count++
    if (hideEmpty) count++
    if (languagePresetId != SearchFilters.PRESET_FOLLOW_GLOBAL) count++
    return count
}

private fun SearchContentKind.iconRes(): Int = when (this) {
    SearchContentKind.MANGA -> R.drawable.ic_content_manga
    SearchContentKind.NOVEL -> R.drawable.ic_content_novel
    SearchContentKind.VIDEO -> R.drawable.ic_content_video
}

internal fun <T> Set<T>.toggleOrAll(item: T, allItems: Set<T>): Set<T> {
    val updated = toMutableSet().apply {
        if (!add(item)) {
            remove(item)
        }
    }
    return updated.ifEmpty { allItems }
}

/**
 * Shared theme for the panel previews.
 *
 * The real screen runs [org.skepsun.kototoro.core.ui.theme.KototoroTheme], which reads Hilt-backed
 * [org.skepsun.kototoro.core.prefs.AppSettings] and a Google-font loader; previews and the headless
 * screenshot renderer cannot provide either, so this reproduces the same composition locals
 * (expressive style, glass prefs, UI strings) around a plain [MaterialExpressiveTheme].
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SearchFilterPreviewTheme(
    dark: Boolean,
    content: @Composable () -> Unit,
) {
    val style = InterfaceStyle.MATERIAL_3_EXPRESSIVE
    CompositionLocalProvider(
        LocalInterfaceStyle provides style,
        LocalInterfaceStyleTokens provides style.tokens(),
        LocalMaterialExpressiveComponentsEnabled provides true,
        LocalUiStrings provides rememberAndroidUiStrings(),
        LocalGlassPrefs provides GlassPrefs(
            isGlassEffectEnabled = true,
            isReducedVisualEffectsEnabled = false,
            immersiveStrengthPercent = 65,
        ),
    ) {
        MaterialExpressiveTheme(
            colorScheme = if (dark) darkColorScheme() else lightColorScheme(),
            motionScheme = MotionScheme.expressive(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
            ) {
                content()
            }
        }
    }
}

private val PreviewLanguagePresets = listOf(
    SourcePreset(
        id = 1L,
        title = "中文源",
        languages = setOf("zh"),
        sources = emptySet(),
        createdAt = 0L,
        sortKey = 0,
    ),
    SourcePreset(
        id = 2L,
        title = "English",
        languages = setOf("en"),
        sources = emptySet(),
        createdAt = 0L,
        sortKey = 1,
    ),
)

/**
 * State-hoisted host used by every [SearchFilterSheet] preview and by the headless renderer.
 *
 * [temporaryScope] = true renders the detail page's reading-source scope, which is when the panel
 * shows the "This work only" badge.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun SearchFilterSheetPreview(
    dark: Boolean = false,
    temporaryScope: Boolean = false,
) {
    SearchFilterPreviewTheme(dark = dark) {
        var draft by remember {
            mutableStateOf(
                if (temporaryScope) {
                    SearchFilters(languagePresetId = 1L)
                } else {
                    SearchFilters(
                        sourceTypes = setOf(SourceType.NATIVE, SourceType.MIHON, SourceType.CLOUDSTREAM),
                        contentKinds = setOf(SearchContentKind.MANGA),
                        pinnedOnly = true,
                        hideEmpty = false,
                        languagePresetId = 1L,
                    )
                },
            )
        }
        SearchFilterSheetScaffold(
            draft = draft,
            onDraftChange = { draft = it },
            showLanguageSection = true,
            resolvedLanguagePresetId = 1L,
            temporaryScope = temporaryScope,
            languagePresets = PreviewLanguagePresets,
            blacklistedTagCount = 3,
            onManageLanguagePresets = {},
            onOpenGlobalTagBlacklist = {},
            dragModifier = Modifier,
            onReset = { draft = SearchFilters() },
            onCancel = {},
            onApply = {},
        )
    }
}

@Preview(name = "Search filter · light", widthDp = 412, heightDp = 915, locale = "zh-rCN")
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
private fun SearchFilterSheetLightPreview() = SearchFilterSheetPreview()

@Preview(name = "Search filter · dark", widthDp = 412, heightDp = 915, locale = "zh-rCN")
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
private fun SearchFilterSheetDarkPreview() = SearchFilterSheetPreview(dark = true)

@Preview(name = "Search filter · detail scope", widthDp = 412, heightDp = 915, locale = "zh-rCN")
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
private fun SearchFilterSheetDetailScopePreview() = SearchFilterSheetPreview(temporaryScope = true)
