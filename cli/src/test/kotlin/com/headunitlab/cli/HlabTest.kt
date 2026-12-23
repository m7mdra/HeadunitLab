package com.headunitlab.cli

import com.github.ajalt.clikt.core.CliktError
import com.github.ajalt.clikt.core.parse
import com.headunitlab.control.ControlFile
import com.headunitlab.control.ControlInfo
import com.headunitlab.control.ControlServer
import com.headunitlab.control.RpcException
import com.headunitlab.control.RpcRequest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Runs `hlab` commands against a control server that answers with [reply]. */
class HlabTest {
    private val requests = mutableListOf<RpcRequest>()
    private var reply: (RpcRequest) -> JsonElement = { result("A", true, "done") }
    private val server = ControlServer("t") { synchronized(requests) { requests += it }; reply(it) }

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
        val code = try { cli().parse(args.toList()); 0 } catch (e: CliktError) { e.message?.let(System.err::println); e.statusCode }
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
    fun jsonOutputIsTheRawResult() {
        reply = { buildJsonObject { put("samples", buildJsonArray { add(JsonPrimitive("navhome")) }) } }
        assertEquals("navhome", hlab("mic", "--list").second)
        assertEquals(true, hlab("--json", "mic", "--list").second.startsWith("{"))
    }
}
