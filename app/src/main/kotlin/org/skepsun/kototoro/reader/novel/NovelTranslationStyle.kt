package org.skepsun.kototoro.reader.novel

import androidx.annotation.StringRes
import org.skepsun.kototoro.R
import org.skepsun.kototoro.reader.translate.domain.OpenAiPromptOptions

/**
 * How an AI (OpenAI-compatible) translation of a novel reads. Machine translation engines (ML Kit, ONNX) and plain
 * translation APIs have no prompt, so the style only changes chapters translated through a chat model.
 */
enum class NovelTranslationStyle(@StringRes val titleRes: Int, @StringRes val summaryRes: Int) {
    STANDARD(R.string.novel_translation_style_standard, R.string.novel_translation_style_standard_summary),
    NATURAL(R.string.novel_translation_style_natural, R.string.novel_translation_style_natural_summary),
    LITERARY(R.string.novel_translation_style_literary, R.string.novel_translation_style_literary_summary),
    CUSTOM(R.string.novel_translation_style_custom, R.string.novel_translation_style_custom_summary),
}

/**
 * The system prompt and sampling temperature for [style]. Every style ends with the same output rules, because the
 * batch request parses the reply as JSON and the reader maps it back paragraph by paragraph. A blank custom prompt
 * falls back to the standard one.
 */
internal fun novelTranslationPromptOptions(style: NovelTranslationStyle, customPrompt: String): OpenAiPromptOptions {
    val custom = customPrompt.trim()
    val resolved = if (style == NovelTranslationStyle.CUSTOM && custom.isEmpty()) NovelTranslationStyle.STANDARD else style
    val (instructions, temperature) = when (resolved) {
        NovelTranslationStyle.STANDARD -> STANDARD_INSTRUCTIONS to 0.0
        NovelTranslationStyle.NATURAL -> NATURAL_INSTRUCTIONS to 0.3
        NovelTranslationStyle.LITERARY -> LITERARY_INSTRUCTIONS to 0.5
        NovelTranslationStyle.CUSTOM -> custom to 0.3
    }
    return OpenAiPromptOptions(
        systemPrompt = instructions.trim() + "\n\n" + OUTPUT_RULES.trim(),
        temperature = temperature,
        // Standard keeps the cache entries made before styles existed.
        cacheSignature = if (resolved == NovelTranslationStyle.STANDARD) "" else "${resolved.name}:${custom.hashCode()}",
    )
}

private const val STANDARD_INSTRUCTIONS = """
You translate novel text.
Translate faithfully and accurately: keep the original meaning, tone and level of detail, and follow the source
sentences as closely as the target language allows.
Keep names, places and recurring terms consistent.
"""

private const val NATURAL_INSTRUCTIONS = """
You translate novel text into natural, idiomatic, contemporary language, the way a native speaker would actually
write and talk.
Make dialogue sound like real speech; render idioms, slang, interjections and forms of address with natural
equivalents instead of literal wording.
Keep the meaning, tone and each character's voice; do not add, drop or summarise content.
Keep names, places and recurring terms consistent.
"""

private const val LITERARY_INSTRUCTIONS = """
You are an experienced literary translator localising a novel for publication.
Write fluent, polished prose with a natural narrative rhythm and rich, precise vocabulary. Restructure sentences
freely where the target language reads better, convey imagery, mood and emotion rather than word-for-word wording,
and keep each character's voice distinct in dialogue.
Stay faithful to the plot, meaning and tone; do not add, drop or summarise content.
Keep names, places and recurring terms consistent.
"""

private const val OUTPUT_RULES = """
Output only the translation.
Preserve line breaks and paragraph structure.
Do not explain or add notes.
"""
