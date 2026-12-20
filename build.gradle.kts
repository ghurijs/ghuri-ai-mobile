import com.vanniktech.maven.publish.MavenPublishBaseExtension

plugins {
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.androidLibrary) apply false
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.kotlinAndroid) apply false
    alias(libs.plugins.kotlinCompose) apply false
    alias(libs.plugins.kotlinSerialization) apply false
    alias(libs.plugins.roborazzi) apply false
    alias(libs.plugins.mavenPublish) apply false
}

// Publishing, for the modules that apply com.vanniktech.maven.publish (:chat and :chat-compose; never :demo or
// :ios-shared). Coordinates and POM fields come from gradle.properties. docs/releasing.md has the steps.
//
// - Gradle writes only to localRepo, build/local-repo at the root (publishAllPublicationsToLocalRepoRepository). It cannot
//   publish anywhere: scripts/publish-to-maven.py uploads that folder to https://maven.ghuri.org, from release.yml.
// - Signing only when a key is given (ORG_GRADLE_PROJECT_signingInMemoryKey and ORG_GRADLE_PROJECT_signingInMemoryKeyPassword),
//   so dry runs and CI work without one. The upload refuses a file without a signature.
subprojects {
    plugins.withId("com.vanniktech.maven.publish") {
        extensions.configure<MavenPublishBaseExtension> {
            if (providers.gradleProperty("signingInMemoryKey").isPresent) signAllPublications()
        }
        extensions.configure<PublishingExtension> {
            repositories {
                maven {
                    name = "localRepo"
                    url = uri(rootProject.layout.buildDirectory.dir("local-repo"))
                }
            }
        }
    }
}
