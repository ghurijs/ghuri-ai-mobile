// swift-tools-version:5.9
// GhuriAIChatUI: the ready-made SwiftUI chat screens for Ghuri AI (docs/mobile-client.md, section 4). Swift source
// only: the Kotlin core reaches the app through the app's own KMP framework, and the screens read it through the
// small GhuriChatSource protocol (ios/Adapter/GhuriChatAdapter.swift binds a GhuriChat to it).
import PackageDescription

let package = Package(
    name: "GhuriAIChatUI",
    platforms: [.iOS(.v16)],
    products: [
        .library(name: "GhuriAIChatUI", targets: ["GhuriAIChatUI"]),
    ],
    targets: [
        .target(name: "GhuriAIChatUI", path: "ios/Sources/GhuriAIChatUI"),
        .testTarget(name: "GhuriAIChatUITests", dependencies: ["GhuriAIChatUI"], path: "ios/Tests/GhuriAIChatUITests"),
    ]
)
