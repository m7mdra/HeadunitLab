package com.headunitlab.cli

import com.github.ajalt.clikt.core.CliktError
import com.github.ajalt.clikt.core.parse
import com.headunitlab.control.ControlFile
import com.headunitlab.control.ControlInfo
import com.headunitlab.control.ControlServer
import com.headunitlab.control.RpcException
import com.headunitlab.control.RpcRequest
import com.headunitlab.update.UpdateChecker
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.PrintStream
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Runs `hlab` commands against a control server that answers with [reply]. */
class HlabTest {
    private val requests = mutableListOf<RpcRequest>()
    private var reply: (RpcRequest) -> JsonElement = { result("A", true, "done") }
    private val server = ControlServer("t") {
        if (it.method == "ping") return@ControlServer buildJsonObject {}
        synchronized(requests) { requests += it }
        reply(it)
    }

    private var latestRelease: () -> String = { "1.3.0" }
    private val updates = UpdateChecker("1.3.0", Files.createTempDirectory("hlab-update").toFile()) { latestRelease() }

    private fun result(serial: String, ok: Boolean, message: String) = buildJsonObject {
        put("ok", ok)
        put("results", buildJsonArray { add(buildJsonObject { put("serial", serial); put("ok", ok); put("message", message) }) })
    }

    @BeforeTest fun start() {
        server.start()
        ControlFile.write(ControlInfo(server.port, "t", ProcessHandle.current().pid(), "headless", "test", "config.json"))
    }

    @AfterTest fun stop() { server.stop(); ControlFile.file().delete() }

    /** Exit code and everything printed. */
    private fun hlab(vararg args: String): Pair<Int, String> {
        val out = ByteArrayOutputStream()
        val (oldOut, oldErr) = System.out to System.err
        System.setOut(PrintStream(out, true)); System.setErr(PrintStream(out, true))
        val code = try { cli(updates).parse(args.toList()); 0 } catch (e: CliktError) { e.message?.let(System.err::println); e.statusCode }
        finally { System.setOut(oldOut); System.setErr(oldErr) }
        return code to out.toString().trim()
    }

    private fun param(name: String) = requests.last().params[name]?.jsonPrimitive?.content

    @Test
    fun printsOneLinePerDevice() {
        assertEquals(0 to "[ok] A: done", hlab("night", "A"))
        assertEquals("send" to "night", requests.last().method to param("command"))
    }

    @Test
    fun aFailedActionExitsWithOne() {
        reply = { result("A", false, "no") }
        assertEquals(1 to "[FAIL] A: no", hlab("start", "A"))
    }

    @Test
    fun anEngineErrorExitsWithOne() {
        reply = { throw RpcException("No device") }
        assertEquals(1 to "error: No device", hlab("start", "A"))
    }

    @Test
    fun convertsSpeedAndGear() {
        hlab("speed", "A", "50"); assertEquals("speed 13.89", param("command"))
        hlab("gear", "A", "d"); assertEquals("gear 100", param("command"))
    }

    @Test
    fun acceptsNegativeCoordinates() {
        assertEquals(0, hlab("location", "A", "-33.8", "-70.65").first)
        assertEquals("location -33.800000 -70.650000", param("command"))
        assertEquals(1, hlab("location", "A", "--what", "1").first)
    }

    @Test
    fun wrongUseIsExplainedWithoutAStackTrace() {
        for (args in listOf(listOf("mic", "A"), listOf("rpc", "status", "{bad"), listOf("rpc", "status", "[1]"))) {
            val (code, out) = hlab(*args.toTypedArray())
            assertEquals(1, code, "$args")
            assertEquals(false, "Exception" in out, out)
        }
        assertEquals(0, requests.size)
    }

    @Test
    fun followPrintsEveryNewLineOnceAndStopsOnAnError() {
        val answers = ArrayDeque(listOf(listOf("a", "b") to 2, listOf("a", "a") to 4, emptyList<String>() to 4))
        reply = {
            val (lines, next) = answers.removeFirstOrNull() ?: throw RpcException("No device matches \"A\"")
            buildJsonObject { put("lines", buildJsonArray { lines.forEach { add(JsonPrimitive(it)) } }); put("next", next) }
        }
        val (code, out) = hlab("logs", "A", "-f", "-n", "2")
        assertEquals(1, code)
        assertEquals(listOf("a", "b", "a", "a", "error: No device matches \"A\""), out.lines())
        assertEquals(listOf(null, "2", "4", "4"), requests.map { it.params["after"]?.jsonPrimitive?.content })
    }

    @Test
    fun jsonOutputIsTheRawResult() {
        reply = { buildJsonObject { put("samples", buildJsonArray { add(JsonPrimitive("navhome")) }) } }
        assertEquals("navhome", hlab("mic", "--list").second)
        assertEquals(true, hlab("--json", "mic", "--list").second.startsWith("{"))
    }

    @Test
    fun updateTellsHowToGetANewerRelease() {
        assertEquals(0 to "hlab 1.3.0 is the latest version.", hlab("update"))
        latestRelease = { "1.4.0" }
        val (code, out) = hlab("update")
        assertEquals(0, code)
        assertEquals("Headunit Lab 1.4.0 is available (hlab is 1.3.0).", out.lines().first())
        assertEquals(true, "install.sh | sh -s -- --core" in out && "/releases/tag/v1.4.0" in out, out)
        assertEquals(true, "\"available\": true" in hlab("--json", "update").second)
        latestRelease = { throw IOException("offline") }
        assertEquals(1 to "error: Couldn't check for a new version: offline", hlab("update"))
        assertEquals(0, requests.size, "works without an engine")
    }

    @Test
    fun statusMentionsANewerRelease() {
        reply = { buildJsonObject { put("devices", buildJsonArray {}); put("update", buildJsonObject { put("current", "1.3.0"); put("latest", "1.4.0") }) } }
        assertEquals(0 to "! Headunit Lab 1.4.0 is available (this is 1.3.0). See: hlab update\nNo devices.", hlab("status"))
    }
}
