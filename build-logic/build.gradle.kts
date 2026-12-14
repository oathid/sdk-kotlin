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
