package com.headunitmanager.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Moves another process's main window (best effort). Coordinates are screen points/pixels with a
 * top-left origin, the same space AWT/Compose window positions use.
 * - macOS: System Events (needs Accessibility permission for HeadunitManager).
 * - Linux/X11: xdotool.
 * - Windows: SetWindowPos on the process's main window.
 */
object WindowMover {
    suspend fun move(pid: Long, x: Int, y: Int): Boolean = withContext(Dispatchers.IO) {
        val cmd = when (currentOs) {
            Os.MAC -> listOf(
                "osascript", "-e",
                "tell application \"System Events\" to set position of window 1 of (first process whose unix id is $pid) to {$x, $y}",
            )
            Os.LINUX -> listOf("sh", "-c", "xdotool search --pid $pid --onlyvisible | head -n1 | xargs -r -I{} xdotool windowmove {} $x $y")
            Os.WINDOWS -> listOf(
                "powershell", "-NoProfile", "-Command",
                "Add-Type -Name W -Namespace U -MemberDefinition '[DllImport(\"user32.dll\")] public static extern bool SetWindowPos(IntPtr h, IntPtr a, int x, int y, int cx, int cy, uint f);'; " +
                    "\$h = (Get-Process -Id $pid).MainWindowHandle; [U.W]::SetWindowPos(\$h, [IntPtr]::Zero, $x, $y, 0, 0, 0x15) | Out-Null",
            )
        }
        runCatching {
            val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
            p.inputStream.readAllBytes()
            p.waitFor() == 0
        }.getOrDefault(false)
    }
}
