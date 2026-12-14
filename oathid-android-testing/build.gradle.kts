// oathid-android-testing: test helpers for apps and for the tests of the SDK,
// for example the software passkey authenticator (decision D-9). The module is
// Kotlin for the JVM, thus the JVM tests of oathid-core can use it too. An app
// adds it only to its test configurations, never to a release build.

import org.jetbrains.kotlin.gradle.dsl.JvmTarget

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
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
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
