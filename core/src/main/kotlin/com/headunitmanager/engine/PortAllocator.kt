package com.headunitmanager.engine

import java.net.InetAddress
import java.net.ServerSocket

/**
 * Picks a free host port for a DHU session.
 * Starts at the profile's preferred port and walks upward, skipping ports
 * reserved by other sessions, used by adb forwards, or bound by any process.
 */
class PortAllocator(
    private val isHostPortFree: (Int) -> Boolean = ::isLocalPortFree,
    private val maxAttempts: Int = 200,
) {
    fun allocate(preferred: Int, reserved: Set<Int>): Int {
        var port = preferred
        repeat(maxAttempts) {
            if (port !in reserved && port in 1024..65535 && isHostPortFree(port)) return port
            port++
        }
        throw IllegalStateException("No free port found in $preferred..${preferred + maxAttempts}")
    }

    companion object {
        fun isLocalPortFree(port: Int): Boolean = try {
            ServerSocket(port, 1, InetAddress.getLoopbackAddress()).use { true }
        } catch (_: Exception) {
            false
        }
    }
}
