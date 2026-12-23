package com.headunitlab.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.headunitlab.engine.DeviceManager
import com.headunitlab.engine.LogBuffer
import com.headunitlab.model.DeviceRow
import com.headunitlab.model.SessionLayout
import com.headunitlab.model.SessionStatus
import com.headunitlab.ui.theme.HeadunitTheme
import com.headunitlab.ui.theme.MonoSmall
import kotlinx.coroutines.flow.drop

/** Lets the main window ask a session's controls window to come to the front. */
class CompanionState {
    private val frontRequests = mutableStateMapOf<String, Int>()
    fun requestFront(serial: String) { frontRequests[serial] = (frontRequests[serial] ?: 0) + 1 }
    fun frontRequest(serial: String): Int = frontRequests[serial] ?: 0
}

/** One controls window per running session, docked to the left of its DHU window. */
@Composable
fun SessionWindows(engine: DeviceManager, companion: CompanionState) {
    val rows by engine.rows.collectAsState()
    val layouts by engine.layouts.collectAsState()
    val settings by engine.settings.collectAsState()
    if (!settings.companionWindow) return

    rows.forEach { row ->
        val running = row.session as? SessionStatus.Running ?: return@forEach
        val serial = row.device.serial
        key(serial, running.pid) {
            // Closing the controls window stops the session, so DHU closes with it.
            SessionWindow(row, layouts[serial], engine, companion.frontRequest(serial), onClose = { engine.stop(serial) })
        }
    }
}

@Composable
private fun SessionWindow(row: DeviceRow, layout: SessionLayout?, engine: DeviceManager, frontRequest: Int, onClose: () -> Unit) {
    val serial = row.device.serial
    val settings by engine.settings.collectAsState()
    val keepTogether by rememberUpdatedState(settings.keepTogether)
    val state = rememberWindowState(
        position = if (layout?.panelX != null && layout.panelY != null) WindowPosition(layout.panelX!!.dp, layout.panelY!!.dp)
        else WindowPosition.PlatformDefault,
        size = run {
            val panelW = layout?.panelW ?: DeviceManager.COMPANION_WIDTH
            val panelH = layout?.panelH ?: DeviceManager.COMPANION_MIN_HEIGHT
            // Embedded: DHU's screen sits inside this window, to the right of the controls.
            if ((row.session as? SessionStatus.Running)?.vnc != null && layout != null)
                DpSize((panelW + layout.dhuW).dp, maxOf(panelH, layout.dhuH).dp)
            else DpSize(panelW.dp, panelH.dp)
        },
    )

    Window(
        onCloseRequest = onClose,
        state = state,
        title = "${row.title} — Headunit Lab",
        icon = androidx.compose.ui.res.painterResource("icon.png"),
    ) {
        window.minimumSize = java.awt.Dimension(320, 420)

        // Focusing the controls brings this session's DHU up right behind them.
        DisposableEffect(Unit) {
            val listener = object : java.awt.event.WindowAdapter() {
                override fun windowGainedFocus(e: java.awt.event.WindowEvent?) = engine.raiseDhuBehindControls(serial)
            }
            window.addWindowFocusListener(listener)
            onDispose { window.removeWindowFocusListener(listener) }
        }

        // The main window's ↗ button: bring these controls (and so DHU) to the front.
        LaunchedEffect(frontRequest) {
            if (frontRequest > 0) { window.toFront(); window.requestFocus() }
        }

        // Keep together: when this window moves or is resized, put DHU against its right edge.
        LaunchedEffect(Unit) {
            snapshotFlow { state.position to state.size }
                .drop(1)
                .collect { (pos, size) ->
                    if (keepTogether && pos is WindowPosition.Absolute) {
                        engine.moveDhuWindow(serial, (pos.x + size.width).value.toInt(), pos.y.value.toInt())
                    }
                }
        }

        HeadunitTheme(settings.themeMode) {
            val vnc = (row.session as? SessionStatus.Running)?.vnc
            if (vnc == null) SessionPanel(row, engine)
            else Row(Modifier.fillMaxSize()) {
                SessionPanel(row, engine, Modifier.width(DeviceManager.COMPANION_WIDTH.dp).fillMaxHeight())
                VncView(vnc, Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun SessionPanel(row: DeviceRow, engine: DeviceManager, modifier: Modifier = Modifier.fillMaxSize()) {
    val serial = row.device.serial
    val logs by engine.logs.collectAsState()
    val colors = MaterialTheme.colorScheme
    val status = HeadunitTheme.status
    var logTab by remember { mutableStateOf(0) }
    var logOpen by remember { mutableStateOf(false) }

    Column(modifier.background(colors.background)) {
        // ---- header
        Column(Modifier.fillMaxWidth().background(colors.surfaceContainerHigh).padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(row.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    Text("${row.device.serial} · ${row.profile.name}", style = MonoSmall, color = colors.onSurfaceVariant, maxLines = 1)
                }
                FilledTonalIconButton(onClick = { engine.focus(serial) }, shape = MaterialTheme.shapes.small) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, "Show DHU window", Modifier.size(18.dp))
                }
                Spacer(Modifier.width(6.dp))
                Button(
                    onClick = { engine.stop(serial) },
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(containerColor = status.danger.bg, contentColor = status.danger.fg),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) { Icon(Icons.Default.Stop, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Stop") }
            }
            Spacer(Modifier.height(8.dp))
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val s = row.session as? SessionStatus.Running
                StatusPill(s?.localPort?.let { "Live · :$it" } ?: "Live · USB", status.success, pulsing = true)
                row.route?.let { StatusPill("Route ${(it.fraction * 100).toInt()}% · ${it.speedKmh.toInt()} km/h", status.info, pulsing = true) }
                if (row.mirroring) StatusPill("Mirroring", status.neutral)
            }
        }

        // ---- controls
        ControlPanel(row, engine, Modifier.weight(1f).fillMaxWidth(), framed = false)

        // ---- log (collapsed by default to leave room for the controls)
        val hasLogcat = logs.containsKey(DeviceManager.logcatKey(serial))
        val showLogcat = hasLogcat && logTab == 1
        LogPane(
            title = "",
            tabs = if (hasLogcat) listOf("DHU", "Logcat") else emptyList(),
            selectedTab = if (showLogcat) 1 else 0,
            onTab = { logTab = it },
            log = logs[if (showLogcat) DeviceManager.logcatKey(serial) else serial] ?: LogBuffer(),
            expanded = logOpen,
            onToggle = { logOpen = !logOpen },
            onClear = { engine.clearLog(if (showLogcat) DeviceManager.logcatKey(serial) else serial) },
            modifier = Modifier.fillMaxWidth().padding(8.dp),
        )
    }
}
