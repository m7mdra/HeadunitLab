package com.headunitlab.update

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat
import java.util.Timer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.timer

/** The published releases on GitHub, or wherever [repo] points. */
class Releases(private val repo: String = REPO, private val stallMs: Long = 30_000) {
    private val http by lazy { HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(10)).build() }

    /**
     * The version of the latest release, read from where GitHub redirects to. Unlike its API this has no hourly limit
     * that everyone behind one address shares.
     */
    @Throws(IOException::class)
    fun latestVersion(): String {
        val request = HttpRequest.newBuilder(URI("$repo/releases/latest")).timeout(Duration.ofSeconds(20))
            .method("HEAD", HttpRequest.BodyPublishers.noBody()).build()
        val response = send(request, HttpResponse.BodyHandlers.discarding())
        return TAG.find(response.uri().path)?.groupValues?.get(1)
            ?: throw IOException("no release found at ${response.uri()} (HTTP ${response.statusCode()})")
    }

    /**
     * Downloads the files of release [version] that [wanted] picks by name into [dir], with its SHA256SUMS, and checks
     * them. [onProgress] gets the share that is done, 0 to 1.
     */
    @Throws(IOException::class)
    fun download(version: String, dir: File, onProgress: (Double) -> Unit = {}, wanted: (String) -> Boolean): List<File> {
        val base = "$repo/releases/download/v$version"
        val sums = File(dir, "SHA256SUMS")
        get("$base/${sums.name}", sums) { _, _ -> }
        // "<sum>  <name>" or "<sum> *<name>"
        val files = sums.readLines().mapNotNull { SUM.matchEntire(it)?.destructured }.filter { (_, name) -> wanted(name) }
        return files.mapIndexed { i, (sum, name) ->
            val file = File(dir, name)
            get("$base/$name", file) { read, size -> onProgress((i + read.toDouble() / size) / files.size) }
            if (sha256(file) != sum.lowercase()) throw IOException("the checksum of $name doesn't match")
            file
        }
    }

    private fun get(url: String, target: File, onProgress: (read: Long, size: Long) -> Unit) {
        val response = send(HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(30)).build(), HttpResponse.BodyHandlers.ofInputStream())
        response.body().use { body ->
            if (response.statusCode() != 200) throw IOException("${target.name}: HTTP ${response.statusCode()}")
            val size = response.headers().firstValueAsLong("Content-Length").orElse(0)
            val read = AtomicLong()
            val stalled = AtomicBoolean()
            val timer = closeWhenStalled(body, read, stalled)
            try {
                target.outputStream().use { out ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        val n = body.read(buffer).takeIf { it >= 0 } ?: break
                        out.write(buffer, 0, n)
                        read.addAndGet(n.toLong())
                        if (size > 0) onProgress(read.get(), size)
                    }
                }
            } catch (e: IOException) {
                throw if (stalled.get()) IOException("the connection stopped sending data") else e
            } finally {
                timer.cancel()
            }
        }
    }

    /** A connection that went silent would otherwise be waited for without end. */
    private fun closeWhenStalled(body: InputStream, read: AtomicLong, stalled: AtomicBoolean): Timer {
        var before = -1L
        return timer("download", daemon = true, initialDelay = stallMs, period = stallMs) {
            val now = read.get()
            if (now == before) { stalled.set(true); body.close(); cancel() }
            before = now
        }
    }

    /** The client throws other exceptions too, for example for a redirect to something that isn't an address. */
    private fun <T> send(request: HttpRequest, body: HttpResponse.BodyHandler<T>): HttpResponse<T> =
        try { http.send(request, body) } catch (e: RuntimeException) { throw IOException(e.message, e) }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) digest.update(buffer, 0, input.read(buffer).takeIf { it >= 0 } ?: break)
        }
        return HexFormat.of().formatHex(digest.digest())
    }

    companion object {
        private const val REPO = "https://github.com/m7mdra/HeadunitLab"
        private val TAG = Regex("/releases/tag/v(\\d+\\.\\d+\\.\\d+)$")
        private val SUM = Regex("([0-9a-fA-F]{64}) [ *]([\\w.-]+)")

        fun page(version: String) = "$REPO/releases/tag/v$version"

        /** Whether [version] comes after [other]. Anything but MAJOR.MINOR.PATCH, such as "dev", never does. */
        fun isNewer(version: String, other: String): Boolean {
            val a = parts(version) ?: return false
            val b = parts(other) ?: return false
            return a.zip(b).firstOrNull { (x, y) -> x != y }?.let { (x, y) -> x > y } ?: false
        }

        private fun parts(version: String): List<Int>? =
            version.split('.').map { it.toIntOrNull() ?: return null }.takeIf { it.size == 3 }
    }
}
