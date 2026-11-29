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
// - Central Portal, with a manual "Publish" click in the portal: publishToMavenCentral uploads the deployment and stops.
// - Signing only when a key is given (ORG_GRADLE_PROJECT_signingInMemoryKey and ORG_GRADLE_PROJECT_signingInMemoryKeyPassword),
//   so dry runs and CI work without one. An upload to Central without a key fails before anything is sent.
// - localRepo: build/local-repo at the root, for the dry run (publishAllPublicationsToLocalRepoRepository).
subprojects {
    plugins.withId("com.vanniktech.maven.publish") {
        val hasSigningKey = providers.gradleProperty("signingInMemoryKey").isPresent
        extensions.configure<MavenPublishBaseExtension> {
            publishToMavenCentral(automaticRelease = false)
            if (hasSigningKey) signAllPublications()
        }
        extensions.configure<PublishingExtension> {
            repositories {
                maven {
                    name = "localRepo"
                    url = uri(rootProject.layout.buildDirectory.dir("local-repo"))
                }
            }
        }
        tasks.withType<PublishToMavenRepository>().configureEach {
            if (name.endsWith("ToMavenCentralRepository") && !hasSigningKey) {
                doFirst {
                    throw GradleException(
                        "No signing key: set ORG_GRADLE_PROJECT_signingInMemoryKey (and ...KeyPassword). " +
                            "Maven Central refuses unsigned files (docs/releasing.md).",
                    )
                }
            }
        }
    }
}
