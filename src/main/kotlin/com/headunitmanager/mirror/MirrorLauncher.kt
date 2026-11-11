package com.headunitmanager.mirror

import com.headunitmanager.dhu.DhuArgs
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
    fun isAvailable(): Boolean = mirrorPath()?.let { File(it).canExecute() } == true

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
