package dev.cockpit.bom.scanner

import org.objectweb.asm.Opcodes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClassFileParserTest {

    @Test
    fun `collects references from hierarchy, descriptors, annotations and signatures`() {
        val bytes = TestJars.classBytes(
            "com/acme/User",
            superName = "com/google/common/collect/ImmutableMap",
            fields = listOf(
                TestJars.FieldSpec("mapper", "Lcom/fasterxml/jackson/databind/ObjectMapper;"),
                TestJars.FieldSpec(
                    "multi",
                    "Ljava/util/Map;",
                    signature = "Ljava/util/Map<Lcom/google/common/collect/ImmutableMultimap;Ljava/lang/String;>;",
                ),
                TestJars.FieldSpec("list", "[Ljava/io/File;"),
            ),
            methods = listOf(
                TestJars.MethodSpec("convert", "(Lcom/acme/Other;)Ljava/sql/Timestamp;"),
            ),
            annotations = listOf("Lorg/jetbrains/annotations/NotNull;"),
        )

        val parsed = ClassFileParser.parse(bytes)!!

        assertEquals("com.acme.User", parsed.symbol.fqn)
        assertTrue(parsed.references.containsAll(listOf("com.google.common.collect.ImmutableMap")))
        // field descriptor + generic signature payload
        assertTrue("com.fasterxml.jackson.databind.ObjectMapper" in parsed.references)
        assertTrue("com.google.common.collect.ImmutableMultimap" in parsed.references)
        // array element type
        assertTrue("java.io.File" in parsed.references)
        // method return + param types
        assertTrue("java.sql.Timestamp" in parsed.references)
        assertTrue("com.acme.Other" in parsed.references)
        // annotation
        assertTrue("org.jetbrains.annotations.NotNull" in parsed.references)
    }

    @Test
    fun `excludes self reference and primitives`() {
        val bytes = TestJars.classBytes(
            "com/acme/Self",
            interfaces = listOf("com/acme/Self"), // degenerate but legal for the test
            methods = listOf(TestJars.MethodSpec("m", "(IJ)V")),
        )

        val parsed = ClassFileParser.parse(bytes)!!

        assertFalse("com.acme.Self" in parsed.references) // self is excluded
        assertFalse("int" in parsed.references)
        assertFalse("long" in parsed.references)
        assertFalse("void" in parsed.references)
        assertTrue(parsed.symbol.interfaces.contains("com.acme.Self"))
    }
}
