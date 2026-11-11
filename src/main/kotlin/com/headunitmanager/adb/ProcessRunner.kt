package com.headunitmanager.adb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

data class ProcessResult(val exitCode: Int, val stdout: String, val stderr: String) {
    val ok: Boolean get() = exitCode == 0
    val combined: String get() = listOf(stdout, stderr).filter { it.isNotBlank() }.joinToString("\n").trim()
}

class ProcessTimeoutException(command: List<String>, timeoutMs: Long) :
    Exception("Timed out after ${timeoutMs}ms: ${command.joinToString(" ")}")

/** Abstraction over running short-lived commands, so the adb layer can be unit-tested. */
fun interface CommandRunner {
    suspend fun run(command: List<String>, timeoutMs: Long): ProcessResult
}

object ProcessRunner : CommandRunner {
    override suspend fun run(command: List<String>, timeoutMs: Long): ProcessResult =
        withContext(Dispatchers.IO) {
            val process = ProcessBuilder(command).start()
            process.outputStream.close()
            coroutineScope {
                val out = async { process.inputStream.bufferedReader().readText() }
                val err = async { process.errorStream.bufferedReader().readText() }
                if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly()
                    throw ProcessTimeoutException(command, timeoutMs)
                }
                ProcessResult(process.exitValue(), out.await(), err.await())
            }
        }

    /** Starts a long-running process (e.g. DHU), merging stderr into stdout. */
    fun startLongRunning(command: List<String>, workingDir: File?): Process =
        ProcessBuilder(command)
            .apply { if (workingDir != null) directory(workingDir) }
            .redirectErrorStream(true)
            .start()
}
