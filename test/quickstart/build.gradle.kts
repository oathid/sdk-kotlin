plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.example.quickstart"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.quickstart"
        minSdk = 24
        targetSdk = 36
    }
}

dependencies {
    implementation("dev.oathid:oathid-android:${providers.gradleProperty("oathid.version").get()}")
}
