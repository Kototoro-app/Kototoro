package org.skepsun.kototoro.desktop.app

import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.produceState
import androidx.compose.runtime.State
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.ui.text.LocalUiStrings
import org.skepsun.kototoro.core.ui.theme.*
import org.skepsun.kototoro.core.ui.topbar.bleedEnd
import java.util.concurrent.TimeUnit

/** The label is resolved per access, so a language switch relabels the buttons without a restart. */
enum class DesktopAppearance {
    SYSTEM, LIGHT, DARK;

    val title: String get() = when (this) {
        SYSTEM -> desktopText("appearance.system")
        LIGHT -> desktopText("appearance.light")
        DARK -> desktopText("appearance.dark")
    }
}

enum class DesktopInterfaceStyle {
    MATERIAL, IOS;

    val title: String get() = when (this) {
        MATERIAL -> desktopText("interfaceStyle.material")
        IOS -> desktopText("interfaceStyle.glass")
    }
}

internal val LocalDesktopInterfaceStyle = staticCompositionLocalOf { DesktopInterfaceStyle.MATERIAL }

internal val LocalDesktopWindowWidth = staticCompositionLocalOf { 0.dp }

/**
 * Draws this layer `DesktopRailReservedWidth` wider than its parent, into the strip the desktop host reserves for
 * the floating rail. Fixed bars use it so they still end on the window's edge while scrolling content keeps the
 * inset. See [bleedEnd] for the clipping and overflow rules; never wrap this chain in a clipping container.
 */
internal fun Modifier.desktopRailBleed(): Modifier = bleedEnd(DesktopRailReservedWidth)

/** Material 3 has no `isLight`, and every dark/light branch here wants the chosen appearance, not a luminance guess. */
internal val LocalDesktopDark = staticCompositionLocalOf { false }

internal val Accent: Color @Composable get() = MaterialTheme.colorScheme.primary
internal val Canvas: Color @Composable get() = MaterialTheme.colorScheme.background
internal val Ink: Color @Composable get() = MaterialTheme.colorScheme.onSurface
internal val Muted: Color @Composable get() = MaterialTheme.colorScheme.onSurface.copy(alpha = .7f)

/** Android's `R.color.warning` (#E65100), lifted for dark surfaces so the warn-list tint stays readable. */
internal val Warn: Color @Composable get() = if (LocalDesktopDark.current) Color(0xFFFFB74D) else Color(0xFFE65100)

private const val PersonalizeKey = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize"
private const val AccentKey = "HKCU\\Software\\Microsoft\\Windows\\DWM"

private val RegistryHexValue = Regex("0x([0-9a-fA-F]+)")

/**
 * Reads a REG_DWORD from the registry through `reg query`, because jna-platform is not a desktop dependency.
 * Any failure, timeout or unparseable output yields null, so callers fall back to their defaults.
 */
private fun registryInt(path: String, name: String): Int? = runCatching {
    val process = ProcessBuilder("reg", "query", path, "/v", name)
        .redirectErrorStream(true)
        .start()
    val finished = process.waitFor(3, TimeUnit.SECONDS)
    if (!finished) {
        process.destroyForcibly()
        return@runCatching null
    }
    val output = process.inputStream.bufferedReader().use { it.readText() }
    if (process.exitValue() != 0) return@runCatching null
    RegistryHexValue.find(output)?.groupValues?.get(1)?.toLongOrNull(16)?.toInt()
}.getOrNull()

private val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

private val initialLightThemeValue by lazy { registryInt(PersonalizeKey, "AppsUseLightTheme") }
private val initialAccentValue by lazy { registryInt(AccentKey, "AccentColor") }

/**
 * A Windows registry value that follows system changes. Only the first read blocks composition; `reg query` then
 * runs off the UI thread.
 */
@Composable
private fun registryState(path: String, name: String, initial: () -> Int?): State<Int?> =
    produceState(remember { initial() }, path, name) {
        while (true) {
            delay(RegistryPollMillis)
            value = withContext(Dispatchers.IO) { registryInt(path, name) }
        }
    }

private const val RegistryPollMillis = 5_000L

@Composable
internal fun resolveDark(mode: DesktopAppearance): Boolean = when (mode) {
    DesktopAppearance.SYSTEM -> if (isWindows) {
        registryState(PersonalizeKey, "AppsUseLightTheme") { initialLightThemeValue }.value == 0
    } else {
        isSystemInDarkTheme()
    }
    DesktopAppearance.LIGHT -> false
    DesktopAppearance.DARK -> true
}

@Composable
internal fun systemAccentColor(): Color? {
    if (!isWindows) return null
    val value = registryState(AccentKey, "AccentColor") { initialAccentValue }.value ?: return null
    val red = value and 0xFF
    val green = (value shr 8) and 0xFF
    val blue = (value shr 16) and 0xFF
    return Color(0xFF000000.toInt() or (red shl 16) or (green shl 8) or blue)
}

@Composable
internal fun DesktopAppearance.isDark(): Boolean = resolveDark(this)

/**
 * Steps one scheme colour toward another. Material only fills the tone map for roles the scheme names; every other
 * role keeps its purple-grey baseline, which left the lower home shelves (the quick tiles, the navigation panel and
 * the cover placeholders) off the page's blue-grey family. [desktopColorScheme] derives those roles from the palette
 * itself instead, the way Android's theme falls back to `surface` for containers its theme does not define.
 */
private fun Color.toward(other: Color, fraction: Float): Color = lerp(this, other, fraction)

/** The window frame (DesktopWindowChrome) resolves the scheme outside the theme's own composition. */
@Composable
internal fun desktopColorScheme(dark: Boolean, dynamicColor: Boolean = false): ColorScheme {
    val background = if (dark) Color(0xFF10131B) else Color(0xFFFFF8FF)
    val surface = if (dark) Color(0xFF242733) else Color(0xFFFCF9FF)
    val onSurface = if (dark) Color(0xFFE8E6EF) else Color(0xFF1C1B20)
    // Android's iOS primary is #007AFF. The darker blue keeps small desktop labels legible on light surfaces.
    val palettePrimary = if (dark) Color(0xFFA9C7FF) else Color(0xFF0066D6)
    val secondary = if (dark) Color(0xFF82D3EB) else Color(0xFF007C9E)
    val accent = if (dynamicColor) systemAccentColor() else null
    val primary = accent ?: palettePrimary
    val onSecondary = if (dark) Color(0xFF003441) else Color.Black
    // The palette carries no tertiary. It stays the midpoint of the two accents, because it is a foreground role
    // (captions, icons, star marks) and a dark steel tone lost that contrast; the third tile is separated through
    // its container below instead, which keeps the accent itself readable.
    val tertiary = palettePrimary.toward(secondary, .5f)
    val onPrimary = when {
        accent != null -> if (accent.luminance() > .5f) Color.Black else Color.White
        dark -> Color(0xFF003062)
        else -> Color.White
    }
    // Tonal containers: steps between this palette's own background and surface colours, never Material's baseline.
    val surfaceContainerLowest = background
    val surfaceContainerLow = if (dark) background.toward(surface, .40f) else background.toward(onSurface, .03f)
    val surfaceContainer = if (dark) background.toward(surface, .70f) else background.toward(onSurface, .055f)
    val surfaceContainerHigh = if (dark) surface.toward(onSurface, .05f) else background.toward(onSurface, .08f)
    val surfaceContainerHighest = if (dark) surface.toward(onSurface, .10f) else background.toward(onSurface, .105f)
    val onVariant = if (dark) onSurface.toward(background, .22f) else onSurface.toward(background, .28f)
    val outline = onSurface.toward(background, .45f)
    val outlineVariant = if (dark) onSurface.toward(background, .72f) else onSurface.toward(background, .78f)
    val primaryContainer = if (dark) surface.toward(primary, .16f) else background.toward(primary, .16f)
    val secondaryContainer = if (dark) surface.toward(secondary, .16f) else background.toward(secondary, .20f)
    // The tertiary container takes a deeper step than the secondary one so the two tiles stay apart (dE 0.057 dark,
    // 0.025 light in Oklab) while the accent itself stays a light foreground tone.
    val tertiaryContainer = if (dark) surface.toward(tertiary, .26f) else background.toward(tertiary, .24f)
    // The on-colours are the container's opposite: a light tone in the dark scheme (from onSurface, the palette's
    // light family), the accent itself in the light one. Painting them toward the background left ~1.4:1 in the
    // dark scheme; the container pairs now measure 6.43-7.65:1 (dark) and 6.68-7.78:1 (light).
    val onPrimaryContainer = if (dark) primary.toward(onSurface, .58f) else primary.toward(onSurface, .45f)
    val onSecondaryContainer = if (dark) secondary.toward(onSurface, .58f) else secondary.toward(onSurface, .45f)
    val onTertiaryContainer = if (dark) tertiary.toward(onSurface, .78f) else tertiary.toward(onSurface, .60f)
    return if (dark) darkColorScheme(
        primary = primary, onPrimary = onPrimary,
        primaryContainer = primaryContainer, onPrimaryContainer = onPrimaryContainer,
        secondary = secondary, onSecondary = onSecondary,
        secondaryContainer = secondaryContainer, onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary, onTertiary = Color(0xFF003441),
        tertiaryContainer = tertiaryContainer, onTertiaryContainer = onTertiaryContainer,
        background = background, onBackground = onSurface,
        surface = surface, onSurface = onSurface,
        surfaceVariant = surface.toward(onSurface, .12f), onSurfaceVariant = onVariant,
        surfaceDim = background, surfaceBright = surface.toward(onSurface, .14f),
        surfaceContainerLowest = surfaceContainerLowest, surfaceContainerLow = surfaceContainerLow,
        surfaceContainer = surfaceContainer, surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest,
        outline = outline, outlineVariant = outlineVariant,
    ) else lightColorScheme(
        primary = primary, onPrimary = onPrimary,
        primaryContainer = primaryContainer, onPrimaryContainer = onPrimaryContainer,
        secondary = secondary, onSecondary = onSecondary,
        secondaryContainer = secondaryContainer, onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary, onTertiary = Color.White,
        tertiaryContainer = tertiaryContainer, onTertiaryContainer = onTertiaryContainer,
        background = background, onBackground = onSurface,
        surface = surface, onSurface = onSurface,
        surfaceVariant = surface.toward(onSurface, .10f), onSurfaceVariant = onVariant,
        surfaceDim = background.toward(onSurface, .14f), surfaceBright = background,
        surfaceContainerLowest = surfaceContainerLowest, surfaceContainerLow = surfaceContainerLow,
        surfaceContainer = surfaceContainer, surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest,
        outline = outline, outlineVariant = outlineVariant,
    )
}

/**
 * The ground behind an iOS glass panel. The glass controls are tinted by their own chrome colour, but the panel they
 * float over is recorded into their backdrop, so it has to keep the tone the glass style was tuned against (Material's
 * own container tone) instead of following the palette-derived containers the Material branch now uses.
 */
@Composable
internal fun iosGlassPanelColor(): Color {
    val dark = LocalDesktopDark.current
    return remember(dark) {
        (if (dark) darkColorScheme() else lightColorScheme()).surfaceContainer
    }
}

/** Shared Android colour scheme, typography and shapes, so desktop screens and core-ui components agree. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun DesktopTheme(appearance: DesktopAppearance = DesktopAppearance.SYSTEM,
    interfaceStyle: DesktopInterfaceStyle = DesktopInterfaceStyle.MATERIAL, content: @Composable () -> Unit) {
    val dark = resolveDark(appearance)
    val colorScheme = desktopColorScheme(dark, dynamicColor = appearance == DesktopAppearance.SYSTEM)
    val typography = kototoroTypography(isExpressiveStyle = true, defaultFontFamily = null)
    val tokens = if (interfaceStyle == DesktopInterfaceStyle.IOS) InterfaceStyleTokens.Ios
        else InterfaceStyleTokens.Material3Expressive
    val shapes = kototoroShapes(tokens)
    val body: @Composable () -> Unit = {
        CompositionLocalProvider(LocalContentColor provides colorScheme.onSurface,
            LocalDesktopDark provides dark,
            LocalDesktopInterfaceStyle provides interfaceStyle, LocalInterfaceStyleTokens provides tokens,
            // The shared components' style switches: the desktop's Material style is Android's Expressive one.
            org.skepsun.kototoro.core.ui.theme.LocalIsIosInterfaceStyle provides
                (interfaceStyle == DesktopInterfaceStyle.IOS),
            org.skepsun.kototoro.core.ui.theme.LocalMaterialExpressiveComponentsEnabled provides
                (interfaceStyle == DesktopInterfaceStyle.MATERIAL),
            // Android's own catalog for the screens both hosts share (see DesktopUiStrings).
            LocalUiStrings provides DesktopUiStrings, content = content)
    }
    // Android's root: the Expressive style renders through the Expressive theme and its springier motion scheme.
    if (interfaceStyle == DesktopInterfaceStyle.MATERIAL) {
        MaterialExpressiveTheme(colorScheme = colorScheme, motionScheme = remember { MotionScheme.expressive() },
            shapes = shapes, typography = typography, content = body)
    } else {
        MaterialTheme(colorScheme = colorScheme, typography = typography, shapes = shapes, content = body)
    }
}

/** A quiet, theme-derived wash like the Android shelf; all content and controls retain stable surface colours. */
@Composable
internal fun desktopCanvasBrush(): Brush = Brush.verticalGradient(listOf(
    MaterialTheme.colorScheme.secondary.copy(alpha = if (LocalDesktopDark.current) .04f else .08f),
    Canvas,
), endY = 420f)

@Composable
internal fun DesktopSearchField(value: String, onValueChange: (String) -> Unit, placeholder: String,
    modifier: Modifier = Modifier, enabled: Boolean = true, tag: String? = null, onCard: Boolean = false,
    autofocus: Boolean = false) {
    val height = LocalInterfaceStyleTokens.current.topBarButtonSize
    val shape = RoundedCornerShape(percent = 50)
    org.skepsun.kototoro.core.ui.settings.SettingsSearchField(
        query = value, onQueryChange = onValueChange, placeholder = placeholder, enabled = enabled,
        modifier = modifier, height = height, autofocus = autofocus,
        inputModifier = if (tag != null) Modifier.testTag(tag) else Modifier,
        surface = { bounds, content ->
            if (onCard) DesktopOutlinedControlSurface(bounds, shape) { content() }
            else DesktopControlSurface(bounds, shape) { content() }
        },
    )
}
