package com.headunitlab

import com.headunitlab.platform.Os
import com.headunitlab.update.Installation
import com.headunitlab.update.Releases
import com.headunitlab.update.UpdateChecker
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat
import java.util.concurrent.CountDownLatch
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Stands in for the repository on GitHub: [redirects] by path, and the [files] of release 1.4.0. */
private fun withReleases(files: Map<String, String> = emptyMap(), redirects: Map<String, String> = emptyMap(), sums: String? = null, test: (Releases, String) -> Unit) {
    val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    val base = "http://127.0.0.1:${server.address.port}"
    val checksums = sums ?: files.entries.joinToString("") { (name, text) -> "${sha256(text)}  $name\n" }
    server.createContext("/") { ex ->
        val path = ex.requestURI.path
        val target = redirects[path]
        val file = (files + ("SHA256SUMS" to checksums))[path.removePrefix("/releases/download/v1.4.0/")]?.toByteArray()
        if (target != null) ex.responseHeaders.add("Location", base + target)
        val code = if (target != null) 302 else if (file == null && "/download/" in path) 404 else 200
        ex.sendResponseHeaders(code, if (code == 200 && file != null) file.size.toLong() else -1)
        if (code == 200 && file != null) ex.responseBody.write(file)
        ex.close()
    }
    server.start()
    try { test(Releases(base), base) } finally { server.stop(0) }
}

private fun sha256(text: String) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))

class ReleasesTest {
    private val dir = Files.createTempDirectory("hlab-download").toFile()

    @Test
    fun readsTheVersionFromTheTagItIsSentTo() =
        withReleases(redirects = mapOf("/releases/latest" to "/releases/tag/v1.4.0")) { releases, _ -> assertEquals("1.4.0", releases.latestVersion()) }

    @Test
    fun followsARenamedRepository() =
        withReleases(redirects = mapOf("/old/releases/latest" to "/new/releases/latest", "/new/releases/latest" to "/new/releases/tag/v2.0.10")) { _, base ->
            assertEquals("2.0.10", Releases("$base/old").latestVersion())
        }

    @Test
    fun aRepositoryWithoutReleasesIsAnError() =
        withReleases(redirects = mapOf("/releases/latest" to "/releases")) { releases, _ -> assertFailsWith<IOException> { releases.latestVersion() } }

    @Test
    fun aRedirectToNowhereIsAnIoError() =
        withReleases(redirects = mapOf("/releases/latest" to "/a b")) { releases, _ -> assertFailsWith<IOException> { releases.latestVersion() } }

    @Test
    fun comparesVersionsByNumber() {
        for ((newer, older) in listOf("1.10.0" to "1.9.9", "2.0.0" to "1.99.99", "1.3.1" to "1.3.0")) {
            assertTrue(Releases.isNewer(newer, older), "$newer > $older")
            assertTrue(!Releases.isNewer(older, newer), "$older < $newer")
        }
        for (other in listOf("1.3.0", "dev", "", "1.3")) assertTrue(!Releases.isNewer("1.3.0", other) && !Releases.isNewer(other, "1.3.0"), other)
    }

    @Test
    fun downloadsOnlyWhatIsWanted() = withReleases(mapOf("a.zip" to "a", "b.zip" to "bb", "c.dmg" to "c")) { releases, _ ->
        val progress = mutableListOf<Double>()
        assertEquals(listOf("a.zip", "b.zip"), releases.download("1.4.0", dir, { progress += it }) { it.endsWith(".zip") }.map { it.name })
        assertEquals("bb", File(dir, "b.zip").readText())
        assertEquals(setOf("SHA256SUMS", "a.zip", "b.zip"), dir.list()!!.toSet())
        assertEquals(1.0, progress.last())
        assertEquals(progress.sorted(), progress)
    }

    @Test
    fun refusesFilesThatDoNotMatchTheirChecksumOrAreMissing() {
        withReleases(mapOf("a.zip" to "a"), sums = "${sha256("other")}  a.zip\n") { releases, _ ->
            assertTrue("checksum" in assertFailsWith<IOException> { releases.download("1.4.0", dir) { true } }.message!!)
        }
        withReleases(sums = "${sha256("a")}  a.zip\n") { releases, _ ->
            assertEquals("a.zip: HTTP 404", assertFailsWith<IOException> { releases.download("1.4.0", dir) { true } }.message)
        }
        withReleases { releases, _ -> assertFailsWith<IOException> { releases.download("9.9.9", dir) { true } } }
    }
}

class StalledDownloadTest {
    @Test
    fun aDownloadThatStopsIsGivenUp() {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        val release = CountDownLatch(1)
        server.createContext("/") { ex ->
            ex.sendResponseHeaders(200, 1000)
            ex.responseBody.write(ByteArray(10)); ex.responseBody.flush()
            release.await()
        }
        server.start()
        try {
            val releases = Releases("http://127.0.0.1:${server.address.port}", stallMs = 200)
            assertTimeoutPreemptively(Duration.ofSeconds(10)) {
                val e = assertFailsWith<IOException> { releases.download("1.4.0", Files.createTempDirectory("hlab-download").toFile()) { true } }
                assertEquals("the connection stopped sending data", e.message)
            }
        } finally { release.countDown(); server.stop(0) }
    }
}

class InstallationTest {
    private val home = Files.createTempDirectory("hlab-home").toRealPath().toFile()
    private val applications = File(home, "apps").apply { mkdirs() }

    private fun installation(os: Os) = Installation(home, os, applications, linuxApp = File(applications, "headunit-lab"))

    private fun installCore(folder: String = "share/headunit-lab-core-1.3.0") {
        val hlab = File(home, "$folder/bin/hlab").apply { parentFile.mkdirs(); writeText("") }
        val link = File(home, ".local/bin/hlab").apply { parentFile.mkdirs() }
        Files.createSymbolicLink(link.toPath(), hlab.toPath())
    }

    private fun installApp(version: String?) {
        val cfg = File(applications, "Headunit Lab.app/Contents/app/Headunit Lab.cfg").apply { parentFile.mkdirs() }
        if (version != null) cfg.writeText("[JavaOptions]\njava-options=-Djpackage.app-version=$version\n")
    }

    @Test
    fun updatesWhatIsInstalled() {
        val dir = File("/d")
        installApp("1.3.0")
        assertEquals(listOf("sh", "/d/install.sh", "--gui", "--from", "/d"), installation(Os.MAC).command("1.4.0", dir))
        installCore()
        assertEquals(listOf("sh", "/d/install.sh", "--all", "--from", "/d", "--prefix", "$home/share"), installation(Os.MAC).command("1.4.0", dir))
        assertNull(installation(Os.LINUX).app)
        assertEquals("--core", installation(Os.LINUX).command("1.4.0", dir)[2])
    }

    @Test
    fun onlyReplacesWhatIsOlder() {
        installCore()
        for ((version, what) in listOf("1.3.0" to "--all", "1.4.0" to "--core", "1.4.7" to "--core", null to "--all")) {
            applications.deleteRecursively()
            installApp(version)
            assertEquals(what, installation(Os.MAC).command("1.4.0", File("/d"))[2], "app $version")
            assertEquals(what == "--all", installation(Os.MAC).replacesApp("1.4.0"))
        }
    }

    @Test
    fun theOldestCountsWhenOnlyOneWasUpdated() {
        assertNull(installation(Os.MAC).oldest)
        installCore()
        for ((app, oldest) in listOf("1.2.0" to "1.2.0", "1.4.0" to "1.3.0", null to "1.3.0")) {
            applications.deleteRecursively()
            installApp(app)
            assertEquals(oldest, installation(Os.MAC).oldest)
        }
    }

    @Test
    fun anHlabFromElsewhereIsNotAnInstalledCore() {
        installCore(folder = "project/cli/build/install/hlab")
        assertNull(installation(Os.MAC).core)
    }

    @Test
    fun knowsItsOwnFiles() {
        installCore()
        assertTrue(installation(Os.MAC).owns(File(home, "share/headunit-lab-core-1.3.0/lib/cli.jar")))
        assertTrue(!installation(Os.MAC).owns(File(home, "project/cli.jar")))
    }

    @Test
    fun nothingIsInstalledByAScriptOnWindows() {
        installCore()
        assertNull(installation(Os.WINDOWS).core)
        assertNull(installation(Os.WINDOWS).app)
    }

    @Test
    fun downloadsTheFilesForThisComputer() {
        installCore()
        File(applications, "headunit-lab").mkdirs()
        val dir = File(home, "d").apply { mkdirs() }
        val files = listOf("install.sh", "headunit-lab-core-1.4.0.zip", "headunit-lab_1.4.0_amd64.deb", "Headunit.Lab-1.4.0.dmg").associateWith { it }
        val more = files + ("headunit-lab_1.4.0_arm64.deb" to "x") // a later release may have more files
        withReleases(more) { releases, _ -> installation(Os.LINUX).download("1.4.0", dir, releases) }
        assertEquals(more.keys - "Headunit.Lab-1.4.0.dmg" + "SHA256SUMS", dir.list()!!.toSet())
        withReleases(files - "headunit-lab_1.4.0_amd64.deb") { releases, _ ->
            assertFailsWith<IOException> { installation(Os.LINUX).download("1.4.0", dir, releases) }
        }
    }
}

class UpdateCheckerTest {
    private val dir = Files.createTempDirectory("hlab-update").toFile()
    private val known = File(dir, "latest-release")
    private val log = mutableListOf<String>()
    private var asked = 0
    private var latest: () -> String = { "1.4.0" }

    private fun checker(current: String = "1.3.0") = UpdateChecker(current, dir) { asked++; latest() }

    /** Runs the daily check while [test] looks at it. */
    private fun UpdateChecker.running(enabled: MutableStateFlow<Boolean> = MutableStateFlow(true), test: () -> Unit) = runBlocking {
        val job = launch(Dispatchers.Default) { run(enabled) { synchronized(log) { log += it } } }
        try { test() } finally { job.cancelAndJoin() }
    }

    @Test
    fun reportsANewerRelease() {
        val checker = checker()
        checker.running { waitUntil("an update") { checker.update.value == "1.4.0" } }
        assertEquals("1.4.0", known.readText())
        assertEquals(1, log.size)
    }

    @Test
    fun anotherEngineOnTheSameDayDoesNotAskAgain() {
        known.writeText("1.4.0")
        val checker = checker()
        checker.running { waitUntil("an update") { checker.update.value == "1.4.0" }; Thread.sleep(200) }
        assertEquals(0, asked)
    }

    @Test
    fun asksAgainAfterADayAndWhenTheClockWentBack() {
        for (hours in listOf(-25, 2)) {
            known.writeText("1.3.0")
            known.setLastModified(System.currentTimeMillis() + hours * 3_600_000L)
            val checker = checker()
            checker.running { waitUntil("an update ($hours h)") { checker.update.value == "1.4.0" } }
        }
        assertEquals(2, asked)
    }

    @Test
    fun theUpdateIsGoneOnceItIsInstalled() {
        known.writeText("1.4.0")
        val checker = checker(current = "1.4.0")
        checker.running { Thread.sleep(300) }
        assertNull(checker.update.value)
    }

    @Test
    fun anUnreachableGitHubIsOnlyLogged() {
        latest = { throw IOException("offline") }
        val checker = checker()
        checker.running { waitUntil("a log line") { synchronized(log) { log.isNotEmpty() } } }
        assertEquals(listOf("Couldn't check for a new version: offline"), log)
        assertTrue(!known.exists(), "asks again at the next try")
    }

    @Test
    fun anAnswerThatCannotBeKeptStillCounts() {
        known.mkdirs()
        assertEquals("1.4.0", runBlocking { checker().check() })
    }

    @Test
    fun switchedOffItAsksNothingAndForgetsTheUpdate() {
        val enabled = MutableStateFlow(false)
        val checker = checker()
        checker.running(enabled) {
            Thread.sleep(200)
            assertEquals(0, asked)
            enabled.value = true
            waitUntil("an update") { checker.update.value == "1.4.0" }
            enabled.value = false
            waitUntil("no update") { checker.update.value == null && !known.exists() }
        }
    }
}
