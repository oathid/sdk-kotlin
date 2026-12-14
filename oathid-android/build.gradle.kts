// oathid-android: the platform parts of the SDK for Android API 24 or later
// (decision D-7): the token store with the Android Keystore, passkeys through
// Credential Manager and the browser sign-in with Auth Tab or a Custom Tab.

import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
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
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
        allWarningsAsErrors = true
    }
}

dependencies {
    api(project(":oathid-core"))
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.activity)
}
