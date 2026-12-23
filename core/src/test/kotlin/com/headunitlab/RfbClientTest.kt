package com.headunitlab

import com.headunitlab.vnc.RfbClient
import com.headunitlab.vnc.RfbException
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.assertTimeoutPreemptively
import java.io.DataOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VncAuthTest {
    @Test
    fun knownVncAuthVector() {
        // DES-ECB of an all-zero challenge; the key is "password" with the bits of each byte reversed, per RFB.
        // Expected value from OpenSSL: enc -des-ecb -nopad -K 0e86ceceeef64e26
        val r = RfbClient.vncAuthResponse("password", ByteArray(16))
        assertEquals("ff97502e9422f089".repeat(2), r.joinToString("") { "%02x".format(it) })
    }
}

/** Servers that stop part-way, played by the test on a plain socket. */
class RfbClientHandshakeTest {
    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    private val client = RfbClient("127.0.0.1", server.localPort, null)

    @AfterTest fun stop() { client.close(); server.close() }

    /** Reads until the client hangs up; throws when it hasn't after 2 s. */
    private fun Socket.awaitEnd() { soTimeout = 2000; while (getInputStream().read() >= 0) Unit }

    @Test
    fun failedHandshakeClosesTheSocket() {
        var failure: Throwable? = null
        val attempt = Thread { failure = runCatching { client.connect() }.exceptionOrNull() }.apply { start() }
        server.accept().use { socket ->
            // No security types, then the reason with its length.
            socket.getOutputStream().write("RFB 003.008\n".toByteArray() + byteArrayOf(0, 0, 0, 0, 4) + "busy".toByteArray())
            attempt.join(5000)
            assertEquals("busy", failure?.message)
            socket.awaitEnd()
        }
        assertFalse(client.isOpen)
    }

    @Test
    fun silentServerTimesOutAndClosesTheSocket() {
        assertTimeoutPreemptively(Duration.ofSeconds(5)) {
            assertFailsWith<SocketTimeoutException> { client.connect(timeoutMs = 200) }
        }
        server.accept().use { it.awaitEnd() }
        assertFalse(client.isOpen)
    }

    @Test
    fun stillScreenOutlastsTheHandshakeTimeout() {
        val attempt = Thread { client.connect(timeoutMs = 200) }.apply { start() }
        server.accept().use { socket ->
            DataOutputStream(socket.getOutputStream()).run {
                write("RFB 003.008\n".toByteArray()); write(byteArrayOf(1, 1)); writeInt(0) // no security, accepted
                writeShort(8); writeShort(8); write(ByteArray(16)); writeInt(0) // 8x8, unnamed
            }
            attempt.join(5000)
            Thread.sleep(500)
            assertTrue(client.isOpen)
        }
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
        // A visible root cursor makes the server send a Cursor pseudo-encoding update (shape) that must be parsed.
        ProcessBuilder("xsetroot", "-display", ":$display", "-solid", "#ff0000").start().waitFor(5, TimeUnit.SECONDS)
        ProcessBuilder("xsetroot", "-display", ":$display", "-cursor_name", "left_ptr").start().waitFor(5, TimeUnit.SECONDS)
        val gotRed = CountDownLatch(1)
        // Sample away from the centre: until the client sends a pointer event, the server still paints its
        // pointer there (it doesn't yet know where the client's pointer is).
        val client = RfbClient("127.0.0.1", port, "headunit", onFrame = { c ->
            if (c.pixels.isNotEmpty() && c.pixels[c.width * 190 + 300] == 0xffff0000.toInt()) gotRed.countDown()
        }).connect()
        try {
            assertEquals(320, client.width)
            assertEquals(200, client.height)
            assertTrue(gotRed.await(10, TimeUnit.SECONDS), "framebuffer never turned red")
            client.pointer(10, 10, 1); client.pointer(10, 10, 0); client.key(0xff0d, true); client.key(0xff0d, false)
            // With the Cursor pseudo-encoding and our own pointer events, the server stops painting its pointer
            // into the picture (that's what lagged behind the real mouse): no pointer pixels at its old or new spot.
            client.pointer(160, 100, 0); client.pointer(250, 150, 0)
            Thread.sleep(1500)
            fun painted(cx: Int, cy: Int) = (cy - 2..cy + 12).sumOf { y -> (cx - 2..cx + 10).count { x -> client.pixels[client.width * y + x] != 0xffff0000.toInt() } }
            assertEquals(0, painted(160, 100), "pointer still painted at its start position")
            assertEquals(0, painted(250, 150), "pointer painted where the client moved it")
            assertTrue(client.isOpen)
        } finally { client.close() }
    }

    @Test
    fun wrongPasswordIsRejected() {
        val port = startXvnc("headunit")
        assertFailsWith<RfbException> { RfbClient("127.0.0.1", port, "nope").connect() }
    }
}
