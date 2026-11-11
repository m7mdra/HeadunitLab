package com.headunitmanager.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.headunitmanager.core.DeviceManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(manager: DeviceManager) {
    val rows by manager.rows.collectAsState()
    val profiles by manager.profiles.collectAsState()
    val adbError by manager.adbError.collectAsState()
    val logs by manager.logs.collectAsState()

    var selectedSerial by remember { mutableStateOf<String?>(null) }
    var showProfiles by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        manager.messages.collect { snackbar.showSnackbar(it, withDismissAction = true) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("HeadunitManager") },
                actions = {
                    TextButton(onClick = { showProfiles = true }) {
                        Icon(Icons.Default.Tune, null); Spacer(Modifier.width(6.dp)); Text("Profiles")
                    }
                    IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Settings, "Settings") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            adbError?.let { ErrorBanner(it, onOpenSettings = { showSettings = true }) }

            Row(Modifier.weight(1f).fillMaxWidth()) {
                DeviceList(
                    rows = rows,
                    profiles = profiles,
                    selectedSerial = selectedSerial,
                    onSelect = { selectedSerial = it },
                    onStart = manager::start,
                    onStop = manager::stop,
                    onFocus = manager::focus,
                    onOpenAndroidAuto = manager::openAndroidAuto,
                    onAssignProfile = manager::assignProfile,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }

            HorizontalDivider()
            val logKey = selectedSerial ?: DeviceManager.GLOBAL_LOG
            LogPane(
                title = selectedSerial?.let { "Log — $it" } ?: "Log — app",
                lines = logs[logKey].orEmpty(),
                onClear = { manager.clearLog(logKey) },
                modifier = Modifier.fillMaxWidth().height(220.dp),
            )
        }
    }

    if (showProfiles) {
        ProfilesDialog(
            profiles = profiles,
            onSave = manager::upsertProfile,
            onDelete = manager::deleteProfile,
            onDismiss = { showProfiles = false },
        )
    }
    if (showSettings) {
        SettingsDialog(
            settings = manager.settings.collectAsState().value,
            detectedAdb = manager.resolvedAdbPath(),
            detectedDhu = manager.resolvedDhuPath(),
            onSave = { s -> manager.updateSettings { s } },
            onDismiss = { showSettings = false },
        )
    }
}

@Composable
private fun ErrorBanner(message: String, onOpenSettings: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.ErrorOutline, null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.width(8.dp))
            Text(message, Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer)
            TextButton(onClick = onOpenSettings) { Text("Set adb path") }
        }
    }
}
