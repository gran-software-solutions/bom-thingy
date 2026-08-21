package dev.cockpit.bom.resolver

import dev.cockpit.bom.scanner.ArtifactRef
import dev.cockpit.bom.scanner.ClassFileParser
import dev.cockpit.bom.scanner.JarScanner
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.FileVisitResult
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.io.path.extension
import kotlin.io.path.inputStream

object Engine {

    data class Options(
        val projectDir: Path,
        val classpathFile: Path? = null,
        val out: Path? = null,
        val exportOnly: Boolean = false,
        val db: DbConfig? = null,
    )

    private val PRUNE_DIRS = setOf(".git", "node_modules", ".gradle", ".idea", ".kotlin")

    /** @return the report, or null when only exporting the classpath dump. */
    fun run(options: Options): Report? {
        val projectDir = options.projectDir.toAbsolutePath().normalize()
        check(Files.isDirectory(projectDir)) { "project dir does not exist: $projectDir" }

        // 1. resolved classpath
        val artifacts = options.classpathFile
            ?.let { GradleClasspathExporter.parse(Files.readAllLines(it)) }
            ?: GradleClasspathExporter.export(projectDir)

        val dumpPath = projectDir.resolve("build/bom-classpath.txt")
        Files.createDirectories(dumpPath.parent)
        Files.writeString(
            dumpPath,
            artifacts.joinToString("\n") { "BOM|${it.group}|${it.name}|${it.version}|${it.classifier}|${it.ext}|${it.file}" },
        )
        println("resolved ${artifacts.size} artifacts, dump: $dumpPath")

        if (options.exportOnly) return null

        // 2. dedupe by file path, drop missing files
        val unique = artifacts.distinctBy { it.file.toString() }.filter { Files.exists(it.file) }

        // 3. scan jars in parallel
        val pool = Executors.newFixedThreadPool(minOf(8, Runtime.getRuntime().availableProcessors()))
        val scans = try {
            val futures = unique.map { artifact ->
                pool.submit(Callable {
                    val ref = ArtifactRef(artifact.group, artifact.name, artifact.version, artifact.classifier, artifact.ext)
                    artifact to JarScanner.scan(artifact.file, ref)
                })
            }
            futures.mapNotNull { future ->
                try {
                    future.get()
                } catch (e: Exception) {
                    System.err.println("warn: scan failed: ${e.cause?.message ?: e.message}")
                    null
                }
            }
        } finally {
            pool.shutdown()
            pool.awaitTermination(1, TimeUnit.MINUTES)
        }

        // 4. user classes from the target project's own build output
        val userClasses = collectUserClasses(projectDir)
        println("scanned ${scans.size} jars, ${userClasses.size} user classes")

        // 5. report
        val report = ReportBuilder.build(projectDir, scans, userClasses)

        val outPath = options.out ?: projectDir.resolve("build/bom-report.json")
        Files.createDirectories(outPath.parent)
        Files.writeString(outPath, Json.write(report))
        println("report written to $outPath")

        // 6. optional persistence
        options.db?.let { config ->
            DbWriter(config).use { it.persist(scans) }
            println("persisted ${scans.size} artifacts to ${config.url}")
        }

        return report
    }

    internal fun collectUserClasses(projectDir: Path): List<dev.cockpit.bom.scanner.ParsedClass> {
        val files = mutableListOf<Path>()
        Files.walkFileTree(projectDir, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                val name = dir.fileName?.toString() ?: return FileVisitResult.CONTINUE
                return if (name in PRUNE_DIRS || name.startsWith(".")) FileVisitResult.SKIP_SUBTREE
                else FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                val s = file.toString()
                if (file.extension == "class" && s.contains("/build/classes/") && s.contains("/main/")) {
                    files.add(file)
                }
                return FileVisitResult.CONTINUE
            }
        })
        return files.map { path ->
            ClassFileParser.parse(path.inputStream().use { it.readBytes() })
        }.filterNotNull()
    }

    fun printSummary(report: Report) {
        with(report.summary) {
            println()
            println("=== bom summary ===")
            println("jars: $jars | user classes: $userClasses")
            println("refs: $resolvedRefs resolved | $jdkRefs jdk | $unresolvedRefs unresolved")
            println("conflicting classes (same fqn in multiple artifacts): $conflictingClasses")
        }
        println()
        println("top artifacts by class count:")
        report.artifacts.take(15).forEach { a ->
            println("  ${a.gav.padEnd(60)} ${a.classCount}")
        }
        if (report.conflicts.isNotEmpty()) {
            println()
            println("conflicts (first 10):")
            report.conflicts.take(10).forEach { c ->
                println("  ${c.fqn} -> ${c.owners.joinToString(", ")}")
            }
        }
        if (report.unresolved.isNotEmpty()) {
            println()
            println("unresolved references (first 10):")
            report.unresolved.take(10).forEach { println("  $it") }
        }
    }
}
