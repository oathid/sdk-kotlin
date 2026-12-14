// The end-to-end tests of oathid-core on the JVM (issue #7). They run against the test
// stack of test/stack/compose.yaml only with -Poathid.e2e=true:
//
//   docker compose -f test/stack/compose.yaml up --detach --wait
//   ./gradlew :e2e:test -Poathid.e2e=true
//
// Other ports than 8000, 8001 and 8025: -Poathid.e2e.publicPort=18000,
// -Poathid.e2e.adminPort=18001 and -Poathid.e2e.mailpitPort=18025. Not published.

plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        allWarningsAsErrors = true
    }
}

dependencies {
    testImplementation(project(":oathid-core"))
    testImplementation(project(":oathid-android-testing"))
    testImplementation(project(":test-support"))
    testImplementation(libs.kotlin.test.testng)
    testImplementation(libs.testng)
}

val e2e = providers.gradleProperty("oathid.e2e").map { it == "true" }.orElse(false)

tasks.test {
    useTestNG()
    onlyIf("the end-to-end tests need -Poathid.e2e=true and the test stack") { e2e.get() }
    // The stack keeps its state: each run must send its requests again.
    outputs.upToDateWhen { false }
    for (name in listOf("host", "publicPort", "adminPort", "mailpitPort")) {
        providers.gradleProperty("oathid.e2e.$name").orNull?.let { systemProperty("oathid.e2e.$name", it) }
    }
}
