package com.headunitmanager

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.headunitmanager.core.DeviceManager
import com.headunitmanager.store.StateStore
import com.headunitmanager.ui.App
import com.headunitmanager.ui.theme.HeadunitTheme

fun main(args: Array<String>) {
    // Unified title bar on macOS: content draws under a transparent title bar.
    System.setProperty("apple.awt.application.appearance", "system")

    val manager = DeviceManager(store = StateStore.resolve(args))
    manager.startPolling()
    // Also clean up on Cmd+Q / SIGTERM, not only on window close.
    Runtime.getRuntime().addShutdownHook(Thread { runCatching { manager.shutdown() } })

    application {
        Window(
            title = "HeadunitManager",
            state = rememberWindowState(size = DpSize(1180.dp, 780.dp)),
            onCloseRequest = {
                manager.shutdown()
                exitApplication()
            },
        ) {
            window.minimumSize = java.awt.Dimension(940, 560)
            val settings by manager.settings.collectAsState()
            HeadunitTheme(settings.themeMode) {
                App(manager)
            }
        }
    }
}
