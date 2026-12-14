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
        mavenCentral()
        gradlePluginPortal()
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
