// Stands in for an app's own KMP `shared` module: the one Kotlin framework an iOS app links. It exports the chat core
// (`api` + `export`), so Swift sees GhuriChat and its types. The demo app and the iOS tests link the XCFramework it
// builds; an app does the same in its own shared module (docs/mobile-client.md, section 1: never a second Kotlin
// framework).
//
//   ./gradlew :ios-shared:assembleSharedDebugXCFramework   → ios/shared/build/XCFrameworks/debug/Shared.xcframework
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    alias(libs.plugins.kotlinMultiplatform)
}

kotlin {
    val xcframework = XCFramework("Shared")
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Shared"
            // Dynamic: one copy of the Kotlin runtime for the app and its test bundle.
            isStatic = false
            export(project(":chat"))
            binaryOption("bundleId", "org.ghuri.ai.shared")
            xcframework.add(this)
        }
    }
    sourceSets {
        iosMain.dependencies { api(project(":chat")) }
    }
}
