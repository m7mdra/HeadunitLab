package com.headunitmanager.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.headunitmanager.engine.DeviceManager
import com.headunitmanager.model.SessionStatus
import com.headunitmanager.model.ThemeMode
import com.headunitmanager.ui.theme.HeadunitTheme

@Composable
fun App(manager: DeviceManager, companion: CompanionState = CompanionState()) {
    val rows by manager.rows.collectAsState()
    val profiles by manager.profiles.collectAsState()
    val settings by manager.settings.collectAsState()
    val adbError by manager.adbError.collectAsState()
    val logs by manager.logs.collectAsState()
    val mirrorAvailable by manager.mirrorAvailable.collectAsState()

    var selectedSerial by remember { mutableStateOf<String?>(null) }
    var showProfiles by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showPair by remember { mutableStateOf(false) }
    var logTab by remember { mutableStateOf(0) }
    var logExpanded by remember { mutableStateOf(true) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        manager.messages.collect { snackbar.showSnackbar(it, withDismissAction = true) }
    }

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = {
            SnackbarHost(snackbar) { data ->
                Snackbar(
                    data,
                    shape = MaterialTheme.shapes.medium,
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    actionColor = MaterialTheme.colorScheme.primary,
                    dismissActionContentColor = MaterialTheme.colorScheme.inverseOnSurface,
                )
            }
        },
    ) { padding ->
        BoxWithConstraints(Modifier.padding(padding).fillMaxSize()) {
        // Narrow when docked next to head units: icon-only header, slimmer cards.
        val compact = maxWidth < 760.dp
        Column(Modifier.fillMaxSize()) {
            Header(
                compact = compact,
                deviceCount = rows.size,
                runningCount = rows.count { it.session is SessionStatus.Running },
                isDark = isDark,
                onToggleTheme = {
                    manager.updateSettings { it.copy(themeMode = if (isDark) ThemeMode.LIGHT else ThemeMode.DARK) }
                },
                onProfiles = { showProfiles = true },
                onSettings = { showSettings = true },
                onStartAll = manager::startAll,
                onStopAll = manager::stopAll,
                onPair = { showPair = true },
            )

            AnimatedVisibility(adbError != null) {
                adbError?.let { ErrorBanner(it, onOpenSettings = { showSettings = true }) }
            }

            val selectedRow = rows.firstOrNull { it.device.serial == selectedSerial }
            Row(Modifier.weight(1f).fillMaxWidth()) {
            DeviceList(
                rows = rows,
                profiles = profiles,
                selectedSerial = selectedSerial,
                onSelect = { selectedSerial = it },
                onStart = manager::start,
                onStop = manager::stop,
                // With companion windows: raise the session's controls window (DHU follows it to the front).
                onFocus = { serial -> if (settings.companionWindow) companion.requestFront(serial) else manager.focus(serial) },
                onOpenAndroidAuto = manager::openAndroidAuto,
                onAssignProfile = manager::assignProfile,
                mirrorAvailable = mirrorAvailable,
                onToggleMirror = manager::toggleMirror,
                engine = manager,
                compact = compact,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            AnimatedVisibility(selectedRow?.session is SessionStatus.Running && !settings.companionWindow) {
                selectedRow?.let {
                    ControlPanel(it, manager, Modifier.width(340.dp).fillMaxHeight().padding(top = 6.dp, end = 20.dp, bottom = 16.dp))
                }
            }
            }

            val hasLogcat = selectedSerial != null && logs.containsKey(DeviceManager.logcatKey(selectedSerial!!))
            val showLogcat = hasLogcat && logTab == 1
            val logKey = when {
                selectedSerial == null -> DeviceManager.GLOBAL_LOG
                showLogcat -> DeviceManager.logcatKey(selectedSerial!!)
                else -> selectedSerial!!
            }
            LogPane(
                title = selectedRow?.title ?: "Application",
                tabs = if (hasLogcat) listOf("DHU", "Logcat") else emptyList(),
                selectedTab = if (showLogcat) 1 else 0,
                onTab = { logTab = it },
                lines = logs[logKey].orEmpty(),
                expanded = logExpanded,
                onToggle = { logExpanded = !logExpanded },
                onClear = { manager.clearLog(logKey) },
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
            )
        }
        }
    }

    if (showProfiles) {
        ProfilesDialog(
            profiles = profiles,
            onSave = manager::upsertProfile,
            onDelete = manager::deleteProfile,
            previewCommand = manager::previewCommand,
            onDismiss = { showProfiles = false },
        )
    }
    if (showPair) {
        PairDialog(manager, onDismiss = { showPair = false })
    }
    if (showSettings) {
        SettingsDialog(
            settings = settings,
            detectedAdb = manager.resolvedAdbPath(),
            detectedDhu = manager.resolvedDhuPath(),
            detectedMirror = manager.resolvedMirrorPath(),
            configFile = manager.store.file.absolutePath,
            configSource = manager.store.source.label,
            onExport = { pickSaveFile("Export HeadunitManager config", "headunit-manager.json")?.let { manager.exportConfig(java.io.File(it)) } },
            onImportProfiles = { pickFile("Import profiles from config")?.let { manager.importProfiles(java.io.File(it)) } },
            onSave = { s -> manager.updateSettings { s } },
            onDismiss = { showSettings = false },
        )
    }
}

@Composable
private fun Header(
    compact: Boolean,
    deviceCount: Int,
    runningCount: Int,
    isDark: Boolean,
    onToggleTheme: () -> Unit,
    onProfiles: () -> Unit,
    onSettings: () -> Unit,
    onStartAll: () -> Unit,
    onStopAll: () -> Unit,
    onPair: () -> Unit,
) {
    val status = HeadunitTheme.status
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 18.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(Icons.Default.DirectionsCar, brandGradient(), MaterialTheme.colorScheme.onPrimary, size = 40.dp, iconSize = 22.dp)
        Spacer(Modifier.width(12.dp))
        if (compact) {
            StatusPill("$runningCount/$deviceCount", if (runningCount > 0) status.success else status.neutral, pulsing = runningCount > 0)
            Spacer(Modifier.weight(1f))
            if (deviceCount > 0) IconButton(onClick = onStartAll) { Icon(Icons.Default.PlayArrow, "Start all") }
            if (runningCount > 0) IconButton(onClick = onStopAll) { Icon(Icons.Default.Stop, "Stop all") }
            IconButton(onClick = onPair) { Icon(Icons.Default.Wifi, "Wireless debugging", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            IconButton(onClick = onProfiles) { Icon(Icons.Outlined.Tune, "Profiles", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, "Settings", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            return@Row
        }
        Column {
            Text("HeadunitManager", style = MaterialTheme.typography.titleLarge)
            Text(
                "Android Auto Desktop Head Unit sessions",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(20.dp))
        StatusPill("$deviceCount ${if (deviceCount == 1) "device" else "devices"}", status.neutral)
        Spacer(Modifier.width(8.dp))
        StatusPill(
            "$runningCount running",
            if (runningCount > 0) status.success else status.neutral,
            pulsing = runningCount > 0,
        )

        Spacer(Modifier.weight(1f))

        if (deviceCount > 0) {
            OutlinedButton(onClick = onStartAll, shape = MaterialTheme.shapes.small) {
                Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Start all")
            }
            Spacer(Modifier.width(8.dp))
        }
        if (runningCount > 0) {
            OutlinedButton(onClick = onStopAll, shape = MaterialTheme.shapes.small) {
                Icon(Icons.Default.Stop, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Stop all")
            }
            Spacer(Modifier.width(8.dp))
        }
        IconButton(onClick = onPair) {
            Icon(Icons.Default.Wifi, "Wireless debugging", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onToggleTheme) {
            Icon(
                if (isDark) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                contentDescription = if (isDark) "Light theme" else "Dark theme",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(4.dp))
        FilledTonalButton(
            onClick = onProfiles,
            shape = MaterialTheme.shapes.small,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
        ) {
            Icon(Icons.Outlined.Tune, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Profiles")
        }
        Spacer(Modifier.width(4.dp))
        IconButton(onClick = onSettings) {
            Icon(Icons.Outlined.Settings, "Settings", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ErrorBanner(message: String, onOpenSettings: () -> Unit) {
    val danger = HeadunitTheme.status.danger
    Row(
        Modifier
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(danger.bg)
            .border(1.dp, danger.fg.copy(alpha = 0.25f), MaterialTheme.shapes.medium)
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.ErrorOutline, null, tint = danger.fg, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(message, Modifier.weight(1f), color = danger.fg, style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onOpenSettings, colors = ButtonDefaults.textButtonColors(contentColor = danger.fg)) {
            Text("Set adb path")
        }
    }
}
