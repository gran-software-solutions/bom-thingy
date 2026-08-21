package dev.cockpit.bom.indexer

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.cockpit.bom.resolver.DbConfig
import java.io.FileNotFoundException
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.sql.DriverManager
import java.util.concurrent.Executors

/** Read-only HTTP view over the indexed symbol-ownership DB. */
class WebServer(private val config: DbConfig, private val port: Int) {

    private data class Response(val status: Int, val type: String, val body: String)

    fun start() {
        val server = HttpServer.create(InetSocketAddress(port), 0)
        server.executor = Executors.newFixedThreadPool(4)
        server.createContext("/") { handle(it) }
        server.start()
        println("bom ui ready → http://localhost:$port")
    }

    private fun handle(exchange: HttpExchange) {
        val response = try {
            route(exchange.requestURI.path, exchange.requestURI.rawQuery ?: "")
        } catch (e: Exception) {
            System.err.println("WARN: ${exchange.requestURI}: ${e.message}")
            Response(500, "text/plain; charset=utf-8", "error: ${e.message}")
        }
        try {
            val bytes = response.body.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", response.type)
            exchange.sendResponseHeaders(response.status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        } finally {
            exchange.close()
        }
    }

    private fun route(path: String, query: String): Response = when (path) {
        "/", "/index.html" -> Response(200, "text/html; charset=utf-8", indexHtml())
        "/api/search" -> Response(200, "application/json; charset=utf-8", search(param(query, "q")))
        "/api/stats" -> Response(200, "application/json; charset=utf-8", stats())
        "/api/artifacts" -> Response(200, "application/json; charset=utf-8", artifacts())
        else -> Response(404, "text/plain; charset=utf-8", "not found")
    }

    private fun search(rawQuery: String): String {
        val q = rawQuery.trim()
        val sql = buildString {
            append(
                """
                SELECT c.fqn, c.kind, count(*) AS owner_count,
                       count(*) FILTER (WHERE a.runtime) AS runtime_count,
                       (c.fqn = ?) AS is_exact,
                       json_agg(json_build_object(
                                    'gav', a.group_id || ':' || a.artifact_id || ':' || a.version ||
                                           CASE WHEN a.classifier <> '' THEN ':' || a.classifier ELSE '' END,
                                    'runtime', a.runtime)
                                ORDER BY a.group_id, a.artifact_id, a.version) AS owners
                FROM classes c JOIN artifacts a ON a.id = c.artifact_id
                """.trimIndent(),
            )
            if (q.isEmpty()) append("\nGROUP BY c.fqn, c.kind HAVING count(*) > 1")
            else append("\nWHERE c.fqn ILIKE ? OR c.simple_name ILIKE ? OR c.package_name ILIKE ? GROUP BY c.fqn, c.kind")
            append("\nORDER BY is_exact DESC, owner_count DESC, c.fqn ASC LIMIT 300")
        }

        DriverManager.getConnection(config.url, config.user, config.password).use { connection ->
            connection.prepareStatement(sql).use { stmt ->
                stmt.setString(1, q)
                if (q.isNotEmpty()) {
                    val like = "%$q%"
                    stmt.setString(2, like)
                    stmt.setString(3, like)
                    stmt.setString(4, like)
                }
                stmt.executeQuery().use { rs ->
                    val results = StringBuilder()
                    var count = 0
                    while (rs.next()) {
                        if (results.isNotEmpty()) results.append(',')
                        results.append("{\"fqn\":").append(jstr(rs.getString("fqn")))
                            .append(",\"kind\":").append(jstr(rs.getString("kind")))
                            .append(",\"ownerCount\":").append(rs.getLong("owner_count"))
                            .append(",\"runtimeOwners\":").append(rs.getLong("runtime_count"))
                            .append(",\"conflict\":").append(rs.getLong("owner_count") > 1)
                            .append(",\"realConflict\":").append(rs.getLong("runtime_count") > 1)
                            .append(",\"owners\":").append(rs.getString("owners"))
                            .append('}')
                        count++
                    }
                    return "{\"q\":${jstr(q)},\"count\":$count,\"results\":[$results]}"
                }
            }
        }
    }

    private fun stats(): String {
        DriverManager.getConnection(config.url, config.user, config.password).use { connection ->
            connection.prepareStatement(
                """
                SELECT (SELECT count(*) FROM artifacts) AS artifacts,
                       (SELECT count(*) FROM classes) AS classes,
                       (SELECT count(*) FROM (SELECT fqn FROM classes GROUP BY fqn HAVING count(*) > 1) x) AS conflicts,
                       (SELECT count(*) FROM (
                            SELECT c.fqn FROM classes c JOIN artifacts a ON a.id = c.artifact_id
                            WHERE a.runtime GROUP BY c.fqn HAVING count(*) > 1
                        ) y) AS real_conflicts,
                       (SELECT count(*) FROM artifacts WHERE runtime) AS runtime_artifacts
                """.trimIndent(),
            ).use { stmt ->
                stmt.executeQuery().use { rs ->
                    rs.next()
                    return "{\"artifacts\":${rs.getLong(1)},\"classes\":${rs.getLong(2)},\"conflicts\":${rs.getLong(3)}," +
                        "\"realConflicts\":${rs.getLong(4)},\"runtimeArtifacts\":${rs.getLong(5)}}"
                }
            }
        }
    }

    private fun artifacts(): String {
        DriverManager.getConnection(config.url, config.user, config.password).use { connection ->
            connection.prepareStatement(
                """
                SELECT a.group_id || ':' || a.artifact_id || ':' || a.version AS gav,
                       bool_or(a.runtime) AS runtime, count(c.id) AS classes
                FROM artifacts a LEFT JOIN classes c ON c.artifact_id = a.id
                GROUP BY 1 ORDER BY classes DESC, gav ASC
                """.trimIndent(),
            ).use { stmt ->
                stmt.executeQuery().use { rs ->
                    val items = StringBuilder()
                    while (rs.next()) {
                        if (items.isNotEmpty()) items.append(',')
                        items.append("{\"gav\":").append(jstr(rs.getString("gav")))
                            .append(",\"runtime\":").append(rs.getBoolean("runtime"))
                            .append(",\"classes\":").append(rs.getLong("classes"))
                            .append('}')
                    }
                    return "{\"items\":[$items]}"
                }
            }
        }
    }

    private fun indexHtml(): String =
        WebServer::class.java.getResourceAsStream("/web/index.html")?.readBytes()?.toString(Charsets.UTF_8)
            ?: throw FileNotFoundException("resource /web/index.html missing from classpath")

    private fun param(query: String, key: String): String =
        query.split('&')
            .mapNotNull {
                val idx = it.indexOf('=')
                if (idx <= 0) null else URLDecoder.decode(it.substring(0, idx), "UTF-8") to
                    URLDecoder.decode(it.substring(idx + 1), "UTF-8")
            }
            .firstOrNull { it.first == key }?.second ?: ""

    companion object {
        fun jstr(value: String): String {
            val sb = StringBuilder(value.length + 2)
            sb.append('"')
            for (ch in value) {
                when (ch) {
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> if (ch < ' ') sb.append("\\u%04x".format(ch.code)) else sb.append(ch)
                }
            }
            sb.append('"')
            return sb.toString()
        }
    }
}
