package com.headunitmanager

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import com.headunitmanager.engine.WindowTiler
import com.headunitmanager.model.SessionStatus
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
        val mainState = rememberWindowState(size = DpSize(1240.dp, 820.dp))
        Window(
            title = "HeadunitManager",
            state = mainState,
            onCloseRequest = {
                host.stop()
                exitApplication()
            },
        ) {
            window.minimumSize = java.awt.Dimension(400, 480)
            val engine = host.engine

            // Tell the engine where we are, so head units are placed around the main window.
            DisposableEffect(Unit) {
                fun report() {
                    val visible = window.isShowing && mainState.placement != WindowPlacement.Fullscreen && !mainState.isMinimized
                    engine.setMainWindowBounds(if (visible) WindowTiler.Rect(window.x, window.y, window.width, window.height) else null)
                }
                val listener = object : java.awt.event.ComponentAdapter() {
                    override fun componentMoved(e: java.awt.event.ComponentEvent?) = report()
                    override fun componentResized(e: java.awt.event.ComponentEvent?) = report()
                    override fun componentShown(e: java.awt.event.ComponentEvent?) = report()
                    override fun componentHidden(e: java.awt.event.ComponentEvent?) = report()
                }
                window.addComponentListener(listener)
                report()
                onDispose { window.removeComponentListener(listener) }
            }

            // Make room for head units: dock to the requested rect; restore once no session runs.
            var restoreTo by remember { mutableStateOf<Pair<WindowPosition, DpSize>?>(null) }
            LaunchedEffect(Unit) {
                engine.mainWindowRequests.collect { r ->
                    if (restoreTo == null) restoreTo = mainState.position to mainState.size
                    mainState.placement = WindowPlacement.Floating
                    mainState.position = WindowPosition(r.x.dp, r.y.dp)
                    mainState.size = DpSize(r.w.dp, r.h.dp)
                }
            }
            val rows by engine.rows.collectAsState()
            val anyRunning = rows.any { it.session is SessionStatus.Running || it.session is SessionStatus.Starting }
            LaunchedEffect(anyRunning) {
                if (!anyRunning) restoreTo?.let { (pos, size) ->
                    mainState.position = pos
                    mainState.size = size
                    restoreTo = null
                }
            }

            val settings by host.engine.settings.collectAsState()
            HeadunitTheme(settings.themeMode) {
                App(host.engine, companion)
            }
        }
    }
}
