// swift-tools-version: 5.9
import PackageDescription

// llama.cpp, which runs the PLaMo translation models. Scripts/build-llama.sh builds the framework, which is not part
// of the repository.
let package = Package(
    name: "LlamaCpp",
    platforms: [.iOS(.v16)],
    products: [.library(name: "llama", targets: ["llama"])],
    targets: [.binaryTarget(name: "llama", path: "llama.xcframework")]
)
