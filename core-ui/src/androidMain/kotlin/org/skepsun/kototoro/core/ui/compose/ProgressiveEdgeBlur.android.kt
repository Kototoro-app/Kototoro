package org.skepsun.kototoro.core.ui.compose

import com.kyant.backdrop.isRuntimeShaderSupported

internal actual fun supportsVariableBlurRadius(): Boolean = isRuntimeShaderSupported()
