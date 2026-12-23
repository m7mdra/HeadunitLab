package com.headunitlab.adb

import com.headunitlab.model.AdbDevice
import com.headunitlab.model.ForwardMode

open class AdbException(message: String) : Exception(message)

/** The host port of a forward is already used by another forward or program. */
class PortTakenException(message: String) : AdbException(message)

/** Thin wrapper around the `adb` binary. All calls target a device explicitly with `-s`. */
class AdbClient(
    private val adbPath: () -> String,
    private val runner: CommandRunner = ProcessRunner,
) {
    private suspend fun adb(vararg args: String, timeoutMs: Long = 10_000): ProcessResult =
        runner.run(listOf(adbPath()) + args, timeoutMs)

    private suspend fun adbOrThrow(vararg args: String, timeoutMs: Long = 10_000): String {
        val r = adb(*args, timeoutMs = timeoutMs)
        if (!r.ok) throw AdbException(r.combined.ifBlank { "adb ${args.joinToString(" ")} failed (${r.exitCode})" })
        return r.stdout
    }

    suspend fun version(): String = adbOrThrow("version").lineSequence().firstOrNull().orEmpty()

    suspend fun listDevices(): List<AdbDevice> = AdbParser.parseDevices(adbOrThrow("devices", "-l"))

    suspend fun shell(serial: String, command: String, timeoutMs: Long = 10_000): ProcessResult =
        adb("-s", serial, "shell", command, timeoutMs = timeoutMs)

    /** Existing `adb forward` host ports for [serial] whose remote end is tcp:[remotePort]. */
    suspend fun existingForwards(serial: String, remotePort: Int): List<Int> {
        val out = adbOrThrow("forward", "--list")
        return out.lineSequence()
            .map { it.trim().split(Regex("\\s+")) }
            .filter { it.size >= 3 && it[0] == serial && it[2] == "tcp:$remotePort" && it[1].startsWith("tcp:") }
            .mapNotNull { it[1].removePrefix("tcp:").toIntOrNull() }
            .toList()
    }

    /** Host ports used by any adb forward (any device). */
    suspend fun allForwardedHostPorts(): Set<Int> =
        AdbParser.parseForwardList(adbOrThrow("forward", "--list")).map { it.second }.toSet()

    suspend fun forward(device: AdbDevice, localPort: Int, remotePort: Int, mode: ForwardMode) {
        when {
            mode == ForwardMode.EMULATOR_REDIR && device.isEmulator -> {
                val r = adb("-s", device.serial, "emu", "redir", "add", "tcp:$localPort:$remotePort")
                // `adb emu` returns 0 even on "KO: ..." responses.
                if (!r.ok || r.combined.contains("KO", ignoreCase = false)) {
                    throw AdbException("emu redir failed: ${r.combined}")
                }
            }
            else -> {
                // Without --no-rebind adb silently takes the port away from the device that has it.
                val r = adb("-s", device.serial, "forward", "--no-rebind", "tcp:$localPort", "tcp:$remotePort")
                if (r.ok) return
                val message = r.combined.ifBlank { "adb forward failed (${r.exitCode})" }
                throw if ("cannot rebind" in message || "cannot bind" in message) PortTakenException(message) else AdbException(message)
            }
        }
    }

    suspend fun removeForward(device: AdbDevice, localPort: Int, mode: ForwardMode) {
        if (mode == ForwardMode.EMULATOR_REDIR && device.isEmulator) {
            adb("-s", device.serial, "emu", "redir", "del", "tcp:$localPort")
        } else {
            adb("-s", device.serial, "forward", "--remove", "tcp:$localPort")
        }
    }

    /** Is something listening on [port] on the device? Used to detect the AA head unit server. */
    suspend fun isListening(serial: String, port: Int): Boolean {
        val proc = shell(serial, "cat /proc/net/tcp /proc/net/tcp6 2>/dev/null")
        if (proc.ok && proc.stdout.isNotBlank() && AdbParser.isPortListening(proc.stdout, port)) return true
        if (proc.ok && proc.stdout.lines().size > 2) return false // /proc readable, port not listening
        // /proc/net may be restricted on some builds: fall back to netstat / ss.
        val ns = shell(serial, "netstat -ltn 2>/dev/null || ss -ltn 2>/dev/null")
        return AdbParser.isPortListeningNetstat(ns.stdout, port)
    }

    /** Asks the package manager which activity of [pkg] handles [intentArgs] (e.g. `-a ACTION -c CATEGORY`). */
    suspend fun resolveActivity(serial: String, intentArgs: String, pkg: String): String? {
        val r = shell(serial, "cmd package resolve-activity --brief $intentArgs $pkg")
        return if (r.ok) AdbParser.parseResolvedComponent(r.stdout) else null
    }

    /** Emulator only: moves the emulated phone's GPS (`adb emu geo fix lon lat [alt]`). */
    suspend fun emulatorGeoFix(serial: String, args: List<String>): ProcessResult =
        adb("-s", serial, "emu", "geo", "fix", *args.toTypedArray())

    // ---------------------------------------------------------------- wireless debugging

    suspend fun pair(address: String, code: String): ProcessResult = adb("pair", address, code, timeoutMs = 30_000)
    suspend fun connect(address: String): ProcessResult = adb("connect", address, timeoutMs = 20_000)
    suspend fun disconnect(address: String): ProcessResult = adb("disconnect", address)
    suspend fun mdnsServices(): List<MdnsService> =
        WirelessParser.parseServices(adb("mdns", "services").stdout)

    /** `adb install -r -d` (replace, allow downgrade). Large APKs can take a while. */
    suspend fun install(serial: String, apk: String): ProcessResult =
        adb("-s", serial, "install", "-r", "-d", apk, timeoutMs = 5 * 60_000)

    suspend fun isPackageInstalled(serial: String, pkg: String): Boolean =
        shell(serial, "pm path $pkg").stdout.contains("package:")
}
