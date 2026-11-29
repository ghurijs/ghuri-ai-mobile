import com.vanniktech.maven.publish.AndroidSingleVariantLibrary
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.kotlinAndroid)
    alias(libs.plugins.kotlinCompose)
    alias(libs.plugins.roborazzi)
    alias(libs.plugins.mavenPublish)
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

// Maven Central: the release variant (AAR) with its sources jar and an empty javadoc jar. Central accepts a
// placeholder, and AGP's own javadoc task (an old Dokka) fails on this module ("PermittedSubclasses requires ASM9").
// The rest is in the root build.gradle.kts. The dependency on :chat is published as org.ghuri:ai-chat, same version.
mavenPublishing {
    configure(AndroidSingleVariantLibrary(variant = "release", sourcesJar = true, publishJavadocJar = false))
}
val emptyJavadocJar by tasks.registering(Jar::class) {
    archiveClassifier.set("javadoc")
    isPreserveFileTimestamps = false
}
afterEvaluate {
    publishing.publications.named<MavenPublication>("maven") { artifact(emptyJavadocJar) }
}
