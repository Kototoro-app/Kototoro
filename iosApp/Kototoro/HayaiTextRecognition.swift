import Foundation
import SwiftUI

/// The models that read Chinese, English and Korean comic pages, the same files as on Android: RT-DETR finds the text
/// and Hayai reads it. The detector is a copy of [ComicTextModel]'s, so either download works without the other.
enum HayaiTextModel {
    private static let huggingFace =
        "Skepsun/hayai-ocr-v2.7-supernova-zh-onnx/resolve/de8c4518d0ed25fe6d4b54de79fdf3db062de304/"
    private static let modelScope = "skepsun/kototoro-models/resolve/master/hayai_ocr_v27_zh_int4/"

    private static func file(_ name: String, size: Int64, sha256: String) -> DownloadedModel.File {
        DownloadedModel.File(name: name, size: size, sha256: sha256,
                             huggingFace: huggingFace + name, modelScope: modelScope + name)
    }

    private static let prefill = file("hayai_prefill_int4.onnx", size: 112_231_059,
                                      sha256: "8539ed4b2da99a4558cc95cee2050abb49fb55a6743bbf57ff258a3004c2eb77")
    private static let decoder = file("hayai_decode_int4.onnx", size: 62_101_481,
                                      sha256: "dabf449b2eb6207c1f3a3ddba1d48a5f151d97816994ba54154981d905b2bfba")
    private static let positions = file("pos_embedding.npy", size: 786_560,
                                        sha256: "c0f3f8b1e5526c76c623027af31837ec9ff3200726adf8e52076362cec297797")
    private static let tokenizer = file("tokenizer.json", size: 1_247_253,
                                        sha256: "f8a0a909c628a684fe463094614e236a8b1d3609e7770f77e7beafaf1056bf13")

    static let model = DownloadedModel(
        id: "rtdetr-v4s-hayai-v27-zh", name: "RT-DETR + Hayai", folder: "comic-text-hayai",
        files: [ComicTextModel.detector, prefill, decoder, positions, tokenizer],
        pages: [("RT-DETR", URL(string: "https://huggingface.co/ogkalu/comic-text-and-bubble-detector")!),
                ("Hayai", URL(string: "https://huggingface.co/Skepsun/hayai-ocr-v2.7-supernova-zh-onnx")!)])

    static var detectorFile: URL { model.location(of: ComicTextModel.detector) }
    static var prefillFile: URL { model.location(of: prefill) }
    static var decoderFile: URL { model.location(of: decoder) }
    static var positionsFile: URL { model.location(of: positions) }
    static var tokenizerFile: URL { model.location(of: tokenizer) }

    /// On once the models are there, until it is turned off.
    static let enabledKey = "manga.translation.hayaiModel"
    static var isActive: Bool {
        (UserDefaults.standard.object(forKey: enabledKey) as? Bool ?? true) && model.isInstalled
    }
}

extension DownloadedModelStore {
    static let hayaiText = DownloadedModelStore(
        model: HayaiTextModel.model, didInstall: {}, willDelete: { await ComicTextReader.shared.release() })
}

/// Settings → Translation → Chinese, English and Korean manga recognition.
struct HayaiTextSettingsView: View {
    var body: some View {
        RecognitionModelSettingsView(
            title: "中英韩漫画识别",
            explanation: "用专门的模型在本机识别中文、英文和韩文漫画里的文字。日文另有模型，其他语言仍用系统识别；「语言纠错」和「识别调整」对它不起作用。",
            afterDeletion: "之后中文、英文和韩文漫画改用系统识别，可以随时重新下载。",
            identifier: "settings.translation.hayaiText", enabledKey: HayaiTextModel.enabledKey, store: .hayaiText)
    }
}
