package org.skepsun.kototoro.reader.translate.data

import org.skepsun.kototoro.reader.core.MangaOcrModels

data class OnnxOfficialModel(
    val id: String,
    val title: String,
    val version: String,
    val category: OnnxModelCategory = OnnxModelCategory.CLASSIC_TRANSLATION,
    val archiveUrl: String? = null,
    val archiveModelScopeUrl: String? = null,
    val sha256: String? = null,
    val files: List<OnnxModelFile> = emptyList(),
    val description: String,
)

enum class OnnxModelCategory {
    CLASSIC_TRANSLATION,
    BUBBLE_DETECTION,
    OCR_DETECTOR,
    OCR_RECOGNIZER,
    IMAGE_SUPER_RESOLUTION,
}

data class OnnxModelFile(
    val fileName: String,
    val downloadUrl: String,
    val sha256: String? = null,
    /** An existing copy by the publisher; other files use the shared copy, see [downloadUrls]. */
    val modelScopeUrl: String? = null,
)

object OnnxOfficialModelCatalog {
    const val source = "https://github.com/niedev/OnnxModelsEnhancer/releases, https://github.com/niedev/RTranslator/releases, https://www.modelscope.cn/models/PaddlePaddle/PP-OCRv6_medium_rec_onnx, https://www.modelscope.cn/models/hgmzhn/manga-translator-ui, https://huggingface.co/Skepsun/manga-translator-ui-onnx, https://huggingface.co/justinchuby/Hy-MT2-1.8B-ONNX, https://huggingface.co/skywood/realtrans-hy-mt3-1.8b-onnx-cpu, https://huggingface.co/ilaylow/PP_OCRv5_mobile_onnx, https://huggingface.co/l0wgear/manga-ocr-2025-onnx, https://huggingface.co/genshiai-daichi/baberu-ocr, https://huggingface.co/muscgab/manga-ocr-charspot, https://huggingface.co/muscgab/manga-ocr-charspot-v2-small, https://huggingface.co/Skepsun/hayai-ocr-v2.7-supernova-zh-onnx, https://huggingface.co/perennialtech/hayai-ocr-v2.7-supernova-cjk-onnx, https://huggingface.co/collections/PaddlePaddle/pp-ocrv6"

    val models = listOf(
        OnnxOfficialModel(
            id = "nllb_rtranslator_2_0_0",
            title = "NLLB (RTranslator v2.0.0)",
            version = "2.0.0",
            files = listOf(
                OnnxModelFile(
                    fileName = "NLLB_cache_initializer.onnx",
                    downloadUrl = "https://github.com/niedev/RTranslator/releases/download/2.0.0/NLLB_cache_initializer.onnx",
                ),
                OnnxModelFile(
                    fileName = "NLLB_decoder.onnx",
                    downloadUrl = "https://github.com/niedev/RTranslator/releases/download/2.0.0/NLLB_decoder.onnx",
                ),
                OnnxModelFile(
                    fileName = "NLLB_embed_and_lm_head.onnx",
                    downloadUrl = "https://github.com/niedev/RTranslator/releases/download/2.0.0/NLLB_embed_and_lm_head.onnx",
                ),
                OnnxModelFile(
                    fileName = "NLLB_encoder.onnx",
                    downloadUrl = "https://github.com/niedev/RTranslator/releases/download/2.0.0/NLLB_encoder.onnx",
                ),
                OnnxModelFile(
                    fileName = "tokenizer.json",
                    downloadUrl = "https://huggingface.co/facebook/nllb-200-distilled-600M/resolve/f8d333a098d19b4fd9a8b18f94170487ad3f821d/tokenizer.json",
                    sha256 = "e316b82de11d0f951f370943b3c438311629547285129b0b81dadabd01bca665",
                    modelScopeUrl = "https://www.modelscope.cn/models/facebook/nllb-200-distilled-600M/resolve/master/tokenizer.json",
                ),
            ),
            description = "RTranslator-compatible NLLB cache architecture (encoder + decoder + cache init + embed/lm).",
        ),
        OnnxOfficialModel(
            id = "hy_mt3_1_8b_int4",
            title = "Hy-MT3 1.8B (INT4 ONNX)",
            version = "e8a4aa5",
            files = listOf(
                OnnxModelFile(
                    fileName = "model.onnx",
                    downloadUrl = HY_MT3_BASE_URL + "model.onnx",
                    sha256 = "bfb3cea34c9d6b07bfc1cfb2e4ba00f7b165784c4be81438b5ce6ad9a88784e8",
                ),
                OnnxModelFile(
                    fileName = "model.onnx.data",
                    downloadUrl = HY_MT3_BASE_URL + "model.onnx.data",
                    sha256 = "cb51aa6ca17315fb0ab9a3ed1c41f79d9e2ec8207d6eb22d40505eb831a3c321",
                ),
                OnnxModelFile(
                    fileName = "tokenizer.json",
                    downloadUrl = HY_MT3_BASE_URL + "tokenizer.json",
                    sha256 = "b475bbef1b0b2fd57dcb865332b546475bd1ede2deb3bb91bafd0c047a8a530a",
                ),
                OnnxModelFile(
                    fileName = "tokenizer_config.json",
                    downloadUrl = HY_MT3_BASE_URL + "tokenizer_config.json",
                    sha256 = "dde4be394c4ac9a7fe9babe3e23c40b3156f98b0015de6483dd377c11488f511",
                ),
                OnnxModelFile(
                    fileName = "genai_config.json",
                    downloadUrl = HY_MT3_BASE_URL + "genai_config.json",
                    sha256 = "56169c24a1f6e60cb30202a25f42a8c32a086b837ee4dc5cd4040c6490250c19",
                ),
                OnnxModelFile(
                    fileName = "chat_template.jinja",
                    downloadUrl = HY_MT3_BASE_URL + "chat_template.jinja",
                    sha256 = "b7491ec0e9c869dfce20f2176758099bf248d979dd05530ede99deb21698acee",
                ),
            ),
            description = "Hy-MT3 1.8B multilingual translation model, Apache-2.0. Tolerates some text recognition errors.",
        ),
        OnnxOfficialModel(
            id = "gemma_4_e2b_litertlm",
            title = "Gemma 4 E2B (LiteRT-LM)",
            version = "c6a1202",
            files = listOf(
                OnnxModelFile(
                    fileName = "gemma-4-E2B-it.litertlm",
                    downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/" +
                        "c6a1202a829ddd234650c1adaebfa7215c935c8b/gemma-4-E2B-it.litertlm",
                    sha256 = "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415",
                    modelScopeUrl = "https://www.modelscope.cn/models/litert-community/gemma-4-E2B-it-litert-lm/" +
                        "resolve/master/gemma-4-E2B-it.litertlm",
                ),
            ),
            description = "General language model, Apache-2.0. Translates the lines of a page together.",
        ),
        OnnxOfficialModel(
            id = "plamo_3_translate_0_8b_q4_0",
            title = "PLaMo 3 Translate 0.8B",
            version = "437115d",
            files = listOf(
                OnnxModelFile(
                    fileName = "plamo-3-translate-0.8b-Q4_0.gguf",
                    downloadUrl = "https://huggingface.co/pfnet/plamo-3-translate-0.8b-GGUF/resolve/" +
                        "437115d67f543bcf630eac1cdc0735f8cdee4b2e/plamo-3-translate-0.8b-Q4_0.gguf",
                    sha256 = "33deed2822f799de4d15bb03bea1ac40efa7d663d9239ee54cc7f65f5ab92917",
                    modelScopeUrl = "https://www.modelscope.cn/models/pfnet/plamo-3-translate-0.8b-GGUF/" +
                        "resolve/master/plamo-3-translate-0.8b-Q4_0.gguf",
                ),
            ),
            description = "Translation model by Preferred Networks, PLaMo Community License. Translates the lines of a page together.",
        ),
        OnnxOfficialModel(
            id = "plamo_3_translate_2b_q4_0",
            title = "PLaMo 3 Translate 2B",
            version = "7847235",
            files = listOf(
                OnnxModelFile(
                    fileName = "plamo-3-translate-2b-Q4_0.gguf",
                    downloadUrl = "https://huggingface.co/pfnet/plamo-3-translate-2b-GGUF/resolve/" +
                        "784723518cc5a92bdca184a79b4b9934c9543b2d/plamo-3-translate-2b-Q4_0.gguf",
                    sha256 = "429b7934c88332262b4cca9fd5de36eb02e00f42dcd08ceb511a23e7ee4abafb",
                    modelScopeUrl = "https://www.modelscope.cn/models/pfnet/plamo-3-translate-2b-GGUF/" +
                        "resolve/master/plamo-3-translate-2b-Q4_0.gguf",
                ),
            ),
            description = "Translation model by Preferred Networks, PLaMo Community License. Translates the lines of a page together.",
        ),
        OnnxOfficialModel(
            id = "hy_mt_v1_0_0_beta",
            title = "Hy-MT2 1.8B (Q4 ONNX)",
            version = "hf-2026-07-01-q4-kquant-tie-cpu",
            files = listOf(
                OnnxModelFile(
                    fileName = "model.onnx",
                    downloadUrl = "https://huggingface.co/justinchuby/Hy-MT2-1.8B-ONNX/resolve/main/Q4_KQuant_tie/cpu/model.onnx",
                    sha256 = "3419f0be34bd588f43f7660ad36f0bf4adf1e7d164922641eea9eb4784c701c7",
                ),
                OnnxModelFile(
                    fileName = "model.onnx.data",
                    downloadUrl = "https://huggingface.co/justinchuby/Hy-MT2-1.8B-ONNX/resolve/main/Q4_KQuant_tie/cpu/model.onnx.data",
                    sha256 = "498d41f5d6224babcb61856cd5762d9f87a32a2c196937f73c54098f94306933",
                ),
                OnnxModelFile(
                    fileName = "tokenizer.json",
                    downloadUrl = "https://huggingface.co/justinchuby/Hy-MT2-1.8B-ONNX/resolve/main/Q4_KQuant_tie/cpu/tokenizer.json",
                    sha256 = "b475bbef1b0b2fd57dcb865332b546475bd1ede2deb3bb91bafd0c047a8a530a",
                ),
                OnnxModelFile(
                    fileName = "tokenizer_config.json",
                    downloadUrl = "https://huggingface.co/justinchuby/Hy-MT2-1.8B-ONNX/resolve/main/Q4_KQuant_tie/cpu/tokenizer_config.json",
                    sha256 = "273eea0d246839923aa90d4e376e4bce6ae9ad2ea82ff17c1db76a99d6a50e92",
                ),
                OnnxModelFile(
                    fileName = "genai_config.json",
                    downloadUrl = "https://huggingface.co/justinchuby/Hy-MT2-1.8B-ONNX/resolve/main/Q4_KQuant_tie/cpu/genai_config.json",
                    sha256 = "6e25d2e0c10c3554820235944c199af6502037c1c3d2fd83eece718c028c22ad",
                ),
                OnnxModelFile(
                    fileName = "chat_template.jinja",
                    downloadUrl = "https://huggingface.co/justinchuby/Hy-MT2-1.8B-ONNX/resolve/main/Q4_KQuant_tie/cpu/chat_template.jinja",
                    sha256 = "b7491ec0e9c869dfce20f2176758099bf248d979dd05530ede99deb21698acee",
                ),
            ),
            description = "Hy-MT2 1.8B multilingual translation model converted to ONNX Runtime GenAI format.",
        ),
        OnnxOfficialModel(
            id = "madlad_v1_0_0_beta",
            title = "Madlad 400 (OnnxModelsEnhancer)",
            version = "v1.0.0-beta",
            archiveUrl = "https://github.com/niedev/OnnxModelsEnhancer/releases/download/v1.0.0-beta/Madlad.zip",
            sha256 = "ec3183e6106182938fe095d8e48057e2412ded278b560c2dc818c72cfedd682d",
            description = "Large multilingual translation model with optimized cache architecture.",
        ),
        OnnxOfficialModel(
            id = "manga_bubble_yolo_hf_main",
            title = "Content Bubble YOLO",
            version = "hf-main",
            category = OnnxModelCategory.BUBBLE_DETECTION,
            files = listOf(
                OnnxModelFile(
                    fileName = "yolo26s.onnx",
                    downloadUrl = "https://huggingface.co/Kiuyha/Manga-Bubble-YOLO/resolve/main/onnx/yolo26s.onnx",
                ),
            ),
            description = "YOLO-based manga bubble/text region detector for ROI OCR pipeline.",
        ),
        OnnxOfficialModel(
            id = "ysgyolo_obb",
            title = "YSG YOLO v11 OBB (1024)",
            version = "1.2_OS1.0",
            category = OnnxModelCategory.BUBBLE_DETECTION,
            files = listOf(
                OnnxModelFile(
                    fileName = "ysgyolo_1.2_OS1.0.onnx",
                    downloadUrl = "https://huggingface.co/Skepsun/ysg_1.2_onnx/resolve/main/ysgyolo_1.2_OS1.0.onnx",
                ),
            ),
            description = "YOLO11 OBB model for robust manga text detection.",
        ),
        OnnxOfficialModel(
            id = "comic_text_and_bubble_detector_detr",
            title = "Comic Text & Bubble Detector (RT-DETR)",
            version = "hf-main",
            category = OnnxModelCategory.BUBBLE_DETECTION,
            files = listOf(
                OnnxModelFile(
                    fileName = "detector.onnx",
                    downloadUrl = "https://huggingface.co/ogkalu/comic-text-and-bubble-detector/resolve/main/detector.onnx",
                ),
            ),
            description = "RT-DETR-v2 model fine-tuned on 11k manga/comics. Differentiates between text bubbles and free text.",
        ),
        OnnxOfficialModel(
            id = "comic_text_rtdetr_v4s_int8",
            title = "Comic Text Detector RT-DETR v4-S (INT8)",
            version = "16e8a622f91f",
            category = OnnxModelCategory.BUBBLE_DETECTION,
            files = listOf(
                OnnxModelFile(
                    fileName = "detector-v4-s_int8.onnx",
                    downloadUrl = "https://huggingface.co/ogkalu/comic-text-and-bubble-detector/resolve/16e8a622f91fabc6b5b65c96d32d1183f8843546/detector-v4-s_int8.onnx",
                    sha256 = "5fe9e4f576e49d4e7e8b0e029d6d3cdc252abd4694113e1cae120e62c931ea79",
                ),
            ),
            description = "Small detector (11 MB) that finds whole text blocks on comic pages. Used for Japanese, " +
                "Chinese, English and Korean; pages in other languages are detected with Manga Text Detector 2024-12-25.",
        ),
        OnnxOfficialModel(
            id = "comic_text_detector_onnx",
            title = "Comic Text Detector ONNX",
            version = "hf-main",
            category = OnnxModelCategory.OCR_DETECTOR,
            files = listOf(
                OnnxModelFile(
                    fileName = "comic-text-detector.onnx",
                    downloadUrl = "https://huggingface.co/mayocream/comic-text-detector-onnx/resolve/main/comic-text-detector.onnx",
                    sha256 = "1a86ace74961413cbd650002e7bb4dcec4980ffa21b2f19b86933372071d718f",
                    modelScopeUrl = "https://www.modelscope.cn/models/hgmzhn/manga-translator-ui/resolve/master/comictextdetector.pt.onnx",
                ),
            ),
            description = "Comic text detector trained on Manga109-s for text-region detection.",
        ),
        OnnxOfficialModel(
            id = "manga_default_det_20241225_onnx",
            title = "Manga Text Detector 2024-12-25",
            version = "2024-12-25",
            category = OnnxModelCategory.OCR_DETECTOR,
            files = listOf(
                OnnxModelFile(
                    fileName = MangaOcrModels.detector.name,
                    downloadUrl = MangaOcrModels.detector.url,
                    sha256 = MangaOcrModels.detector.sha256,
                ),
            ),
            description = "DBNet ResNet34 detector used by manga-image-translator's default OCR pipeline.",
        ),
        OnnxOfficialModel(
            id = "ppocrv5_mobile_det_onnx",
            title = "PP-OCRv5 Mobile Detector",
            version = "hf-main",
            category = OnnxModelCategory.OCR_DETECTOR,
            files = listOf(
                OnnxModelFile(
                    fileName = "ppocrv5_det.onnx",
                    downloadUrl = "https://huggingface.co/ilaylow/PP_OCRv5_mobile_onnx/resolve/main/ppocrv5_det.onnx",
                ),
            ),
            description = "PaddleOCR PP-OCRv5 mobile text detector converted to ONNX Runtime.",
        ),
        OnnxOfficialModel(
            id = "ppocrv6_tiny_det_onnx",
            title = "PP-OCRv6 Tiny Detector",
            version = "hf-main",
            category = OnnxModelCategory.OCR_DETECTOR,
            files = listOf(
                OnnxModelFile(
                    fileName = "inference.onnx",
                    downloadUrl = "https://huggingface.co/PaddlePaddle/PP-OCRv6_tiny_det_onnx/resolve/main/inference.onnx",
                ),
                OnnxModelFile(
                    fileName = "inference.yml",
                    downloadUrl = "https://huggingface.co/PaddlePaddle/PP-OCRv6_tiny_det_onnx/resolve/main/inference.yml",
                ),
            ),
            description = "Official PP-OCRv6 tiny ONNX text detector for edge/mobile deployments.",
        ),
        OnnxOfficialModel(
            id = "ppocrv6_small_det_onnx",
            title = "PP-OCRv6 Small Detector",
            version = "hf-main",
            category = OnnxModelCategory.OCR_DETECTOR,
            files = listOf(
                OnnxModelFile(
                    fileName = "inference.onnx",
                    downloadUrl = "https://huggingface.co/PaddlePaddle/PP-OCRv6_small_det_onnx/resolve/main/inference.onnx",
                ),
                OnnxModelFile(
                    fileName = "inference.yml",
                    downloadUrl = "https://huggingface.co/PaddlePaddle/PP-OCRv6_small_det_onnx/resolve/main/inference.yml",
                ),
            ),
            description = "Official PP-OCRv6 small ONNX text detector balancing speed and accuracy.",
        ),
        OnnxOfficialModel(
            id = "ppocrv6_medium_det_onnx",
            title = "PP-OCRv6 Medium Detector",
            version = "hf-main",
            category = OnnxModelCategory.OCR_DETECTOR,
            files = listOf(
                OnnxModelFile(
                    fileName = "inference.onnx",
                    downloadUrl = "https://huggingface.co/PaddlePaddle/PP-OCRv6_medium_det_onnx/resolve/main/inference.onnx",
                ),
                OnnxModelFile(
                    fileName = "inference.yml",
                    downloadUrl = "https://huggingface.co/PaddlePaddle/PP-OCRv6_medium_det_onnx/resolve/main/inference.yml",
                ),
            ),
            description = "Official PP-OCRv6 medium ONNX text detector with higher accuracy for larger devices.",
        ),
        OnnxOfficialModel(
            id = "ppocrv5_mobile_rec_onnx",
            title = "PP-OCRv5 Mobile Recognizer",
            version = "hf-main",
            category = OnnxModelCategory.OCR_RECOGNIZER,
            files = listOf(
                OnnxModelFile(
                    fileName = "ppocrv5_rec.onnx",
                    downloadUrl = "https://huggingface.co/ilaylow/PP_OCRv5_mobile_onnx/resolve/main/ppocrv5_rec.onnx",
                ),
                OnnxModelFile(
                    fileName = "ppocrv5_dict.txt",
                    downloadUrl = "https://raw.githubusercontent.com/PaddlePaddle/PaddleOCR/main/ppocr/utils/dict/ppocrv5_dict.txt",
                ),
            ),
            description = "PaddleOCR PP-OCRv5 mobile recognizer converted to ONNX Runtime.",
        ),
        OnnxOfficialModel(
            id = "ppocrv5_server_rec_onnx",
            title = "PP-OCRv5 Server Recognizer",
            version = "v1.7.1",
            category = OnnxModelCategory.OCR_RECOGNIZER,
            files = listOf(
                OnnxModelFile(
                    fileName = "ppocrv5_rec.onnx",
                    downloadUrl = "https://github.com/hgmzhn/manga-translator-ui/releases/download/v1.7.1/ch_PP-OCRv5_rec_server_infer.onnx",
                ),
                OnnxModelFile(
                    fileName = "ppocrv5_dict.txt",
                    downloadUrl = "https://github.com/hgmzhn/manga-translator-ui/releases/download/v1.7.1/ppocrv5_dict.txt",
                ),
            ),
            description = "PaddleOCR PP-OCRv5 server recognizer. Larger model optimized for Japanese and Chinese text.",
        ),
        OnnxOfficialModel(
            id = "ppocrv6_tiny_rec_onnx",
            title = "PP-OCRv6 Tiny Recognizer",
            version = "hf-main",
            category = OnnxModelCategory.OCR_RECOGNIZER,
            files = listOf(
                OnnxModelFile(
                    fileName = "inference.onnx",
                    downloadUrl = "https://huggingface.co/PaddlePaddle/PP-OCRv6_tiny_rec_onnx/resolve/main/inference.onnx",
                ),
                OnnxModelFile(
                    fileName = "inference.yml",
                    downloadUrl = "https://huggingface.co/PaddlePaddle/PP-OCRv6_tiny_rec_onnx/resolve/main/inference.yml",
                ),
            ),
            description = "Official PP-OCRv6 tiny ONNX recognizer. The character dictionary is loaded from inference.yml.",
        ),
        OnnxOfficialModel(
            id = "ppocrv6_small_rec_onnx",
            title = "PP-OCRv6 Small Recognizer",
            version = "hf-main",
            category = OnnxModelCategory.OCR_RECOGNIZER,
            files = listOf(
                OnnxModelFile(
                    fileName = "inference.onnx",
                    downloadUrl = "https://huggingface.co/PaddlePaddle/PP-OCRv6_small_rec_onnx/resolve/main/inference.onnx",
                ),
                OnnxModelFile(
                    fileName = "inference.yml",
                    downloadUrl = "https://huggingface.co/PaddlePaddle/PP-OCRv6_small_rec_onnx/resolve/main/inference.yml",
                ),
            ),
            description = "Official PP-OCRv6 small ONNX recognizer. The character dictionary is loaded from inference.yml.",
        ),
        OnnxOfficialModel(
            id = "ppocrv6_medium_rec_onnx",
            title = "PP-OCRv6 Medium Recognizer (Multilingual)",
            version = "modelscope-master",
            category = OnnxModelCategory.OCR_RECOGNIZER,
            files = listOf(
                OnnxModelFile(
                    fileName = "inference.onnx",
                    downloadUrl = "https://huggingface.co/PaddlePaddle/PP-OCRv6_medium_rec_onnx/resolve/50c7eacafc52fa7bcf4194e8cd08e46f8558504b/inference.onnx",
                    sha256 = "9c09abf0957f7968c7586464b7397b84ad2387a0497a351af40e9acc71b673ba",
                    modelScopeUrl = "https://www.modelscope.cn/models/PaddlePaddle/PP-OCRv6_medium_rec_onnx/resolve/master/inference.onnx",
                ),
                OnnxModelFile(
                    fileName = "inference.yml",
                    downloadUrl = "https://huggingface.co/PaddlePaddle/PP-OCRv6_medium_rec_onnx/resolve/50c7eacafc52fa7bcf4194e8cd08e46f8558504b/inference.yml",
                    sha256 = "991b700facf5b50a7de193468207d5f4255b538dde0d312ae3b7c7a9b6873129",
                    modelScopeUrl = "https://www.modelscope.cn/models/PaddlePaddle/PP-OCRv6_medium_rec_onnx/resolve/master/inference.yml",
                ),
            ),
            description = "Official PP-OCRv6 medium multilingual ONNX recognizer. Used by automatic selection for languages without a specialized PP-OCRv5 model.",
        ),
        OnnxOfficialModel(
            id = "latin_ppocrv5_mobile_rec_onnx",
            title = "PP-OCRv5 Mobile Recognizer (Latin)",
            version = "manga-translator-ui-v1.8.0",
            category = OnnxModelCategory.OCR_RECOGNIZER,
            files = listOf(
                OnnxModelFile(
                    fileName = "latin_PP-OCRv5_rec_mobile_infer.onnx",
                    downloadUrl = "https://www.modelscope.cn/models/hgmzhn/manga-translator-ui/resolve/master/latin_PP-OCRv5_rec_mobile_infer.onnx",
                    sha256 = "614ffc2d6d3902d360fad7f1b0dd455ee45e877069d14c4e51a99dc4ef144409",
                ),
                OnnxModelFile(
                    fileName = "ppocrv5_latin_dict.txt",
                    downloadUrl = "https://www.modelscope.cn/models/hgmzhn/manga-translator-ui/resolve/master/ppocrv5_latin_dict.txt",
                    sha256 = "3c0a8a79b612653c25f765271714f71281e4e955962c153e272b7b8c1d2b13ff",
                ),
            ),
            description = "Manga Translator PP-OCRv5 mobile recognizer for English and other Latin-script languages.",
        ),
        OnnxOfficialModel(
            id = "korean_ppocrv5_mobile_rec_onnx",
            title = "PP-OCRv5 Mobile Recognizer (Korean)",
            version = "manga-translator-ui-v1.7.1",
            category = OnnxModelCategory.OCR_RECOGNIZER,
            files = listOf(
                OnnxModelFile(
                    fileName = "korean_PP-OCRv5_rec_mobile_infer.onnx",
                    downloadUrl = "https://www.modelscope.cn/models/hgmzhn/manga-translator-ui/resolve/master/korean_PP-OCRv5_rec_mobile_infer.onnx",
                    sha256 = "cd6e2ea50f6943ca7271eb8c56a877a5a90720b7047fe9c41a2e541a25773c9b",
                ),
                OnnxModelFile(
                    fileName = "ppocrv5_korean_dict.txt",
                    downloadUrl = "https://www.modelscope.cn/models/hgmzhn/manga-translator-ui/resolve/master/ppocrv5_korean_dict.txt",
                    sha256 = "a88071c68c01707489baa79ebe0405b7beb5cca229f4fc94cc3ef992328802d7",
                ),
            ),
            description = "Manga Translator PP-OCRv5 mobile recognizer optimized for Korean text.",
        ),
        OnnxOfficialModel(
            id = "thai_ppocrv5_mobile_rec_onnx",
            title = "PP-OCRv5 Mobile Recognizer (Thai)",
            version = "manga-translator-ui-master",
            category = OnnxModelCategory.OCR_RECOGNIZER,
            files = listOf(
                OnnxModelFile(
                    fileName = "thai_PP-OCRv5_rec_mobile_infer.onnx",
                    downloadUrl = "https://www.modelscope.cn/models/hgmzhn/manga-translator-ui/resolve/master/thai_PP-OCRv5_rec_mobile_infer.onnx",
                    sha256 = "2b6e56b1872200349e227574c25aeb0e0f9af9b8356e9ff5f75ac543a535669a",
                ),
                OnnxModelFile(
                    fileName = "ppocrv5_thai_dict.txt",
                    downloadUrl = "https://www.modelscope.cn/models/hgmzhn/manga-translator-ui/resolve/master/ppocrv5_thai_dict.txt",
                    sha256 = "57f5406f94bb6688fb7077f7be65f08bbd71cecf48c01ea26c522cb5c4836b7a",
                ),
            ),
            description = "Manga Translator PP-OCRv5 mobile recognizer optimized for Thai text.",
        ),
        OnnxOfficialModel(
            id = "manga_48px_ctc_onnx",
            title = "Manga Translator 48px CTC",
            version = "hf-e241e93",
            category = OnnxModelCategory.OCR_RECOGNIZER,
            files = listOf(
                OnnxModelFile(
                    fileName = MangaOcrModels.recognizer.name,
                    downloadUrl = MangaOcrModels.recognizer.url,
                    sha256 = MangaOcrModels.recognizer.sha256,
                ),
                OnnxModelFile(
                    fileName = MangaOcrModels.alphabet.name,
                    downloadUrl = MangaOcrModels.alphabet.url,
                    sha256 = MangaOcrModels.alphabet.sha256,
                ),
            ),
            description = "Manga Translator 48px CTC recognizer for multilingual manga text.",
        ),
        OnnxOfficialModel(
            id = "mangaocr_2025_onnx",
            title = "MangaOCR 2025 ONNX",
            version = "hf-main",
            category = OnnxModelCategory.OCR_RECOGNIZER,
            files = listOf(
                OnnxModelFile(
                    fileName = "encoder_model.onnx",
                    downloadUrl = "https://huggingface.co/l0wgear/manga-ocr-2025-onnx/resolve/main/encoder_model.onnx",
                    sha256 = "f87668ae0f62d6f032dac6b213e8c0fea84cd15895ac8cab624cc9a2f49d4a27",
                ),
                OnnxModelFile(
                    fileName = "decoder_model.onnx",
                    downloadUrl = "https://huggingface.co/l0wgear/manga-ocr-2025-onnx/resolve/main/decoder_model.onnx",
                    sha256 = "6b1fb216d542c4b2a4fa5b9d7ae3522081eb85fb959d2cecd28055af956a8a5e",
                ),
                OnnxModelFile(
                    fileName = "generation_config.json",
                    downloadUrl = "https://huggingface.co/l0wgear/manga-ocr-2025-onnx/resolve/main/generation_config.json",
                    sha256 = "394166c379c675a6b044ee391bfdf7acbb58b7de68541e66e50607cf56576979",
                ),
                OnnxModelFile(
                    fileName = "preprocessor_config.json",
                    downloadUrl = "https://huggingface.co/l0wgear/manga-ocr-2025-onnx/resolve/main/preprocessor_config.json",
                    sha256 = "445c77049d082004aa07593344d5e1f521f1198228bf586196f70ce7ae021414",
                ),
                OnnxModelFile(
                    fileName = "special_tokens_map.json",
                    downloadUrl = "https://huggingface.co/l0wgear/manga-ocr-2025-onnx/resolve/main/special_tokens_map.json",
                    sha256 = "5d5b662e421ea9fac075174bb0688ee0d9431699900b90662acd44b2a350503a",
                ),
                OnnxModelFile(
                    fileName = "tokenizer.json",
                    downloadUrl = "https://huggingface.co/l0wgear/manga-ocr-2025-onnx/resolve/main/tokenizer.json",
                    sha256 = "d6e7ab606c20f90d9878e82710badbe6e7b9f7a9a5e71f9da082a73c338cc557",
                ),
            ),
            description = "MangaOCR encoder-decoder recognizer optimized for Japanese manga text.",
        ),
        OnnxOfficialModel(
            id = "baberu_ocr_int4",
            title = "Baberu OCR (INT4)",
            version = "d9cc1315-int4",
            category = OnnxModelCategory.OCR_RECOGNIZER,
            files = listOf(
                OnnxModelFile(
                    fileName = "onnx/vision_int4.onnx",
                    downloadUrl = BABERU_BASE_URL + "onnx/vision_int4.onnx",
                    sha256 = "9526bcf99eb8de805df7ea2f66b385cfcbcb5dff0e99a5dcfb02bdb2d4182bde",
                ),
                OnnxModelFile(
                    fileName = "onnx/decoder_prefill_int8.onnx",
                    downloadUrl = BABERU_BASE_URL + "onnx/decoder_prefill_int8.onnx",
                    sha256 = "4f8d28d4e5e8b6c7f3a4510663aa0a9199a7eec06bcb1dc0afb3ca571494e97f",
                ),
                OnnxModelFile(
                    fileName = "onnx/decoder_step_int8.onnx",
                    downloadUrl = BABERU_BASE_URL + "onnx/decoder_step_int8.onnx",
                    sha256 = "2eaf792ca70b67e55140ef0bcfbfc3c3b1e07d72ca277dcc46aae27c81f27ac8",
                ),
                OnnxModelFile(
                    fileName = "tokenizer/vocab.json",
                    downloadUrl = BABERU_BASE_URL + "tokenizer/vocab.json",
                    sha256 = "681de4eb83154a397af49e2ddae4705041b12a22e16fe00860b829e889e5f47c",
                ),
            ),
            description = "Baberu character-level OCR for Japanese, Chinese and English manga text (INT4 vision encoder).",
        ),
        OnnxOfficialModel(
            id = "charspot_v2_small_fast",
            title = "CharSpot v2 Small (Fast)",
            version = "d45f3815-fast",
            category = OnnxModelCategory.OCR_RECOGNIZER,
            files = listOf(
                OnnxModelFile(
                    fileName = "model_fast.onnx",
                    downloadUrl = CHARSPOT_V2_SMALL_URL + "model_fast.onnx",
                    sha256 = "8b1c47c01ae7bdf3504f358a3e170b69bb1a7e2d93e7374391d7d71b8ac112c0",
                ),
                OnnxModelFile(
                    fileName = "vocab.json",
                    downloadUrl = CHARSPOT_V2_SMALL_URL + "vocab.json",
                    sha256 = "9f72fc7852b1432bcb61b3b94b2e4cd8abef52b01e9051550a6a3070e2b314d5",
                ),
            ),
            description = "CharSpot v2 character-spotting OCR for whole Japanese manga text blocks (42 MB).",
        ),
        OnnxOfficialModel(
            id = "charspot_base_q8_fast",
            title = "CharSpot Base (Q8 Fast)",
            version = "27277224-q8-fast",
            category = OnnxModelCategory.OCR_RECOGNIZER,
            files = listOf(
                OnnxModelFile(
                    fileName = "base/model_q8_fast.onnx",
                    downloadUrl = CHARSPOT_BASE_URL + "base/model_q8_fast.onnx",
                    sha256 = "1dd79d9ca25ee512a9791627fdf5844383055282177679cb6462046e34715175",
                ),
                OnnxModelFile(
                    fileName = "base/vocab.json",
                    downloadUrl = CHARSPOT_BASE_URL + "base/vocab.json",
                    sha256 = "9f72fc7852b1432bcb61b3b94b2e4cd8abef52b01e9051550a6a3070e2b314d5",
                ),
            ),
            description = "CharSpot character-spotting OCR for whole Japanese manga text blocks (8-bit, ARM64-optimized).",
        ),
        OnnxOfficialModel(
            id = "hayai_ocr_v27_cjk_int4",
            title = "Hayai OCR v2.7 CJK (INT4)",
            version = "cjk-5d593a85-int4",
            category = OnnxModelCategory.OCR_RECOGNIZER,
            files = listOf(
                OnnxModelFile(
                    fileName = "hayai_prefill_int4.onnx",
                    downloadUrl = HAYAI_CJK_BASE_URL + "hayai_prefill_int4.onnx",
                    sha256 = "86e863a99a70ca8360a1e20864d361bfb7ba0c1e6c758c8f16b9c2fdc45e2d81",
                ),
                OnnxModelFile(
                    fileName = "hayai_decode_int4.onnx",
                    downloadUrl = HAYAI_CJK_BASE_URL + "hayai_decode_int4.onnx",
                    sha256 = "682bc8ff4783ee23f74f3c4406c03b62dcd073dd8fbe2c1a26cbf9b1e1b0e91d",
                ),
                OnnxModelFile(
                    fileName = "pos_embedding.npy",
                    downloadUrl = HAYAI_CJK_BASE_URL + "pos_embedding.npy",
                    sha256 = "870ccee504752934e0d41b2204ed358156e0c27ce18f10fe89fec4d865b48262",
                ),
                OnnxModelFile(
                    fileName = "tokenizer.json",
                    downloadUrl = HAYAI_CJK_BASE_URL + "tokenizer.json",
                    sha256 = "f8a0a909c628a684fe463094614e236a8b1d3609e7770f77e7beafaf1056bf13",
                ),
            ),
            description = "Hayai OCR for whole English, Korean, Japanese and Chinese comic text blocks (INT4, 127 MB).",
        ),
        OnnxOfficialModel(
            id = "hayai_ocr_v27_zh_int4",
            title = "Hayai OCR v2.7 ZH (INT4)",
            version = "zh-19eb33e5-int4",
            category = OnnxModelCategory.OCR_RECOGNIZER,
            files = listOf(
                OnnxModelFile(
                    fileName = "hayai_prefill_int4.onnx",
                    downloadUrl = HAYAI_BASE_URL + "hayai_prefill_int4.onnx",
                    sha256 = "8539ed4b2da99a4558cc95cee2050abb49fb55a6743bbf57ff258a3004c2eb77",
                ),
                OnnxModelFile(
                    fileName = "hayai_decode_int4.onnx",
                    downloadUrl = HAYAI_BASE_URL + "hayai_decode_int4.onnx",
                    sha256 = "dabf449b2eb6207c1f3a3ddba1d48a5f151d97816994ba54154981d905b2bfba",
                ),
                OnnxModelFile(
                    fileName = "pos_embedding.npy",
                    downloadUrl = HAYAI_BASE_URL + "pos_embedding.npy",
                    sha256 = "c0f3f8b1e5526c76c623027af31837ec9ff3200726adf8e52076362cec297797",
                ),
                OnnxModelFile(
                    fileName = "tokenizer.json",
                    downloadUrl = HAYAI_BASE_URL + "tokenizer.json",
                    sha256 = "f8a0a909c628a684fe463094614e236a8b1d3609e7770f77e7beafaf1056bf13",
                ),
            ),
            description = "Hayai OCR for whole English, Korean, Japanese and Chinese comic text blocks (INT4, 176 MB).",
        ),

        OnnxOfficialModel(
            id = "realesrgan_ncnn_x4plus_anime",
            title = "RealESRGAN 4x Anime (NCNN Native)",
            version = "v0.2.5.0",
            category = OnnxModelCategory.IMAGE_SUPER_RESOLUTION,
            archiveUrl = "https://github.com/xinntao/Real-ESRGAN/releases/download/v0.2.5.0/realesrgan-ncnn-vulkan-20220424-windows.zip",
            archiveModelScopeUrl = "https://www.modelscope.cn/models/hgmzhn/manga-translator-ui/resolve/master/realesrgan-ncnn-vulkan-20220424-windows.zip",
            sha256 = "abc02804e17982a3be33675e4d471e91ea374e65b70167abc09e31acb412802d",
            files = emptyList(),
            description = "Official RealESRGAN anime-optimized super-resolution model for NCNN GPU acceleration (Includes realesrgan-x4plus-anime param and bin).",
        ),
        OnnxOfficialModel(
            id = "realesrgan_ncnn_animevideov3_x2",
            title = "RealESRGAN AnimeVideo v3 2x (NCNN Native, fast)",
            version = "v0.2.5.0",
            category = OnnxModelCategory.IMAGE_SUPER_RESOLUTION,
            archiveUrl = "https://github.com/xinntao/Real-ESRGAN/releases/download/v0.2.5.0/realesrgan-ncnn-vulkan-20220424-windows.zip",
            archiveModelScopeUrl = "https://www.modelscope.cn/models/hgmzhn/manga-translator-ui/resolve/master/realesrgan-ncnn-vulkan-20220424-windows.zip",
            sha256 = "abc02804e17982a3be33675e4d471e91ea374e65b70167abc09e31acb412802d",
            files = emptyList(),
            description = "Official compact RealESRGAN anime video model (SRVGGNetCompact) at 2x; a fraction of RealCUGAN's GPU time (Includes realesr-animevideov3-x2 param and bin).",
        ),
        OnnxOfficialModel(
            id = "realcugan_ncnn_2x_conservative",
            title = "RealCUGAN 2x Conservative (NCNN Native)",
            version = "master",
            category = OnnxModelCategory.IMAGE_SUPER_RESOLUTION,
            files = listOf(
                OnnxModelFile(
                    fileName = "up2x-conservative.param",
                    downloadUrl = "https://raw.githubusercontent.com/nihui/realcugan-ncnn-vulkan/master/models/models-se/up2x-conservative.param",
                    sha256 = "4b3b5c5710ad1d00503c8243417aa75f13fe497723e8b4952e8b1abfc08f9b84",
                ),
                OnnxModelFile(
                    fileName = "up2x-conservative.bin",
                    downloadUrl = "https://raw.githubusercontent.com/nihui/realcugan-ncnn-vulkan/master/models/models-se/up2x-conservative.bin",
                    sha256 = "91c72c136e7ff8556323d4449c5ceeff22d9829bf8463a01137cadb8d59b84a0",
                )
            ),
            description = "Official RealCUGAN 2x conservative super-resolution model for native NCNN GPU acceleration.",
        ),
    )

    fun findById(id: String?): OnnxOfficialModel? {
        return models.firstOrNull { it.id == id }
    }

    private const val BABERU_BASE_URL =
        "https://huggingface.co/genshiai-daichi/baberu-ocr/resolve/" +
            "d9cc13153e9a1cd8fdfa3b7b1cc329da2020aeae/"

    private const val CHARSPOT_BASE_URL =
        "https://huggingface.co/muscgab/manga-ocr-charspot/resolve/" +
            "2727722459d7878ea17440ca8e47612179ba47cc/"

    private const val CHARSPOT_V2_SMALL_URL =
        "https://huggingface.co/muscgab/manga-ocr-charspot-v2-small/resolve/" +
            "d45f381579fffa6cebe4b96c695bfe1aebe070ed/"

    private const val HY_MT3_BASE_URL =
        "https://huggingface.co/skywood/realtrans-hy-mt3-1.8b-onnx-cpu/resolve/" +
            "e8a4aa5bf32d07302f624e46dfa04ead6474a7ba/int4/"

    private const val HAYAI_CJK_BASE_URL =
        "https://huggingface.co/perennialtech/hayai-ocr-v2.7-supernova-cjk-onnx/resolve/" +
            "5d593a85446556e7d4ccde7bc53263083ffa3a12/"

    private const val HAYAI_BASE_URL =
        "https://huggingface.co/Skepsun/hayai-ocr-v2.7-supernova-zh-onnx/resolve/" +
            "de8c4518d0ed25fe6d4b54de79fdf3db062de304/"
}
