package com.headunitlab.adb

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

object LogcatParser {
    private val ws = Regex("\\s+")

    /** PID column of `logcat -v threadtime`: `MM-DD HH:MM:SS.mmm  PID  TID L Tag: msg`. */
    fun pidOf(line: String): Int? {
        val cols = line.trimStart().split(ws, limit = 5)
        return if (cols.size >= 4) cols[2].toIntOrNull() else null
    }

    /** `pidof a b c` → set of pids. */
    fun parsePidof(output: String): Set<Int> = output.trim().split(ws).mapNotNull { it.toIntOrNull() }.toSet()
}

/**
 * Streams `adb logcat -v threadtime` for one device, keeping only lines from the watched packages
 * (resolved to pids with `pidof` every few seconds, so app restarts are followed). When `adb logcat` ends,
 * e.g. because the adb server restarted, it is started again until [stop].
 */
class LogcatStream(
    private val adbPath: () -> String,
    private val serial: String,
    private val packages: () -> List<String>,
    private val shell: suspend (String) -> ProcessResult,
    private val onLine: (String) -> Unit,
    /** Remarks about the stream itself. */
    private val onNote: (String) -> Unit = {},
) {
    @Volatile private var pids: Set<Int> = emptySet()
    @Volatile private var process: Process? = null
    private var jobs: List<Job> = emptyList()

    fun start(scope: CoroutineScope) {
        if (jobs.isNotEmpty()) return
        jobs = listOf(
            scope.launch(Dispatchers.IO) {
                while (isActive) {
                    val pkgs = packages()
                    pids = runCatching { LogcatParser.parsePidof(shell("pidof ${pkgs.joinToString(" ")}").stdout) }
                        .getOrDefault(pids)
                    delay(3000)
                }
            },
            scope.launch(Dispatchers.IO) {
                var noted = false
                while (isActive) {
                    val worked = runCatching { readUntilEnd() }.getOrDefault(false)
                    if (!isActive) break
                    if (worked || !noted) onNote("Logcat ended, connecting again")
                    noted = true
                    delay(RESTART_MS)
                }
            },
        )
    }

    /** Reads one `adb logcat` to its end. Returns whether it delivered anything. */
    private fun CoroutineScope.readUntilEnd(): Boolean {
        val p = ProcessBuilder(adbPath(), "-s", serial, "logcat", "-v", "threadtime", "-T", "1").redirectErrorStream(true).start()
        process = p
        try {
            if (!isActive) return false // stopped before it could see this process
            p.outputStream.close()
            var any = false
            p.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val pid = LogcatParser.pidOf(line)
                    if (pid != null) any = true
                    if (pid != null && pid in pids) onLine(line)
                }
            }
            return any
        } finally {
            p.destroy()
        }
    }

    fun stop() {
        jobs.forEach { it.cancel() }
        process?.destroy()
    }

    private companion object {
        const val RESTART_MS = 2000L
    }
}
