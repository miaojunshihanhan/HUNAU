// swift-tools-version:5.9

import PackageDescription

// Local library target only. The upstream tests and examples are not bundled.
let package = Package(
    name: "SwiftSoup",
    platforms: [.macOS(.v10_15), .iOS(.v13), .watchOS(.v6)],
    products: [
        .library(name: "SwiftSoup", targets: ["SwiftSoup"])
    ],
    targets: [
        .target(name: "SwiftSoup", path: "Sources")
    ]
)
