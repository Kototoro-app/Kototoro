package org.skepsun.kototoro.reader.translate.data

private const val PLAMO_LICENSE = "licenses/PLAMO_COMMUNITY_LICENSE.txt"
private val PLAMO_LANGUAGES = "ar bg bn ca de en es fr hi hr id it ja ko nl pl ru sk th tl vi zh".split(' ').toSet()

/** Only expose packages with an Android-compatible tokenizer and runtime. */
internal enum class OfflineTranslationModel(
    val id: String,
    val downloadMiB: Int,
    private val languages: Set<String>,
    /** Still usable and removable where it is installed, but no longer offered for download. */
    val isRetired: Boolean = false,
    /** The runtime has no 32-bit version. */
    val needs64Bit: Boolean = false,
    /** The runtime is only packaged for arm64. */
    val needsArm64: Boolean = false,
    /** The terms that have to be accepted before the download, as a file in the assets. */
    val licenseAsset: String? = null,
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
    GEMMA_4(
        "gemma_4_e2b_litertlm", 2367,
        "ar bg bn ca cs da de el en es fi fr hi hr id it ja ko nl pl pt ro ru sk sv th tl tr uk vi zh".split(' ').toSet(),
        needs64Bit = true,
    ),
    PLAMO_3_08B(
        "plamo_3_translate_0_8b_q4_0", 522, PLAMO_LANGUAGES, needsArm64 = true, licenseAsset = PLAMO_LICENSE,
    ),
    PLAMO_3_2B(
        "plamo_3_translate_2b_q4_0", 1620, PLAMO_LANGUAGES, needsArm64 = true, licenseAsset = PLAMO_LICENSE,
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
