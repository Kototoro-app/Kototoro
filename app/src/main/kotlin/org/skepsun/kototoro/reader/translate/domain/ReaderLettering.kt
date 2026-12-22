package org.skepsun.kototoro.reader.translate.domain

import android.graphics.Typeface
import android.text.Layout
import org.skepsun.kototoro.core.prefs.AppSettings

internal data class ReaderLettering(
    val font: Font = Font.SANS,
    val ink: Ink = Ink.AUTO,
    val align: Align = Align.AUTO,
    val bold: Boolean = false,
    val percent: Int = 100,
) {
    enum class Font(val family: String) {
        SANS("sans-serif"), SERIF("serif"), CURSIVE("cursive"), MONO("monospace")
    }

    enum class Ink(private val light: Int, private val dark: Int) {
        AUTO(0xffffff, 0), BLUE(0x9bdcff, 0x003e83), RED(0xffb5b1, 0x920022), GREEN(0x96ffbb, 0x00572e);

        fun color(compact: Boolean): Int = (if (compact) light else dark) or 0xff000000.toInt()
    }

    enum class Align { AUTO, START, CENTER, END }

    fun typeface(): Typeface = Typeface.create(font.family, if (bold) Typeface.BOLD else Typeface.NORMAL)

    fun alignment(): Layout.Alignment = when (align) {
        Align.AUTO, Align.START -> Layout.Alignment.ALIGN_NORMAL
        Align.CENTER -> Layout.Alignment.ALIGN_CENTER
        Align.END -> Layout.Alignment.ALIGN_OPPOSITE
    }

    fun offset(freeWidth: Float, rtl: Boolean): Float = when (align) {
        Align.START -> if (rtl) freeWidth else 0f
        Align.END -> if (rtl) 0f else freeWidth
        else -> freeWidth / 2f
    }

    fun scale(size: Float): Float = size * percent / 100f

    fun encode(): String = if (this == DEFAULT) "" else "$font:$ink:$align:$bold:$percent"

    companion object {
        const val KEY = "reader_translation_lettering"
        val DEFAULT = ReaderLettering()

        fun decode(value: String): ReaderLettering {
            if (value.isEmpty()) return DEFAULT
            val fields = value.split(':')
            if (fields.size != 5) return DEFAULT
            return ReaderLettering(
                font = Font.entries.find { it.name == fields[0] } ?: Font.SANS,
                ink = Ink.entries.find { it.name == fields[1] } ?: Ink.AUTO,
                align = Align.entries.find { it.name == fields[2] } ?: Align.AUTO,
                bold = fields[3].toBoolean(),
                percent = fields[4].toIntOrNull()?.coerceIn(70, 150) ?: 100,
            )
        }
    }
}

internal val AppSettings.readerLettering: String
    get() = prefs.getString(ReaderLettering.KEY, "").orEmpty()

internal val AppSettings.readerRenderSignature: String
    get() = readerLettering.let { if (it.isEmpty()) readerTranslationRenderStyle else "$readerTranslationRenderStyle:$it" }
