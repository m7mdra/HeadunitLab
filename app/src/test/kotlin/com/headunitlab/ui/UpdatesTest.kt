package com.headunitlab.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.*
import com.headunitlab.AppUpdate
import com.headunitlab.model.ThemeMode
import com.headunitlab.platform.Os
import com.headunitlab.ui.theme.HeadunitTheme
import com.headunitlab.update.Installation
import com.headunitlab.update.Releases
import com.headunitlab.update.UpdateChecker
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class UpdatesTest {
    private var latest: () -> String = { "1.4.0" }
    private val updates = UpdateChecker("1.3.0", Files.createTempDirectory("hlab-update").toFile()) { latest() }
    private val opened = mutableListOf<String>()
    private var browserWorks = true

    private val home = Files.createTempDirectory("hlab-home").toRealPath().toFile()
    private val bundle = File(home, "apps/Headunit Lab.app").apply { mkdirs() }
    private var checksum: (ByteArray) -> String = { HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(it)) }
    private val github = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { ex ->
            val files = mapOf("install.sh" to "echo \"$*\" > '$home/calls'", "Headunit.Lab-1.4.0.dmg" to "dmg").mapValues { it.value.toByteArray() }
            val sums = files.entries.joinToString("") { (name, bytes) -> "${checksum(bytes)}  $name\n" }.toByteArray()
            val body = (files + ("SHA256SUMS" to sums)).getValue(ex.requestURI.path.substringAfterLast('/'))
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        start()
    }
    private val log = File(home, "data/update.log")
    private var quits = 0

    @AfterTest fun stop() = github.stop(0)

    private fun appUpdate(os: Os = Os.MAC, runningApp: File? = File(bundle, "Contents/MacOS/Headunit Lab")) = AppUpdate(
        Installation(home, os, File(home, "apps"), linuxApp = File(home, "none")), Releases("http://127.0.0.1:${github.address.port}"), runningApp, os, log,
    )

    private fun ui(content: @Composable () -> Unit, test: ComposeUiTest.() -> Unit) = runComposeUiTest {
        val browser = object : UriHandler {
            override fun openUri(uri: String) { if (browserWorks) opened += uri else throw IllegalArgumentException("no browser") }
        }
        setContent { CompositionLocalProvider(LocalUriHandler provides browser) { HeadunitTheme(ThemeMode.DARK, content) } }
        test()
    }

    private fun dialog(update: AppUpdate, test: ComposeUiTest.() -> Unit) = ui({ UpdateDialog("1.4.0", "1.3.0", update, { quits++ }) {} }, test)

    private fun ComposeUiTest.waitForText(text: String) =
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun theBannerShowsUntilLater() = ui({ UpdateBanner(updates, appUpdate(), {}) }) {
        onNodeWithText("Later").assertDoesNotExist()
        runBlocking { updates.check() }
        onNodeWithText("Headunit Lab 1.4.0 is available").assertExists()
        onNodeWithText("Later").performClick()
        onNodeWithText("Later").assertDoesNotExist()
        latest = { "1.5.0" }
        runBlocking { updates.check() }
        onNodeWithText("Headunit Lab 1.5.0 is available").assertExists()
        onNodeWithText("Update…").performClick()
        onNodeWithText("Update to 1.5.0").assertExists()
    }

    @Test
    fun theInstalledMacAppDownloadsThenRestarts() = dialog(appUpdate()) {
        onNodeWithText("Update").performClick()
        waitForText("Restart now")
        assertEquals(0, quits)
    }

    @Test
    fun aBadDownloadIsReportedAndCanBeTriedAgain() {
        checksum = { "0".repeat(64) }
        dialog(appUpdate()) {
            onNodeWithText("Update").performClick()
            waitForText("doesn't match")
            onNodeWithText("Update").assertIsEnabled()
            onNodeWithText("Restart now").assertDoesNotExist()
        }
    }

    @Test
    fun elsewhereItTellsWhatToRun() {
        dialog(appUpdate(Os.LINUX)) { onNodeWithText("install.sh | sh -s -- --gui", substring = true).assertExists() }
        dialog(appUpdate(runningApp = null)) { onNodeWithText("Update").assertDoesNotExist() } // ./gradlew :app:run
        dialog(appUpdate(Os.WINDOWS)) { onNodeWithText(".msi", substring = true).assertExists() }
        val hlab = File(home, "share/headunit-lab-core-1.3.0/bin/hlab").apply { parentFile.mkdirs(); writeText("") }
        Files.createSymbolicLink(File(home, ".local/bin/hlab").apply { parentFile.mkdirs() }.toPath(), hlab.toPath())
        dialog(appUpdate(Os.LINUX)) { onNodeWithText("hlab update").assertExists() }
    }

    @Test
    fun theReleasePageOpensOrItsAddressIsShown() = dialog(appUpdate()) {
        onNodeWithText("Release page").performClick()
        assertEquals(listOf("https://github.com/m7mdra/HeadunitLab/releases/tag/v1.4.0"), opened)
        browserWorks = false
        onNodeWithText("Release page").performClick()
        onNodeWithText("/releases/tag/v1.4.0", substring = true).assertExists()
    }

    @Test
    fun theSwapWaitsForTheAppToEndAndOpensItAgain() {
        val update = appUpdate()
        val dir = update.download("1.4.0") {}
        val opener = File(home, "open").apply { writeText("#!/bin/sh\necho \"$1\" > '$home/opened'\n"); setExecutable(true) }
        val app = ProcessBuilder("sleep", "60").start()
        val swap = update.installAfterExit(dir, app.pid(), opener.path)
        Thread.sleep(600)
        assertFalse(File(home, "calls").exists(), "the app is still open")
        app.destroy()
        assertTrue(swap.waitFor(10, TimeUnit.SECONDS))
        assertEquals("--gui --from $dir", File(home, "calls").readText().trim())
        assertEquals(bundle.path, File(home, "opened").readText().trim())
        assertFalse(dir.exists())
    }

    @Test
    fun checkNowGivesTheAnswer() = ui({ CheckForUpdate(updates) }) {
        fun check(expected: String) {
            onNodeWithText("Check now").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(expected).fetchSemanticsNodes().isNotEmpty() }
        }
        check("Version 1.4.0 is available. This is 1.3.0.")
        latest = { "1.3.0" }
        check("Version 1.3.0 is the latest.")
        latest = { throw IOException("offline") }
        check("Couldn't check: offline")
    }
}
