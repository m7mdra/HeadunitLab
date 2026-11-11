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
        run(cmd)
    }

    /**
     * Brings [pid]'s window up *behind* the app that is [keepFrontPid], without leaving it focused:
     * - macOS: activate the other process, then re-activate ours in the same script (activation is
     *   per app on macOS; there is no reliable "raise without activating" for another app).
     * - Linux/X11: `xdotool windowraise` (raises without focusing).
     * - Windows: SetWindowPos(HWND_TOP, SWP_NOACTIVATE) on its main window.
     */
    suspend fun raiseBehind(pid: Long, keepFrontPid: Long): Boolean = withContext(Dispatchers.IO) {
        val cmd = when (currentOs) {
            Os.MAC -> listOf(
                "osascript",
                "-e", "tell application \"System Events\"",
                "-e", "set frontmost of (first process whose unix id is $pid) to true",
                "-e", "set frontmost of (first process whose unix id is $keepFrontPid) to true",
                "-e", "end tell",
            )
            Os.LINUX -> listOf("sh", "-c", "xdotool search --pid $pid --onlyvisible | head -n1 | xargs -r xdotool windowraise")
            Os.WINDOWS -> listOf(
                "powershell", "-NoProfile", "-Command",
                "Add-Type -Name W -Namespace U -MemberDefinition '[DllImport(\"user32.dll\")] public static extern bool SetWindowPos(IntPtr h, IntPtr a, int x, int y, int cx, int cy, uint f);'; " +
                    "\$h = (Get-Process -Id $pid).MainWindowHandle; [U.W]::SetWindowPos(\$h, [IntPtr]::Zero, 0, 0, 0, 0, 0x13) | Out-Null",
            )
        }
        run(cmd)
    }

    private fun run(cmd: List<String>): Boolean = runCatching {
        val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
        p.inputStream.readAllBytes()
        p.waitFor() == 0
    }.getOrDefault(false)
}
