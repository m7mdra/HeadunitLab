package com.headunitlab.adb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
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

/** Runs a short command to its end. It is killed when [timeoutMs] is over or the caller is cancelled. */
suspend fun ProcessBuilder.runToEnd(timeoutMs: Long): ProcessResult = withContext(Dispatchers.IO) {
    val process = start()
    process.outputStream.close()
    coroutineScope {
        val out = async { process.inputStream.bufferedReader().readText() }
        val err = async { process.errorStream.bufferedReader().readText() }
        try {
            if (!runInterruptible { process.waitFor(timeoutMs, TimeUnit.MILLISECONDS) }) throw ProcessTimeoutException(command(), timeoutMs)
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
        ProcessResult(process.exitValue(), out.await(), err.await())
    }
}

object ProcessRunner : CommandRunner {
    override suspend fun run(command: List<String>, timeoutMs: Long): ProcessResult = ProcessBuilder(command).runToEnd(timeoutMs)

    /** Starts a long-running process (e.g. DHU), merging stderr into stdout. */
    fun startLongRunning(command: List<String>, workingDir: File?): Process =
        ProcessBuilder(command)
            .apply { if (workingDir != null) directory(workingDir) }
            .redirectErrorStream(true)
            .start()
}
