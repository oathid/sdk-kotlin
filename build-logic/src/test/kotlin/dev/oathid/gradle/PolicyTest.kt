package dev.oathid.gradle

import org.testng.Assert.assertEquals
import org.testng.Assert.assertTrue
import org.testng.annotations.Test
import java.io.File

/**
 * The license scan enforces the exceptions of .github/license-policy.json. The test
 * reads the policy of the repository, thus it fails if a change of the policy widens an
 * exception (record 0030 of the OathID design records for junit:junit).
 */
class PolicyTest {
    private val policy = Policy.read(File(System.getProperty("oathid.policy")))

    private fun decide(version: String, vararg uses: String): String {
        val component = Component("junit", "junit", version)
        component.usedBy += uses
        return policy.decide(component, listOf("EPL-1.0"))
    }

    @Test
    fun junitIsPermittedInTheTestConfigurationsOfTheSampleApp() {
        assertEquals(decide("4.13.2", ":sample:debugAndroidTestRuntimeClasspath"), "ok (exception)")
        assertEquals(decide("4.13.2", ":sample:debugAndroidTestRuntimeClasspath", ":sample:debugUnitTestRuntimeClasspath"), "ok (exception)")
    }

    @Test
    fun junitInARuntimeClasspathOfTheSampleAppFails() {
        assertTrue(decide("4.13.2", ":sample:debugAndroidTestRuntimeClasspath", ":sample:releaseRuntimeClasspath").startsWith("FAIL"))
        assertTrue(decide("4.13.2", ":sample:debugRuntimeClasspath").startsWith("FAIL"))
    }

    @Test
    fun junitInADifferentProjectFails() {
        assertTrue(decide("4.13.2", ":oathid-core:testRuntimeClasspath").startsWith("FAIL"))
        assertTrue(decide("4.13.2", ":oathid-android:debugAndroidTestRuntimeClasspath").startsWith("FAIL"))
        assertTrue(decide("4.13.2", ":sample-other:debugAndroidTestRuntimeClasspath").startsWith("FAIL"))
    }

    @Test
    fun aDifferentVersionOfJunitFails() {
        assertTrue(decide("4.13.3", ":sample:debugAndroidTestRuntimeClasspath").startsWith("FAIL"))
    }

    @Test
    fun aDifferentLicenseThatIsNotPermittedFails() {
        val component = Component("org.example", "lib", "1.0").apply { usedBy += ":sample:debugAndroidTestRuntimeClasspath" }
        assertTrue(policy.decide(component, listOf("EPL-1.0")).startsWith("FAIL"))
        assertEquals(policy.decide(component, listOf("Apache-2.0")), "ok")
    }

    @Test
    fun theTestConfigurationsAreTheUnitAndInstrumentedTests() {
        assertTrue(isTestConfiguration("testRuntimeClasspath"))
        assertTrue(isTestConfiguration("debugUnitTestRuntimeClasspath"))
        assertTrue(isTestConfiguration("debugAndroidTestRuntimeClasspath"))
        assertTrue(!isTestConfiguration("releaseRuntimeClasspath"))
        assertTrue(!isTestConfiguration("testFixturesRuntimeClasspath"))
    }
}
