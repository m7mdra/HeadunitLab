package com.headunitmanager.ui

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
import com.headunitmanager.engine.DeviceManager
import com.headunitmanager.model.DeviceRow
import com.headunitmanager.model.SessionLayout
import com.headunitmanager.model.SessionStatus
import com.headunitmanager.ui.theme.HeadunitTheme
import com.headunitmanager.ui.theme.MonoSmall
import kotlinx.coroutines.flow.drop

/**
 * Which companion windows the user closed. Closing only hides the window; the DHU session keeps
 * running. Keyed by DHU pid, so a new session for the same device opens its window again.
 */
class CompanionState {
    private val hidden = mutableStateMapOf<String, Long>()
    fun isHidden(serial: String, pid: Long) = hidden[serial] == pid
    fun hide(serial: String, pid: Long) { hidden[serial] = pid }
    fun show(serial: String) { hidden.remove(serial) }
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
        if (companion.isHidden(serial, running.pid)) return@forEach
        key(serial, running.pid) {
            SessionWindow(row, layouts[serial], engine, onClose = { companion.hide(serial, running.pid) })
        }
    }
}

@Composable
private fun SessionWindow(row: DeviceRow, layout: SessionLayout?, engine: DeviceManager, onClose: () -> Unit) {
    val serial = row.device.serial
    val settings by engine.settings.collectAsState()
    val keepTogether by rememberUpdatedState(settings.keepTogether)
    val state = rememberWindowState(
        position = if (layout?.panelX != null && layout.panelY != null) WindowPosition(layout.panelX!!.dp, layout.panelY!!.dp)
        else WindowPosition.PlatformDefault,
        size = DpSize((layout?.panelW ?: DeviceManager.COMPANION_WIDTH).dp, (layout?.panelH ?: DeviceManager.COMPANION_MIN_HEIGHT).dp),
    )

    Window(
        onCloseRequest = onClose,
        state = state,
        title = "${row.title} — HeadunitManager",
    ) {
        window.minimumSize = java.awt.Dimension(320, 420)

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
            SessionPanel(row, engine)
        }
    }
}

@Composable
private fun SessionPanel(row: DeviceRow, engine: DeviceManager) {
    val serial = row.device.serial
    val logs by engine.logs.collectAsState()
    val colors = MaterialTheme.colorScheme
    val status = HeadunitTheme.status
    var logTab by remember { mutableStateOf(0) }
    var logOpen by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(colors.background)) {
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
            lines = logs[if (showLogcat) DeviceManager.logcatKey(serial) else serial].orEmpty(),
            expanded = logOpen,
            onToggle = { logOpen = !logOpen },
            onClear = { engine.clearLog(if (showLogcat) DeviceManager.logcatKey(serial) else serial) },
            modifier = Modifier.fillMaxWidth().padding(8.dp),
        )
    }
}
