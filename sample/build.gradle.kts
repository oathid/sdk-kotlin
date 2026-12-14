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
        // The server of the sample: the test stack (test/stack/), on the emulator
        // through "adb reverse tcp:8000 tcp:8000". -Poathid.sample.issuer and
        // -Poathid.sample.clientId change them.
        buildConfigField("String", "OATHID_ISSUER", "\"${providers.gradleProperty("oathid.sample.issuer").getOrElse("http://localhost:8000")}\"")
        buildConfigField("String", "OATHID_CLIENT_ID", "\"${providers.gradleProperty("oathid.sample.clientId").getOrElse("cli_sample")}\"")
        buildConfigField("String", "OATHID_REDIRECT_URI", "\"dev.oathid.sample:/oauth2/callback\"")
        // The instrumented tests (issue #7) run against the test stack through adb reverse.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        buildConfig = true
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
    implementation(libs.androidx.activity)
    implementation(libs.androidx.lifecycle.runtime)

    androidTestImplementation(project(":oathid-android-testing"))
    androidTestImplementation(project(":test-support"))
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
