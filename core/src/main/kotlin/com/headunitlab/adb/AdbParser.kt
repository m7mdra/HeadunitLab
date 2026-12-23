package com.headunitlab.adb

import com.headunitlab.model.AdbDevice
import com.headunitlab.model.AdbState

/** Pure parsing helpers for adb output. Kept separate so they are easy to unit-test. */
object AdbParser {

    /**
     * Parses `adb devices -l` output, e.g.
     * ```
     * List of devices attached
     * R58M12ABCDE            device usb:1-1 product:beyond1lte model:SM_G973F device:beyond1 transport_id:3
     * emulator-5554          device product:sdk_gphone64_arm64 model:sdk_gphone64_arm64 device:emu64a transport_id:1
     * 0123456789             unauthorized usb:1-2 transport_id:4
     * 9A281FFAZ00XYZ         no permissions (missing udev rules?); see [http://...] usb:1-3 transport_id:5
     * ```
     */
    fun parseDevices(output: String): List<AdbDevice> =
        output.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filterNot { it.startsWith("List of devices") || it.startsWith("*") || it.startsWith("adb ") }
            .mapNotNull(::parseDeviceLine)
            .toList()

    private val whitespace = Regex("\\s+")
    private val stateStart = Regex("\\s+(?=(?:${AdbState.entries.joinToString("|") { Regex.escape(it.raw) }})(?:\\s|$))")

    internal fun parseDeviceLine(line: String): AdbDevice? {
        // A serial can contain spaces, e.g. "adb-R9-Xyz (2)._adb-tls-connect._tcp": it ends where a known state starts.
        val split = stateStart.find(line)?.range ?: whitespace.find(line)?.range ?: return null
        val serial = line.substring(0, split.first)
        val rest = line.substring(split.last + 1)

        val state = AdbState.parse(rest)
        // Everything after the state are key:value attributes (state may itself contain spaces).
        val attrs = rest.removePrefix(state.raw)
            .split(whitespace)
            .mapNotNull { token ->
                val idx = token.indexOf(':')
                if (idx <= 0) null else token.substring(0, idx) to token.substring(idx + 1)
            }
            .toMap()

        return AdbDevice(
            serial = serial,
            state = state,
            model = attrs["model"],
            product = attrs["product"],
            deviceName = attrs["device"],
            transportId = attrs["transport_id"],
        )
    }

    /**
     * Returns true if any line of `/proc/net/tcp` or `/proc/net/tcp6` shows [port] in LISTEN state (0A).
     *
     * Line format: `sl local_address rem_address st ...` where local_address is `HEXIP:HEXPORT`.
     */
    fun isPortListening(procNetTcp: String, port: Int): Boolean {
        val hexPort = "%04X".format(port)
        return procNetTcp.lineSequence().any { line ->
            val cols = line.trim().split(whitespace)
            if (cols.size < 4) return@any false
            val local = cols[1]
            val state = cols[3]
            local.substringAfterLast(':', "").equals(hexPort, ignoreCase = true) && state == "0A"
        }
    }

    /** Fallback check against `netstat -ltn` / `ss -ltn` style output. */
    fun isPortListeningNetstat(output: String, port: Int): Boolean {
        return output.lineSequence().any { line ->
            line.contains("LISTEN", ignoreCase = true) &&
                line.trim().split(whitespace).any { it.endsWith(":$port") || it.endsWith(".$port") }
        }
    }

    private val componentRegex = Regex("^[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+$")

    /**
     * Extracts the component from `cmd package resolve-activity --brief` output, whose last line is
     * `package/activity` (or "No activity found" when nothing matches).
     */
    fun parseResolvedComponent(output: String): String? =
        output.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() }?.takeIf { componentRegex.matches(it) }

    /**
     * `am start` and `monkey` exit with 0 even when nothing was launched, so the
     * output has to be inspected.
     */
    fun launchFailed(output: String): Boolean {
        val o = output.lowercase()
        return listOf(
            "error", "exception", "no activities found", "aborted", "does not exist",
            "unable to resolve", "not found", "permission denial",
        ).any { it in o }
    }

    data class Forward(val serial: String, val local: String, val remote: String) {
        /** The host port, or null when the local end isn't tcp. */
        val hostPort: Int? get() = local.takeIf { it.startsWith("tcp:") }?.removePrefix("tcp:")?.toIntOrNull()
    }

    /** Parses `adb forward --list`: `<serial> tcp:<local> tcp:<remote>`, where the serial can contain spaces. */
    fun parseForwardList(output: String): List<Forward> =
        output.lineSequence()
            .map { it.trim().split(whitespace) }
            .filter { it.size >= 3 }
            .map { cols -> Forward(cols.dropLast(2).joinToString(" "), cols[cols.size - 2], cols.last()) }
            .toList()
}
