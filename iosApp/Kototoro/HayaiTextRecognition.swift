import Foundation
import SwiftUI

/// The models that read Chinese, English and Korean comic pages, the same files as on Android: RT-DETR finds the text
/// and Hayai reads it. The detector is a copy of [ComicTextModel]'s, so either download works without the other.
enum HayaiTextModel {
    private static let huggingFace =
        "perennialtech/hayai-ocr-v2.7-supernova-cjk-onnx/resolve/5d593a85446556e7d4ccde7bc53263083ffa3a12/"
    private static let modelScope = "skepsun/kototoro-models/resolve/master/hayai_ocr_v27_cjk_int4/"

    /// [name] is the file's name on the hosts and, unless [storedAs] differs, on the device.
    private static func file(_ name: String, storedAs stored: String? = nil, size: Int64,
                             sha256: String) -> DownloadedModel.File {
        DownloadedModel.File(name: stored ?? name, size: size, sha256: sha256,
                             huggingFace: huggingFace + name, modelScope: modelScope + name)
    }

    private static let prefill = file("hayai_prefill_int4.onnx", storedAs: "hayai-cjk-prefill-int4.onnx", size: 86_131_949,
                                      sha256: "86e863a99a70ca8360a1e20864d361bfb7ba0c1e6c758c8f16b9c2fdc45e2d81")
    private static let decoder = file("hayai_decode_int4.onnx", storedAs: "hayai-cjk-decode-int4.onnx", size: 38_475_588,
                                      sha256: "682bc8ff4783ee23f74f3c4406c03b62dcd073dd8fbe2c1a26cbf9b1e1b0e91d")
    private static let positions = file("pos_embedding.npy", storedAs: "hayai-cjk-pos-embedding.npy", size: 786_560,
                                        sha256: "870ccee504752934e0d41b2204ed358156e0c27ce18f10fe89fec4d865b48262")
    /// The same as the ZH model's.
    private static let tokenizer = file("tokenizer.json", size: 1_247_253,
                                        sha256: "f8a0a909c628a684fe463094614e236a8b1d3609e7770f77e7beafaf1056bf13")

    static let model = DownloadedModel(
        id: "rtdetr-v4s-hayai-v27-cjk", name: "RT-DETR + Hayai", folder: "comic-text-hayai",
        files: [ComicTextModel.detector, prefill, decoder, positions, tokenizer],
        pages: [("RT-DETR", URL(string: "https://huggingface.co/ogkalu/comic-text-and-bubble-detector")!),
                ("Hayai", URL(string: "https://huggingface.co/perennialtech/hayai-ocr-v2.7-supernova-cjk-onnx")!)])

    /// What the ZH model left in the folder. The detector and the tokenizer stay: the same files are used again.
    fileprivate static func removeFormerFiles() {
        for name in ["hayai_prefill_int4.onnx", "hayai_decode_int4.onnx", "pos_embedding.npy",
                     "rtdetr-v4s-hayai-v27-zh.verified"] {
            try? FileManager.default.removeItem(at: model.directory.appending(path: name))
        }
    }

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
    static let hayaiText: DownloadedModelStore = {
        HayaiTextModel.removeFormerFiles()
        return DownloadedModelStore(
            model: HayaiTextModel.model, willDelete: { await ComicTextReader.shared.release() })
    }()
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
