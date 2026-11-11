package com.headunitmanager

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.headunitmanager.control.ControlClient
import com.headunitmanager.control.ControlFile
import com.headunitmanager.control.EngineHost
import com.headunitmanager.engine.DeviceManager
import com.headunitmanager.store.StateStore
import com.headunitmanager.ui.App
import com.headunitmanager.ui.CompanionState
import com.headunitmanager.ui.SessionWindows
import com.headunitmanager.ui.theme.HeadunitTheme
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    // `HeadunitManager --headless`: engine + control API only, for `hum` and CI.
    if ("--headless" in args) {
        EngineHost.runHeadless(args.filter { it != "--headless" }.toTypedArray())
        return
    }

    // One engine per user. A headless engine (e.g. started by `hum`) hands over to the GUI;
    // its DHU sessions stop and can be started again from the window.
    ControlFile.live()?.let { other ->
        if (other.mode == "gui") {
            System.err.println("HeadunitManager is already running (pid ${other.pid}).")
            exitProcess(0)
        }
        runCatching { ControlClient(other).call("shutdown") }
        val deadline = System.currentTimeMillis() + 10_000
        while (ControlFile.live() != null && System.currentTimeMillis() < deadline) Thread.sleep(200)
    }

    System.setProperty("apple.awt.application.appearance", "system")

    val host = EngineHost(DeviceManager(store = StateStore.resolve(args)), mode = "gui").start()
    // Also clean up on Cmd+Q / SIGTERM, not only on window close.
    Runtime.getRuntime().addShutdownHook(Thread { runCatching { host.stop() } })

    val companion = CompanionState()

    application {
        SessionWindows(host.engine, companion)
        Window(
            title = "HeadunitManager",
            state = rememberWindowState(size = DpSize(1240.dp, 820.dp)),
            onCloseRequest = {
                host.stop()
                exitApplication()
            },
        ) {
            window.minimumSize = java.awt.Dimension(980, 600)
            val settings by host.engine.settings.collectAsState()
            HeadunitTheme(settings.themeMode) {
                App(host.engine, companion)
            }
        }
    }
}
