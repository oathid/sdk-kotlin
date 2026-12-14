// The build logic of oathid/sdk-kotlin: Gradle plugins of this repository
// only. They are not published.

// The plugin kotlin-dsl needs the Kotlin artifacts: the mirror of Maven Central supplies
// them. The plugin portal supplies the plugin marker of kotlin-dsl.
pluginManagement {
    repositories {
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
        // The Maven Central mirror of Google first: Maven Central answers 429 (Too Many
        // Requests) to the shared addresses of the CI runners. The mirror has the same files.
        // The plugin portal comes before Maven Central, because some plugin artifacts are
        // only on the portal. After an error of a repository (for example 429), Gradle
        // stops and does not use the next repository.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") { name = "MavenCentralMirror" }
        gradlePluginPortal()
        mavenCentral()
    }
    versionCatalogs {
        create("libs") { from(files("../gradle/libs.versions.toml")) }
    }
}

rootProject.name = "build-logic"
