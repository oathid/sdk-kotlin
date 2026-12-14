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
    repositories {
        mavenLocal { content { includeGroup("dev.oathid") } }
        google()
        // The Maven Central mirror of Google first: Maven Central answers 429 (Too Many
        // Requests) to the shared addresses of the CI runners. The mirror has the same files.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") { name = "MavenCentralMirror" }
        mavenCentral()
    }
    versionCatalogs {
        create("libs") { from(files("../../gradle/libs.versions.toml")) }
    }
}

rootProject.name = "quickstart"
