package com.headunitmanager

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.headunitmanager.core.DeviceManager
import com.headunitmanager.ui.App

fun main() {
    val manager = DeviceManager()
    manager.startPolling()
    // Also clean up on Cmd+Q / SIGTERM, not only on window close.
    Runtime.getRuntime().addShutdownHook(Thread { runCatching { manager.shutdown() } })

    application {
        Window(
            title = "HeadunitManager",
            state = rememberWindowState(size = DpSize(1100.dp, 760.dp)),
            onCloseRequest = {
                manager.shutdown()
                exitApplication()
            },
        ) {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                App(manager)
            }
        }
    }
}
