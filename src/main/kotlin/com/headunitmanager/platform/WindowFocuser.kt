package com.headunitmanager.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Brings a native (non-JVM) process's window to the front, per OS. Best effort. */
object WindowFocuser {
    suspend fun focus(pid: Long): Boolean = withContext(Dispatchers.IO) {
        val cmd = when (currentOs) {
            Os.MAC -> listOf(
                "osascript", "-e",
                "tell application \"System Events\" to set frontmost of (first process whose unix id is $pid) to true",
            )
            Os.LINUX -> listOf("sh", "-c", "xdotool search --pid $pid --onlyvisible | head -n1 | xargs -r xdotool windowactivate")
            Os.WINDOWS -> listOf(
                "powershell", "-NoProfile", "-Command",
                "(New-Object -ComObject WScript.Shell).AppActivate($pid)",
            )
        }
        runCatching {
            val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
            p.inputStream.readAllBytes()
            p.waitFor() == 0
        }.getOrDefault(false)
    }
}
