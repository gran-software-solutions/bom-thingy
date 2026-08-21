package dev.cockpit.bom.scanner

import java.io.BufferedInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/**
 * Scans jar/aar archives into class symbols.
 *
 * Handles:
 * - multi-release jars (META-INF/versions/<N>/ overrides base entries)
 * - AARs (nested classes.jar)
 * - zip bombs (entry count / per-entry size caps)
 */
object JarScanner {

    private const val MAX_ENTRIES = 200_000
    private const val MAX_ENTRY_BYTES = 64L * 1024 * 1024
    private const val MAX_NESTING = 2

    fun scan(jar: Path, artifact: ArtifactRef? = null): ScanResult {
        val symbols = LinkedHashMap<String, ClassSymbol>()
        try {
            ZipInputStream(BufferedInputStream(Files.newInputStream(jar))).use { zis ->
                walk(zis, symbols, depth = 0)
            }
        } catch (e: JarScanException) {
            throw e
        } catch (e: Exception) {
            throw JarScanException("failed to scan $jar", e)
        }
        return ScanResult(artifact, jar, symbols.values.toList())
    }

    private fun walk(zis: ZipInputStream, out: MutableMap<String, ClassSymbol>, depth: Int) {
        var count = 0
        while (true) {
            val entry: ZipEntry = zis.nextEntry ?: break
            if (++count > MAX_ENTRIES) throw JarScanException("archive has more than $MAX_ENTRIES entries")
            val name = entry.name
            when {
                name == "classes.jar" && depth < MAX_NESTING -> {
                    // AAR payload: chain a nested reader over the current entry,
                    // then closeEntry() on the parent to keep the outer stream usable.
                    walk(ZipInputStream(zis), out, depth + 1)
                }

                name.endsWith(".class") -> {
                    val bytes = readEntry(zis)
                    if (bytes != null) {
                        ClassFileParser.parse(bytes)?.let { parsed ->
                            // multi-release overrides naturally overwrite the base entry
                            out[parsed.symbol.fqn] = parsed.symbol
                        }
                    }
                }
            }
            zis.closeEntry()
        }
    }

    private fun readEntry(zis: ZipInputStream): ByteArray? {
        val buffer = ByteArrayOutputStreamSane(MAX_ENTRY_BYTES)
        val chunk = ByteArray(64 * 1024)
        while (true) {
            val n = zis.read(chunk)
            if (n < 0) break
            buffer.write(chunk, 0, n)
        }
        return buffer.toByteArray()
    }

    private class ByteArrayOutputStreamSane(private val maxBytes: Long) {
        private var buf = ByteArray(16 * 1024)
        private var len = 0

        fun write(b: ByteArray, off: Int, n: Int) {
            if (len.toLong() + n > maxBytes) throw JarScanException("class entry exceeds $maxBytes bytes")
            ensure(len + n)
            System.arraycopy(b, off, buf, len, n)
            len += n
        }

        fun toByteArray(): ByteArray = buf.copyOf(len)

        private fun ensure(min: Int) {
            if (min <= buf.size) return
            var size = buf.size
            while (size < min) size *= 2
            buf = buf.copyOf(size)
        }
    }
}
