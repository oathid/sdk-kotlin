plugins {
    `kotlin-dsl`
}

gradlePlugin {
    plugins {
        register("licenseScan") {
            id = "oathid.license-scan"
            implementationClass = "dev.oathid.gradle.LicenseScanPlugin"
        }
    }
}

dependencies {
    testImplementation(libs.testng)
}

tasks.test {
    useTestNG()
    // The tests read the license policy of the repository.
    val policy = rootProject.file("../.github/license-policy.json")
    inputs.file(policy)
    systemProperty("oathid.policy", policy.path)
}
