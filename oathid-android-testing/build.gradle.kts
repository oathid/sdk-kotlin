// oathid-android-testing: test helpers for apps and for the tests of the SDK,
// for example the software passkey authenticator (decision D-9). The module is
// Kotlin for the JVM, thus the JVM tests of oathid-core can use it too. An app
// adds it only to its test configurations, never to a release build.

import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
    alias(libs.plugins.dokka)
    alias(libs.plugins.maven.publish)
}

description = "Test helpers of the OathID SDK for Android apps, for example a software passkey authenticator. Only for tests."

mavenPublishing {
    configure(
        com.vanniktech.maven.publish.KotlinJvm(
            javadocJar = com.vanniktech.maven.publish.JavadocJar.Dokka("dokkaGeneratePublicationHtml"),
            sourcesJar = com.vanniktech.maven.publish.SourcesJar.Sources(),
        ),
    )
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

kotlin {
    explicitApi()
    jvmToolchain(17)
    // The apps compile the SDK with their own Kotlin: Kotlin 2.2 of the Android Gradle
    // plugin 9 or a more recent version. Kotlin 2.2 reads the metadata of Kotlin 2.3.
    coreLibrariesVersion = "2.3.0"
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
        languageVersion = KotlinVersion.KOTLIN_2_3
        apiVersion = KotlinVersion.KOTLIN_2_3
        allWarningsAsErrors = true
    }
}

dependencies {
    api(project(":oathid-core"))

    testImplementation(libs.kotlin.test.testng)
    testImplementation(libs.testng)
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.test {
    useTestNG()
}
