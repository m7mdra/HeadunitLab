package com.headunitmanager.dhu

import com.headunitmanager.adb.ProcessRunner
import com.headunitmanager.model.HeadunitProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

object DhuArgs {
    /**
     * Expands a template like `--adb={port} -c {config}` into argv tokens.
     * Tokens referencing `{config}` are dropped (together with a directly preceding flag such as `-c`)
     * when [config] is blank, so the default template works with or without a config file.
     * Double-quoted segments are kept as one token.
     */
    fun build(template: String, port: Int, config: String, serial: String): List<String> {
        val tokens = tokenize(template)
        val out = mutableListOf<String>()
        for (token in tokens) {
            if ("{config}" in token && config.isBlank()) {
                // Drop the flag that introduced it, e.g. "-c" / "--config".
                if (out.isNotEmpty() && out.last().startsWith("-") && "=" !in out.last()) out.removeAt(out.lastIndex)
                continue
            }
            out += token
                .replace("{port}", port.toString())
                .replace("{config}", config)
                .replace("{serial}", serial)
        }
        return out
    }

    internal fun tokenize(s: String): List<String> {
        val result = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var hasToken = false
        for (c in s) {
            when {
                c == '"' -> { inQuotes = !inQuotes; hasToken = true }
                c.isWhitespace() && !inQuotes -> {
                    if (hasToken) { result += cur.toString(); cur.clear(); hasToken = false }
                }
                else -> { cur.append(c); hasToken = true }
            }
        }
        if (hasToken) result += cur.toString()
        return result
    }
}

/** A running DHU process for one device. */
class DhuProcess(val serial: String, val localPort: Int, val process: Process) {
    val pid: Long get() = process.pid()
    val isAlive: Boolean get() = process.isAlive

    fun stop() {
        if (!process.isAlive) return
        process.destroy()
        if (!process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly()
    }
}

class DhuLauncher(private val dhuPath: () -> String) {

    /**
     * Starts DHU. Its working directory is the DHU folder so relative config paths
     * (e.g. `config/default_720p.ini`) resolve the same way as when run by hand.
     * Output lines are passed to [onLog]; [onExit] fires when the process ends.
     */
    fun launch(
        serial: String,
        localPort: Int,
        profile: HeadunitProfile,
        scope: CoroutineScope,
        onLog: (String) -> Unit,
        onExit: (Int) -> Unit,
    ): DhuProcess {
        val exe = File(dhuPath())
        require(exe.canExecute()) { "Desktop Head Unit not found or not executable: ${exe.path}" }

        val args = DhuArgs.build(profile.argsTemplate, localPort, profile.configPath.trim(), serial)
        val command = listOf(exe.absolutePath) + args
        onLog("$ ${command.joinToString(" ")}")

        val process = ProcessRunner.startLongRunning(command, exe.parentFile)
        val dhu = DhuProcess(serial, localPort, process)

        scope.launch(Dispatchers.IO) {
            runCatching {
                process.inputStream.bufferedReader().useLines { lines -> lines.forEach(onLog) }
            }
            onExit(runCatching { process.waitFor() }.getOrDefault(-1))
        }
        return dhu
    }
}
