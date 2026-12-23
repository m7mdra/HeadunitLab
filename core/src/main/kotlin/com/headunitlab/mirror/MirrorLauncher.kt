package com.headunitlab.mirror

import com.headunitlab.adb.ProcessRunner
import com.headunitlab.dhu.DhuArgs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

object MirrorArgs {
    /** Expands `{serial}` and `{name}` in a scrcpy-style argument template. */
    fun build(template: String, serial: String, name: String): List<String> =
        DhuArgs.tokenize(template).map { it.replace("{serial}", serial).replace("{name}", name) }
}

/**
 * Starts a screen-mirroring tool (scrcpy by default) for one device.
 * scrcpy honours the `ADB` environment variable, so it uses the same adb as the app
 * instead of starting a second adb server of a different version.
 */
class MirrorLauncher(
    private val mirrorPath: () -> String?,
    private val adbPath: () -> String,
) {
    private data class Probe(val path: String, val modified: Long, val ok: Boolean)
    @Volatile private var lastProbe: Probe? = null

    /**
     * True only if the configured/detected binary really is scrcpy: it must run `--version`
     * successfully and mention "scrcpy". Cached per path + modification time, so polling is cheap.
     */
    suspend fun isAvailable(): Boolean {
        val file = mirrorPath()?.let(::File)?.takeIf { it.canExecute() } ?: return false
        val path = file.absolutePath
        val modified = file.lastModified()
        lastProbe?.let { if (it.path == path && it.modified == modified) return it.ok }
        val ok = isScrcpy(versionOf(path))
        lastProbe = Probe(path, modified, ok)
        return ok
    }

    private suspend fun versionOf(path: String): String? =
        try {
            ProcessRunner.run(listOf(path, "--version"), VERSION_TIMEOUT_MS).takeIf { it.ok }?.combined
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    companion object {
        private const val VERSION_TIMEOUT_MS = 5_000L

        /** `scrcpy --version` prints e.g. "scrcpy 3.1 <https://github.com/Genymobile/scrcpy>". */
        fun isScrcpy(versionOutput: String?): Boolean =
            versionOutput != null && versionOutput.lineSequence().any { it.trim().startsWith("scrcpy", ignoreCase = true) }
    }

    fun launch(
        serial: String,
        name: String,
        argsTemplate: String,
        scope: CoroutineScope,
        onLog: (String) -> Unit,
        onExit: (Int) -> Unit,
    ): Process {
        val exe = mirrorPath()?.let(::File)
        require(exe != null && exe.canExecute()) { "Screen mirroring tool not found. Install scrcpy or set its path in Settings." }

        val command = listOf(exe.absolutePath) + MirrorArgs.build(argsTemplate, serial, name)
        onLog("$ ${command.joinToString(" ")}")

        val pb = ProcessBuilder(command).redirectErrorStream(true)
        val adb = File(adbPath())
        if (adb.isAbsolute && adb.canExecute()) pb.environment()["ADB"] = adb.absolutePath
        val process = pb.start()
        process.outputStream.close()

        scope.launch(Dispatchers.IO) {
            runCatching { process.inputStream.bufferedReader().useLines { it.forEach(onLog) } }
            onExit(runCatching { process.waitFor() }.getOrDefault(-1))
        }
        return process
    }
}
