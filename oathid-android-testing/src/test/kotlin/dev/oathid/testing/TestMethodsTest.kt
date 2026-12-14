package dev.oathid.testing

import org.testng.annotations.Test
import java.io.File
import kotlin.test.assertTrue

/**
 * TestNG does not run a test method that returns a value, and it reports nothing. A
 * test written as "fun x() = runBlocking { assertFailsWith<...> { } }" returns the
 * exception. This test fails for each such method of this module.
 */
class TestMethodsTest {
    @Test
    fun `each test method returns nothing`() {
        val root = File(TestMethodsTest::class.java.protectionDomain.codeSource.location.toURI())
        val classes = root.walkTopDown().filter { it.extension == "class" }.map {
            it.relativeTo(root).path.removeSuffix(".class").replace(File.separatorChar, '.')
        }.toList()
        assertTrue(classes.isNotEmpty(), "no test classes in $root")
        val bad = classes.flatMap { name ->
            Class.forName(name, false, TestMethodsTest::class.java.classLoader).declaredMethods
                .filter { it.isAnnotationPresent(Test::class.java) && it.returnType != Void.TYPE }
                .map { "$name.${it.name}" }
        }
        assertTrue(bad.isEmpty(), "these test methods return a value, thus TestNG does not run them: $bad")
    }
}
