// swift-tools-version:5.9
// LAME 3.100 MP3 encoder (LGPL), compiled from source for iOS.
import PackageDescription

let package = Package(
    name: "LAME",
    platforms: [.iOS(.v16)],
    products: [.library(name: "CLame", targets: ["CLame"])],
    targets: [
        .target(
            name: "CLame",
            path: "Sources/CLame",
            publicHeadersPath: "include",
            cSettings: [
                .define("HAVE_CONFIG_H"),
                .headerSearchPath("config"),
            ]
        )
    ]
)
