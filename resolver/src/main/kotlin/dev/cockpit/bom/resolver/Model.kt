package dev.cockpit.bom.resolver

import java.nio.file.Path
import java.time.Instant

data class ResolvedArtifact(
    val group: String,
    val name: String,
    val version: String,
    val classifier: String = "",
    val ext: String = "jar",
    val file: Path,
    /** true when the artifact is known to ship at runtime (runtimeClasspath / runtime manifest). */
    val runtime: Boolean = false,
) {
    val gav: String
        get() = "$group:$name:$version" + if (classifier.isNotEmpty()) ":$classifier" else ""
}

enum class RefStatus { RESOLVED, JDK, UNRESOLVED }

data class RefResolution(
    val fqn: String,
    val owners: List<String>,
    val status: RefStatus,
)

data class ClassReport(
    val name: String,
    val references: List<RefResolution>,
)

data class Conflict(val fqn: String, val owners: List<String>)

data class ArtifactSummary(
    val gav: String,
    val file: String,
    val classCount: Int,
)

data class Summary(
    val userClasses: Int,
    val resolvedRefs: Int,
    val jdkRefs: Int,
    val unresolvedRefs: Int,
    val jars: Int,
    val conflictingClasses: Int,
)

data class Report(
    val project: String,
    val generatedAt: Instant,
    val summary: Summary,
    val artifacts: List<ArtifactSummary>,
    val conflicts: List<Conflict>,
    val unresolved: List<String>,
    val classes: List<ClassReport>,
)
