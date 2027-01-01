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
    /** Opened again with this config file; null for the default one. */
    private val config: File?,
    private val installation: Installation = Installation(),
    private val releases: Releases = Releases(),
    runningApp: File? = System.getProperty("jpackage.app-path")?.let(::File),
    os: Os = currentOs,
    private val logs: File = StateStore.appDataDir(),
) {
    /** Whether install.sh replaces the running app, and not a copy somewhere else. */
    private val installed = installation.app?.let { runningApp?.canonicalFile?.startsWith(it.canonicalFile) } == true

    val possible: Boolean = installed && os == Os.MAC

    /** Whether `hlab update` updates the running app. */
    val withHlab: Boolean = installed && installation.core != null

    /** The installer's output. It only stays when the update to [version] failed. */
    private fun log(version: String) = File(logs, "update-$version.log")

    /** Where the update to [version] says why it failed, or null. */
    fun failure(version: String): File? = log(version).takeIf { possible && it.exists() }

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

    /** Leaves a process behind that waits for [pid] to end, installs [version] from [dir] and opens the app, new or old. */
    fun installAfterExit(version: String, dir: File, pid: Long = ProcessHandle.current().pid(), opener: String = "open"): Process {
        logs.mkdirs()
        logs.listFiles { f -> f.name.startsWith("update-") && f.name.endsWith(".log") }?.forEach { it.delete() }
        val args = listOf("$pid", dir.path, opener, installation.app!!.path, log(version).path, config?.absolutePath.orEmpty()) + installation.command(version, dir)
        return ProcessBuilder(listOf("sh", "-c", SWAP, "sh") + args)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    }

    private companion object {
        val SWAP = listOf(
            "trap '' HUP",
            "pid=\$1 dir=\$2 opener=\$3 app=\$4 log=\$5 config=\$6",
            "shift 6",
            "while kill -0 \"\$pid\" 2>/dev/null; do sleep 0.3; done",
            "\"\$@\" >\"\$log\" 2>&1 && rm -f \"\$log\"",
            "rm -rf \"\$dir\"",
            "if [ -n \"\$config\" ]; then \"\$opener\" \"\$app\" --args --config \"\$config\"; else \"\$opener\" \"\$app\"; fi",
        ).joinToString("\n")
    }
}
