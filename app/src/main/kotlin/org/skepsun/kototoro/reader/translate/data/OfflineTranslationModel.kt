package org.skepsun.kototoro.reader.translate.data

/** Only expose packages with an Android-compatible tokenizer and runtime. */
internal enum class OfflineTranslationModel(
    val id: String,
    val downloadMiB: Int,
    private val languages: Set<String>,
    /** Still usable and removable where it is installed, but no longer offered for download. */
    val isRetired: Boolean = false,
) {
    NLLB(
        "nllb_rtranslator_2_0_0", 966,
        "ar bg bn ca cs da de el en es fi fr hi hr id it ja ko nl pl pt ro ru sk sv th tl tr uk vi zh".split(' ').toSet(),
        isRetired = true,
    ),
    HY_MT3(
        "hy_mt3_1_8b_int4", 1206,
        "ar bg bn ca cs da de el en es fi fr hi hr id it ja ko nl pl pt ro ru sk sv th tl tr uk vi zh".split(' ').toSet(),
    ),
    HY_MT(
        "hy_mt_v1_0_0_beta", 1232,
        "ar bn cs de en es fr hi id it ja ko nl pl pt ru th tl tr uk vi zh".split(' ').toSet(),
        isRetired = true,
    );

    fun supports(language: String) = language.substringBefore('-').lowercase() in languages

    companion object {
        fun find(id: String?) = entries.firstOrNull { it.id == id }
    }
}
