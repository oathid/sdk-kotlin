package dev.oathid.gradle

import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.UnresolvedDependencyResult
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.w3c.dom.Element
import java.io.File
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The license scan of records 0003 and 0029: "./gradlew licenseScan".
 *
 * The scan resolves the runtime classpaths of each project: the
 * dependencies of the published artifacts, of the tests and of the sample
 * app. It reads the licenses from the POM file of each module, and from the
 * parent POM files if the module has no license. Each module must have a
 * license of the "allowed" list of .github/license-policy.json, or an
 * exception of that file. Else the task fails.
 *
 * The scan does not examine the build tools: the Gradle plugins, the Kotlin
 * compiler, Android lint and the Android SDK. They are the toolchain, as the
 * Go toolchain is for oathid/oathid. No artifact of a release contains them.
 */
class LicenseScanPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        require(target == target.rootProject) { "Apply oathid.license-scan to the root project only." }
        val collectors = target.allprojects.map { p ->
            p.tasks.register("licenseComponents", LicenseComponentsTask::class.java) {
                group = "verification"
                description = "Writes the modules of the runtime classpaths of this project for licenseScan."
                output.set(p.layout.buildDirectory.file("license-scan/components.tsv"))
                // The dependencies are not task inputs, thus the task runs each time.
                outputs.upToDateWhen { false }
                notCompatibleWithConfigurationCache("The task resolves the configurations of its project.")
            }
        }
        target.tasks.register("licenseScan", LicenseScanTask::class.java) {
            group = "verification"
            description = "Scans the licenses of the dependencies against .github/license-policy.json."
            dependsOn(collectors)
            inputs.files(collectors.map { c -> c.flatMap { it.output } })
            notCompatibleWithConfigurationCache("The scan resolves the POM files in the root project.")
        }
    }
}

/*
 * Each project resolves its own configurations: Gradle does not let a task of
 * one project resolve the configurations of a different project.
 */
abstract class LicenseComponentsTask : DefaultTask() {
    @get:OutputFile
    abstract val output: RegularFileProperty

    @TaskAction
    fun collect() {
        val lines = sortedSetOf<String>()
        val unresolved = mutableListOf<String>()
        for (c in project.configurations) {
            if (!c.isCanBeResolved || !scanned(c.name)) continue
            val result = c.incoming.resolutionResult
            result.allDependencies.filterIsInstance<UnresolvedDependencyResult>().forEach {
                unresolved += "${project.path}:${c.name}: ${it.attempted.displayName}: ${it.failure.message}"
            }
            for (component in result.allComponents) {
                val id = component.id as? ModuleComponentIdentifier ?: continue
                lines += "${id.group}:${id.module}:${id.version}\t${project.path}:${c.name}"
            }
        }
        if (unresolved.isNotEmpty()) {
            throw GradleException("licenseScan: these dependencies did not resolve:\n" + unresolved.joinToString("\n"))
        }
        output.get().asFile.apply { parentFile.mkdirs() }.writeText(lines.joinToString("\n", postfix = "\n"))
    }

    /* The runtime classpaths only, not the classpaths of the compiler and of lint. */
    private fun scanned(name: String): Boolean =
        name == "runtimeClasspath" || (name.endsWith("RuntimeClasspath") && !name.contains("kotlin", ignoreCase = true))
}

abstract class LicenseScanTask : DefaultTask() {
    @TaskAction
    fun scan() {
        val root = project.rootProject
        val policy = Policy.read(root.file(".github/license-policy.json"))
        val components = sortedMapOf<String, Component>()
        for (file in inputs.files) {
            if (!file.isFile) continue
            file.readLines().filter { it.isNotBlank() }.forEach { line ->
                val (coordinates, use) = line.split('\t', limit = 2)
                val (group, module, version) = coordinates.split(':', limit = 3)
                components.getOrPut(coordinates) { Component(group, module, version) }.usedBy += use
            }
        }

        val report = StringBuilder()
        val violations = mutableListOf<String>()
        for (component in components.values) {
            val found = licensesOf(component.group, component.module, component.version)
            val spdx = found.map { normalize(it) }
            val decision = policy.decide(component, spdx)
            report.append("${component.key}\t${spdx.joinToString(" OR ") { it ?: "UNKNOWN" }}\t$decision\n")
            if (decision.startsWith("FAIL")) {
                val raw = found.joinToString("; ") { "${it.name} <${it.url}>" }.ifEmpty { "no license in the POM files" }
                violations += "${component.key}: $decision ($raw). Used by: ${component.usedBy.sorted().joinToString(", ")}"
            }
        }
        val out = root.layout.buildDirectory.file("reports/license-scan.tsv").get().asFile
        out.parentFile.mkdirs()
        out.writeText(report.toString())
        logger.lifecycle("licenseScan: ${components.size} modules scanned. Report: ${out.relativeTo(root.projectDir)}")
        if (violations.isNotEmpty()) {
            throw GradleException(
                "licenseScan: ${violations.size} modules have a license that is not permitted:\n" +
                    violations.joinToString("\n") +
                    "\nUse a different dependency, or get an exception with a cause in .github/license-policy.json.",
            )
        }
    }

    /* The POM file of a module. A download failure stops the scan with its cause. */
    private fun pom(group: String, module: String, version: String): File {
        val dependency = project.dependencies.create("$group:$module:$version@pom")
        val configuration = project.configurations.detachedConfiguration(dependency).apply { isTransitive = false }
        try {
            return configuration.singleFile
        } catch (e: Exception) {
            throw GradleException("licenseScan: cannot get the POM file of $group:$module:$version. Run the scan again.", e)
        }
    }

    /* The licenses of the POM file, or of the nearest parent POM file with licenses. */
    private fun licensesOf(group: String, module: String, version: String, depth: Int = 0): List<License> {
        if (depth > 8) return emptyList()
        val file = pom(group, module, version)
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val document = factory.newDocumentBuilder().parse(file)
        val projectElement = document.documentElement
        val licenses = projectElement.child("licenses")?.children("license").orEmpty().map {
            License(it.child("name")?.textContent?.trim().orEmpty(), it.child("url")?.textContent?.trim().orEmpty())
        }
        if (licenses.isNotEmpty()) return licenses
        val parent = projectElement.child("parent") ?: return emptyList()
        val pg = parent.child("groupId")?.textContent?.trim() ?: return emptyList()
        val pa = parent.child("artifactId")?.textContent?.trim() ?: return emptyList()
        val pv = parent.child("version")?.textContent?.trim() ?: return emptyList()
        return licensesOf(pg, pa, pv, depth + 1)
    }
}

data class License(val name: String, val url: String)

class Component(val group: String, val module: String, val version: String) {
    val key: String get() = "$group:$module:$version"
    val usedBy: MutableSet<String> = sortedSetOf()
}

private fun Element.child(tag: String): Element? = children(tag).firstOrNull()

private fun Element.children(tag: String): List<Element> {
    val nodes = childNodes
    return (0 until nodes.length).map { nodes.item(it) }.filterIsInstance<Element>().filter { it.tagName == tag }
}

/*
 * A configuration of tests only: the unit tests and the instrumented tests. The test
 * fixtures are not test configurations, because a library publishes them.
 */
internal fun isTestConfiguration(name: String): Boolean =
    !name.contains("testFixtures", ignoreCase = true) &&
        (name.startsWith("test") || name.contains("UnitTest") || name.contains("AndroidTest"))

/* The SPDX ID of a license of a POM file, or null if the scan does not know the license. */
internal fun normalize(license: License): String? {
    val url = license.url.lowercase()
    val name = license.name.lowercase()
    val byUrl = when {
        url.contains("apache.org/licenses/license-2.0") -> "Apache-2.0"
        url.contains("opensource.org/licenses/mit-0") -> "MIT-0"
        url.contains("opensource.org/licenses/mit") -> "MIT"
        url.contains("opensource.org/licenses/bsd-3-clause") -> "BSD-3-Clause"
        url.contains("opensource.org/licenses/bsd-2-clause") -> "BSD-2-Clause"
        url.contains("opensource.org/licenses/isc") -> "ISC"
        url.contains("eclipse.org/legal/epl-v10") || url.contains("eclipse.org/legal/epl-1.0") -> "EPL-1.0"
        url.contains("eclipse.org/legal/epl-2.0") || url.contains("eclipse.org/legal/epl-v20") -> "EPL-2.0"
        else -> null
    }
    if (byUrl != null) return byUrl
    return when {
        name.contains("apache") && Regex("""\b2(\.0)?\b""").containsMatchIn(name) -> "Apache-2.0"
        name == "mit-0" || name.contains("mit no attribution") -> "MIT-0"
        Regex("""^(the )?mit( license)?$""").matches(name) -> "MIT"
        Regex("""bsd.?3|3.?clause|new bsd|revised bsd|modified bsd""").containsMatchIn(name) -> "BSD-3-Clause"
        Regex("""bsd.?2|2.?clause|simplified bsd""").containsMatchIn(name) -> "BSD-2-Clause"
        Regex("""^isc( license)?$""").matches(name) -> "ISC"
        name.contains("eclipse public license") && name.contains("1.0") -> "EPL-1.0"
        name.contains("eclipse public license") && name.contains("2.0") -> "EPL-2.0"
        else -> null
    }
}

class Policy(private val allowed: Set<String>, private val exceptions: List<Exception>) {
    class Exception(
        val module: String,
        val version: String?,
        val license: String,
        val projects: List<String>,
        val testOnly: Boolean,
    ) {
        /* A use is "<project path>:<configuration>". */
        fun covers(use: String): Boolean {
            val projectOk = projects.isEmpty() || projects.any { use.startsWith("$it:") }
            return projectOk && (!testOnly || isTestConfiguration(use.substringAfterLast(':')))
        }
    }

    /*
     * A POM file with two or more licenses gives a choice of licenses. Thus
     * one permitted license is sufficient.
     */
    fun decide(component: Component, licenses: List<String?>): String {
        if (licenses.isEmpty()) return "FAIL: no license"
        if (licenses.any { it != null && it in allowed }) return "ok"
        val module = "${component.group}:${component.module}"
        val matching = exceptions.filter {
            it.module == module && (it.version == null || it.version == component.version) && it.license in licenses
        }
        if (matching.isNotEmpty()) {
            // Each use must have an exception that covers it. Two exceptions can cover different projects.
            val uncovered = component.usedBy.filter { use -> matching.none { it.covers(use) } }
            if (uncovered.isEmpty()) return "ok (exception)"
            return "FAIL: the exceptions for $module do not cover ${uncovered.joinToString(", ")}"
        }
        if (licenses.any { it == null }) return "FAIL: unknown license"
        return "FAIL: ${licenses.joinToString(" OR ")} is not permitted"
    }

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun read(file: File): Policy {
            val json = JsonSlurper().parse(file) as Map<String, Any?>
            val allowed = (json["allowed"] as List<String>).toSet()
            val exceptions = (json["exceptions"] as List<Map<String, Any?>>? ?: emptyList())
                .filter { it["ecosystem"] == "maven" }
                .map {
                    Exception(
                        module = it["package"] as String,
                        version = it["version"] as String?,
                        license = it["license"] as String,
                        projects = (it["project"] as List<String>?) ?: emptyList(),
                        testOnly = it["test_only"] == true,
                    )
                }
            return Policy(allowed, exceptions)
        }
    }
}
