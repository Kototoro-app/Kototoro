// swift-tools-version: 5.9
import PackageDescription

// The LiteRT-LM runtime (Apache 2.0) as Google releases it. Only the binary with its C interface is used: the
// official package lives in a repository of more than 500 MB that every build would have to clone.
// When updating, copy the URL and checksum from Package.swift of the release's tag.
let package = Package(
    name: "LiteRTLM",
    platforms: [.iOS(.v15)],
    products: [.library(name: "CLiteRTLM", targets: ["CLiteRTLM"])],
    targets: [
        .binaryTarget(
            name: "CLiteRTLM",
            url: "https://github.com/google-ai-edge/LiteRT-LM/releases/download/v0.21.0/CLiteRTLM.xcframework.zip",
            checksum: "1bc82b9f478bd4dff4435adf8c23ebf499aa1891c44240a79476b916c7fa5ec5"
        ),
    ]
)
