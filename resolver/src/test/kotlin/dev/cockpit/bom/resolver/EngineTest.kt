package dev.cockpit.bom.resolver

import dev.cockpit.bom.scanner.TestJars
import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EngineTest {

    @Test
    fun `maps user class references to owning artifacts and detects conflicts`() {
        val proj = Files.createTempDirectory("bom-proj")

        // user code referencing: a guava class (present in 2 jars -> conflict), jdk, and something missing
        val appClass = TestJars.classBytes(
            "com/example/App",
            fields = listOf(TestJars.FieldSpec("map", "Lcom/google/common/collect/ImmutableMap;")),
            methods = listOf(
                TestJars.MethodSpec("go", "(Lcom/missing/Thing;)Ljava/util/List;"),
                TestJars.MethodSpec("ok", "()V"),
            ),
        )
        val classesDir = proj.resolve("build/classes/kotlin/main/com/example")
        Files.createDirectories(classesDir)
        Files.write(classesDir.resolve("App.class"), appClass)

        // two artifacts both providing com.google.common.collect.ImmutableMap
        val immutableMap = TestJars.classBytes("com/google/common/collect/ImmutableMap")
        val guavaJar = TestJars.tempJar("com/google/common/collect/ImmutableMap.class" to immutableMap)
        val shadedJar = TestJars.tempJar("com/google/common/collect/ImmutableMap.class" to immutableMap)

        val cpFile = proj.resolve("classpath.txt")
        cpFile.writeText(
            """
            BOM|com.google.guava|guava|33.0.0||jar|${guavaJar.toAbsolutePath()}
            BOM|org.example|shaded-copy|1.0||jar|${shadedJar.toAbsolutePath()}
            """.trimIndent(),
        )

        val report = Engine.run(
            Engine.Options(projectDir = proj, classpathFile = cpFile),
        )!!

        assertEquals(1, report.summary.userClasses)
        assertEquals(2, report.summary.jars)
        assertEquals(1, report.summary.conflictingClasses)

        val app = report.classes.single()
        assertEquals("com.example.App", app.name)

        val byFqn = app.references.associateBy { it.fqn }

        val mapRef = byFqn.getValue("com.google.common.collect.ImmutableMap")
        assertEquals(RefStatus.RESOLVED, mapRef.status)
        assertEquals(
            listOf("com.google.guava:guava:33.0.0", "org.example:shaded-copy:1.0"),
            mapRef.owners,
        )

        assertEquals(RefStatus.JDK, byFqn.getValue("java.util.List").status)
        assertEquals(RefStatus.UNRESOLVED, byFqn.getValue("com.missing.Thing").status)

        // conflict section lists the duplicated fqn with both owners
        val conflict = report.conflicts.single()
        assertEquals("com.google.common.collect.ImmutableMap", conflict.fqn)
        assertEquals(2, conflict.owners.size)

        // json output exists and contains the mapping
        val json = Files.readString(proj.resolve("build/bom-report.json"))
        assertTrue("\"com.google.common.collect.ImmutableMap\"" in json)
    }

    @Test
    fun `parses exporter lines`() {
        val artifact = GradleClasspathExporter.parseLine("BOM|com.google.guava|guava|33.0.0||jar|/tmp/guava.jar")!!
        assertEquals("com.google.guava", artifact.group)
        assertEquals("guava", artifact.name)
        assertEquals("33.0.0", artifact.version)
        assertEquals("", artifact.classifier)
        assertEquals("/tmp/guava.jar", artifact.file.toString())
        assertEquals("com.google.guava:guava:33.0.0", artifact.gav)

        val classified = GradleClasspathExporter.parseLine("BOM|junit|junit|4.13|tests|jar|/tmp/junit.jar")!!
        assertEquals("tests", classified.classifier)
        assertEquals("junit:junit:4.13:tests", classified.gav)

        assertEquals(null, GradleClasspathExporter.parseLine("> Task :build"))
    }
}
