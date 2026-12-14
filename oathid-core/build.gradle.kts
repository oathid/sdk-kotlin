// oathid-core: Kotlin for the JVM. The flow client, the session logic and the
// errors. No Android code, thus the JVM tests run all logic.

import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
    alias(libs.plugins.dokka)
    alias(libs.plugins.maven.publish)
}

description = "The OathID SDK for Kotlin on the JVM: the flow client, the session logic and the errors."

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
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    api(libs.okhttp)

    testImplementation(libs.kotlin.test.testng)
    testImplementation(libs.testng)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}

tasks.test {
    useTestNG()
    // The contract test vectors (SDK plan, section 5.2) in the copy of the contract.
    // -Poathid.vectors=<folder> gives a different folder, for example api/vectors/ of a
    // checkout of oathid/oathid with new vectors.
    systemProperty("oathid.source", rootProject.file("openapi/SOURCE").path)
    systemProperty(
        "oathid.vectors",
        providers.gradleProperty("oathid.vectors").getOrElse(rootProject.file("openapi/vectors").path),
    )
}
