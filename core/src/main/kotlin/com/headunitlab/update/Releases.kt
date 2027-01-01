package com.headunitlab.update

import com.headunitlab.platform.Os
import com.headunitlab.platform.currentOs
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** The published releases on GitHub. */
object Releases {
    private const val REPO = "https://github.com/m7mdra/HeadunitLab"
    private val TAG = Regex("/releases/tag/v(\\d+\\.\\d+\\.\\d+)$")

    fun page(version: String) = "$REPO/releases/tag/v$version"

    /** Installs the latest release; null on Windows, where the script doesn't run. [what] is an option of install.sh. */
    fun installCommand(what: String, os: Os = currentOs): String? =
        if (os == Os.WINDOWS) null else "curl -fsSL $REPO/releases/latest/download/install.sh | sh -s -- $what"

    /**
     * The version of the latest release, read from where [url] redirects to. Unlike GitHub's API this has no hourly
     * limit that everyone behind one address shares.
     */
    @Throws(IOException::class)
    fun latestVersion(url: URI = URI("$REPO/releases/latest")): String {
        val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(10)).build()
        val request = HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(20)).method("HEAD", HttpRequest.BodyPublishers.noBody()).build()
        val response = http.send(request, HttpResponse.BodyHandlers.discarding())
        return TAG.find(response.uri().path)?.groupValues?.get(1)
            ?: throw IOException("no release found at ${response.uri()} (HTTP ${response.statusCode()})")
    }

    /** Whether [version] comes after [other]. Anything but MAJOR.MINOR.PATCH, such as "dev", never does. */
    fun isNewer(version: String, other: String): Boolean {
        val a = parts(version) ?: return false
        val b = parts(other) ?: return false
        return a.zip(b).firstOrNull { (x, y) -> x != y }?.let { (x, y) -> x > y } ?: false
    }

    private fun parts(version: String): List<Int>? =
        version.split('.').map { it.toIntOrNull() ?: return null }.takeIf { it.size == 3 }
}
