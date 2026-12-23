package org.skepsun.kototoro.core.ui.chapters

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import com.kyant.backdrop.RuntimeShader
import com.kyant.backdrop.asAndroidRuntimeShader

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal actual fun chapterBeltRenderEffect(shader: RuntimeShader, contentName: String): RenderEffect =
    android.graphics.RenderEffect
        .createRuntimeShaderEffect(shader.asAndroidRuntimeShader(), contentName)
        .asComposeRenderEffect()

@RequiresApi(Build.VERSION_CODES.S)
internal actual fun chainRenderEffects(outer: RenderEffect, inner: RenderEffect): RenderEffect =
    android.graphics.RenderEffect
        .createChainEffect(outer.asAndroidRenderEffect(), inner.asAndroidRenderEffect())
        .asComposeRenderEffect()
