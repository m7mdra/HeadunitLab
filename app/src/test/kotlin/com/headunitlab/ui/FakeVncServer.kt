package com.headunitlab.ui

import com.headunitlab.model.VncEndpoint
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** An RFB 3.8 server with a still screen: one full Raw frame in [rgb] per connection, then nothing more. */
class FakeVncServer(private val rgb: Int, private val width: Int = 64, private val height: Int = 32) : AutoCloseable {
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val sockets = CopyOnWriteArrayList<Socket>()
    val endpoint = VncEndpoint("127.0.0.1", server.localPort, "")

    /** While true, connections are closed before the handshake. */
    @Volatile var refusing = false

    /** Connections that got through the handshake. */
    val served = AtomicInteger()

    /** Connections that are over, whether the client closed or reset them. */
    val ended = AtomicInteger()

    /** Opens once a client has read the frame and asked for the next one. */
    val frameRead = CountDownLatch(1)

    /** Keysym and whether it went down, in order. */
    val keys = CopyOnWriteArrayList<Pair<Int, Boolean>>()

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                sockets += socket
                if (refusing) socket.close() else thread(isDaemon = true) { runCatching { serve(socket) }; ended.incrementAndGet() }
            }
        }
    }

    fun dropConnections() = sockets.forEach { it.close() }

    override fun close() { server.close(); dropConnections() }

    private fun serve(socket: Socket) {
        val input = DataInputStream(socket.getInputStream().buffered())
        val output = DataOutputStream(socket.getOutputStream().buffered())
        output.write("RFB 003.008\n".toByteArray()); output.flush(); input.skipNBytes(12)
        output.write(byteArrayOf(1, 1)); output.flush(); input.skipNBytes(1) // security type None
        output.writeInt(0); output.flush(); input.skipNBytes(1)
        output.writeShort(width); output.writeShort(height); output.write(ByteArray(16)); output.writeInt(0); output.flush()
        served.incrementAndGet()
        while (true) when (input.read()) {
            0 -> input.skipNBytes(19) // pixel format
            2 -> { input.skipNBytes(1); input.skipNBytes(4L * input.readUnsignedShort()) } // encodings
            3 -> { val incremental = input.read() == 1; input.skipNBytes(8); if (incremental) frameRead.countDown() else sendFrame(output) }
            4 -> { val down = input.read() == 1; input.skipNBytes(2); keys += input.readInt() to down }
            5 -> input.skipNBytes(5) // pointer
            else -> return
        }
    }

    private fun sendFrame(output: DataOutputStream) {
        output.writeShort(0); output.writeShort(1) // framebuffer update with one rectangle
        output.writeShort(0); output.writeShort(0); output.writeShort(width); output.writeShort(height); output.writeInt(0)
        repeat(width * height) { output.writeInt(Integer.reverseBytes(rgb)) }
        output.flush()
    }
}
