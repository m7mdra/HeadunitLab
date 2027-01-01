package com.headunitlab.control

import com.headunitlab.control.EngineLock.Next
import com.headunitlab.engine.DeviceManager
import com.headunitlab.store.StateStore
import com.headunitlab.update.UpdateChecker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.CountDownLatch

/**
 * Runs the engine with its control API. Used by the GUI (mode "gui") and by `--headless` /
 * `hlab engine run` (mode "headless"). It needs the [EngineLock], so only one engine runs per user.
 */
class EngineHost(
    val engine: DeviceManager,
    private val mode: String,
    private val lock: EngineLock,
    private val version: String = VERSION,
    val updates: UpdateChecker = UpdateChecker(version),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val token = ControlFile.newToken()
    private val stopped = CountDownLatch(1)
    private val pid = ProcessHandle.current().pid()
    private var server: ControlServer? = null

    /** Called when a client asks a headless engine to stop. */
    var onShutdownRequest: () -> Unit = { stop() }

    fun start(): EngineHost {
        engine.startPolling()
        scope.launch { updates.run(engine.settings.map { it.checkForUpdates }) { engine.log(DeviceManager.GLOBAL_LOG, it) } }
        val rpc = EngineRpc(engine, updates) {
            // Reply first, then stop on another thread.
            Thread { Thread.sleep(200); onShutdownRequest() }.start()
        }
        server = ControlServer(token) { rpc.handle(it) }.start()
        ControlFile.write(ControlInfo(server!!.port, token, pid, mode, version, engine.store.file.absolutePath))
        engine.log(DeviceManager.GLOBAL_LOG, "Control API on 127.0.0.1:${server!!.port} ($mode) — use the `hlab` CLI")
        return this
    }

    /** Ends all sessions. A second caller (e.g. the shutdown hook) waits until the first is done. */
    @Synchronized
    fun stop() {
        if (stopped.count == 0L) return
        scope.cancel()
        server?.stop(); server = null
        ControlFile.deleteIfOwned(pid)
        runCatching { engine.shutdown() }
        lock.close()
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

        /** How long a new engine waits for one that is still ending its sessions. */
        const val HANDOVER_MS = 60_000L

        // Both look for a live engine first: one of version 1.2.0 or older runs without holding the lock.

        /** The lock for a headless engine, or null if another engine is running. */
        fun lockForHeadless(waitMs: Long = HANDOVER_MS): EngineLock? =
            EngineLock.acquire(waitMs) { if (ControlFile.live() != null) Next.GIVE_UP else Next.TRY }

        /**
         * The lock for the app. A headless engine (e.g. started by `hlab`) is asked to hand over: its DHU sessions
         * stop and can be started again from the window. Null if the app is already running, or that engine doesn't stop.
         */
        fun lockForApp(waitMs: Long = HANDOVER_MS): EngineLock? {
            var leaving: ProcessHandle? = null
            return EngineLock.acquire(waitMs) {
                val other = ControlFile.live()
                when {
                    other?.mode == "gui" -> Next.GIVE_UP
                    other != null -> {
                        if (leaving == null && runCatching { ControlClient(other).call("shutdown") }.isSuccess) leaving = ProcessHandle.of(other.pid).orElse(null)
                        Next.WAIT
                    }
                    // It drops its control file first and ends its sessions afterwards.
                    leaving?.takeIf { it != ProcessHandle.current() }?.isAlive == true -> Next.WAIT
                    else -> Next.TRY
                }
            }
        }

        /** Blocking headless run: `Headunit Lab --headless` and `hlab engine run`. */
        fun runHeadless(args: Array<String>) {
            // macOS: asking for the screen size would otherwise turn this process into an app that takes the focus.
            System.setProperty("apple.awt.UIElement", "true")
            val lock = lockForHeadless()
            if (lock == null) {
                System.err.println("An engine is already running" + (ControlFile.live()?.let { " (pid ${it.pid}, ${it.mode})" } ?: "") + ".")
                return
            }
            val host = EngineHost(DeviceManager(StateStore.resolve(args)), mode = "headless", lock = lock).start()
            Runtime.getRuntime().addShutdownHook(Thread { host.stop() })
            println("Headunit Lab engine running (pid ${ProcessHandle.current().pid()}). Stop with `hlab engine stop` or Ctrl+C.")
            host.awaitStop()
        }
    }
}
