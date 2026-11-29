rootProject.name = "ghuri-ai-mobile"

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

include(":chat")
include(":chat-compose")
include(":demo")
include(":ios-shared")
project(":ios-shared").projectDir = file("ios/shared")
