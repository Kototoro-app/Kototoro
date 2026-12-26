package org.skepsun.kototoro.details.ui.compose

import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import coil3.Image
import coil3.asDrawable
import coil3.compose.AsyncImage
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.crossfade
import dagger.hilt.android.EntryPointAccessors
import org.skepsun.kototoro.core.BaseApp
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.compose.HeroCoverSnapshotStore
import org.skepsun.kototoro.core.ui.compose.rememberDrawablePainter
import org.skepsun.kototoro.core.ui.image.rememberPanoramaRequestSize
import org.skepsun.kototoro.core.ui.image.panoramaBlur
import org.skepsun.kototoro.core.ui.compose.panoramaAnimationDurations
import org.skepsun.kototoro.core.ui.compose.panoramaAnimationMotion
import org.skepsun.kototoro.core.util.ext.takeIfUsableImageUri

@Immutable
data class PanoramaBackdropPrefs(
    val isEnabled: Boolean,
    val blurPercent: Int,
    val transitionRangePercent: Int,
    val topOpacityPercent: Int,
    val isAnimationEnabled: Boolean,
    val isScrollLinkedEnabled: Boolean,
    val animationSpeedPercent: Int,
    val extraHeight: Int,
    val downsampleEnabled: Boolean,
    val limitToInfoCardMidpoint: Boolean,
)

@Composable
fun rememberPanoramaBackdropPrefs(settings: AppSettings): PanoramaBackdropPrefs {
    val supportsRealtimeEffects = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val prefs by settings.observeAsState(
        AppSettings.KEY_PANORAMA_ENABLED,
        AppSettings.KEY_PANORAMA_BLUR,
        AppSettings.KEY_PANORAMA_TRANSITION_INTENSITY,
        AppSettings.KEY_PANORAMA_TOP_OPACITY,
        AppSettings.KEY_PANORAMA_ANIMATION_ENABLED,
        AppSettings.KEY_DETAILS_PANORAMA_LIMIT_TO_INFO_CARD_MIDPOINT,
        AppSettings.KEY_DETAILS_PANORAMA_SCROLL_LINKED,
        AppSettings.KEY_REDUCED_VISUAL_EFFECTS,
    ) {
        val halfScreen = isDetailsPanoramaLimitedToInfoCardMidpoint
        PanoramaBackdropPrefs(
            isEnabled = isPanoramaCoverEnabled,
            blurPercent = panoramaCoverBlur,
            transitionRangePercent = panoramaTransitionRange,
            topOpacityPercent = panoramaTopOpacity,
            isAnimationEnabled = supportsRealtimeEffects &&
                isPanoramaCoverAnimationEnabled &&
                !isReducedVisualEffectsEnabled,
            isScrollLinkedEnabled = isDetailsPanoramaScrollLinkedEnabled && halfScreen,
            animationSpeedPercent = 100,
            extraHeight = 0,
            downsampleEnabled = true,
            limitToInfoCardMidpoint = halfScreen,
        )
    }
    return prefs
}

@Composable
fun AnimatedPanoramaBackdrop(
    prefs: PanoramaBackdropPrefs,
    model: Any?,
    placeholderMemoryCacheKey: String? = null,
    snapshotKey: String? = null,
    contentAlpha: Float,
    contentAlphaProvider: (() -> Float)? = null,
    backgroundColor: Color,
    crossfadeEnabled: Boolean = false,
    onLoadError: (() -> Unit)? = null,
    fadeToBackground: Boolean = false,
    cacheMovingArtwork: Boolean = false,
    downsampleBlur: Boolean = false,
    maxHeightPx: Float? = null,
    scrollLinkedTranslationYPx: Float = 0f,
    modifier: Modifier = Modifier,
) {
    if (!prefs.isEnabled) return
    val normalizedModel = (model as? String)?.takeIfUsableImageUri() ?: model.takeUnless { it is String }

    val panoramaTransitionRangeFactor = (prefs.transitionRangePercent / 100f).coerceIn(0f, 1f)
    val animationDurations = panoramaAnimationDurations(prefs.animationSpeedPercent)
    val animationMotion = panoramaAnimationMotion()
    val density = LocalDensity.current
    val horizontalPanPx = with(density) { animationMotion.horizontalPan.toPx() }

    val infiniteTransition = if (prefs.isAnimationEnabled) {
        rememberInfiniteTransition(label = "details_panorama_background")
    } else {
        null
    }
    val backgroundScaleState = if (infiniteTransition != null) {
        infiniteTransition.animateFloat(
            initialValue = animationMotion.initialScale,
            targetValue = animationMotion.targetScale,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = animationDurations.scaleMillis, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "details_panorama_background_scale",
        )
    } else {
        null
    }
    val backgroundTranslationXState = if (infiniteTransition != null) {
        infiniteTransition.animateFloat(
            initialValue = -horizontalPanPx,
            targetValue = horizontalPanPx,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = animationDurations.horizontalPanMillis, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "details_panorama_background_translation_x",
        )
    } else {
        null
    }
    val context = LocalContext.current
    val useRealtimeBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && prefs.blurPercent > 0
    val realtimeBlurRadius = ((prefs.blurPercent.coerceIn(0, 100) / 100f) * 18f).dp
    val imageLoader = remember(context.applicationContext) {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            BaseApp.BaseAppEntryPoint::class.java,
        ).imageLoader()
    }
    val panoramaRequestSize = rememberPanoramaRequestSize(
        minWidthPx = 1280,
        minHeightPx = 1280,
        maxWidthPx = 2560,
        maxHeightPx = 2200,
        widthOverscan = if (prefs.isAnimationEnabled) 1.42f else 1.0f,
        heightOverscan = 1.0f,
        downsample = prefs.downsampleEnabled,
    )
    val backgroundRequest = androidx.compose.runtime.remember(
        normalizedModel,
        context,
        crossfadeEnabled,
        prefs.blurPercent,
        panoramaRequestSize,
        useRealtimeBlur,
    ) {
        when (normalizedModel) {
            is ImageRequest -> normalizedModel.newBuilder()
                .size(panoramaRequestSize)
                .crossfade(crossfadeEnabled)
                .apply {
                    if (!useRealtimeBlur) {
                        panoramaBlur(prefs.blurPercent)
                    }
                }
                .build()
            else -> ImageRequest.Builder(context)
                .data(normalizedModel)
                .size(panoramaRequestSize)
                .crossfade(crossfadeEnabled)
                .apply {
                    if (!useRealtimeBlur) {
                        panoramaBlur(prefs.blurPercent)
                    }
                }
                .build()
        }
    }
    val placeholderImage = remember(imageLoader, backgroundRequest, placeholderMemoryCacheKey, snapshotKey) {
        val memoryCache = imageLoader.memoryCache
        val primaryPlaceholder = backgroundRequest.memoryCacheKey?.let { key ->
            memoryCache?.get(MemoryCache.Key(key))?.image
        }
        primaryPlaceholder
            ?: placeholderMemoryCacheKey?.let { key ->
                memoryCache?.get(MemoryCache.Key(key))?.image
            }
            ?: snapshotKey?.let(HeroCoverSnapshotStore::get)
    }
    var lastResolvedImage by remember { mutableStateOf<Image?>(null) }
    val stablePlaceholderImage = placeholderImage ?: lastResolvedImage
    val placeholderDrawable = remember(stablePlaceholderImage, context.resources) {
        stablePlaceholderImage?.asDrawable(context.resources)
    }
    val placeholderPainter = rememberDrawablePainter(placeholderDrawable)
    var hasResolvedBackground by remember(backgroundRequest) { mutableStateOf(false) }
    val boundedMaxHeightPx = maxHeightPx?.takeIf { it.isFinite() }
    val scrollLinkedModifier = if (scrollLinkedTranslationYPx.isFinite() && scrollLinkedTranslationYPx != 0f) {
        Modifier.graphicsLayer {
            translationY = scrollLinkedTranslationYPx
        }
    } else {
        Modifier
    }
    val backdropBoundsModifier = if (boundedMaxHeightPx != null) {
        modifier
            .then(scrollLinkedModifier)
            .fillMaxWidth()
            .height(with(density) { boundedMaxHeightPx.coerceAtLeast(1f).toDp() })
    } else {
        modifier
            .then(scrollLinkedModifier)
            .fillMaxSize()
    }
    // Downsample only the filtered artwork. Text, chapter thumbnails and glass render at their own resolution.
    val halfSizeBlur = downsampleBlur && prefs.downsampleEnabled && useRealtimeBlur &&
        with(density) { realtimeBlurRadius.toPx() >= 4f }
    val effectScale = if (halfSizeBlur) 0.5f else 1f
    val blurModifier = if (useRealtimeBlur) {
        val blur = Modifier.blur(realtimeBlurRadius * effectScale, BlurredEdgeTreatment.Rectangle)
        // The glass on a compact title page draws this artwork several times per frame. An offscreen layer around the
        // blur lets those draws share one blurred copy. On the blur's own layer it would hold the artwork unblurred.
        if (cacheMovingArtwork) {
            Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.then(blur)
        } else {
            blur
        }
    } else Modifier
    val motion = if (prefs.isAnimationEnabled) {
        Modifier.graphicsLayer {
            val backgroundScale = backgroundScaleState?.value ?: 1f
            scaleX = backgroundScale
            scaleY = backgroundScale
            translationX = (backgroundTranslationXState?.value ?: 0f) * effectScale
        }
    } else {
        Modifier
    }
    // Move the already filtered layer on compact Details so the pan can reuse its blurred pixels.
    val artworkModifier = if (cacheMovingArtwork) {
        motion.then(blurModifier)
    } else {
        blurModifier.then(motion)
    }
    val viewportBounds = if (boundedMaxHeightPx != null || fadeToBackground) {
        backdropBoundsModifier.clipToBounds()
    } else backdropBoundsModifier
    val viewportModifier = if (fadeToBackground) {
        // Details paints this same opaque color underneath. Blending it over the artwork gives
        // the same fade as masking the artwork's alpha, without an offscreen mask for glass to replay.
        viewportBounds.drawWithCache {
            val fade = Brush.verticalGradient(
                colorStops = panoramaFadeStops(backgroundColor, panoramaTransitionRangeFactor),
            )
            onDrawWithContent {
                val opacity = resolvePanoramaContentAlpha(
                    contentAlphaProvider?.invoke() ?: contentAlpha,
                    prefs.topOpacityPercent,
                )
                if (opacity > 0f) {
                    drawContent()
                    drawRect(fade)
                    if (opacity < 1f) drawRect(backgroundColor, alpha = 1f - opacity)
                }
            }
        }
    } else {
        viewportBounds.graphicsLayer {
            alpha = resolvePanoramaContentAlpha(
                contentAlpha = contentAlphaProvider?.invoke() ?: contentAlpha,
                topOpacityPercent = prefs.topOpacityPercent,
            )
        }
    }
    val filterBounds = if (halfSizeBlur) viewportModifier.halfSizePanorama() else viewportModifier
    Box(modifier = filterBounds.then(artworkModifier)) {
        if (!hasResolvedBackground && stablePlaceholderImage != null) {
            Image(
                painter = placeholderPainter,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }

        if (normalizedModel != null) {
            AsyncImage(
                model = backgroundRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
                onSuccess = { state ->
                    lastResolvedImage = state.result.image
                    hasResolvedBackground = true
                },
                onError = {
                    // Keep the last usable artwork visible if loading the replacement fails.
                    hasResolvedBackground = stablePlaceholderImage == null
                    onLoadError?.invoke()
                },
            )
        }
    }
    if (!fadeToBackground) {
        Box(
            modifier = backdropBoundsModifier.background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        backgroundColor.copy(alpha = HomeHeroBottomScrimAlpha),
                    ),
                ),
            ),
        )
    }
}

private fun Modifier.halfSizePanorama(): Modifier = layout { measurable, constraints ->
    fun half(pixels: Int) = if (pixels == Constraints.Infinity) pixels else (pixels + 1) / 2
    val image = measurable.measure(
        Constraints(
            minWidth = half(constraints.minWidth),
            maxWidth = half(constraints.maxWidth),
            minHeight = half(constraints.minHeight),
            maxHeight = half(constraints.maxHeight),
        ),
    )
    val width = constraints.constrainWidth(image.width * 2)
    val height = constraints.constrainHeight(image.height * 2)
    layout(width, height) {
        image.placeWithLayer(0, 0) {
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = width.toFloat() / image.width.coerceAtLeast(1)
            scaleY = height.toFloat() / image.height.coerceAtLeast(1)
        }
    }
}

internal fun resolvePanoramaFadeStart(transitionRange: Float): Float {
    val normalizedRange = transitionRange.coerceIn(0f, 1f)
    return PanoramaFadeStartMax - (PanoramaFadeStartMax - PanoramaFadeStartMin) * normalizedRange
}

internal fun panoramaFadeStops(pageColor: Color, transitionRange: Float): Array<Pair<Float, Color>> {
    val start = resolvePanoramaFadeStart(transitionRange)
    return Array(PanoramaFadeSteps + 2) { index ->
        if (index == 0) {
            0f to pageColor.copy(alpha = 0f)
        } else {
            val t = (index - 1) / PanoramaFadeSteps.toFloat()
            val eased = t * t * (3f - 2f * t)
            (start + (PanoramaFadeEnd - start) * t) to pageColor.copy(alpha = eased)
        }
    }
}

internal fun resolvePanoramaContentAlpha(contentAlpha: Float, topOpacityPercent: Int): Float {
    val normalizedContentAlpha = contentAlpha.coerceIn(0f, 1f)
    val normalizedTopOpacity = topOpacityPercent.coerceIn(0, 100) / 100f
    return normalizedContentAlpha * normalizedTopOpacity
}

private const val PanoramaFadeStartMin = 0.18f
private const val PanoramaFadeStartMax = 0.82f
private const val PanoramaFadeEnd = 1f
private const val PanoramaFadeSteps = 16
private const val HomeHeroBottomScrimAlpha = 0.10f
