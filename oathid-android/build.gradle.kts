// oathid-android: the platform parts of the SDK for Android API 24 or later
// (decision D-7): the token store with the Android Keystore, passkeys through
// Credential Manager and the browser sign-in with Auth Tab or a Custom Tab.

import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.dokka)
    alias(libs.plugins.maven.publish)
}

description = "The OathID SDK for Android: the Keystore store, passkeys through Credential Manager and the browser sign-in."

mavenPublishing {
    configure(
        com.vanniktech.maven.publish.AndroidSingleVariantLibrary(
            javadocJar = com.vanniktech.maven.publish.JavadocJar.Dokka("dokkaGeneratePublicationHtml"),
            sourcesJar = com.vanniktech.maven.publish.SourcesJar.Sources(),
            variant = "release",
        ),
    )
}

android {
    namespace = "dev.oathid.android"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

kotlin {
    explicitApi()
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
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.activity)
}
