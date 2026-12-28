package org.skepsun.kototoro.core.ui.theme

import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.googlefonts.Font
import androidx.compose.ui.text.googlefonts.GoogleFont
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.google.android.material.color.DynamicColors
import dagger.hilt.android.EntryPointAccessors
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.AppFontPreset
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.util.ext.findActivity
import org.skepsun.kototoro.core.util.ext.getThemeColor
import org.skepsun.kototoro.core.ui.BaseActivityEntryPoint
import org.skepsun.kototoro.core.ui.compose.ContentSourceResolutionProvider
import org.skepsun.kototoro.core.ui.compose.ProvideComposeRipple
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy
import org.skepsun.kototoro.core.ui.progress.LocalProgressIndicatorStyle
import org.skepsun.kototoro.core.ui.progress.ProgressIndicatorStyle
import org.skepsun.kototoro.core.ui.text.rememberAndroidUiStrings
import org.skepsun.kototoro.core.ui.text.LocalUiStrings

import androidx.compose.ui.unit.dp

import org.skepsun.kototoro.core.prefs.BackgroundStyle
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.normalized

val LocalInterfaceStyle = staticCompositionLocalOf { InterfaceStyle.MATERIAL_3_EXPRESSIVE }
val LocalBackgroundStyle = staticCompositionLocalOf { BackgroundStyle.DEFAULT }
val LocalAmoledTheme = staticCompositionLocalOf { false }

internal object AmoledSurfaceColors {
    val background: Color = Color.Black
    val containerLowest: Color = Color.Black
    val containerLow: Color = Color(0xFF121212)
    val container: Color = Color(0xFF1A1A1A)
    val containerHigh: Color = Color(0xFF222222)
    val containerHighest: Color = Color(0xFF2A2A2A)
    val variant: Color = Color(0xFF242424)
    val bright: Color = Color(0xFF303030)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun KototoroTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    cornerRadius: Int = -1,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val settings = remember(appContext) { AppSettings(appContext) }
    // Android's catalog for the screens both hosts share (see core.ui.text.UiStrings).
    val uiStrings = rememberAndroidUiStrings()
    val isPureEdition = EditionProfile.isPure
    val observedThemeMode by settings.observeAsState(AppSettings.KEY_THEME) {
        theme
    }
    val effectiveDarkTheme = if (isPureEdition) {
        when (observedThemeMode) {
            AppCompatDelegate.MODE_NIGHT_YES -> true
            AppCompatDelegate.MODE_NIGHT_NO -> false
            else -> darkTheme
        }
    } else {
        darkTheme
    }
    val isAmoledTheme by settings.observeAsState(AppSettings.KEY_THEME_AMOLED) {
        isAmoledTheme
    }
    val loadingCircleStyle by settings.observeAsState(AppSettings.KEY_LOADING_CIRCLE_STYLE) {
        loadingCircleStyle
    }
    val effectiveAmoledTheme = effectiveDarkTheme && isAmoledTheme

    if (isPureEdition) {
        SideEffect {
            val activity = context.findActivity()
            val window = activity?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !effectiveDarkTheme
                controller.isAppearanceLightNavigationBars = !effectiveDarkTheme
            }
        }
    }

    val resolvedTheme = if (isPureEdition) {
        val configuration = LocalConfiguration.current
        val pureSeedColorKey by settings.observeAsState(AppSettings.KEY_PURE_SEED_COLOR) {
            pureSeedColorKey
        }
        val pureColorScheme = remember(
            context,
            configuration,
            effectiveDarkTheme,
            pureSeedColorKey,
            effectiveAmoledTheme,
        ) {
            val palette = resolvePureSeedPalette(pureSeedColorKey)
            val dynamicWallpaperSeed = if (palette.isDynamicWallpaper) {
                context.resolveDynamicWallpaperSeedColor()
            } else {
                null
            }
            buildMaterialKolorScheme(
                seedColor = palette.resolvedSeedColor(dynamicWallpaperSeed),
                darkTheme = effectiveDarkTheme,
                isAmoled = effectiveAmoledTheme,
                expressive = true,
            )
        }
        // Pure edition always uses the system font directly: zero GoogleFont provider,
        // online font loader, or async font produceState recomposition jitter.
        ResolvedKototoroTheme(
            interfaceStyle = InterfaceStyle.MATERIAL_3_EXPRESSIVE,
            expressiveComponents = true,
            backgroundStyle = BackgroundStyle.DEFAULT,
            colorScheme = pureColorScheme,
            fontFamily = null,
        )
    } else {
        val observedInterfaceStyle by settings.observeAsState(AppSettings.KEY_INTERFACE_STYLE) {
            interfaceStyle
        }
        val normalizedInterfaceStyle = observedInterfaceStyle.normalized()
        val isExpressive = normalizedInterfaceStyle == InterfaceStyle.MATERIAL_3_EXPRESSIVE
        val appFontPreset by settings.observeAsState(AppSettings.KEY_APP_FONT_PRESET) {
            appFontPreset
        }
        val expressiveAppFontPreset by settings.observeAsState(AppSettings.KEY_EXPRESSIVE_APP_FONT_PRESET) {
            expressiveAppFontPreset
        }
        val selectedBackgroundStyle by settings.observeAsState(AppSettings.KEY_BACKGROUND_STYLE) {
            backgroundStyle
        }
        val normalizedBackgroundStyle = selectedBackgroundStyle.normalized()
        val selectedColorScheme by settings.observeAsState(AppSettings.KEY_COLOR_THEME) {
            colorScheme
        }
        val standardColorScheme = remember(
            context,
            darkTheme,
            dynamicColor,
            normalizedBackgroundStyle,
            normalizedInterfaceStyle,
            selectedColorScheme,
            effectiveAmoledTheme,
        ) {
            // Inside a ModalBottomSheet/Dialog the context is the dialog's theme wrapper, whose
            // android:Theme.DeviceDefault.Dialog parent overrides android:colorBackground but not the
            // app's colorOn* attrs (#772: dark text on a dark sheet). Resolve against the activity theme.
            (context.findActivity() ?: context).resolveComposeColorScheme(
                darkTheme = darkTheme,
                backgroundStyle = normalizedBackgroundStyle,
                isAmoledTheme = effectiveAmoledTheme,
            )
        }
        val activeFontPreset = if (normalizedInterfaceStyle == InterfaceStyle.IOS || isExpressive) {
            expressiveAppFontPreset
        } else {
            appFontPreset
        }
        val googleFontProvider = remember {
            GoogleFont.Provider(
                providerAuthority = "com.google.android.gms.fonts",
                providerPackage = "com.google.android.gms",
                certificates = R.array.com_google_android_gms_fonts_certs,
            )
        }
        val onlineFontLoader = remember(appContext) {
            EntryPointAccessors.fromApplication<BaseActivityEntryPoint>(appContext).onlineFontLoader
        }
        val resolvedFontFamily by produceState<FontFamily?>(initialValue = null, activeFontPreset) {
            value = activeFontPreset.toFontFamily(
                provider = googleFontProvider,
                onlineFontLoader = onlineFontLoader,
            )
        }
        ResolvedKototoroTheme(
            interfaceStyle = normalizedInterfaceStyle,
            expressiveComponents = isExpressive,
            backgroundStyle = normalizedBackgroundStyle,
            colorScheme = standardColorScheme,
            fontFamily = resolvedFontFamily,
        )
    }

    val effectiveInterfaceStyle = resolvedTheme.interfaceStyle
    val expressiveComponents = resolvedTheme.expressiveComponents
    val backgroundStyle = resolvedTheme.backgroundStyle
    val colorScheme = resolvedTheme.colorScheme
    val fontFamily = resolvedTheme.fontFamily

    val styleTokens = effectiveInterfaceStyle.tokens()
    val stylePolicy = remember(effectiveInterfaceStyle) { InterfaceStylePolicy.from(effectiveInterfaceStyle) }
    val radius = when {
        cornerRadius != -1 -> cornerRadius.dp
        else -> styleTokens.groupCornerRadius
    }
    val shapes = kototoroShapes(styleTokens, radius)
    val typography = remember(effectiveInterfaceStyle, fontFamily) {
        kototoroTypography(
            isExpressiveStyle = expressiveComponents,
            defaultFontFamily = fontFamily,
        )
    }

    CompositionLocalProvider(
        LocalUiEditionPolicy provides EditionProfile.uiPolicy,
        LocalMaterialExpressiveComponentsEnabled provides expressiveComponents,
        LocalProgressIndicatorStyle provides ProgressIndicatorStyle.valueOf(loadingCircleStyle.name),
        LocalUiStrings provides uiStrings,
        LocalInterfaceStyle provides effectiveInterfaceStyle,
        LocalInterfaceStyleTokens provides styleTokens,
        LocalInterfaceStylePolicy provides stylePolicy,
        LocalMotionStyle provides stylePolicy.motionStyle,
        LocalSurfaceStyle provides stylePolicy.surfaceStyle,
        LocalBackgroundStyle provides backgroundStyle,
        LocalIsIosInterfaceStyle provides (effectiveInterfaceStyle == InterfaceStyle.IOS),
        LocalArtworkBackdrop provides backgroundStyle.artworkBackdrop,
        org.skepsun.kototoro.settings.compose.LocalSettingsDialogRenderer provides { content ->
            org.skepsun.kototoro.settings.compose.AndroidPreferenceDialog(content)
        },
        org.skepsun.kototoro.settings.compose.LocalSettingsIconResolver provides { id ->
            org.skepsun.kototoro.core.ui.compose.rememberSafePainter(id)
        },
        LocalAmoledTheme provides effectiveAmoledTheme,
        org.skepsun.kototoro.reader.ui.compose.panel.LocalReaderPanelGlass provides
            org.skepsun.kototoro.reader.ui.compose.panel.AndroidReaderPanelGlass,
        org.skepsun.kototoro.reader.ui.compose.design.LocalReaderChromeSurfaces provides
            org.skepsun.kototoro.reader.ui.compose.panel.AndroidReaderChromeSurfaces,
        org.skepsun.kototoro.reader.ui.compose.design.LocalReaderChromeControlIndication provides { contentColor ->
            org.skepsun.kototoro.core.ui.glass.rememberGlassControlPressIndication(
                componentRole = org.skepsun.kototoro.core.ui.glass.GlassComponentRole.PillControl,
                color = contentColor,
            )
        },
    ) {
        ContentSourceResolutionProvider {
            // Phase D: Material renders through the official MaterialExpressiveTheme when the
            // expressive style is active; iOS keeps the classic MaterialTheme (glass chrome does not
            // consume expressive shapes/motion). Both receive the same Kototoro color/typography.
            if (expressiveComponents) {
                MaterialExpressiveTheme(
                    colorScheme = colorScheme,
                    motionScheme = remember(expressiveComponents) { MotionScheme.expressive() },
                    shapes = shapes,
                    typography = typography,
                    content = { ProvideComposeRipple(content) },
                )
            } else {
                MaterialTheme(
                    colorScheme = colorScheme,
                    shapes = shapes,
                    typography = typography,
                    content = { ProvideComposeRipple(content) },
                )
            }
        }
    }
}

private data class ResolvedKototoroTheme(
    val interfaceStyle: InterfaceStyle,
    val expressiveComponents: Boolean,
    val backgroundStyle: BackgroundStyle,
    val colorScheme: ColorScheme,
    val fontFamily: FontFamily?,
)

private fun resolvePureSeedPalette(rawKey: String?): PureSeedPalette {
    if (rawKey.isNullOrBlank()) return PureSeedPalette.Default
    return PureSeedPalette.entries.firstOrNull {
        it.key.equals(rawKey, ignoreCase = true) || it.name.equals(rawKey, ignoreCase = true)
    } ?: PureSeedPalette.Default
}

private fun android.content.Context.resolveDynamicWallpaperSeedColor(): Color? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !DynamicColors.isDynamicColorAvailable()) {
        return null
    }
    return runCatching {
        Color(ContextCompat.getColor(this, android.R.color.system_accent1_500))
    }.getOrNull()
}

private suspend fun AppFontPreset.toFontFamily(
    provider: GoogleFont.Provider,
    onlineFontLoader: OnlineFontLoader,
): FontFamily? {
    val fontName = when (this) {
        AppFontPreset.ALIMAMA_FANG_YUAN_TI_VF -> return onlineFontLoader.load(OnlineFontPreset.ALIMAMA_FANG_YUAN_TI_VF)
        AppFontPreset.SARASA_GOTHIC -> return onlineFontLoader.load(OnlineFontPreset.SARASA_GOTHIC)
        AppFontPreset.LXGW_WENKAI -> return onlineFontLoader.load(OnlineFontPreset.LXGW_WENKAI)
        AppFontPreset.NOTO_SANS_CJK_SC -> return onlineFontLoader.load(OnlineFontPreset.NOTO_SANS_CJK_SC)
        AppFontPreset.SOURCE_HAN_SERIF_SC -> return onlineFontLoader.load(OnlineFontPreset.SOURCE_HAN_SERIF_SC)
        AppFontPreset.GEN_RYU_MIN_TW_S2T -> return onlineFontLoader.load(OnlineFontPreset.GEN_RYU_MIN_TW_S2T)
        AppFontPreset.KAI_GEN_GOTHIC_TW_S2T -> return onlineFontLoader.load(OnlineFontPreset.KAI_GEN_GOTHIC_TW_S2T)
        AppFontPreset.SYSTEM -> return null
        AppFontPreset.ROBOTO -> "Roboto"
        AppFontPreset.ROBOTO_FLEX -> "Roboto Flex"
        AppFontPreset.GOOGLE_SANS -> "Google Sans"
        AppFontPreset.NOTO_SANS -> "Noto Sans"
        AppFontPreset.INTER -> "Inter"
    }
    return FontFamily(Font(googleFont = GoogleFont(fontName), fontProvider = provider))
}

private fun android.content.Context.resolveComposeColorScheme(
    darkTheme: Boolean,
    backgroundStyle: BackgroundStyle,
    isAmoledTheme: Boolean,
): ColorScheme {
    val background = themeColor(android.R.attr.colorBackground)
    val surface = themeColorByName("colorSurface", background)
    val primary = themeColorByName("colorPrimary")
    val surfaceVariant = themeColorByName("colorSurfaceVariant", surface)
    val surfaceContainer = themeColorByName("colorSurfaceContainer", surface)
    val surfaceContainerHigh = themeColorByName("colorSurfaceContainerHigh", surfaceContainer)

    val baseCommon = ThemeColorSnapshot(
        primary = primary,
        onPrimary = themeColorByName("colorOnPrimary"),
        primaryContainer = themeColorByName("colorPrimaryContainer", primary),
        onPrimaryContainer = themeColorByName("colorOnPrimaryContainer"),
        inversePrimary = themeColorByName("colorPrimaryInverse", primary),
        secondary = themeColorByName("colorSecondary"),
        onSecondary = themeColorByName("colorOnSecondary"),
        secondaryContainer = themeColorByName("colorSecondaryContainer"),
        onSecondaryContainer = themeColorByName("colorOnSecondaryContainer"),
        tertiary = themeColorByName("colorTertiary"),
        onTertiary = themeColorByName("colorOnTertiary"),
        tertiaryContainer = themeColorByName("colorTertiaryContainer"),
        onTertiaryContainer = themeColorByName("colorOnTertiaryContainer"),
        background = background,
        onBackground = themeColorByName("colorOnBackground"),
        surface = surface,
        onSurface = themeColorByName("colorOnSurface"),
        surfaceVariant = surfaceVariant,
        onSurfaceVariant = themeColorByName("colorOnSurfaceVariant"),
        inverseSurface = themeColorByName("colorSurfaceInverse", background),
        inverseOnSurface = themeColorByName("colorOnSurfaceInverse"),
        error = themeColorByName("colorError"),
        onError = themeColorByName("colorOnError"),
        errorContainer = themeColorByName("colorErrorContainer"),
        onErrorContainer = themeColorByName("colorOnErrorContainer"),
        outline = themeColorByName("colorOutline"),
        outlineVariant = themeColorByName("colorOutlineVariant"),
        surfaceBright = themeColorByName("colorSurfaceBright", surface),
        surfaceDim = themeColorByName("colorSurfaceDim", surface),
        surfaceContainerLowest = themeColorByName("colorSurfaceContainerLowest", surface),
        surfaceContainerLow = themeColorByName("colorSurfaceContainerLow", surface),
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = themeColorByName("colorSurfaceContainerHighest", surfaceContainerHigh),
    )
    val common = baseCommon

    val isArtworkBlur = backgroundStyle.usesArtworkBackdrop
    return if (darkTheme) {
        val onBackground = if (isArtworkBlur) Color.White else common.onBackground
        val onSurface = if (isArtworkBlur) Color.White else common.onSurface
        val onSurfaceVariant = if (isArtworkBlur) Color(0xFFE4E1E9) else common.onSurfaceVariant
        val useAmoledSurfaces = isAmoledTheme && !isArtworkBlur
        val baseBg = when {
            useAmoledSurfaces -> AmoledSurfaceColors.background
            isArtworkBlur -> Color.Transparent
            else -> common.background
        }
        val baseSurface = when {
            useAmoledSurfaces -> AmoledSurfaceColors.background
            isArtworkBlur -> Color(0xFF0A0A0E).copy(alpha = 0.45f)
            else -> common.surface
        }
        val liftedSurfaceContainerLowest = when {
            useAmoledSurfaces -> AmoledSurfaceColors.containerLowest
            isArtworkBlur -> Color(0xFF121216).copy(alpha = 0.40f)
            else -> common.surfaceContainerLowest
        }
        val liftedSurfaceContainerLow = when {
            useAmoledSurfaces -> AmoledSurfaceColors.containerLow
            isArtworkBlur -> Color(0xFF16161A)
            else -> common.surfaceContainerLow
        }
        val liftedSurfaceContainer = when {
            useAmoledSurfaces -> AmoledSurfaceColors.container
            isArtworkBlur -> Color(0xFF1A1A20).copy(alpha = 0.52f)
            else -> common.surfaceContainer
        }
        val liftedSurfaceContainerHigh = when {
            useAmoledSurfaces -> AmoledSurfaceColors.containerHigh
            isArtworkBlur -> Color(0xFF202026).copy(alpha = 0.86f)
            else -> common.surfaceContainerHigh
        }
        val liftedSurfaceContainerHighest = when {
            useAmoledSurfaces -> AmoledSurfaceColors.containerHighest
            isArtworkBlur -> Color(0xFF26262E).copy(alpha = 0.90f)
            else -> common.surfaceContainerHighest
        }
        val liftedSurfaceVariant = when {
            useAmoledSurfaces -> AmoledSurfaceColors.variant
            isArtworkBlur -> common.surfaceVariant.copy(alpha = 0.52f)
            else -> common.surfaceVariant
        }
        val liftedSurfaceBright = if (useAmoledSurfaces) {
            AmoledSurfaceColors.bright
        } else if (isArtworkBlur) {
            common.surfaceBright.copy(alpha = 0.60f)
        } else {
            common.surfaceBright
        }
        val liftedSurfaceDim = if (useAmoledSurfaces) {
            AmoledSurfaceColors.background
        } else if (isArtworkBlur) {
            common.surfaceDim.copy(alpha = 0.40f)
        } else {
            common.surfaceDim
        }
        val liftedSecondaryContainer = if (isArtworkBlur) {
            common.secondaryContainer.copy(alpha = 0.55f)
        } else {
            common.secondaryContainer
        }
        val resolvedScrim = if (isArtworkBlur) {
            Color(0xCC000000)
        } else {
            Color.Black
        }

        darkColorScheme(
            primary = common.primary,
            onPrimary = common.onPrimary,
            primaryContainer = common.primaryContainer,
            onPrimaryContainer = common.onPrimaryContainer,
            inversePrimary = common.inversePrimary,
            secondary = common.secondary,
            onSecondary = common.onSecondary,
            secondaryContainer = liftedSecondaryContainer,
            onSecondaryContainer = common.onSecondaryContainer,
            tertiary = common.tertiary,
            onTertiary = common.onTertiary,
            tertiaryContainer = common.tertiaryContainer,
            onTertiaryContainer = common.onTertiaryContainer,
            background = baseBg,
            onBackground = onBackground,
            surface = baseSurface,
            onSurface = onSurface,
            surfaceVariant = liftedSurfaceVariant,
            onSurfaceVariant = onSurfaceVariant,
            surfaceTint = common.primary,
            inverseSurface = common.inverseSurface,
            inverseOnSurface = common.inverseOnSurface,
            error = common.error,
            onError = common.onError,
            errorContainer = common.errorContainer,
            onErrorContainer = common.onErrorContainer,
            outline = common.outline,
            outlineVariant = common.outlineVariant,
            scrim = resolvedScrim,
            surfaceBright = liftedSurfaceBright,
            surfaceDim = liftedSurfaceDim,
            surfaceContainerLowest = liftedSurfaceContainerLowest,
            surfaceContainerLow = liftedSurfaceContainerLow,
            surfaceContainer = liftedSurfaceContainer,
            surfaceContainerHigh = liftedSurfaceContainerHigh,
            surfaceContainerHighest = liftedSurfaceContainerHighest,
        )
    } else {
        val lightBg = if (isArtworkBlur) Color.Transparent else common.background
        val lightSurface = if (isArtworkBlur) common.surface.copy(alpha = 0.55f) else common.surface
        val lightSurfaceContainerLowest = if (isArtworkBlur) {
            common.surfaceContainerLowest.copy(alpha = 0.45f)
        } else {
            common.surfaceContainerLowest
        }
        val lightSurfaceContainerLow = common.surfaceContainerLow
        val lightSurfaceContainer = if (isArtworkBlur) {
            common.surfaceContainer.copy(alpha = 0.56f)
        } else {
            common.surfaceContainer
        }
        val lightSurfaceContainerHigh = if (isArtworkBlur) {
            common.surfaceContainerHigh.copy(alpha = 0.86f)
        } else {
            common.surfaceContainerHigh
        }
        val lightSurfaceContainerHighest = if (isArtworkBlur) {
            common.surfaceContainerHighest.copy(alpha = 0.90f)
        } else {
            common.surfaceContainerHighest
        }
        val lightSurfaceVariant = if (isArtworkBlur) {
            common.surfaceVariant.copy(alpha = 0.55f)
        } else {
            common.surfaceVariant
        }
        val lightSecondaryContainer = if (isArtworkBlur) {
            common.secondaryContainer.copy(alpha = 0.60f)
        } else {
            common.secondaryContainer
        }
        val resolvedScrim = if (isArtworkBlur) {
            Color(0xCC000000)
        } else {
            Color.Black
        }

        lightColorScheme(
            primary = common.primary,
            onPrimary = common.onPrimary,
            primaryContainer = common.primaryContainer,
            onPrimaryContainer = common.onPrimaryContainer,
            inversePrimary = common.inversePrimary,
            secondary = common.secondary,
            onSecondary = common.onSecondary,
            secondaryContainer = lightSecondaryContainer,
            onSecondaryContainer = common.onSecondaryContainer,
            tertiary = common.tertiary,
            onTertiary = common.onTertiary,
            tertiaryContainer = common.tertiaryContainer,
            onTertiaryContainer = common.onTertiaryContainer,
            background = lightBg,
            onBackground = common.onBackground,
            surface = lightSurface,
            onSurface = common.onSurface,
            surfaceVariant = lightSurfaceVariant,
            onSurfaceVariant = common.onSurfaceVariant,
            surfaceTint = common.primary,
            inverseSurface = common.inverseSurface,
            inverseOnSurface = common.inverseOnSurface,
            error = common.error,
            onError = common.onError,
            errorContainer = common.errorContainer,
            onErrorContainer = common.onErrorContainer,
            outline = common.outline,
            outlineVariant = common.outlineVariant,
            scrim = resolvedScrim,
            surfaceBright = common.surfaceBright,
            surfaceDim = common.surfaceDim,
            surfaceContainerLowest = lightSurfaceContainerLowest,
            surfaceContainerLow = lightSurfaceContainerLow,
            surfaceContainer = lightSurfaceContainer,
            surfaceContainerHigh = lightSurfaceContainerHigh,
            surfaceContainerHighest = lightSurfaceContainerHighest,
        )
    }
}

private fun android.content.Context.themeColorByName(
    attrName: String,
    fallback: Color = Color.Unspecified,
): Color {
    val attrId = resources.getIdentifier(attrName, "attr", packageName)
        .takeIf { it != 0 }
        ?: resources.getIdentifier(attrName, "attr", "com.google.android.material")

    return if (attrId != 0) {
        themeColor(attrId, fallback)
    } else if (fallback.isSpecified) {
        fallback
    } else {
        Color.Transparent
    }
}

private fun android.content.Context.themeColor(
    attr: Int,
    fallback: Color = Color.Unspecified,
): Color {
    val fallbackArgb = if (fallback.isSpecified) fallback.toArgb() else android.graphics.Color.TRANSPARENT
    return Color(getThemeColor(attr, fallbackArgb))
}

private data class ThemeColorSnapshot(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val inversePrimary: Color,
    val secondary: Color,
    val onSecondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val tertiary: Color,
    val onTertiary: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,
    val background: Color,
    val onBackground: Color,
    val surface: Color,
    val onSurface: Color,
    val surfaceVariant: Color,
    val onSurfaceVariant: Color,
    val inverseSurface: Color,
    val inverseOnSurface: Color,
    val error: Color,
    val onError: Color,
    val errorContainer: Color,
    val onErrorContainer: Color,
    val outline: Color,
    val outlineVariant: Color,
    val surfaceBright: Color,
    val surfaceDim: Color,
    val surfaceContainerLowest: Color,
    val surfaceContainerLow: Color,
    val surfaceContainer: Color,
    val surfaceContainerHigh: Color,
    val surfaceContainerHighest: Color,
)
