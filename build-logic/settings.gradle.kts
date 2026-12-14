// The build logic of oathid/sdk-kotlin: Gradle plugins of this repository
// only. They are not published.

// The plugin kotlin-dsl needs the Kotlin artifacts. Maven Central has them. The plugin
// portal only redirects to Maven Central, and it failed in CI.
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "build-logic"
