package org.skepsun.kototoro.core.ui.compose

// Compose Desktop's BlurRadiusSpec currently returns a zero-radius effect even with SkSL support.
internal actual fun supportsVariableBlurRadius(): Boolean = false
