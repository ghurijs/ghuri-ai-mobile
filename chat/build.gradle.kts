import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.KotlinMultiplatform
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.mavenPublish)
}

group = providers.gradleProperty("GROUP").get()
version = providers.gradleProperty("VERSION_NAME").get()

kotlin {
    explicitApi()
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
        optIn.add("kotlin.time.ExperimentalTime")
    }

    // The Maven artifacts are org.ghuri:ai-chat (the root, POM_ARTIFACT_ID in gradle.properties) and, from it,
    // ai-chat-android, ai-chat-jvm, ai-chat-iosarm64 and ai-chat-iossimulatorarm64.
    androidTarget {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        publishLibraryVariants("release")
    }
    // For fast tests; also lets a JVM backend or tool use the core.
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.coroutines.core)
            api(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        jvmMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
        androidUnitTest.dependencies {
            implementation(libs.robolectric)
            implementation(libs.junit)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.ktor.client.mock)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

android {
    namespace = "org.ghuri.ai.chat"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig { minSdk = libs.versions.minSdk.get().toInt() }
    testOptions { unitTests.isReturnDefaultValues = false }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// iOS tests run on a simulator: CI and machines name theirs with -PiosSimulator="iPhone 17 Pro" (Xcode's own default
// otherwise).
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest>().configureEach {
    providers.gradleProperty("iosSimulator").orNull?.let { device.set(it) }
}

// The JVM tests read the contract copy (contract/) from the repo root.
tasks.withType<Test>().configureEach {
    systemProperty("contract.dir", rootProject.layout.projectDirectory.dir("contract").asFile.absolutePath)
    inputs.dir(rootProject.layout.projectDirectory.dir("contract"))
}

// Maven Central: every target's publication with its sources jar and an empty javadoc jar (Central accepts a placeholder;
// the API docs are the README and the KDoc in the sources jar). The rest is in the root build.gradle.kts.
mavenPublishing {
    configure(KotlinMultiplatform(javadocJar = JavadocJar.Empty(), sourcesJar = true))
}
