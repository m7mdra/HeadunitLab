package com.headunitmanager.cli

import com.github.ajalt.clikt.core.CliktError
import com.headunitmanager.control.ControlClient
import com.headunitmanager.control.ControlFile
import com.headunitmanager.control.ControlInfo
import com.headunitmanager.control.RpcResponse
import com.headunitmanager.store.StateStore
import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * Finds the running engine (GUI or headless) through `control.json`. If none is running, starts a
 * headless engine in the background from this CLI's own Java + classpath and waits for it.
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
        } catch (e: java.net.ConnectException) {
            throw CliktError("Engine not reachable (${e.message}). Try `hum engine status`.")
        }

    fun describe(): String = ControlFile.live()?.let {
        "Engine running: pid ${it.pid}, ${it.mode}, port ${it.port}, config ${it.configFile}"
    } ?: "No engine running. Commands start a headless one automatically, or open the HeadunitManager app."

    fun stopEngine(): String {
        val live = ControlFile.live() ?: return "No engine running."
        if (live.mode != "headless") return "The engine belongs to the HeadunitManager app (pid ${live.pid}); quit the app to stop it."
        ControlClient(live).call("shutdown", JsonObject(emptyMap()))
        return "Engine stopped."
    }

    private fun spawnHeadless(): ControlInfo {
        val java = File(System.getProperty("java.home"), "bin/java").path
        val cp = System.getProperty("java.class.path")
        val log = File(StateStore.appDataDir(), "engine.log").also { it.parentFile.mkdirs() }
        val cmd = listOf(java, "-cp", cp, "com.headunitmanager.cli.MainKt") +
            listOfNotNull(config?.let { "--config=${File(it).absolutePath}" }) + listOf("engine", "run")
        System.err.println("Starting headless engine (log: ${log.path})…")
        ProcessBuilder(cmd)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(log))
            .redirectInput(ProcessBuilder.Redirect.from(File(if (File("/dev/null").exists()) "/dev/null" else "NUL")))
            .start()
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            ControlFile.live()?.let { return it }
            Thread.sleep(250)
        }
        throw CliktError("Headless engine didn't start within 30 s — see ${log.path}")
    }
}
