package com.headunitlab

import com.headunitlab.platform.Os
import com.headunitlab.platform.currentOs
import com.headunitlab.store.StateStore
import com.headunitlab.update.Installation
import com.headunitlab.update.Releases
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * Updates the running macOS app: the download happens while it is open, the swap after it has quit, and then the new
 * one opens. Linux needs a password for its package and Windows has no install.sh, so there it isn't [possible].
 */
class AppUpdate(
    private val installation: Installation = Installation(),
    private val releases: Releases = Releases(),
    private val runningApp: File? = System.getProperty("jpackage.app-path")?.let(::File),
    os: Os = currentOs,
    private val log: File = File(StateStore.appDataDir(), "update.log"),
) {
    /** Whether the running app is the one that install.sh replaces. */
    val possible: Boolean = os == Os.MAC && installation.app != null && runningApp?.canonicalFile?.startsWith(installation.app!!.canonicalFile) == true

    /** What to run in a terminal where the app can't update itself; null on Windows. */
    val command: String? = when {
        os == Os.WINDOWS -> null
        installation.core != null -> "hlab update"
        else -> Releases.INSTALL_APP
    }

    /** Returns the folder with the downloaded files. */
    @Throws(IOException::class)
    fun download(version: String, onProgress: (Double) -> Unit): File {
        val dir = Files.createTempDirectory("headunit-lab-update").toFile()
        return try {
            dir.also { installation.download(version, it, releases, onProgress) }
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    /** Leaves a process behind that waits for [pid] to end, installs what is in [dir] and opens the app, new or old. */
    fun installAfterExit(dir: File, pid: Long = ProcessHandle.current().pid(), opener: String = "open"): Process {
        log.parentFile.mkdirs()
        val args = listOf("$pid", dir.path, opener, installation.app!!.path, log.path) + installation.command(dir)
        return ProcessBuilder(listOf("sh", "-c", SWAP, "sh") + args)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    }

    private companion object {
        val SWAP = listOf(
            "trap '' HUP",
            "pid=\$1 dir=\$2 opener=\$3 app=\$4 log=\$5",
            "shift 5",
            "while kill -0 \"\$pid\" 2>/dev/null; do sleep 0.3; done",
            "\"\$@\" >\"\$log\" 2>&1",
            "rm -rf \"\$dir\"",
            "\"\$opener\" \"\$app\"",
        ).joinToString("\n")
    }
}
