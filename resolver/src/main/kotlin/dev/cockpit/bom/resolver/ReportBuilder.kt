package dev.cockpit.bom.resolver

import dev.cockpit.bom.scanner.ParsedClass
import dev.cockpit.bom.scanner.ScanResult
import java.nio.file.Path
import java.time.Instant

object ReportBuilder {

    private val JDK_PREFIXES = listOf(
        "java.", "javax.", "jdk.", "sun.", "com.sun.", "org.w3c.dom.", "org.xml.sax.",
    )

    fun build(
        projectDir: Path,
        artifactScans: List<Pair<ResolvedArtifact, ScanResult>>,
        userClasses: List<ParsedClass>,
    ): Report {
        // fqn -> owning GAVs across the whole resolved classpath
        val owners = HashMap<String, MutableSet<String>>()
        for ((_, scan) in artifactScans) {
            for (symbol in scan.symbols) {
                owners.getOrPut(symbol.fqn) { mutableSetOf() }.add(scan.artifact?.gav ?: continue)
            }
        }

        val userFqns = userClasses.map { it.symbol.fqn }.toSet()
        var resolvedRefs = 0
        var jdkRefs = 0
        var unresolvedRefs = 0
        val unresolvedSet = sortedSetOf<String>()
        val classes = mutableListOf<ClassReport>()

        for (userClass in userClasses.sortedBy { it.symbol.fqn }) {
            val refs = userClass.references.sorted().map { ref ->
                when {
                    ref in userFqns -> RefResolution(ref, emptyList(), RefStatus.RESOLVED).also { resolvedRefs++ }

                    else -> {
                        val gavs = owners[ref].orEmpty().sorted()
                        when {
                            gavs.isNotEmpty() -> RefResolution(ref, gavs, RefStatus.RESOLVED).also { resolvedRefs++ }
                            isJdk(ref) -> RefResolution(ref, emptyList(), RefStatus.JDK).also { jdkRefs++ }
                            else -> RefResolution(ref, emptyList(), RefStatus.UNRESOLVED)
                                .also {
                                    unresolvedRefs++
                                    unresolvedSet.add(ref)
                                }
                        }
                    }
                }
            }
            classes.add(ClassReport(userClass.symbol.fqn, refs))
        }

        val conflicts = owners.filterValues { it.size > 1 }
            .map { (fqn, gavs) -> Conflict(fqn, gavs.sorted()) }
            .sortedBy { it.fqn }

        return Report(
            project = projectDir.toAbsolutePath().toString(),
            generatedAt = Instant.now(),
            summary = Summary(
                userClasses = userClasses.size,
                resolvedRefs = resolvedRefs,
                jdkRefs = jdkRefs,
                unresolvedRefs = unresolvedRefs,
                jars = artifactScans.size,
                conflictingClasses = conflicts.size,
            ),
            artifacts = artifactScans.map { (artifact, scan) ->
                ArtifactSummary(artifact.gav, artifact.file.toString(), scan.symbols.size)
            }.sortedByDescending { it.classCount },
            conflicts = conflicts,
            unresolved = unresolvedSet.toList(),
            classes = classes,
        )
    }

    fun isJdk(fqn: String): Boolean = JDK_PREFIXES.any { fqn.startsWith(it) }
}
