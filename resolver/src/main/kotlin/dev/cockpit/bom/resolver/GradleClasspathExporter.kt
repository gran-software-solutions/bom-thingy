package dev.cockpit.bom.resolver

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * Exports a project's resolved classpath by injecting a Gradle init script
 * that prints one line per resolved artifact:
 *
 *    BOM|<group>|<name>|<version>|<classifier>|<ext>|<absolute file path>
 *
 * Artifacts resolved from a `runtimeClasspath` configuration additionally get
 * a runtime marker line (BOMRT|...) — those are known to ship at runtime.
 */
object GradleClasspathExporter {

    private const val TASK = "bomExportClasspath"
    private const val PREFIX = "BOM|"
    private const val RUNTIME_PREFIX = "BOMRT|"
    private const val TIMEOUT_MINUTES = 15L

    private val INIT_SCRIPT = """
        allprojects { p ->
            tasks.register('$TASK') {
                doLast {
                    p.configurations.findAll { it.isCanBeResolved() }.each { cfg ->
                        try {
                            def prefix = cfg.name == 'runtimeClasspath' ? '$RUNTIME_PREFIX' : '$PREFIX'
                            cfg.resolvedConfiguration.resolvedArtifacts.each { art ->
                                def id = art.moduleVersion.id
                                println prefix + id.group + '|' + id.name + '|' + id.version + '|' + (art.classifier ?: '') + '|' + art.extension + '|' + art.file.absolutePath
                            }
                        } catch (Exception ignored) {
                            // configuration not resolvable in this context
                        }
                    }
                }
            }
        }
    """.trimIndent()

    fun export(projectDir: Path): List<ResolvedArtifact> {
        val gradlew = if (System.getProperty("os.name").lowercase().contains("windows")) "gradlew.bat" else "./gradlew"
        if (!Files.exists(projectDir.resolve(gradlew.removePrefix("./")))) {
            error("no $gradlew found in $projectDir (only Gradle projects are supported right now)")
        }

        val initScript = Files.createTempFile("bom-init", ".gradle")
        Files.writeString(initScript, INIT_SCRIPT)

        val process = ProcessBuilder(
            gradlew, "-q", "--console=plain", "--init-script", initScript.toAbsolutePath().toString(), TASK,
        )
            .directory(projectDir.toFile())
            .start()

        val stdout = process.inputStream.bufferedReader().readText()
        val stderr = process.errorStream.bufferedReader().readText()
        val finished = process.waitFor(TIMEOUT_MINUTES, TimeUnit.MINUTES)
        Files.deleteIfExists(initScript)

        check(finished) { "$gradlew $TASK timed out after $TIMEOUT_MINUTES minutes" }
        if (process.exitValue() != 0) {
            error("$gradlew $TASK failed (${process.exitValue()}):\n$stderr")
        }
        return parse(stdout.lines())
    }

    fun parse(lines: List<String>): List<ResolvedArtifact> =
        lines.mapNotNull(::parseLine)

    fun parseLine(line: String): ResolvedArtifact? {
        val runtime = when {
            line.startsWith(RUNTIME_PREFIX) -> true
            line.startsWith(PREFIX) -> false
            else -> return null
        }
        val parts = line.removePrefix(
            if (runtime) RUNTIME_PREFIX else PREFIX,
        ).split('|')
        if (parts.size < 6) return null
        return ResolvedArtifact(
            group = parts[0],
            name = parts[1],
            version = parts[2],
            classifier = parts[3],
            ext = parts[4].ifBlank { "jar" },
            file = Path.of(parts[5]),
            runtime = runtime,
        )
    }
}
