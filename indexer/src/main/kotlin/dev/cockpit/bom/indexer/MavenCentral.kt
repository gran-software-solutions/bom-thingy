package dev.cockpit.bom.indexer

import dev.cockpit.bom.resolver.ResolvedArtifact
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicInteger

/**
 * Resolves artifact bytes for scanning: local Gradle cache file if present,
 * otherwise a Maven Central mirror cache populated over HTTP.
 */
class MavenCentral(
    private val repoUrl: String,
    private val cacheDir: Path,
    private val ignoreLocal: Boolean = false,
) {
    val downloaded = AtomicInteger(0)
    val reused = AtomicInteger(0)

    fun resolve(artifact: ResolvedArtifact): Path {
        val cached = cachePath(artifact)
        if (Files.isRegularFile(cached) && Files.size(cached) > 0) return cached

        if (!ignoreLocal && artifact.file.toFile().isFile) {
            Files.createDirectories(cached.parent)
            Files.copy(artifact.file, cached, StandardCopyOption.REPLACE_EXISTING)
            reused.incrementAndGet()
            return cached
        }

        download(artifact, cached)
        downloaded.incrementAndGet()
        return cached
    }

    private fun download(artifact: ResolvedArtifact, target: Path) {
        val url = remoteUrl(artifact)
        val connection = URI.create(url).toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 300_000
        try {
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode} for $url")
            Files.createDirectories(target.parent)
            val tmp = target.resolveSibling(target.fileName.toString() + ".part")
            connection.inputStream.use { input -> Files.copy(input, tmp, StandardCopyOption.REPLACE_EXISTING) }
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            connection.disconnect()
        }
    }

    fun remoteUrl(artifact: ResolvedArtifact): String {
        val fileName = buildString {
            append(artifact.name)
            append('-')
            append(artifact.version)
            if (artifact.classifier.isNotEmpty()) {
                append('-')
                append(artifact.classifier)
            }
            append('.')
            append(artifact.ext)
        }
        return "$repoUrl/${artifact.group.replace('.', '/')}/${artifact.name}/${artifact.version}/$fileName"
    }

    private fun cachePath(artifact: ResolvedArtifact): Path =
        cacheDir.resolve(artifact.group.replace('.', '/'))
            .resolve(artifact.name)
            .resolve(artifact.version)
            .resolve(remoteUrl(artifact).substringAfterLast('/'))
}
