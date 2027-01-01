package com.headunitlab.cli

import com.github.ajalt.clikt.core.CliktError
import com.github.ajalt.clikt.core.parse
import com.headunitlab.control.ControlFile
import com.headunitlab.control.ControlInfo
import com.headunitlab.control.ControlServer
import com.headunitlab.platform.Os
import com.headunitlab.update.Installation
import com.headunitlab.update.Releases
import com.headunitlab.update.UpdateChecker
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.HexFormat
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `hlab update` with a stand-in for GitHub and an install.sh that only writes down how it was called. */
class UpdateCommandTest {
    private val home = Files.createTempDirectory("hlab-home").toRealPath().toFile()
    private val core = File(home, "share/headunit-lab-core-1.3.0")
    private val self = File(core, "lib/cli.jar").apply { parentFile.mkdirs(); writeText("") }
    private val app = File(home, "app")
    private val calls = File(home, "calls")
    private var script = "echo \"$*\" > '$calls'; echo installer output"
    private var latest = "1.4.0"

    private val github = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { ex ->
            val files = mapOf("install.sh" to script, "headunit-lab-core-1.4.0.zip" to "zip", "headunit-lab_1.4.0_amd64.deb" to "deb")
            val sums = files.entries.joinToString("") { (name, text) -> "${sha256(text)}  $name\n" }
            val body = (files + ("SHA256SUMS" to sums)).getValue(ex.requestURI.path.substringAfterLast('/')).toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        start()
    }
    private val engineCalls = mutableListOf<String>()
    private val engine = ControlServer("t") { synchronized(engineCalls) { engineCalls += it.method }; JsonObject(emptyMap()) }

    init {
        val hlab = File(core, "bin/hlab").apply { parentFile.mkdirs(); writeText("") }
        val link = File(home, ".local/bin/hlab").apply { parentFile.mkdirs() }
        Files.createSymbolicLink(link.toPath(), hlab.toPath())
    }

    @AfterTest fun stop() { github.stop(0); engine.stop(); ControlFile.file().delete() }

    private fun sha256(text: String) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))

    private fun live(mode: String) {
        engine.start()
        ControlFile.write(ControlInfo(engine.port, "t", ProcessHandle.current().pid(), mode, "1.3.0", "x"))
    }

    private fun update(self: File) =
        Update(Installation(home, Os.LINUX, linuxApp = app), self, Releases("http://127.0.0.1:${github.address.port}")) { UpdateChecker(it, File(home, "data")) { latest } }

    /** Exit code, stdout and stderr. */
    private fun hlab(vararg args: String, self: File = this.self): Triple<Int, String, String> {
        val update = update(self)
        val (out, err) = ByteArrayOutputStream() to ByteArrayOutputStream()
        val (oldOut, oldErr) = System.out to System.err
        System.setOut(PrintStream(out, true)); System.setErr(PrintStream(err, true))
        val code = try { cli(update).parse(args.toList()); 0 } catch (e: CliktError) { e.statusCode } finally { System.setOut(oldOut); System.setErr(oldErr) }
        return Triple(code, out.toString().trim(), err.toString().trim())
    }

    @Test
    fun installsANewerReleaseAndStopsTheOldEngine() {
        live("headless")
        val (code, out, err) = hlab("update")
        assertEquals(0 to "Updated from 1.3.0 to 1.4.0.", code to out)
        assertTrue(err.startsWith("The engine stops after the update, and its running head units with it."), err)
        val (what, _, from, _, prefix) = calls.readText().trim().split(' ')
        assertEquals(listOf("--core", core.parent), listOf(what, prefix))
        assertFalse(File(from).exists(), "the download is removed")
        assertTrue("shutdown" in engineCalls)
    }

    @Test
    fun doesNothingWhenItIsTheLatest() {
        latest = "1.3.0"
        assertEquals(0 to "Headunit Lab 1.3.0 is up to date.", hlab("update").let { it.first to it.second })
        assertFalse(calls.exists())
    }

    @Test
    fun checkOnlyTells() {
        val (code, out, _) = hlab("update", "--check")
        assertEquals(0 to "Headunit Lab 1.4.0 is available (this is 1.3.0). To install it, run: hlab update", code to out)
        assertTrue("\"available\": \"1.4.0\"" in hlab("--json", "update", "--check").second)
        assertFalse(calls.exists())
    }

    @Test
    fun anOpenAppHasToBeQuitFirstWhenItIsReplacedToo() {
        live("gui")
        assertEquals(0, hlab("update").first, "only hlab is installed")
        assertFalse("shutdown" in engineCalls, "the app keeps running")
        calls.delete()
        app.mkdirs()
        val (code, _, err) = hlab("update")
        assertEquals(1 to "error: Quit the Headunit Lab app first, then run hlab update again.", code to err)
        assertFalse(calls.exists())
    }

    @Test
    fun aFailedInstallIsReportedAndKeepsTheEngine() {
        live("headless")
        script = "exit 3"
        val (code, out, err) = hlab("update")
        assertEquals(1 to "", code to out)
        assertTrue("install.sh exited with code 3" in err, err)
        assertFalse("shutdown" in engineCalls)
    }

    @Test
    fun anHlabThatInstallShDidNotInstallPointsToTheReleasePage() {
        latest = "99.0.0"
        val (code, _, err) = hlab("update", self = File(home, "project/cli.jar"))
        assertEquals(1, code)
        assertTrue("/releases/tag/v99.0.0" in err, err)
        assertFalse(calls.exists())
    }

    @Test
    fun theNoticeOnlyNamesACommandThatWorks() {
        assertEquals(null, update(self).notice())
        File(home, "data").mkdirs()
        File(home, "data/latest-release").writeText("99.0.0")
        assertEquals("Headunit Lab 99.0.0 is available (this is 1.3.0). To install it, run: hlab update", update(self).notice())
        val other = update(File(home, "project/cli.jar")).notice()!!
        assertTrue("hlab update" !in other && "/releases/tag/v99.0.0" in other, other)
    }
}
