package dev.cockpit.bom.indexer

import dev.cockpit.bom.resolver.DbConfig
import dev.cockpit.bom.resolver.DbWriter
import dev.cockpit.bom.resolver.ResolvedArtifact
import dev.cockpit.bom.scanner.ArtifactRef
import dev.cockpit.bom.scanner.JarScanner
import dev.cockpit.bom.scanner.ScanResult
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess
import kotlin.system.measureTimeMillis

fun main(args: Array<String>) {
    var fromClasspath: Path? = null
    var fromReport: Path? = null
    var cacheDir = Path.of("build/indexer-cache")
    var repoUrl = "https://repo1.maven.org/maven2"
    var workers = Runtime.getRuntime().availableProcessors().coerceAtMost(8)
    var batchSize = 20
    var limit = 0
    var ignoreLocal = false
    var dryRun = false
    var useDb = false
    var dbUrl: String? = null
    var dbUser: String? = null
    var dbPassword: String? = null
    var query: String? = null
    var serve = false
    var port = 8090
    var runtimeManifest: Path? = null

    var i = 0
    while (i < args.size) {
        when (args[i]) {
            "--from-classpath" -> fromClasspath = Path.of(args[++i])
            "--from-report" -> fromReport = Path.of(args[++i])
            "--cache-dir" -> cacheDir = Path.of(args[++i])
            "--repo-url" -> repoUrl = args[++i]
            "--workers" -> workers = args[++i].toInt()
            "--batch-size" -> batchSize = args[++i].toInt()
            "--limit" -> limit = args[++i].toInt()
            "--no-local" -> ignoreLocal = true
            "--dry-run" -> dryRun = true
            "--db" -> useDb = true
            "--db-url" -> dbUrl = args[++i]
            "--db-user" -> dbUser = args[++i]
            "--db-password" -> dbPassword = args[++i]
            "--query" -> query = args[++i]
            "--serve" -> serve = true
            "--port" -> port = args[++i].toInt()
            "--runtime-manifest" -> runtimeManifest = Path.of(args[++i])
            "-h", "--help" -> {
                printUsage()
                return
            }

            else -> {
                System.err.println("unknown argument: ${args[i]}")
                printUsage()
                exitProcess(1)
            }
        }
        i++
    }

    try {
        if (query != null) {
            runQuery(query, DbConfig.fromEnv(dbUrl, dbUser, dbPassword))
            return
        }

        if (serve) {
            WebServer(DbConfig.fromEnv(dbUrl, dbUser, dbPassword), port).start()
            Thread.currentThread().join()
        }

        val source = when {
            fromClasspath != null -> Sources.fromClasspathFile(fromClasspath)
            fromReport != null -> Sources.fromReport(fromReport)
            else -> {
                System.err.println("error: provide --from-classpath <file> or --from-report <file>")
                exitProcess(1)
            }
        }

        var candidates = source
        if (runtimeManifest != null) {
            val manifest = Sources.parseRuntimeManifest(runtimeManifest)
            candidates = Sources.applyRuntime(candidates, manifest)
            println("runtime manifest: ${manifest.gavs.size} GAVs, ${manifest.fileNames.size} jar paths")
        }
        val (artifacts, skippedExt) = Sources.dedupe(candidates)
        val selected = if (limit > 0) artifacts.take(limit) else artifacts

        println("=== bom indexer ===")
        println("input lines: ${source.size} | unique artifacts: ${artifacts.size} | skipped (non-jar ext): $skippedExt")
        println("runtime-flagged: ${artifacts.count { it.runtime }}")
        if (limit > 0) println("limited to first $limit artifacts (--limit)")
        if (ignoreLocal) println("local gradle-cache files ignored (--no-local): everything is fetched over HTTP")

        val central = MavenCentral(repoUrl, cacheDir, ignoreLocal)
        val scanned = ArrayList<Pair<ResolvedArtifact, ScanResult>>(selected.size)
        val failed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        var totalClasses = 0L

        val elapsedMs = measureTimeMillis {
            if (dryRun) {
                for ((index, artifact) in selected.withIndex()) {
                    central.resolve(artifact)
                    progress(index + 1, selected.size)
                }
                println()
            } else {
                val pool = Executors.newFixedThreadPool(workers)
                val completion = ExecutorCompletionService<Pair<ResolvedArtifact, ScanResult>?>(pool)
                for (artifact in selected) {
                    completion.submit(
                        Callable {
                            try {
                                val path = central.resolve(artifact)
                                val scan = JarScanner.scan(path, artifactRef(artifact))
                                Pair(artifact, scan)
                            } catch (e: Exception) {
                                System.err.println("WARN: failed to index ${artifact.gav}: ${e.message}")
                                failed.add(artifact.gav)
                                null
                            }
                        },
                    )
                }

                DbWriter(DbConfig.fromEnv(dbUrl, dbUser, dbPassword)).use { writer ->
                    var done = 0
                    val batch = ArrayList<Pair<ResolvedArtifact, ScanResult>>(batchSize)
                    repeat(selected.size) {
                        val result = completion.take().get()
                        done++
                        if (result != null) {
                            scanned.add(result)
                            totalClasses += result.second.symbols.size
                            batch.add(result)
                            if (batch.size >= batchSize) {
                                writer.persist(batch)
                                batch.clear()
                            }
                        }
                        if (done % 50 == 0 || done == selected.size) progress(done, selected.size)
                    }
                    if (batch.isNotEmpty()) writer.persist(batch)
                }
                pool.shutdown()
                pool.awaitTermination(1, TimeUnit.MINUTES)
                println()
            }
        }

        println("--- summary ---")
        println("resolved: reused-from-disk=${central.reused.get()} downloaded=${central.downloaded.get()} failed=${failed.size}")
        if (!dryRun) println("scanned: ${scanned.size} jars | $totalClasses classes persisted")
        println("elapsed: ${elapsedMs / 1000.0}s")

        if (failed.isNotEmpty()) exitProcess(3)
    } catch (e: Exception) {
        System.err.println("error: ${e.message}")
        exitProcess(2)
    }
}

private fun artifactRef(a: ResolvedArtifact) = ArtifactRef(a.group, a.name, a.version, a.classifier, a.ext)

private fun progress(done: Int, total: Int) {
    print("\rprogress: $done/$total")
    if (done == total) println()
}

private fun runQuery(fqn: String, config: DbConfig) {
    DriverManager.getConnection(config.url, config.user, config.password).use { connection ->
        connection.prepareStatement(
            """
            SELECT a.group_id, a.artifact_id, a.version, a.classifier, c.kind
            FROM classes c JOIN artifacts a ON a.id = c.artifact_id
            WHERE c.fqn = ?
            ORDER BY a.version DESC
            """.trimIndent(),
        ).use { stmt ->
            stmt.setString(1, fqn)
            val rs = stmt.executeQuery()
            var owners = 0
            while (rs.next()) {
                owners++
                val classifier = rs.getString(4)
                println("${rs.getString(1)}:${rs.getString(2)}:${rs.getString(3)}" + classifierSuffix(classifier) + " [${rs.getString(5)}]")
            }
            println(if (owners == 0) "no indexed artifact provides $fqn" else "$owners owner(s) of $fqn")
        }
    }
}

private fun classifierSuffix(classifier: String) = if (classifier.isNullOrBlank()) "" else ":$classifier"

private fun printUsage() {
    println(
        """
        bom indexer — build the symbol-ownership index for one project's dependency set

        usage:
          indexer --from-classpath <f> | --from-report <f> [options]
          indexer --query <fqn>
          indexer --serve [--port <n>]

        input:
          --from-classpath <f>    BOM|g|a|v|classifier|ext|path dump (resolver output)
          --from-report <f>       bom-report.json artifacts list

        options:
          --runtime-manifest <f>  file listing artifacts that ship at runtime
                                  (GAV lines, quarkus-app-dependencies.txt, or jar paths)
          --repo-url <url>        Maven repository base (default https://repo1.maven.org/maven2)
          --cache-dir <dir>       local mirror cache (default build/indexer-cache)
          --workers <n>           parallel download+scan workers (default: min(cpu,8))
          --batch-size <n>        DB persist batch size (default 20)
          --limit <n>             only index the first n unique artifacts
          --no-local              never reuse gradle-cache files; fetch everything over HTTP
          --dry-run               resolve sources only (copy/download), no scan/persist
          --db                    persist artifacts + classes to Postgres
          --db-url/--db-user/--db-password   override BOM_DB_URL/BOM_DB_USER/BOM_DB_PASSWORD
          --query <fqn>           print indexed owners of a class FQN and exit
          --serve                 serve the ownership explorer UI (read-only, needs --db data)
          --port <n>              UI port (default 8090)
        """.trimIndent(),
    )
}
