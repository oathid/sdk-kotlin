// The sample app of the end-to-end tests (issue #7). It shows its own screens
// for each flow, because the SDK contains no UI (decision D-2). It is not
// published.

import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "dev.oathid.sample"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.oathid.sample"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
        allWarningsAsErrors = true
    }
}

dependencies {
    implementation(project(":oathid-android"))
}
