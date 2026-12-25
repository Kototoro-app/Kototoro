// swift-tools-version: 5.9
import PackageDescription

// Microsoft's ONNX Runtime. Scripts/fetch-onnxruntime.sh downloads the framework, which is not part of the repository.
let package = Package(
    name: "OnnxRuntime",
    platforms: [.iOS(.v16)],
    products: [.library(name: "onnxruntime", targets: ["onnxruntime"])],
    targets: [.binaryTarget(name: "onnxruntime", path: "onnxruntime.xcframework")]
)
