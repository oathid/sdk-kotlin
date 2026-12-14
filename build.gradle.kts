// The root project has no code. It holds the plugin versions of the modules
// and the license scan of all modules (build-logic, "./gradlew licenseScan").

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.maven.publish) apply false
    alias(libs.plugins.dokka) apply false
    id("oathid.license-scan")
}

// The publication of the artifacts dev.oathid:oathid-core, oathid-android and
// oathid-android-testing (SDK plan, section 6.2). The tag is the version: the release
// workflow gives it with -Poathid.version=X.Y.Z. The repositories:
//   - GitHub Packages (Maven), with the GitHub token of the workflow
//   - Maven Central through the Central Portal, only when the secrets exist
// Each file gets a PGP signature only when the signing key exists (Maven Central needs it).
val releaseVersion = providers.gradleProperty("oathid.version").getOrElse("0.0.0-SNAPSHOT")
subprojects {
    pluginManager.withPlugin("com.vanniktech.maven.publish") {
        group = "dev.oathid"
        version = releaseVersion
        extensions.configure<com.vanniktech.maven.publish.MavenPublishBaseExtension> {
            coordinates("dev.oathid", project.name, releaseVersion)
            publishToMavenCentral(automaticRelease = true)
            if (providers.gradleProperty("signingInMemoryKey").isPresent) signAllPublications()
            pom {
                name.set(project.name)
                description.set(project.description)
                url.set("https://github.com/oathid/sdk-kotlin")
                inceptionYear.set("2026")
                licenses {
                    license {
                        name.set("Apache-2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                        distribution.set("repo")
                    }
                }
                developers {
                    developer {
                        id.set("oathid")
                        name.set("The OathID maintainers")
                        url.set("https://github.com/oathid")
                    }
                }
                scm {
                    url.set("https://github.com/oathid/sdk-kotlin")
                    connection.set("scm:git:https://github.com/oathid/sdk-kotlin.git")
                    developerConnection.set("scm:git:ssh://git@github.com/oathid/sdk-kotlin.git")
                }
            }
        }
        extensions.configure<PublishingExtension> {
            repositories {
                // The files of the GitHub release: the workflow collects them from this folder.
                maven {
                    name = "Staging"
                    url = uri(rootProject.layout.buildDirectory.dir("staging-repo"))
                }
                maven {
                    name = "GitHubPackages"
                    url = uri("https://maven.pkg.github.com/oathid/sdk-kotlin")
                    // ORG_GRADLE_PROJECT_GitHubPackagesUsername and _Password give the credentials.
                    credentials(PasswordCredentials::class)
                }
            }
        }
    }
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
