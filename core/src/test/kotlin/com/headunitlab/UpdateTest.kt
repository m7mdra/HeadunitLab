package com.headunitlab

import com.headunitlab.platform.Os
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
import java.net.URI
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReleasesTest {
    /** Serves [redirects] (path to target) and 200 for any other path. */
    private fun withServer(vararg redirects: Pair<String, String>, test: (String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        val base = "http://127.0.0.1:${server.address.port}"
        server.createContext("/") { ex ->
            val target = redirects.toMap()[ex.requestURI.path]
            if (target != null) ex.responseHeaders.add("Location", base + target)
            ex.sendResponseHeaders(if (target != null) 302 else 200, -1)
            ex.close()
        }
        server.start()
        try { test(base) } finally { server.stop(0) }
    }

    @Test
    fun readsTheVersionFromTheTagItIsSentTo() =
        withServer("/releases/latest" to "/releases/tag/v1.4.0") { assertEquals("1.4.0", Releases.latestVersion(URI("$it/releases/latest"))) }

    @Test
    fun followsARenamedRepository() =
        withServer("/old/releases/latest" to "/new/releases/latest", "/new/releases/latest" to "/new/releases/tag/v2.0.10") {
            assertEquals("2.0.10", Releases.latestVersion(URI("$it/old/releases/latest")))
        }

    @Test
    fun aRepositoryWithoutReleasesIsAnError() =
        withServer("/releases/latest" to "/releases") { base -> assertFailsWith<IOException> { Releases.latestVersion(URI("$base/releases/latest")) } }

    @Test
    fun comparesVersionsByNumber() {
        for ((newer, older) in listOf("1.10.0" to "1.9.9", "2.0.0" to "1.99.99", "1.3.1" to "1.3.0")) {
            assertTrue(Releases.isNewer(newer, older), "$newer > $older")
            assertTrue(!Releases.isNewer(older, newer), "$older < $newer")
        }
        for (other in listOf("1.3.0", "dev", "", "1.3")) assertTrue(!Releases.isNewer("1.3.0", other) && !Releases.isNewer(other, "1.3.0"), other)
    }

    @Test
    fun thereIsNoInstallCommandForWindows() {
        assertNull(Releases.installCommand("--gui", Os.WINDOWS))
        assertTrue(Releases.installCommand("--gui", Os.MAC)!!.endsWith("/releases/latest/download/install.sh | sh -s -- --gui"))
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
    fun switchedOffItAsksNothingAndForgetsTheUpdate() {
        val enabled = MutableStateFlow(false)
        val checker = checker()
        checker.running(enabled) {
            Thread.sleep(200)
            assertEquals(0, asked)
            enabled.value = true
            waitUntil("an update") { checker.update.value == "1.4.0" }
            enabled.value = false
            waitUntil("no update") { checker.update.value == null }
        }
    }
}
