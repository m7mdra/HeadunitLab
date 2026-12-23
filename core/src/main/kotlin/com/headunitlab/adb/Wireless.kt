package com.headunitlab.adb

import kotlinx.serialization.Serializable

/** A device advertised over mDNS by Android 11+ wireless debugging. */
@Serializable
data class MdnsService(val name: String, val type: String, val address: String) {
    /** `_adb-tls-pairing._tcp` = waiting for a pairing code; `_adb-tls-connect._tcp` = paired, connectable. */
    val isPairing: Boolean get() = type.startsWith("_adb-tls-pairing")
    val isConnect: Boolean get() = type.startsWith("_adb-tls-connect") || type.startsWith("_adb._tcp")
}

object WirelessParser {
    private val ws = Regex("\\s+")
    private val address = Regex("^[\\w.:\\[\\]-]+:\\d+$")

    /**
     * `adb mdns services`:
     * ```
     * List of discovered mdns services
     * adb-R58M12ABCDE-Xyz12a	_adb-tls-connect._tcp	192.168.1.23:37145
     * ```
     */
    fun parseServices(output: String): List<MdnsService> =
        output.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("List of") }
            .mapNotNull { line ->
                val cols = line.split(ws)
                // A name can contain spaces: "adb-R9-Xyz (2)".
                if (cols.size >= 3 && address.matches(cols.last())) {
                    MdnsService(cols.dropLast(2).joinToString(" "), cols[cols.size - 2].removeSuffix("."), cols.last())
                } else null
            }
            .toList()

    fun pairSucceeded(output: String) = output.contains("Successfully paired", ignoreCase = true)

    fun connectSucceeded(output: String): Boolean {
        val o = output.lowercase()
        return ("connected to" in o) && "failed" !in o && "cannot" !in o && "unable" !in o
    }

    /** `adb install` prints "Success" on the last line, or "Failure [...]"/"adb: failed to install". */
    fun installSucceeded(output: String): Boolean =
        output.lineSequence().any { it.trim() == "Success" } && "failure" !in output.lowercase()
}
