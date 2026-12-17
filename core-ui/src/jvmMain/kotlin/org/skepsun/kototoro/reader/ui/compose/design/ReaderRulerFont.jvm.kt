package org.skepsun.kototoro.reader.ui.compose.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font

@Composable
internal actual fun rememberRulerFontFamily(): FontFamily = remember {
    runCatching {
        FontFamily(Font(resource = RulerFontResourcePath, weight = FontWeight.Normal))
    }.getOrDefault(FontFamily.SansSerif)
}
