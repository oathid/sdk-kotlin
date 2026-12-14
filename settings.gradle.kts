// The OathID SDK for Kotlin and Android (record 0029). The modules:
//   oathid-core             Kotlin for the JVM: the flow client, the session
//                           logic and the errors. No Android code.
//   oathid-android          The platform parts: the Android Keystore store,
//                           passkeys through Credential Manager and the
//                           browser sign-in.
//   oathid-android-testing  Test helpers for apps, for example the software
//                           passkey authenticator. Never in a release build.
//   sample                  The sample app of the end-to-end tests. Not
//                           published.
//   test-support            Helpers of the end-to-end tests: Mailpit, TOTP and the
//                           Admin API of the test stack. Not published.
//   e2e                     The end-to-end tests of oathid-core on the JVM against
//                           the test stack (test/stack/). Not published.

pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        // The Maven Central mirror of Google first: Maven Central answers 429 (Too Many
        // Requests) to the shared addresses of the CI runners. The mirror has the same files.
        // The plugin portal comes before Maven Central, because only the portal has some
        // plugin markers, for example of kotlin-dsl. After an error of a repository (for
        // example 429), Gradle stops and does not use the next repository.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") { name = "MavenCentralMirror" }
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        // The Maven Central mirror of Google first: Maven Central answers 429 (Too Many
        // Requests) to the shared addresses of the CI runners. The mirror has the same files.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") { name = "MavenCentralMirror" }
        mavenCentral()
    }
}

rootProject.name = "sdk-kotlin"

include(":oathid-core")
include(":oathid-android")
include(":oathid-android-testing")
include(":sample")
include(":test-support")
include(":e2e")
