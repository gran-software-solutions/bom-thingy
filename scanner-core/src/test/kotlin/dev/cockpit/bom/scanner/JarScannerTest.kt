package dev.cockpit.bom.scanner

import org.objectweb.asm.Opcodes
import java.nio.file.Files
import kotlin.io.path.extension
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class JarScannerTest {

    @Test
    fun `extracts kinds, packages and hierarchy`() {
        val jar = TestJars.tempJar(
            "com/acme/Animal.class" to TestJars.classBytes(
                "com/acme/Animal",
                access = Opcodes.ACC_PUBLIC or Opcodes.ACC_ABSTRACT or Opcodes.ACC_INTERFACE,
            ),
            "com/acme/Cat.class" to TestJars.classBytes(
                "com/acme/Cat",
                superName = "java/lang/Object",
                interfaces = listOf("com/acme/Animal"),
            ),
            "com/acme/Color.class" to TestJars.classBytes(
                "com/acme/Color",
                superName = "java/lang/Enum",
                access = Opcodes.ACC_PUBLIC or Opcodes.ACC_FINAL or Opcodes.ACC_SUPER or Opcodes.ACC_ENUM,
            ),
            "com/acme/Nullable.class" to TestJars.classBytes(
                "com/acme/Nullable",
                interfaces = listOf("java/lang/annotation/Annotation"),
                access = Opcodes.ACC_PUBLIC or Opcodes.ACC_ABSTRACT or Opcodes.ACC_INTERFACE or Opcodes.ACC_ANNOTATION,
            ),
            "com/acme/Point.class" to TestJars.classBytes(
                "com/acme/Point",
                superName = "java/lang/Record",
                access = Opcodes.ACC_PUBLIC or Opcodes.ACC_FINAL or Opcodes.ACC_SUPER or Opcodes.ACC_RECORD,
                version = Opcodes.V17,
            ),
        )

        val result = JarScanner.scan(jar)

        assertEquals(5, result.symbols.size)
        val byFqn = result.symbols.associateBy { it.fqn }
        assertEquals(SymbolKind.INTERFACE, byFqn["com.acme.Animal"]?.kind)
        assertEquals(SymbolKind.CLASS, byFqn["com.acme.Cat"]?.kind)
        assertEquals(listOf("com.acme.Animal"), byFqn["com.acme.Cat"]?.interfaces)
        assertEquals(SymbolKind.ENUM, byFqn["com.acme.Color"]?.kind)
        assertEquals(SymbolKind.ANNOTATION, byFqn["com.acme.Nullable"]?.kind)
        assertEquals(SymbolKind.RECORD, byFqn["com.acme.Point"]?.kind)

        val cat = assertNotNull(byFqn["com.acme.Cat"])
        assertEquals("com.acme", cat.packageName)
        assertEquals("Cat", cat.simpleName)
    }

    @Test
    fun `multi-release versioned entry overrides base`() {
        val base = TestJars.classBytes("com/acme/Foo")
        val newer = TestJars.classBytes("com/acme/Foo", methods = listOf(TestJars.MethodSpec("v11", "()V")))
        val jar = TestJars.tempJar(
            "com/acme/Foo.class" to base,
            "META-INF/MANIFEST.MF" to "Multi-Release: true\n".toByteArray(),
            "META-INF/versions/11/com/acme/Foo.class" to newer,
        )

        val result = JarScanner.scan(jar)

        assertEquals(1, result.symbols.size)
        val foo = result.symbols.single()
        assertEquals("com.acme.Foo", foo.fqn)
    }

    @Test
    fun `scans nested classes jar inside aar`() {
        val innerJar = TestJars.jar(
            Files.createTempFile("inner", ".jar"),
            entries = listOf("com/acme/Inside.class" to TestJars.classBytes("com/acme/Inside")),
        )
        val innerJarBytes = Files.readAllBytes(innerJar)

        val aarPath = Files.createTempFile("lib", ".aar")
        TestJars.jar(aarPath, stored = false, entries = listOf("classes.jar" to innerJarBytes))

        val result = JarScanner.scan(aarPath)

        assertEquals(1, result.symbols.size)
        assertEquals("com.acme.Inside", result.symbols.single().fqn)
    }

    @Test
    fun `skips module-info and keeps package-info as annotation`() {
        val moduleInfo = buildModuleInfo()
        val pkgInfo = TestJars.classBytes(
            "com/acme/package-info",
            access = Opcodes.ACC_INTERFACE or Opcodes.ACC_ABSTRACT or Opcodes.ACC_ANNOTATION,
        )
        val jar = TestJars.tempJar(
            "module-info.class" to moduleInfo,
            "com/acme/package-info.class" to pkgInfo,
        )

        val result = JarScanner.scan(jar)

        assertTrue(result.symbols.none { it.simpleName == "module-info" })
        assertEquals(1, result.symbols.size)
        assertEquals(SymbolKind.ANNOTATION, result.symbols.single().kind)
    }
}

/** Minimal valid module-info class so the scanner's skip logic is exercised. */
private fun buildModuleInfo(): ByteArray {
    val cw = org.objectweb.asm.ClassWriter(0)
    cw.visit(org.objectweb.asm.Opcodes.V9, org.objectweb.asm.Opcodes.ACC_MODULE, "module-info", null, null, null)
    cw.visitModule("com.acme", org.objectweb.asm.Opcodes.ACC_OPEN, null).visitEnd()
    cw.visitEnd()
    return cw.toByteArray()
}
