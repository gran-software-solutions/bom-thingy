package dev.cockpit.bom.resolver

import java.nio.file.Path
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    var project = Path.of(".")
    var classpathFile: Path? = null
    var out: Path? = null
    var exportOnly = false
    var useDb = false
    var dbUrl: String? = null
    var dbUser: String? = null
    var dbPassword: String? = null

    var i = 0
    while (i < args.size) {
        when (args[i]) {
            "--project" -> project = Path.of(args[++i])
            "--classpath-file" -> classpathFile = Path.of(args[++i])
            "--out" -> out = Path.of(args[++i])
            "--export-only" -> exportOnly = true
            "--db" -> useDb = true
            "--db-url" -> dbUrl = args[++i]
            "--db-user" -> dbUser = args[++i]
            "--db-password" -> dbPassword = args[++i]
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
        val report = Engine.run(
            Engine.Options(
                projectDir = project,
                classpathFile = classpathFile,
                out = out,
                exportOnly = exportOnly,
                db = if (useDb) DbConfig.fromEnv(dbUrl, dbUser, dbPassword) else null,
            ),
        )
        report?.let(Engine::printSummary)
    } catch (e: Exception) {
        System.err.println("error: ${e.message}")
        exitProcess(2)
    }
}

private fun printUsage() {
    println(
        """
        bom resolver — map classes to the dependencies that provide them

        usage:
          resolver --project <dir> [options]

        options:
          --project <dir>         target Gradle project (default: cwd)
          --classpath-file <f>    use pre-exported classpath dump instead of running gradle
          --out <file.json>       report output path (default: <project>/build/bom-report.json)
          --export-only           only write build/bom-classpath.txt and exit
          --db                    persist artifacts + classes to Postgres
          --db-url <url>          override BOM_DB_URL   (default jdbc:postgresql://localhost:5434/bom)
          --db-user <user>        override BOM_DB_USER  (default bom)
          --db-password <pass>    override BOM_DB_PASSWORD (default bom)
        """.trimIndent(),
    )
}
