package dev.cockpit.bom.scanner

import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.io.BufferedOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.zip.CRC32
import kotlin.io.path.outputStream

object TestJars {

    fun classBytes(
        internalName: String,
        superName: String = "java/lang/Object",
        interfaces: List<String> = emptyList(),
        access: Int = Opcodes.ACC_PUBLIC or Opcodes.ACC_SUPER,
        signature: String? = null,
        fields: List<FieldSpec> = emptyList(),
        methods: List<MethodSpec> = emptyList(),
        annotations: List<String> = emptyList(),
        version: Int = Opcodes.V17,
    ): ByteArray {
        val cw = ClassWriter(0)
        cw.visit(
            version, access, internalName, signature,
            superName, interfaces.toTypedArray(),
        )
        annotations.forEach { cw.visitAnnotation(it, true).visitEnd() }
        fields.forEach { f ->
            cw.visitField(f.access, f.name, f.descriptor, f.signature, null).visitEnd()
        }
        methods.forEach { m ->
            cw.visitMethod(m.access, m.name, m.descriptor, m.signature, null).visitEnd()
        }
        cw.visitEnd()
        return cw.toByteArray()
    }

    data class FieldSpec(val name: String, val descriptor: String, val signature: String? = null, val access: Int = Opcodes.ACC_PRIVATE)
    data class MethodSpec(val name: String, val descriptor: String, val signature: String? = null, val access: Int = Opcodes.ACC_PUBLIC)

    /** Writes a real zip archive; entries are written in the given order. */
    fun jar(path: Path, vararg entries: Pair<String, ByteArray>): Path =
        jar(path, stored = false, entries = entries.toList())

    fun jar(path: Path, stored: Boolean = false, entries: List<Pair<String, ByteArray>>): Path {
        JarOutputStream(BufferedOutputStream(path.outputStream())).use { jos ->
            entries.forEach { (name, bytes) ->
                val entry = if (stored) {
                    JarEntry(name).apply {
                        method = JarEntry.STORED
                        size = bytes.size.toLong()
                        crc = CRC32().apply { update(bytes) }.value
                    }
                } else {
                    JarEntry(name)
                }
                jos.putNextEntry(entry)
                jos.write(bytes)
                jos.closeEntry()
            }
        }
        return path
    }

    fun tempJar(vararg entries: Pair<String, ByteArray>): Path =
        jar(Files.createTempFile("bom", ".jar"), *entries)
}
