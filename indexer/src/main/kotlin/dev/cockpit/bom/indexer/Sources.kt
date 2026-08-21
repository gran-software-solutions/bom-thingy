package dev.cockpit.bom.indexer

import dev.cockpit.bom.resolver.GradleClasspathExporter
import dev.cockpit.bom.resolver.ResolvedArtifact
import java.nio.file.Files
import java.nio.file.Path

object Sources {

    private val REPORT_ENTRY = Regex("\"gav\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"file\"\\s*:\\s*\"([^\"]+)\"")
    private val SCANNABLE_EXT = setOf("jar", "aar")

    fun fromClasspathFile(path: Path): List<ResolvedArtifact> =
        GradleClasspathExporter.parse(Files.readAllLines(path))

    fun fromReport(path: Path): List<ResolvedArtifact> =
        REPORT_ENTRY.findAll(Files.readString(path)).mapNotNull { match ->
            val (gav, file) = match.destructured
            parseGav(gav, Path.of(file))
        }.toList()

    fun parseGav(gav: String, file: Path): ResolvedArtifact? {
        val parts = gav.split(':')
        if (parts.size < 3) return null
        return ResolvedArtifact(
            group = parts[0],
            name = parts[1],
            version = parts[2],
            classifier = parts.getOrElse(3) { "" },
            ext = "jar",
            file = file,
        )
    }

    /**
     * Runtime manifest lines (one artifact per line, '#' comments allowed):
     *   com.foo:bar:1.2.3                 — GAV
     *   com.foo:bar::jar:1.2.3            — quarkus-app-dependencies.txt format
     *   /path/to/bar-1.2.3.jar            — jar path (matched by file name)
     */
    fun parseRuntimeManifest(path: Path): RuntimeManifest {
        val gavs = mutableSetOf<String>()
        val fileNames = mutableSetOf<String>()
        for (raw in Files.readAllLines(path)) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            when {
                line.endsWith(".jar") || line.endsWith(".aar") -> fileNames.add(line.substringAfterLast('/'))
                else -> {
                    // g:a:v | g:a:v:classifier | quarkus g:a::ext:v | quarkus g:a:classifier:ext:v
                    val p = line.split(':')
                    val normalized = when {
                        p.size == 3 -> line
                        p.size == 4 && p[2].isEmpty() -> "${p[0]}:${p[1]}:${p[3]}"
                        p.size >= 5 ->
                            "${p[0]}:${p[1]}:${p[4]}" + if (p[2].isNotBlank()) ":${p[2]}" else ""

                        else -> line
                    }
                    gavs.add(normalized)
                }
            }
        }
        return RuntimeManifest(gavs, fileNames)
    }

    /** Marks artifacts that ship at runtime according to the manifest. */
    fun applyRuntime(artifacts: List<ResolvedArtifact>, manifest: RuntimeManifest): List<ResolvedArtifact> =
        artifacts.map { a -> if (manifest.matches(a)) a.copy(runtime = true) else a }

    /** Merges duplicates by GAV+ext (OR-ing the runtime flag); returns scannable artifacts + skipped count. */
    fun dedupe(artifacts: List<ResolvedArtifact>): Pair<List<ResolvedArtifact>, Int> {
        val merged = LinkedHashMap<String, ResolvedArtifact>()
        for (a in artifacts) {
            val key = "${a.gav}:${a.ext}"
            val prev = merged[key]
            merged[key] = if (prev == null) a else prev.copy(runtime = prev.runtime || a.runtime)
        }
        val scannable = merged.values.filter { it.ext in SCANNABLE_EXT }
        return scannable to (merged.size - scannable.size)
    }
}

data class RuntimeManifest(
    val gavs: Set<String>,
    val fileNames: Set<String>,
) {
    fun matches(artifact: ResolvedArtifact): Boolean =
        artifact.gav in gavs || artifact.file.fileName.toString() in fileNames
}
