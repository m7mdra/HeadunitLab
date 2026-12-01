package com.headunitlab.control

import com.headunitlab.engine.DeviceManager
import com.headunitlab.store.StateStore
import java.util.concurrent.CountDownLatch

/**
 * Runs the engine with its control API. Used by the GUI (mode "gui") and by `--headless` /
 * `hlab engine run` (mode "headless"). Only one engine should run per user: callers check
 * [ControlFile.live] first.
 */
class EngineHost(val engine: DeviceManager, private val mode: String, private val version: String = VERSION) {
    private val token = ControlFile.newToken()
    private val stopped = CountDownLatch(1)
    private val pid = ProcessHandle.current().pid()
    private var server: ControlServer? = null

    @Volatile private var shutdownRequested = false
    /** Called when a client asks a headless engine to stop. */
    var onShutdownRequest: () -> Unit = { stop() }

    fun start(): EngineHost {
        engine.startPolling()
        val rpc = EngineRpc(engine) {
            shutdownRequested = true
            // Reply first, then stop on another thread.
            Thread { Thread.sleep(200); onShutdownRequest() }.start()
        }
        server = ControlServer(token) { rpc.handle(it) }.start()
        ControlFile.write(ControlInfo(server!!.port, token, pid, mode, version, engine.store.file.absolutePath))
        engine.log(DeviceManager.GLOBAL_LOG, "Control API on 127.0.0.1:${server!!.port} ($mode) — use the `hlab` CLI")
        return this
    }

    fun stop() {
        if (stopped.count == 0L) return
        server?.stop(); server = null
        ControlFile.deleteIfOwned(pid)
        runCatching { engine.shutdown() }
        stopped.countDown()
    }

    fun awaitStop() = stopped.await()

    companion object {
        /** Set at build time (headunit-lab-version.properties); "dev" when running from an IDE without it. */
        val VERSION: String by lazy {
            runCatching {
                java.util.Properties().apply {
                    EngineHost::class.java.getResourceAsStream("/headunit-lab-version.properties")!!.use { load(it) }
                }.getProperty("version")
            }.getOrNull() ?: "dev"
        }

        /** Blocking headless run: `Headunit Lab --headless` and `hlab engine run`. */
        fun runHeadless(args: Array<String>) {
            ControlFile.live()?.let {
                System.err.println("An engine is already running (pid ${it.pid}, ${it.mode}).")
                return
            }
            val host = EngineHost(DeviceManager(StateStore.resolve(args)), mode = "headless").start()
            Runtime.getRuntime().addShutdownHook(Thread { host.stop() })
            println("Headunit Lab engine running (pid ${ProcessHandle.current().pid()}). Stop with `hlab engine stop` or Ctrl+C.")
            host.awaitStop()
        }
    }
}
