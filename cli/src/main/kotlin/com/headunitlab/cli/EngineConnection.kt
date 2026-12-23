package com.headunitlab.cli

import com.github.ajalt.clikt.core.CliktError
import com.headunitlab.control.ControlClient
import com.headunitlab.control.ControlFile
import com.headunitlab.control.ControlInfo
import com.headunitlab.control.EngineHost
import com.headunitlab.control.RpcResponse
import com.headunitlab.store.StateStore
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Finds the running engine (GUI or headless) through `control.json`. If none is running, starts a
 * headless engine in the background from this CLI's own Java + classpath and waits for it. When several
 * commands do that at once, one of the engines gets the lock and all commands use that one.
 */
class EngineConnection(private val config: String?) {
    private var info: ControlInfo? = null

    private fun ensure(): ControlInfo {
        info?.let { return it }
        val found = ControlFile.live() ?: spawnHeadless()
        info = found
        return found
    }

    fun call(method: String, params: JsonObject): RpcResponse =
        try {
            ControlClient(ensure()).call(method, params)
        } catch (e: java.io.IOException) {
            throw CliktError("The engine stopped answering (${e.message ?: e::class.simpleName}). Try again; `hlab engine status` shows if one is running.")
        }

    fun describe(): String = ControlFile.live()?.let {
        "Engine running: pid ${it.pid}, ${it.mode}, port ${it.port}, config ${it.configFile}"
    } ?: "No engine running. Commands start a headless one automatically, or open the Headunit Lab app."

    fun stopEngine(): String {
        val live = ControlFile.live() ?: return "No engine running."
        if (live.mode != "headless") return "The engine belongs to the Headunit Lab app (pid ${live.pid}); quit the app to stop it."
        call("shutdown", JsonObject(emptyMap()))
        // It answers first and then ends its sessions.
        val process = ProcessHandle.of(live.pid).orElse(null) ?: return "Engine stopped."
        val ended = runCatching { process.onExit().get(EngineHost.HANDOVER_MS, TimeUnit.MILLISECONDS) }.isSuccess
        return if (ended) "Engine stopped." else "The engine is still ending its sessions (pid ${live.pid})."
    }

    private fun spawnHeadless(): ControlInfo {
        val java = File(System.getProperty("java.home"), "bin/java").path
        val cp = System.getProperty("java.class.path")
        val log = File(StateStore.appDataDir(), "engine.log").also { it.parentFile.mkdirs() }
        val cmd = listOf(java, "-cp", cp, "com.headunitlab.cli.MainKt") +
            listOfNotNull(config?.let { "--config=${File(it).absolutePath}" }) + listOf("engine", "run")
        System.err.println("Starting headless engine (log: ${log.path})…")
        val engine = ProcessBuilder(cmd)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(log))
            .redirectInput(ProcessBuilder.Redirect.from(File(if (File("/dev/null").exists()) "/dev/null" else "NUL")))
            .start()
        // The new engine may first wait for an earlier one to end its sessions.
        val deadline = System.currentTimeMillis() + EngineHost.HANDOVER_MS + 30_000
        while (System.currentTimeMillis() < deadline) {
            val ended = !engine.isAlive // read first: it ends without starting when another engine is live by then
            ControlFile.live()?.let { return it }
            if (ended) break
            Thread.sleep(250)
        }
        throw CliktError("The headless engine didn't start. See ${log.path}")
    }
}
