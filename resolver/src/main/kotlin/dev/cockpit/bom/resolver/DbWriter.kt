package dev.cockpit.bom.resolver

import dev.cockpit.bom.scanner.ScanResult
import java.sql.Connection
import java.sql.DriverManager

data class DbConfig(
    val url: String,
    val user: String,
    val password: String,
) {
    companion object {
        fun fromEnv(
            url: String? = null,
            user: String? = null,
            password: String? = null,
        ): DbConfig = DbConfig(
            url = url ?: System.getenv("BOM_DB_URL") ?: "jdbc:postgresql://localhost:5434/bom",
            user = user ?: System.getenv("BOM_DB_USER") ?: "bom",
            password = password ?: System.getenv("BOM_DB_PASSWORD") ?: "bom",
        )
    }
}

/** Persists artifact -> class ownership rows (phase 1 schema in db/init.sql). */
class DbWriter(private val connection: Connection) : AutoCloseable {

    constructor(config: DbConfig) : this(DriverManager.getConnection(config.url, config.user, config.password))

    fun persist(artifactScans: List<Pair<ResolvedArtifact, ScanResult>>) {
        connection.autoCommit = false
        try {
            upsertArtifactsAndClasses(artifactScans)
            connection.commit()
        } catch (e: Exception) {
            connection.rollback()
            throw e
        } finally {
            connection.autoCommit = true
        }
    }

    private fun upsertArtifactsAndClasses(artifactScans: List<Pair<ResolvedArtifact, ScanResult>>) {
        val artifactStmt = connection.prepareStatement(
            """
            INSERT INTO artifacts (group_id, artifact_id, version, classifier, ext, path, size_bytes, runtime)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (group_id, artifact_id, version, classifier)
            DO UPDATE SET path = EXCLUDED.path,
                          size_bytes = EXCLUDED.size_bytes,
                          runtime = artifacts.runtime OR EXCLUDED.runtime,
                          indexed_at = now()
            RETURNING id
            """.trimIndent(),
        )
        val deleteClasses = connection.prepareStatement("DELETE FROM classes WHERE artifact_id = ?")
        val insertClass = connection.prepareStatement(
            """
            INSERT INTO classes (artifact_id, fqn, package_name, simple_name, kind, super_type, interfaces)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (artifact_id, fqn) DO NOTHING
            """.trimIndent(),
        )

        for ((artifact, scan) in artifactScans) {
            val file = artifact.file.toFile()
            artifactStmt.setString(1, artifact.group)
            artifactStmt.setString(2, artifact.name)
            artifactStmt.setString(3, artifact.version)
            artifactStmt.setString(4, artifact.classifier)
            artifactStmt.setString(5, artifact.ext)
            artifactStmt.setString(6, artifact.file.toString())
            artifactStmt.setLong(7, if (file.exists()) file.length() else 0L)
            artifactStmt.setBoolean(8, artifact.runtime)
            val rs = artifactStmt.executeQuery()
            rs.next()
            val artifactId = rs.getLong(1)
            rs.close()

            deleteClasses.setLong(1, artifactId)
            deleteClasses.executeUpdate()

            for (symbol in scan.symbols) {
                insertClass.setLong(1, artifactId)
                insertClass.setString(2, symbol.fqn)
                insertClass.setString(3, symbol.packageName)
                insertClass.setString(4, symbol.simpleName)
                insertClass.setString(5, symbol.kind.name.lowercase())
                insertClass.setString(6, symbol.superType)
                insertClass.setArray(7, connection.createArrayOf("text", symbol.interfaces.toTypedArray()))
                insertClass.addBatch()
            }
            insertClass.executeBatch()
            insertClass.clearBatch()
        }
    }

    override fun close() {
        connection.close()
    }
}
