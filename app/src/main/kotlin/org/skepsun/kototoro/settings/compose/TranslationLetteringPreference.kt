package org.skepsun.kototoro.settings.compose

import android.view.View
import android.widget.TextView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.edit
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.reader.translate.domain.ReaderLettering
import org.skepsun.kototoro.reader.translate.domain.ReaderLettering.Align
import org.skepsun.kototoro.reader.translate.domain.ReaderTranslationRenderStyle
import org.skepsun.kototoro.reader.translate.domain.readerLettering

@Composable
internal fun TranslationLetteringPreference(settings: AppSettings) {
    val title = stringResource(R.string.translation_lettering)
    var draft by rememberSaveable { mutableStateOf<String?>(null) }
    SettingsActionPreference(title = title, iconRes = R.drawable.ic_palette) {
        draft = settings.readerLettering
    }
    val style = ReaderLettering.decode(draft ?: return)
    val compact by settings.observeAsState(AppSettings.KEY_READER_TRANSLATION_RENDER_STYLE) {
        ReaderTranslationRenderStyle.fromPreference(readerTranslationRenderStyle) ==
            ReaderTranslationRenderStyle.COMPACT_OVERLAY
    }
    val sample = if (settings.readerTranslationTargetLanguage.startsWith("ar")) {
        "لننطلق معًا!"
    } else {
        stringResource(R.string.translation_lettering_sample)
    }
    AlertDialog(
        onDismissRequest = { draft = null },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AndroidView(
                    factory = { TextView(it) },
                    modifier = Modifier.fillMaxWidth(),
                    update = { view ->
                        view.text = sample
                        view.typeface = style.typeface()
                        view.textSize = style.scale(20f)
                        view.setTextColor(style.ink.color(compact))
                        view.setBackgroundColor(if (compact) 0xff303030.toInt() else 0xfffafafa.toInt())
                        view.textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                        view.textAlignment = when (style.align) {
                            Align.START -> View.TEXT_ALIGNMENT_TEXT_START
                            Align.END -> View.TEXT_ALIGNMENT_TEXT_END
                            else -> View.TEXT_ALIGNMENT_CENTER
                        }
                        val padding = (12 * view.resources.displayMetrics.density).toInt()
                        view.setPadding(padding, padding, padding, padding)
                    },
                )
                SettingsChoicePreference(
                    title = stringResource(R.string.novel_font),
                    value = style.font,
                    options = listOf(
                        SettingsChoiceOption(ReaderLettering.Font.SANS, stringResource(R.string.novel_reader_font_system_sans)),
                        SettingsChoiceOption(ReaderLettering.Font.SERIF, stringResource(R.string.novel_reader_font_system_serif)),
                        SettingsChoiceOption(ReaderLettering.Font.CURSIVE, stringResource(R.string.novel_reader_font_system_cursive)),
                        SettingsChoiceOption(ReaderLettering.Font.MONO, stringResource(R.string.novel_reader_font_system_monospace)),
                    ),
                    onValueChange = { draft = style.copy(font = it).encode() },
                )
                SettingsSliderPreference(
                    title = stringResource(R.string.reader_font_size),
                    value = style.percent,
                    valueRange = 70..150,
                    step = 5,
                    valueText = { "$it%" },
                    onValueChange = { draft = style.copy(percent = it).encode() },
                )
                SettingsSwitchPreference(
                    title = stringResource(R.string.translation_lettering_bold),
                    checked = style.bold,
                    onCheckedChange = { draft = style.copy(bold = it).encode() },
                )
                SettingsChoicePreference(
                    title = stringResource(R.string.translation_lettering_ink),
                    value = style.ink,
                    options = ReaderLettering.Ink.entries.zip(
                        stringArrayResource(R.array.translation_lettering_inks).asList(),
                    ) { value, label -> SettingsChoiceOption(value, label) },
                    onValueChange = { draft = style.copy(ink = it).encode() },
                )
                SettingsChoicePreference(
                    title = stringResource(R.string.translation_lettering_align),
                    value = style.align,
                    options = Align.entries.zip(
                        stringArrayResource(R.array.translation_lettering_alignments).asList(),
                    ) { value, label -> SettingsChoiceOption(value, label) },
                    onValueChange = { draft = style.copy(align = it).encode() },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                settings.prefs.edit { putString(ReaderLettering.KEY, style.encode()) }
                draft = null
            }) { Text(stringResource(R.string.apply)) }
        },
        dismissButton = {
            TextButton(onClick = { draft = null }) { Text(stringResource(R.string.cancel)) }
        },
    )
}
