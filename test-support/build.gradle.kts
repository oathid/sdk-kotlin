// Helpers of the end-to-end tests (issue #7): Mailpit, TOTP and the Admin API of the
// test stack. The JVM tests of e2e/ and the instrumented tests of the sample app use
// them. Not published.

import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
        allWarningsAsErrors = true
    }
}

dependencies {
    api(project(":oathid-core"))
}
