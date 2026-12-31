package org.skepsun.kototoro.desktop.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import org.skepsun.kototoro.explore.ui.model.SourceTag
import java.util.concurrent.ConcurrentHashMap

/** The artwork a screen falls back to when a name does not match a packaged icon. */
internal const val DesktopFallbackIcon: String = "icons/ic_source_builtin.svg"

/**
 * The desktop artwork for a source tag: generated Android vectors, or the packaged Legado bitmap mask. A tag without artwork of its own uses the built-in icon instead of asking for a
 * file that was never generated.
 */
internal fun SourceTag.desktopIconName(): String = when (this) {
    SourceTag.LEGADO -> "icons/ic_source_legado_mask.png"
    SourceTag.PINNED -> DesktopFallbackIcon
    else -> "icons/ic_source_$id.svg"
}

private object DesktopIconClasspath

private val iconAvailability = ConcurrentHashMap<String, Boolean>()

/** Whether the desktop classpath carries [name], looked up the way `painterResource(String)` looks it up. */
internal fun desktopIconExists(name: String): Boolean = iconAvailability.getOrPut(name) {
    runCatching {
        // Mirror how Compose resolves a classpath painter: the context loader first, then this module's own.
        val resource = Thread.currentThread().contextClassLoader?.getResource(name)
            ?: DesktopIconClasspath::class.java.classLoader?.getResource(name)
        resource != null
    }.getOrDefault(false)
}

/** Pure resolver: keeps [name] when [exists] accepts it, else hands back the fallback artwork. */
internal fun resolveDesktopIcon(name: String, exists: (String) -> Boolean = ::desktopIconExists): String =
    if (exists(name)) name else DesktopFallbackIcon

/** `painterResource(name)` with a fallback: a renamed or unshipped asset degrades instead of crashing the screen. */
@Composable
internal fun rememberDesktopPainter(name: String): Painter = painterResource(resolveDesktopIcon(name))
