import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.kotlinAndroid)
    alias(libs.plugins.kotlinCompose)
    alias(libs.plugins.roborazzi)
    `maven-publish`
}

group = providers.gradleProperty("GROUP").get()
version = providers.gradleProperty("VERSION_NAME").get()

kotlin {
    explicitApi()
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

android {
    namespace = "org.ghuri.ai.chat.compose"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig { minSdk = libs.versions.minSdk.get().toInt() }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.systemProperty("robolectric.graphicsMode", "NATIVE") }
    }
    publishing { singleVariant("release") { withSourcesJar() } }
}

dependencies {
    api(project(":chat"))
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// Screenshots are written to src/test/screenshots (committed, shown in pull requests) on every test run.
// `-Proborazzi.test.verify=true` compares against them instead; CI only records them, because fonts render a pixel
// apart between macOS and Linux.
roborazzi { outputDir.set(layout.projectDirectory.dir("src/test/screenshots")) }
if (!providers.gradleProperty("roborazzi.test.verify").isPresent && !providers.gradleProperty("roborazzi.test.compare").isPresent) {
    tasks.withType<Test>().configureEach { systemProperty("roborazzi.test.record", "true") }
}

// publishToMavenLocal only, until the first release (docs/mobile-client.md, phase 4).
publishing {
    publications {
        register<MavenPublication>("release") {
            artifactId = "ai-chat-compose"
            afterEvaluate { from(components["release"]) }
            pom {
                name.set("Ghuri AI chat screens for Jetpack Compose")
                description.set("The ready-made Ghuri AI chat screen for Android, drawn from org.ghuri:ai-chat's state.")
                url.set("https://github.com/ghurijs/ghuri-ai-mobile")
                licenses {
                    license {
                        name.set("Apache-2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                    }
                }
                scm { url.set("https://github.com/ghurijs/ghuri-ai-mobile") }
            }
        }
    }
}
