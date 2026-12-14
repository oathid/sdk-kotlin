// The root project has no code. It holds the plugin versions of the modules
// and the license scan of all modules (build-logic, "./gradlew licenseScan").

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    id("oathid.license-scan")
}
