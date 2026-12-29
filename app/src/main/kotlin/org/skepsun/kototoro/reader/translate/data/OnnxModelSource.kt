package org.skepsun.kototoro.reader.translate.data

/** Where model files are downloaded from. The titles are brand names, so they are not translated. */
enum class OnnxModelSource(val title: String) {
    HUGGING_FACE("Hugging Face"),
    MODELSCOPE("ModelScope"),
}

private const val HUGGING_FACE_PREFIX = "https://huggingface.co/"
private const val MODELSCOPE_PREFIX = "https://www.modelscope.cn/"

/** Copies of files that are missing on one of the sources, stored as `<model id>/<file name>`. */
private const val HUGGING_FACE_COPIES = HUGGING_FACE_PREFIX + "Skepsun/kototoro-models/resolve/main/"
private const val MODELSCOPE_COPIES = MODELSCOPE_PREFIX + "models/skepsun/kototoro-models/resolve/master/"

private val HUGGING_FACE_COPY_IDS = setOf(
    "latin_ppocrv5_mobile_rec_onnx",
    "korean_ppocrv5_mobile_rec_onnx",
    "thai_ppocrv5_mobile_rec_onnx",
    "realesrgan_ncnn_x4plus_anime",
    "realesrgan_ncnn_animevideov3_x2",
    "realcugan_ncnn_2x_conservative",
)

/** MangaOCR is left out on purpose: its publisher states no licence, so it cannot be copied. */
private val MODELSCOPE_COPY_IDS = setOf(
    "comic_text_rtdetr_v4s_int8",
    "manga_default_det_20241225_onnx",
    "charspot_v2_small_fast",
    "charspot_base_q8_fast",
    "hayai_ocr_v27_cjk_int4",
    "hayai_ocr_v27_zh_int4",
    "manga_48px_ctc_onnx",
    "realcugan_ncnn_2x_conservative",
    "hy_mt3_1_8b_int4",
)

private fun OnnxOfficialModel.urlOn(source: OnnxModelSource, file: OnnxModelFile): String? = when (source) {
    OnnxModelSource.HUGGING_FACE -> file.downloadUrl.takeIf { it.startsWith(HUGGING_FACE_PREFIX) }
        ?: "$HUGGING_FACE_COPIES$id/${file.fileName}".takeIf { id in HUGGING_FACE_COPY_IDS }
    OnnxModelSource.MODELSCOPE -> file.modelScopeUrl
        ?: file.downloadUrl.takeIf { it.startsWith(MODELSCOPE_PREFIX) }
        ?: "$MODELSCOPE_COPIES$id/${file.fileName}".takeIf { id in MODELSCOPE_COPY_IDS }
}

/** The sources that have every file of the model. */
internal val OnnxOfficialModel.sources: List<OnnxModelSource>
    get() = OnnxModelSource.entries.filter { source -> downloads.all { urlOn(source, it) != null } }

/** The addresses of [file], the one on [preferred] first. The others are tried when it cannot be reached. */
internal fun OnnxOfficialModel.downloadUrls(file: OnnxModelFile, preferred: OnnxModelSource): List<String> {
    val sources = listOf(preferred) + (OnnxModelSource.entries - preferred)
    return (sources.mapNotNull { urlOn(it, file) } + file.downloadUrl).distinct()
}

/** Everything that is downloaded for the model; an archive counts as one file. */
internal val OnnxOfficialModel.downloads: List<OnnxModelFile>
    get() = archiveUrl?.takeIf { it.isNotBlank() }
        ?.let { listOf(OnnxModelFile("package.zip", it, sha256, archiveModelScopeUrl)) }
        ?: files
