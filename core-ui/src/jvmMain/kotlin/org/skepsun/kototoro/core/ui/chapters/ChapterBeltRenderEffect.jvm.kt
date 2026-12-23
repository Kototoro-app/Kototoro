package org.skepsun.kototoro.core.ui.chapters

import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.skiaImageFilter
import com.kyant.backdrop.RuntimeShader
import com.kyant.backdrop.asSkikoRuntimeShader
import org.jetbrains.skia.ImageFilter

/**
 * No desktop host turns the belt on yet. Skiko crops a filter's input to the clip and offers no sample radius, so the
 * overscan is missing in the outermost few pixels here; solve that before a desktop host provides the motion.
 */
internal actual fun chapterBeltRenderEffect(shader: RuntimeShader, contentName: String): RenderEffect =
    ImageFilter.makeRuntimeShader(shader.asSkikoRuntimeShader(), contentName, null).asComposeRenderEffect()

internal actual fun chainRenderEffects(outer: RenderEffect, inner: RenderEffect): RenderEffect =
    ImageFilter.makeCompose(outer.skiaImageFilter, inner.skiaImageFilter).asComposeRenderEffect()
