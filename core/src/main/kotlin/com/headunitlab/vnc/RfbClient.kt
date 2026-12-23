package com.headunitlab.vnc

import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.InetSocketAddress
import java.net.Socket
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/**
 * Minimal VNC (RFB 3.8) client for showing a DHU container's screen in the app.
 * Supports None and VNC-password auth, Raw / CopyRect encodings and DesktopSize changes,
 * pointer and key events. The framebuffer is kept as ARGB ints; [onFrame] fires after each update.
 */
class RfbClient(
    private val host: String,
    private val port: Int,
    private val password: String?,
    /** Called on the reader thread after every framebuffer update (pixels are already updated). */
    private val onFrame: (RfbClient) -> Unit = {},
    /** Called once when the connection ends (null = closed by us). */
    private val onClosed: (Throwable?) -> Unit = {},
) : Closeable {

    @Volatile var width = 0; private set
    @Volatile var height = 0; private set
    @Volatile var name = ""; private set

    /** ARGB pixels, row-major. Replaced (not resized in place) when the desktop size changes. */
    @Volatile var pixels = IntArray(0); private set

    private val socket = Socket()
    private lateinit var input: DataInputStream
    private lateinit var output: DataOutputStream
    @Volatile private var closed = false

    /**
     * Connects and performs the handshake; then reads updates on a background thread. Call it once per client.
     * Throws, with the socket closed, when a step fails or the server is silent for [timeoutMs].
     */
    fun connect(timeoutMs: Int = 5000): RfbClient {
        try {
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.soTimeout = timeoutMs
            input = DataInputStream(socket.getInputStream().buffered(1 shl 16))
            output = DataOutputStream(socket.getOutputStream().buffered())
            handshake()
            socket.soTimeout = 0 // a still screen sends nothing for as long as it stays still
        } catch (e: Throwable) {
            close()
            throw e
        }
        thread(name = "rfb-$port", isDaemon = true) { readLoop() }
        requestUpdate(incremental = false)
        return this
    }

    private fun handshake() {
        val version = ByteArray(12).also { input.readFully(it) }.decodeToString()
        if (!version.startsWith("RFB ")) throw RfbException("Not a VNC server: $version")
        output.write("RFB 003.008\n".toByteArray()); output.flush()

        val types = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }.map { it.toInt() and 0xff }
        if (types.isEmpty()) throw RfbException(readReason())
        when {
            1 in types -> { output.writeByte(1); output.flush() }
            2 in types -> {
                output.writeByte(2); output.flush()
                val challenge = ByteArray(16).also { input.readFully(it) }
                output.write(vncAuthResponse(password ?: "", challenge)); output.flush()
            }
            else -> throw RfbException("Unsupported VNC security types $types")
        }
        if (input.readInt() != 0) throw RfbException("VNC authentication failed: ${readReason()}")

        output.writeByte(1) // ClientInit: shared session
        output.flush()

        width = input.readUnsignedShort(); height = input.readUnsignedShort()
        input.skipBytes(16) // server pixel format; we set our own below
        name = ByteArray(input.readInt()).also { input.readFully(it) }.decodeToString()
        pixels = IntArray(width * height)

        // SetPixelFormat: 32 bpp, depth 24, little endian, true colour, RGB max 255, shifts 16/8/0.
        output.writeByte(0); output.write(ByteArray(3))
        output.write(byteArrayOf(32, 24, 0, 1)); output.writeShort(255); output.writeShort(255); output.writeShort(255)
        output.write(byteArrayOf(16, 8, 0)); output.write(ByteArray(3))
        // SetEncodings: Raw, CopyRect, DesktopSize and Cursor pseudo-encodings. With Cursor, the server stops
        // painting the pointer into the framebuffer (which made it lag a frame behind the real mouse); the local
        // pointer is used instead.
        val encodings = intArrayOf(ENC_COPYRECT, ENC_RAW, ENC_DESKTOP_SIZE, ENC_CURSOR)
        output.writeByte(2); output.writeByte(0); output.writeShort(encodings.size)
        encodings.forEach(output::writeInt)
        output.flush()
    }

    private fun readReason(): String = runCatching {
        ByteArray(input.readInt()).also { input.readFully(it) }.decodeToString()
    }.getOrDefault("no reason given")

    private fun readLoop() {
        var error: Throwable? = null
        try {
            while (!closed) {
                when (val type = input.readUnsignedByte()) {
                    0 -> { readFramebufferUpdate(); onFrame(this); requestUpdate(incremental = true) }
                    1 -> { input.skipBytes(3); val n = input.readUnsignedShort(); input.skipBytes(n * 6) } // colour map
                    2 -> {} // bell
                    3 -> { input.skipBytes(3); input.skipBytes(input.readInt()) } // server cut text
                    else -> throw RfbException("Unknown server message $type")
                }
            }
        } catch (e: Throwable) {
            if (!closed) error = if (e is EOFException) RfbException("VNC server closed the connection") else e
        } finally {
            closed = true
            runCatching { socket.close() }
            onClosed(error)
        }
    }

    private fun readFramebufferUpdate() {
        input.skipBytes(1)
        repeat(input.readUnsignedShort()) {
            val x = input.readUnsignedShort(); val y = input.readUnsignedShort()
            val w = input.readUnsignedShort(); val h = input.readUnsignedShort()
            when (val enc = input.readInt()) {
                ENC_RAW -> readRaw(x, y, w, h)
                ENC_COPYRECT -> copyRect(input.readUnsignedShort(), input.readUnsignedShort(), x, y, w, h)
                ENC_DESKTOP_SIZE -> { width = w; height = h; pixels = IntArray(w * h) }
                // Pointer shape (hotspot x,y): w*h pixels + 1-bit mask. Drawn locally by the OS pointer, so skipped.
                ENC_CURSOR -> input.skipBytes(w * h * 4 + ((w + 7) / 8) * h)
                else -> throw RfbException("Unexpected encoding $enc")
            }
        }
    }

    private val rowBuf = ByteArray(4 * 4096)

    private fun readRaw(x: Int, y: Int, w: Int, h: Int) {
        val px = pixels; val fbw = width
        val row = if (w * 4 <= rowBuf.size) rowBuf else ByteArray(w * 4)
        for (j in 0 until h) {
            input.readFully(row, 0, w * 4)
            var o = (y + j) * fbw + x
            var i = 0
            for (k in 0 until w) {
                // little endian B G R X
                px[o++] = (0xff shl 24) or ((row[i + 2].toInt() and 0xff) shl 16) or
                    ((row[i + 1].toInt() and 0xff) shl 8) or (row[i].toInt() and 0xff)
                i += 4
            }
        }
    }

    private fun copyRect(sx: Int, sy: Int, x: Int, y: Int, w: Int, h: Int) {
        val px = pixels; val fbw = width
        val rows = if (sy < y) (h - 1 downTo 0) else (0 until h)
        for (j in rows) System.arraycopy(px, (sy + j) * fbw + sx, px, (y + j) * fbw + x, w)
    }

    @Synchronized
    fun requestUpdate(incremental: Boolean) {
        if (closed) return
        runCatching {
            output.writeByte(3); output.writeByte(if (incremental) 1 else 0)
            output.writeShort(0); output.writeShort(0); output.writeShort(width); output.writeShort(height)
            output.flush()
        }
    }

    /** [buttons] bit mask: 1 left, 2 middle, 4 right, 8 wheel up, 16 wheel down. */
    @Synchronized
    fun pointer(x: Int, y: Int, buttons: Int) {
        if (closed) return
        runCatching {
            output.writeByte(5); output.writeByte(buttons)
            output.writeShort(x.coerceIn(0, (width - 1).coerceAtLeast(0))); output.writeShort(y.coerceIn(0, (height - 1).coerceAtLeast(0)))
            output.flush()
        }
    }

    @Synchronized
    fun key(keysym: Int, down: Boolean) {
        if (closed) return
        runCatching {
            output.writeByte(4); output.writeByte(if (down) 1 else 0); output.writeShort(0); output.writeInt(keysym)
            output.flush()
        }
    }

    val isOpen: Boolean get() = !closed

    override fun close() {
        if (closed) return
        closed = true
        runCatching { socket.close() }
    }

    companion object {
        const val ENC_RAW = 0
        const val ENC_COPYRECT = 1
        const val ENC_DESKTOP_SIZE = -223
        const val ENC_CURSOR = -239

        /** VNC auth: DES-encrypt the challenge with the password (8 bytes, each byte's bits reversed). */
        fun vncAuthResponse(password: String, challenge: ByteArray): ByteArray {
            val key = ByteArray(8)
            password.toByteArray(Charsets.ISO_8859_1).copyInto(key, endIndex = minOf(8, password.length))
            for (i in key.indices) key[i] = (Integer.reverse(key[i].toInt() and 0xff) ushr 24).toByte()
            val cipher = Cipher.getInstance("DES/ECB/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "DES"))
            return cipher.doFinal(challenge)
        }
    }
}

class RfbException(message: String) : Exception(message)
