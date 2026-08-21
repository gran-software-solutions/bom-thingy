package dev.cockpit.bom.indexer

import dev.cockpit.bom.resolver.GradleClasspathExporter
import dev.cockpit.bom.resolver.ResolvedArtifact
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SourcesTest {

    private fun artifact(gav: String, file: String = "/tmp/${gav.replace(':', '-')}.jar", runtime: Boolean = false) =
        ResolvedArtifact(
            group = gav.split(':')[0],
            name = gav.split(':')[1],
            version = gav.split(':')[2],
            file = Path.of(file),
            runtime = runtime,
        )

    @Test
    fun `manifest parses GAV, quarkus and jar-path lines`() {
        val f = Files.createTempFile("bom-rt", ".txt")
        f.writeText(
            """
            # comment line
            com.foo:bar:1.2.3
            com.baz:qux::jar:4.5.6
            org.xmlresolver:xmlresolver:data:jar:5.3.3
            /opt/app/lib/named-7.8.9.jar

            """.trimIndent(),
        )
        val manifest = Sources.parseRuntimeManifest(f)
        assertEquals(
            setOf("com.foo:bar:1.2.3", "com.baz:qux:4.5.6", "org.xmlresolver:xmlresolver:5.3.3:data"),
            manifest.gavs,
        )
        assertEquals(setOf("named-7.8.9.jar"), manifest.fileNames)
    }

    @Test
    fun `applyRuntime flags matching artifacts by gav and by file name`() {
        val manifest = RuntimeManifest(setOf("com.foo:bar:1.2.3"), setOf("named-7.8.9.jar"))
        val result = Sources.applyRuntime(
            listOf(artifact("com.foo:bar:1.2.3"), artifact("com.other:zap:9.9.9", "/opt/lib/named-7.8.9.jar")),
            manifest,
        )
        assertTrue(result[0].runtime)
        assertTrue(result[1].runtime)
    }

    @Test
    fun `dedupe merges duplicate gavs OR-ing the runtime flag`() {
        val merged = Sources.dedupe(
            listOf(
                artifact("com.foo:bar:1.0"),
                artifact("com.foo:bar:1.0", runtime = true),
                artifact("com.pom:pom:1.0", file = "/tmp/x.module").copy(ext = "module"),
            ),
        )
        assertEquals(1, merged.first.size)
        assertTrue(merged.first.single().runtime)
        assertEquals(1, merged.second)
    }

    @Test
    fun `classpath parser understands BOMRT prefix`() {
        val rt = GradleClasspathExporter.parseLine("BOMRT|g|a|1.0||jar|/tmp/a-1.0.jar")
        val plain = GradleClasspathExporter.parseLine("BOM|g|a|1.0||jar|/tmp/a-1.0.jar")
        assertTrue(rt!!.runtime)
        assertFalse(plain!!.runtime)
    }
}
