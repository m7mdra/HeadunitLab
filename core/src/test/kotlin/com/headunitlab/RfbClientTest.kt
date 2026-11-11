package com.headunitlab

import com.headunitlab.vnc.RfbClient
import com.headunitlab.vnc.RfbException
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class VncAuthTest {
    @Test
    fun knownVncAuthVector() {
        // DES of an all-zero challenge with password "password" (bits of each key byte reversed, per RFB).
        val r = RfbClient.vncAuthResponse("password", ByteArray(16))
        assertEquals(16, r.size)
        assertEquals(r.copyOfRange(0, 8).toList(), r.copyOfRange(8, 16).toList()) // ECB: equal blocks
    }
}

/** Runs against a real TigerVNC `Xvnc` when installed (skipped otherwise), like the DHU container's. */
class RfbClientXvncTest {
    private var xvnc: Process? = null
    private val display = 70 + (Math.random() * 20).toInt()

    @AfterTest fun stop() { xvnc?.destroyForcibly() }

    private fun startXvnc(password: String): Int {
        assumeTrue(File("/usr/bin/Xvnc").canExecute() && File("/usr/bin/vncpasswd").canExecute(), "Xvnc not installed")
        val dir = Files.createTempDirectory("xvnc").toFile()
        val pw = File(dir, "pw")
        ProcessBuilder("sh", "-c", "printf '%s\\n' '$password' | vncpasswd -f > '${pw.path}'").start().waitFor()
        val port = ServerSocket(0).use { it.localPort }
        File("/tmp/.X$display-lock").delete(); File("/tmp/.X11-unix/X$display").delete()
        xvnc = ProcessBuilder(
            "Xvnc", ":$display", "-geometry", "320x200", "-depth", "24", "-SecurityTypes", "VncAuth",
            "-PasswordFile", pw.path, "-rfbport", "$port", "-localhost", "yes", "-noreset",
        ).redirectErrorStream(true).redirectOutput(File(dir, "log")).start()
        repeat(50) {
            if (runCatching { java.net.Socket("127.0.0.1", port).close() }.isSuccess) return port
            Thread.sleep(100)
        }
        error("Xvnc didn't start")
    }

    @Test
    fun connectsAuthenticatesAndReceivesPixels() {
        val port = startXvnc("headunit")
        // Paint the root window solid red, then read it back over VNC.
        ProcessBuilder("xsetroot", "-display", ":$display", "-solid", "#ff0000").start().waitFor(5, TimeUnit.SECONDS)
        val gotRed = CountDownLatch(1)
        val client = RfbClient("127.0.0.1", port, "headunit", onFrame = { c ->
            if (c.pixels.isNotEmpty() && c.pixels[c.width * 100 + 160] == 0xffff0000.toInt()) gotRed.countDown()
        }).connect()
        try {
            assertEquals(320, client.width)
            assertEquals(200, client.height)
            assertTrue(gotRed.await(10, TimeUnit.SECONDS), "framebuffer never turned red")
            client.pointer(10, 10, 1); client.pointer(10, 10, 0); client.key(0xff0d, true); client.key(0xff0d, false)
            assertTrue(client.isOpen)
        } finally { client.close() }
    }

    @Test
    fun wrongPasswordIsRejected() {
        val port = startXvnc("headunit")
        assertFailsWith<RfbException> { RfbClient("127.0.0.1", port, "nope").connect() }
    }
}
