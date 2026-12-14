// The quickstart of README.md as an app (issue #7). CI builds it on a clean runner
// against the artifacts in the local Maven repository:
//
//   ./gradlew publishToMavenLocal -Poathid.version=0.0.0-quickstart
//   ./gradlew -p test/quickstart assembleDebug -Poathid.version=0.0.0-quickstart
//
// scripts/ci/quickstart-check.sh makes sure that the code of README.md is the code of
// this project.

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenLocal { content { includeGroup("dev.oathid") } }
        google()
        mavenCentral()
    }
    versionCatalogs {
        create("libs") { from(files("../../gradle/libs.versions.toml")) }
    }
}

rootProject.name = "quickstart"
