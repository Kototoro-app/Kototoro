package org.skepsun.kototoro.details.ui.compose

import androidx.compose.ui.graphics.vector.rememberVectorPainter
import org.skepsun.kototoro.core.ui.compose.DetailsMetadataItem
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import com.kyant.shapes.Capsule
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.LayerOutsets
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.lerp
import org.skepsun.kototoro.core.ui.compose.ContentCoverCornerRadius
import org.skepsun.kototoro.core.ui.compose.GlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.rememberCoverBounds
import org.skepsun.kototoro.core.ui.compose.suppressTransitionInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.asDrawable
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.memory.MemoryCache
import org.skepsun.kototoro.R
import dagger.hilt.android.EntryPointAccessors
import org.skepsun.kototoro.core.BaseApp
import org.skepsun.kototoro.core.ui.compose.HeroCoverSnapshotStore
import org.skepsun.kototoro.core.ui.compose.ContentCoverShape
import org.skepsun.kototoro.core.ui.compose.rememberDrawablePainter
import org.skepsun.kototoro.core.ui.compose.rememberSafePainter
import org.skepsun.kototoro.core.ui.compose.sharedCoverMemoryCacheKey
import org.skepsun.kototoro.core.ui.theme.isDarkTheme
import androidx.compose.animation.ExperimentalSharedTransitionApi
import org.skepsun.kototoro.core.ui.compose.LocalSharedTransitionScope
import org.skepsun.kototoro.core.ui.compose.LocalNavAnimatedVisibilityScope
import org.skepsun.kototoro.core.ui.compose.LocalHeroTransitionPhase
import org.skepsun.kototoro.core.ui.compose.HeroTransitionPhase
import org.skepsun.kototoro.core.ui.compose.LocalHeroTransitionInProgress
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.GlassSurface
import org.skepsun.kototoro.core.ui.theme.LocalMaterialExpressiveComponentsEnabled
import androidx.compose.ui.tooling.preview.Preview
import org.skepsun.kototoro.core.ui.theme.KototoroTheme
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable

/** Keep artwork-sized minimum constraints out of the painted and interactive badge bounds. */
@Composable
private fun BoxScope.detailsCornerBadge(alignment: Alignment): Modifier =
    Modifier
        .align(alignment)
        .detailsReveal(RevealGroup.Frame)
        .padding(8.dp)
        .wrapContentSize(alignment)

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun DetailsCoverFrame(
    coverModel: Any?,
    contentDescription: String,
    showNsfwBadge: Boolean,
    sourceName: String? = null,
    ownerKey: String? = null,
    coverUrl: String? = null,
    sharedElementKey: String? = null,
    topBadgeText: String? = null,
    @DrawableRes topBadgeIconRes: Int? = null,
    onTopBadgeClick: (() -> Unit)? = null,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    isBookCover: Boolean = false,
    onState: ((coil3.compose.AsyncImagePainter.State) -> Unit)? = null,
) {
    val frameShape = remember { RoundedCornerShape(16.dp) }
    val coverAspectRatio = if (isBookCover) 2f / 3f else 13f / 18f
    val context = LocalContext.current
    val sharedTransitionScope = LocalSharedTransitionScope.current
    val animatedVisibilityScope = LocalNavAnimatedVisibilityScope.current
    val heroTransitionInProgress = LocalHeroTransitionInProgress.current
    val heroTransitionPhase = LocalHeroTransitionPhase.current
    val imageLoader = remember(context.applicationContext) {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            BaseApp.BaseAppEntryPoint::class.java,
        ).imageLoader()
    }
    val cachedPlaceholder = remember(imageLoader, sourceName, ownerKey, coverUrl) {
        val cacheKey = sharedCoverMemoryCacheKey(
            sourceName = sourceName,
            ownerKey = ownerKey,
            url = coverUrl,
        ) ?: return@remember null
        imageLoader.memoryCache?.get(MemoryCache.Key(cacheKey))?.image
    }
    val snapshotPlaceholder = remember(sharedElementKey) {
        sharedElementKey?.let(HeroCoverSnapshotStore::get)
    }
    val reveal = LocalDetailsReveal.current
    // Prefer the actual tapped thumbnail over a different rendition in the URL cache.
    val sharedPlaceholder = if (reveal != null) {
        snapshotPlaceholder ?: cachedPlaceholder
    } else {
        cachedPlaceholder ?: snapshotPlaceholder
    }
    val drawable = remember(sharedPlaceholder, context) { sharedPlaceholder?.asDrawable(context.resources) }
    val cachedPainter = rememberDrawablePainter(drawable)
    val enableSharedElement = reveal == null && sharedElementKey != null &&
        sharedTransitionScope != null &&
        animatedVisibilityScope != null
    var hasResolvedCover by remember(coverModel) { mutableStateOf(false) }
    val shouldFreezeCoverDuringEnter = enableSharedElement &&
        heroTransitionInProgress &&
        heroTransitionPhase == HeroTransitionPhase.EnteringDetails
    val shouldFreezeCoverDuringReturn = enableSharedElement &&
        heroTransitionInProgress &&
        heroTransitionPhase == HeroTransitionPhase.ReturningFromDetails
    // Keep registration outside the loading/success branches. Swapping the shared
    // node when Coil resolves tears down the overlay in the middle of its flight.
    val stagedState = if (reveal != null && sharedElementKey != null && sharedTransitionScope != null &&
        animatedVisibilityScope != null && (sharedPlaceholder != null || coverModel != null)
    ) {
        sharedTransitionScope.rememberSharedContentState(sharedElementKey)
    } else null
    val host = reveal?.host
    val savedOriginRadiusDp = rememberSaveable(sharedElementKey) {
        mutableFloatStateOf(
            sharedElementKey?.let { host?.originCorners?.get(it)?.value } ?: ContentCoverCornerRadius.value,
        )
    }
    val liveOriginRadius = sharedElementKey?.let { host?.originCorners?.get(it) }
    if (liveOriginRadius != null && liveOriginRadius.value != savedOriginRadiusDp.floatValue) {
        SideEffect { savedOriginRadiusDp.floatValue = liveOriginRadius.value }
    }
    val originRadius = liveOriginRadius ?: savedOriginRadiusDp.floatValue.dp
    val morphCorners = stagedState != null && (isBookCover || originRadius != ContentCoverCornerRadius)
    val innerCoverShape = if (isBookCover || morphCorners) RoundedCornerShape(0.dp) else ContentCoverShape
    val flight = if (stagedState != null && reveal != null && sharedTransitionScope != null &&
        animatedVisibilityScope != null
    ) {
        with(sharedTransitionScope) {
            val overlay = reveal.host.overlay
            DisposableEffect(overlay, stagedState) {
                overlay.key = sharedElementKey
                onDispose { if (overlay.key == sharedElementKey) overlay.clear() }
            }
            SideEffect {
                if (overlay.key == sharedElementKey) overlay.painter = cachedPainter.takeIf { sharedPlaceholder != null }
            }
            Modifier.sharedElement(
                stagedState,
                animatedVisibilityScope,
                boundsTransform = rememberCoverBounds(animatedVisibilityScope, details = true, host = reveal.host),
            ).then(
                if (morphCorners) {
                    Modifier.graphicsLayer {
                        val t = if (reveal.isReturning) {
                            1f - GlassDetailsMotion.returnCoverFraction(
                                (1f - reveal.millis.value / GlassDetailsMotion.OpenMillis).coerceIn(0f, 1f),
                            )
                        } else {
                            GlassDetailsMotion.coverFraction(
                                (reveal.millis.value / GlassDetailsMotion.CoverMillis).coerceIn(0f, 1f),
                            )
                        }
                        val start = lerp(originRadius, if (isBookCover) 4.dp else ContentCoverCornerRadius, t)
                        val end = lerp(originRadius, ContentCoverCornerRadius, t)
                        shape = RoundedCornerShape(start, end, end, start)
                        clip = true
                    }
                } else Modifier,
            )
        }
    } else Modifier
    val frame = when {
        reveal == null -> modifier
        stagedState == null -> modifier.detailsReveal(RevealGroup.CoverFallback)
        else -> {
            fun frameAlpha() = if (stagedState.isMatchFound) 1f else {
                if (reveal.isReturning) {
                    RevealGroup.CoverFallback.returnOpacity(reveal.millis.value)
                } else {
                    smoothOpacity(RevealGroup.CoverFallback.fraction(reveal.millis.value))
                }
            }
            val isBlocked = remember(reveal, stagedState) {
                {
                    // The destination hit target stays put while the artwork flies in the overlay.
                    if (stagedState.isMatchFound) {
                        if (reveal.isReturning) reveal.millis.value < GlassDetailsMotion.OpenMillis
                        else reveal.millis.value < GlassDetailsMotion.CoverMillis
                    } else {
                        GlassDetailsMotion.shouldBlockTransparentInput(frameAlpha())
                    }
                }
            }
            modifier.suppressTransitionInput(key = stagedState, isBlocked = isBlocked).graphicsLayer {
                alpha = frameAlpha()
                outsets = if (alpha > 0f && alpha < 1f) shadowOutsets else LayerOutsets.Zero
            }
        }
    }
    val shouldShowStableForeground = sharedPlaceholder != null && (
        shouldFreezeCoverDuringEnter ||
            shouldFreezeCoverDuringReturn ||
            !hasResolvedCover
        )

    val coverInner: @Composable () -> Unit = {
        Box(
            modifier = Modifier.fillMaxWidth().then(if (isBookCover) Modifier else flight),
            propagateMinConstraints = stagedState != null,
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(coverAspectRatio)
                    .background(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.32f),
                        shape = innerCoverShape,
                    ),
            )
            if (coverModel == null) {
                if (sharedPlaceholder != null) {
                    androidx.compose.foundation.Image(
                        painter = cachedPainter,
                        contentDescription = contentDescription,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(coverAspectRatio)
                            .then(
                                if (enableSharedElement) {
                                    with(sharedTransitionScope) {
                                        Modifier.sharedElement(
                                            rememberSharedContentState(key = sharedElementKey),
                                            animatedVisibilityScope = animatedVisibilityScope,
                                        )
                                    }
                                } else Modifier
                            )
                            .clip(innerCoverShape)
                            .background(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f),
                                shape = innerCoverShape,
                            ),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(coverAspectRatio)
                            .clip(innerCoverShape)
                            .background(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f),
                                shape = innerCoverShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = rememberSafePainter(R.drawable.ic_placeholder),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }
            } else {
                AsyncImage(
                    model = coverModel,
                    contentDescription = contentDescription,
                    imageLoader = imageLoader,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(coverAspectRatio)
                        .then(
                            if (enableSharedElement && !shouldShowStableForeground) {
                                with(sharedTransitionScope) {
                                    Modifier.sharedElement(
                                        rememberSharedContentState(key = sharedElementKey),
                                        animatedVisibilityScope = animatedVisibilityScope,
                                    )
                                }
                            } else Modifier
                        )
                        .alpha(if (shouldShowStableForeground) 0f else 1f)
                        .clip(innerCoverShape)
                        .background(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f),
                            shape = innerCoverShape,
                        ),
                    contentScale = ContentScale.Crop,
                    placeholder = cachedPainter,
                    error = cachedPainter,
                    fallback = cachedPainter,
                    onLoading = { state ->
                        hasResolvedCover = false
                        onState?.invoke(state)
                    },
                    onSuccess = { state ->
                        hasResolvedCover = true
                        onState?.invoke(state)
                    },
                    onError = { state ->
                        hasResolvedCover = false
                        onState?.invoke(state)
                    },
                )
                if (shouldShowStableForeground || (stagedState != null && sharedPlaceholder != null)) {
                    androidx.compose.foundation.Image(
                        painter = cachedPainter,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .then(
                                if (reveal != null && hasResolvedCover) {
                                    Modifier.graphicsLayer {
                                        val frameOpacity = if (reveal.isReturning) {
                                            RevealGroup.Frame.returnOpacity(reveal.millis.value)
                                        } else {
                                            smoothOpacity(RevealGroup.Frame.fraction(reveal.millis.value))
                                        }
                                        alpha = 1f - frameOpacity
                                    }
                                } else Modifier,
                            )
                            .fillMaxWidth()
                            .aspectRatio(coverAspectRatio)
                            .then(
                                if (enableSharedElement) {
                                    with(sharedTransitionScope) {
                                        Modifier.sharedElement(
                                            rememberSharedContentState(key = sharedElementKey),
                                            animatedVisibilityScope = animatedVisibilityScope,
                                        )
                                    }
                                } else Modifier
                            )
                            .clip(innerCoverShape)
                            .background(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f),
                                shape = innerCoverShape,
                            ),
                    )
                }
            }
            if (!topBadgeText.isNullOrBlank()) {
                val isDarkTheme = MaterialTheme.colorScheme.isDarkTheme()
                val badgeContainerColor = if (isDarkTheme) {
                    MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f)
                } else {
                    MaterialTheme.colorScheme.scrim.copy(alpha = 0.34f)
                }
                val badgeContentColor = if (isDarkTheme) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    Color.White
                }
                val badgeShape = RoundedCornerShape(12.dp)
                Surface(
                    modifier = detailsCornerBadge(Alignment.TopEnd)
                        .then(
                            if (onTopBadgeClick != null) {
                                Modifier
                                    .clip(badgeShape)
                                    .tvFocusable(shape = badgeShape, addFocusTarget = false)
                                    .clickable(onClick = onTopBadgeClick)
                            } else {
                                Modifier
                            },
                        ),
                    shape = badgeShape,
                    color = badgeContainerColor,
                    contentColor = badgeContentColor,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isDarkTheme) {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)
                        } else {
                            Color.White.copy(alpha = 0.10f)
                        },
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        topBadgeIconRes?.let { iconRes ->
                            Icon(
                                painter = rememberSafePainter(iconRes),
                                contentDescription = null,
                                tint = badgeContentColor,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                        Text(
                            text = topBadgeText,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = badgeContentColor,
                        )
                    }
                }
            }
            if (showNsfwBadge) {
                Surface(
                    modifier = detailsCornerBadge(Alignment.BottomEnd),
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFFD4322C),
                    contentColor = Color.White,
                    shadowElevation = 0.dp,
                    tonalElevation = 0.dp,
                ) {
                    Text(
                        text = androidx.compose.ui.res.stringResource(R.string.nsfw),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
            }
        }
    }
    if (isBookCover) {
        val bookShape = remember { RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 12.dp, bottomEnd = 12.dp) }
        val interactions = Modifier
            .tvFocusable(shape = bookShape, enabled = onClick != null, borderWidth = 3.dp, addFocusTarget = false)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        if (stagedState != null) {
            Box(
                modifier = frame
                    .width(112.dp)
                    .aspectRatio(coverAspectRatio)
                    .then(interactions),
            ) {
                // The shadow needs unclipped space behind the image.
                Box(
                    Modifier
                        .matchParentSize()
                        .detailsReveal(RevealGroup.Frame)
                        .shadow(elevation = 12.dp, shape = bookShape, clip = false),
                )
                org.skepsun.kototoro.core.ui.compose.NovelBookCoverFrame(
                    modifier = Modifier.fillMaxSize().then(flight),
                    width = Dp.Unspecified,
                    shape = RectangleShape,
                    shadowElevation = 0.dp,
                    showBorder = false,
                ) {
                    coverInner()
                }
                // Border strokes draw inside the bounds, so opaque artwork must be below them.
                Box(
                    Modifier
                        .matchParentSize()
                        .detailsReveal(RevealGroup.Frame)
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f), bookShape),
                )
            }
        } else {
            org.skepsun.kototoro.core.ui.compose.NovelBookCoverFrame(
                modifier = frame.then(interactions),
                width = 112.dp,
            ) {
                coverInner()
            }
        }
    } else {
        val interactions = Modifier
            .tvFocusable(shape = frameShape, enabled = onClick != null, borderWidth = 3.dp, addFocusTarget = false)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        val surround = Modifier
            .shadow(
                elevation = 18.dp,
                shape = frameShape,
                ambientColor = Color.Black.copy(alpha = 0.22f),
                spotColor = Color.Black.copy(alpha = 0.28f),
            )
            .then(if (stagedState == null) interactions else Modifier)
            .background(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.54f),
                shape = frameShape,
            )
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                shape = frameShape,
            )
        Box(
            modifier = frame
                .width(120.dp)
                .then(if (stagedState == null) surround.padding(4.dp) else interactions),
        ) {
            if (stagedState != null) {
                // The rim lands behind the flying artwork. Its shadow can extend
                // beyond the frame without clipping the independently drawn cover.
                Box(Modifier.matchParentSize().detailsReveal(RevealGroup.Frame).then(surround))
                Box(Modifier.padding(4.dp)) { coverInner() }
            } else {
                coverInner()
            }
        }
    }
}

@Composable
fun DetailsHeaderActionButton(
    @DrawableRes iconRes: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    filled: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val expressive = LocalMaterialExpressiveComponentsEnabled.current
    val shape = if (expressive) RoundedCornerShape(20.dp) else MaterialTheme.shapes.medium
    val containerColor = if (filled) {
        if (expressive) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.90f)
        } else {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.94f)
        }
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = if (expressive) 0.82f else 0.78f)
    }
    val contentColor = if (filled) {
        if (expressive) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Surface(
        modifier = modifier,
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = if (filled) 2.dp else 0.dp,
        shadowElevation = if (filled) 2.dp else 0.dp,
        border = if (expressive && !filled) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.36f))
        } else {
            null
        },
    ) {
        Row(
            modifier = Modifier
                .clip(shape)
                .combinedClickable(
                    enabled = enabled,
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = rememberSafePainter(iconRes),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = contentColor.copy(alpha = if (enabled) 1f else 0.6f),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = contentColor.copy(alpha = if (enabled) 1f else 0.6f),
                maxLines = 1,
            )
        }
    }
}

@Composable
fun DetailsHeaderIconButton(
    @DrawableRes iconRes: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    filled: Boolean = false,
    buttonSize: androidx.compose.ui.unit.Dp = 42.dp,
    iconSize: androidx.compose.ui.unit.Dp = 18.dp,
    contentDescription: String? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val expressive = LocalMaterialExpressiveComponentsEnabled.current
    val shape = if (expressive) RoundedCornerShape(20.dp) else RoundedCornerShape(16.dp)
    if (filled) {
        Surface(
            modifier = modifier,
            shape = shape,
            color = if (expressive) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.90f)
            } else {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.92f)
            },
            contentColor = if (expressive) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onPrimary
            },
            tonalElevation = 2.dp,
            shadowElevation = 2.dp,
        ) {
            Box(
                modifier = Modifier
                    .size(buttonSize)
                    .tvFocusable(shape = shape, enabled = enabled, addFocusTarget = false)
                    .combinedClickable(
                        enabled = enabled,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = rememberSafePainter(iconRes),
                    contentDescription = contentDescription,
                    modifier = Modifier.size(iconSize),
                    tint = if (expressive) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimary
                    },
                )
            }
        }
    } else {
        Surface(
            modifier = modifier,
            shape = shape,
            color = if (expressive) {
                MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.82f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.78f)
            },
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (expressive) 0.34f else 0.18f),
            ),
        ) {
            Box(
                modifier = Modifier
                    .size(buttonSize)
                    .tvFocusable(shape = shape, enabled = enabled, addFocusTarget = false)
                    .combinedClickable(
                        enabled = enabled,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = rememberSafePainter(iconRes),
                    contentDescription = contentDescription,
                    modifier = Modifier.size(iconSize),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
fun MetadataItem(
    label: String,
    value: String,
    @DrawableRes iconRes: Int? = null,
    modifier: Modifier = Modifier,
    valueMuted: Boolean = false,
    onClick: (() -> Unit)? = null,
    showNavigationIndicator: Boolean = false,
) {
    DetailsMetadataItem(
        label = label,
        value = value,
        icon = iconRes?.let { rememberSafePainter(it) },
        modifier = modifier,
        valueMuted = valueMuted,
        onClick = onClick,
        navigationIcon = if (showNavigationIndicator) {
            rememberVectorPainter(Icons.AutoMirrored.Filled.KeyboardArrowRight)
        } else {
            null
        },
    )
}

@Composable
fun DetailsHeroBadge(
    text: String,
    @DrawableRes iconRes: Int? = null,
    modifier: Modifier = Modifier,
) {
    val expressive = LocalMaterialExpressiveComponentsEnabled.current
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            iconRes?.let {
                Icon(
                    painter = rememberSafePainter(it),
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (expressive) {
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)),
        ) {
            content()
        }
    } else {
        GlassSurface(
            modifier = modifier,
            style = GlassDefaults.subtleStyle(),
            shape = Capsule(),
        ) {
            content()
        }
    }
}

data class DetailsHeroBadgeSpec(
    val text: String,
    @DrawableRes val iconRes: Int? = null,
)

@Preview(showBackground = true)
@Composable
private fun DetailsHeaderActionButtonPreview() {
    KototoroTheme {
        DetailsHeaderActionButton(
            iconRes = R.drawable.ic_bookmark,
            label = "Bookmark",
            onClick = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun DetailsHeroBadgePreview() {
    KototoroTheme {
        DetailsHeroBadge(text = "Author: Demo Author")
    }
}

@Preview(showBackground = true)
@Composable
private fun MetadataItemPreview() {
    KototoroTheme {
        MetadataItem(
            label = "Status",
            value = "Ongoing",
            iconRes = R.drawable.ic_info_outline,
        )
    }
}
