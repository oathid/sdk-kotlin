// The build logic of oathid/sdk-kotlin: Gradle plugins of this repository
// only. They are not published.

// The plugin kotlin-dsl needs the Kotlin artifacts. Maven Central has them. The plugin
// portal only redirects to Maven Central, and it failed in CI.
pluginManagement {
    repositories {
        // The Maven Central mirror of Google first: Maven Central answers 429 (Too Many
        // Requests) to the shared addresses of the CI runners. The mirror has the same files.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") { name = "MavenCentralMirror" }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        // The Maven Central mirror of Google first: Maven Central answers 429 (Too Many
        // Requests) to the shared addresses of the CI runners. The mirror has the same files.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") { name = "MavenCentralMirror" }
        mavenCentral()
        gradlePluginPortal()
    }
    versionCatalogs {
        create("libs") { from(files("../gradle/libs.versions.toml")) }
    }
}

rootProject.name = "build-logic"
