// The root project has no code. It holds the plugin versions of the modules
// and the license scan of all modules (build-logic, "./gradlew licenseScan").

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    id("oathid.license-scan")
}

// The copy of the API contract in openapi/ (SDK plan, section 5.1). The two tasks run
// scripts/contract.sh: "./gradlew syncContract [-Ptag=v0.10.0]" copies the contract of a
// server release, and "./gradlew checkContract" fails if the copy is not the copy of
// openapi/SOURCE.
tasks.register<Exec>("syncContract") {
    group = "contract"
    description = "Copies api/openapi/ and api/vectors/ of a release of oathid/oathid into openapi/."
    val tag = providers.gradleProperty("tag")
    commandLine(listOf("scripts/contract.sh", "sync") + listOfNotNull(tag.orNull))
}

tasks.register<Exec>("checkContract") {
    group = "contract"
    description = "Fails if openapi/ is not the copy of the commit in openapi/SOURCE."
    commandLine("scripts/contract.sh", "check")
}
