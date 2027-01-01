package com.headunitlab

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import com.headunitlab.engine.WindowTiler
import com.headunitlab.model.SessionStatus
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.headunitlab.control.ControlFile
import com.headunitlab.control.EngineHost
import com.headunitlab.engine.DeviceManager
import com.headunitlab.store.StateStore
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.res.useResource
import com.headunitlab.ui.App
import com.headunitlab.ui.CompanionState
import com.headunitlab.ui.SessionWindows
import com.headunitlab.ui.theme.HeadunitTheme
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    // `Headunit Lab --headless`: engine + control API only, for `hlab` and CI.
    if ("--headless" in args) {
        EngineHost.runHeadless(args.filter { it != "--headless" }.toTypedArray())
        return
    }

    // One engine per user.
    val lock = EngineHost.lockForApp() ?: run {
        ControlFile.live()?.takeIf { it.mode == "gui" }?.let {
            System.err.println("Headunit Lab is already running (pid ${it.pid}).")
            exitProcess(0)
        }
        val message = "Another Headunit Lab engine is running and doesn't stop. Run \"hlab engine stop\" or end its process, then open the app again."
        System.err.println(message)
        if (!java.awt.GraphicsEnvironment.isHeadless()) {
            javax.swing.JOptionPane.showMessageDialog(null, message, "Headunit Lab", javax.swing.JOptionPane.ERROR_MESSAGE)
        }
        exitProcess(1)
    }

    System.setProperty("apple.awt.application.appearance", "system")

    val host = EngineHost(DeviceManager(store = StateStore.resolve(args)), mode = "gui", lock = lock).start()
    // Also clean up on Cmd+Q / SIGTERM, not only on window close.
    Runtime.getRuntime().addShutdownHook(Thread { runCatching { host.stop() } })

    val companion = CompanionState()
    val appIcon = BitmapPainter(useResource("icon.png", ::loadImageBitmap))
    // Dock / taskbar icon also when running unpackaged (./gradlew :app:run).
    runCatching {
        val image = javax.imageio.ImageIO.read(Thread.currentThread().contextClassLoader.getResourceAsStream("icon.png"))
        if (java.awt.Taskbar.isTaskbarSupported() && java.awt.Taskbar.getTaskbar().isSupported(java.awt.Taskbar.Feature.ICON_IMAGE)) {
            java.awt.Taskbar.getTaskbar().iconImage = image
        }
    }

    application {
        fun quit() {
            host.stop()
            exitApplication()
        }
        SessionWindows(host.engine, companion)
        val mainState = rememberWindowState(size = DpSize(820.dp, 560.dp))
        Window(
            title = "Headunit Lab",
            icon = appIcon,
            state = mainState,
            onCloseRequest = ::quit,
        ) {
            window.minimumSize = java.awt.Dimension(400, 360)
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
                App(host.engine, host.updates, companion, ::quit)
            }
        }
    }
}
