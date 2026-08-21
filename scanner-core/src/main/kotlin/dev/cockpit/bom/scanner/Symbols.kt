package dev.cockpit.bom.scanner

import java.nio.file.Path

enum class SymbolKind { CLASS, INTERFACE, ENUM, RECORD, ANNOTATION }

data class ArtifactRef(
    val group: String,
    val name: String,
    val version: String,
    val classifier: String = "",
    val ext: String = "jar",
) {
    val gav: String
        get() = "$group:$name:$version" + if (classifier.isNotEmpty()) ":$classifier" else ""
}

data class ClassSymbol(
    val fqn: String,
    val packageName: String,
    val simpleName: String,
    val kind: SymbolKind,
    val superType: String?,
    val interfaces: List<String>,
)

data class ScanResult(
    val artifact: ArtifactRef?,
    val jarPath: Path,
    val symbols: List<ClassSymbol>,
)

class JarScanException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
