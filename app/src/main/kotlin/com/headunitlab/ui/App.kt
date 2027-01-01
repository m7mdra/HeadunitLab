package com.headunitlab.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.headunitlab.AppUpdate
import com.headunitlab.engine.DeviceManager
import com.headunitlab.engine.LogBuffer
import com.headunitlab.model.SessionStatus
import com.headunitlab.ui.theme.HeadunitTheme
import com.headunitlab.store.StateStore
import com.headunitlab.ui.theme.Tone
import com.headunitlab.update.UpdateChecker

@Composable
fun App(manager: DeviceManager, updates: UpdateChecker, companion: CompanionState = CompanionState(), quit: () -> Unit) {
    val appUpdate = remember { AppUpdate(manager.store.file.takeIf { manager.store.source != StateStore.Source.DEFAULT }) }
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
        val compact = maxWidth < 560.dp
        Column(Modifier.fillMaxSize()) {
            Header(
                compact = compact,
                deviceCount = rows.size,
                activeCount = rows.count { it.session is SessionStatus.Running || it.session is SessionStatus.Starting },
                onProfiles = { showProfiles = true },
                onSettings = { showSettings = true },
                onStartAll = manager::startAll,
                onStopAll = manager::stopAll,
                onPair = { showPair = true },
            )

            var configProblem by remember { mutableStateOf(manager.configProblem) }
            configProblem?.let { ErrorBanner(it, action = "Dismiss") { configProblem = null } }
            AnimatedVisibility(adbError != null) {
                adbError?.let { ErrorBanner(it, action = "Set adb path") { showSettings = true } }
            }
            UpdateBanner(updates, appUpdate, quit)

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
            if (settings.showLog) LogPane(
                title = selectedRow?.title ?: "Application",
                tabs = if (hasLogcat) listOf("DHU", "Logcat") else emptyList(),
                selectedTab = if (showLogcat) 1 else 0,
                onTab = { logTab = it },
                log = logs[logKey] ?: LogBuffer(),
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
            devicesUsing = { manager.state.value.devicesUsing(it) },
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
            updates = updates,
            detectedAdb = manager.resolvedAdbPath(),
            detectedDhu = manager.resolvedDhuPath(),
            detectedMirror = manager.resolvedMirrorPath(),
            detectedDocker = com.headunitlab.container.ContainerRuntime.findDocker(),
            configFile = manager.store.file.absolutePath,
            configSource = manager.store.source.label,
            onExport = { pickSaveFile("Export Headunit Lab config", "headunit-lab.json")?.let { manager.exportConfig(java.io.File(it)) } },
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
    activeCount: Int,
    onProfiles: () -> Unit,
    onSettings: () -> Unit,
    onStartAll: () -> Unit,
    onStopAll: () -> Unit,
    onPair: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource("icon.png"), "Headunit Lab", Modifier.size(36.dp),
        )
        Spacer(Modifier.width(10.dp))
        if (!compact) Text("Headunit Lab", style = MaterialTheme.typography.titleMedium, maxLines = 1)
        Spacer(Modifier.weight(1f))

        if (deviceCount > 0) {
            if (compact) IconButton(onClick = onStartAll) { Icon(Icons.Default.PlayArrow, "Start all") }
            else OutlinedButton(onClick = onStartAll, shape = MaterialTheme.shapes.small, contentPadding = PaddingValues(horizontal = 12.dp)) {
                Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Start all")
            }
        }
        if (activeCount > 0) {
            Spacer(Modifier.width(6.dp))
            if (compact) IconButton(onClick = onStopAll) { Icon(Icons.Default.Stop, "Stop all") }
            else OutlinedButton(onClick = onStopAll, shape = MaterialTheme.shapes.small, contentPadding = PaddingValues(horizontal = 12.dp)) {
                Icon(Icons.Default.Stop, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Stop all")
            }
        }
        Spacer(Modifier.width(4.dp))
        IconButton(onClick = onPair) { Icon(Icons.Default.Wifi, "Wireless debugging", tint = muted) }
        AppMenu(onProfiles, onSettings)
    }
}

/** Profiles and Settings under one button. */
@Composable
private fun AppMenu(onProfiles: () -> Unit, onSettings: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Outlined.Settings, "Menu", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.medium, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
            DropdownMenuItem(
                text = { Text("Profiles…") }, leadingIcon = { Icon(Icons.Outlined.Tune, null) },
                onClick = { open = false; onProfiles() },
            )
            DropdownMenuItem(
                text = { Text("Settings…") }, leadingIcon = { Icon(Icons.Outlined.Settings, null) },
                onClick = { open = false; onSettings() },
            )
        }
    }
}

@Composable
private fun ErrorBanner(message: String, action: String, onAction: () -> Unit) =
    Banner(message, HeadunitTheme.status.danger, Icons.Default.ErrorOutline) { BannerButton(action, onAction) }

/** A one-line notice across the window. The color of [tone] also applies to each [BannerButton] in [actions]. */
@Composable
internal fun Banner(message: String, tone: Tone, icon: ImageVector, actions: @Composable RowScope.() -> Unit) {
    CompositionLocalProvider(LocalContentColor provides tone.fg) {
        Row(
            Modifier
                .padding(horizontal = 20.dp, vertical = 4.dp)
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .background(tone.bg)
                .border(1.dp, tone.fg.copy(alpha = 0.25f), MaterialTheme.shapes.medium)
                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            actions()
        }
    }
}

@Composable
internal fun BannerButton(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current)) { Text(text) }
}
