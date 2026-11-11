package com.headunitmanager.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.headunitmanager.dhu.DhuArgs
import com.headunitmanager.model.AppSettings
import com.headunitmanager.model.ForwardMode
import com.headunitmanager.model.HeadunitProfile
import java.awt.FileDialog
import java.awt.Frame

@Composable
fun ProfilesDialog(
    profiles: List<HeadunitProfile>,
    onSave: (HeadunitProfile) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedId by remember { mutableStateOf(profiles.first().id) }
    val selected = profiles.firstOrNull { it.id == selectedId } ?: profiles.first()

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        title = { Text("Headunit profiles") },
        text = {
            Row(Modifier.width(820.dp).height(460.dp)) {
                Column(Modifier.width(220.dp).fillMaxHeight()) {
                    LazyColumn(Modifier.weight(1f)) {
                        items(profiles, key = { it.id }) { p ->
                            ListItem(
                                headlineContent = { Text(p.name) },
                                supportingContent = { Text(p.configPath.substringAfterLast('/').ifBlank { "DHU default" }) },
                                colors = if (p.id == selected.id) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                                else ListItemDefaults.colors(),
                                modifier = Modifier.clickable { selectedId = p.id },
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            val p = HeadunitProfile(name = "New profile")
                            onSave(p); selectedId = p.id
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Icon(Icons.Default.Add, null); Text("Add profile") }
                }
                VerticalDivider(Modifier.padding(horizontal = 12.dp))
                key(selected.id) {
                    ProfileEditor(
                        profile = selected,
                        onSave = onSave,
                        onDelete = if (selected.id == HeadunitProfile.DEFAULT_ID) null else {
                            { onDelete(selected.id); selectedId = HeadunitProfile.DEFAULT_ID }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
    )
}

@Composable
private fun ProfileEditor(
    profile: HeadunitProfile,
    onSave: (HeadunitProfile) -> Unit,
    onDelete: (() -> Unit)?,
    modifier: Modifier,
) {
    var name by remember { mutableStateOf(profile.name) }
    var config by remember { mutableStateOf(profile.configPath) }
    var localPort by remember { mutableStateOf(profile.preferredLocalPort.toString()) }
    var remotePort by remember { mutableStateOf(profile.remotePort.toString()) }
    var args by remember { mutableStateOf(profile.argsTemplate) }
    var mode by remember { mutableStateOf(profile.forwardMode) }

    val lp = localPort.toIntOrNull()
    val rp = remotePort.toIntOrNull()
    val valid = name.isNotBlank() && lp != null && lp in 1024..65535 && rp != null && rp in 1..65535
    val dirty = profile.copy(
        name = name, configPath = config, preferredLocalPort = lp ?: 0, remotePort = rp ?: 0,
        argsTemplate = args, forwardMode = mode,
    ) != profile

    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())

        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                config, { config = it },
                label = { Text("DHU config (.ini)") },
                placeholder = { Text("e.g. config/default_720p.ini — blank = DHU default") },
                singleLine = true, modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { pickFile("Choose DHU config")?.let { config = it } }) { Icon(Icons.Default.FolderOpen, "Browse") }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                localPort, { localPort = it.filter(Char::isDigit) },
                label = { Text("Preferred host port") },
                supportingText = { Text("Next free port is used if taken") },
                singleLine = true, modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                remotePort, { remotePort = it.filter(Char::isDigit) },
                label = { Text("Device port") },
                supportingText = { Text("Head unit server, normally 5277") },
                singleLine = true, modifier = Modifier.weight(1f),
            )
        }

        OutlinedTextField(
            args, { args = it },
            label = { Text("DHU arguments") },
            supportingText = {
                Text("Placeholders: {port} {config} {serial}. Preview: " +
                    DhuArgs.build(args, lp ?: 5277, config, "<serial>").joinToString(" "))
            },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )

        Text("Emulator forwarding", style = MaterialTheme.typography.labelLarge)
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(mode == ForwardMode.ADB_FORWARD, { mode = ForwardMode.ADB_FORWARD }); Text("adb forward (default)")
            Spacer(Modifier.width(16.dp))
            RadioButton(mode == ForwardMode.EMULATOR_REDIR, { mode = ForwardMode.EMULATOR_REDIR }); Text("adb emu redir")
        }
        Text("Physical devices always use adb forward.", style = MaterialTheme.typography.bodySmall)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = valid && dirty,
                onClick = {
                    onSave(profile.copy(name = name.trim(), configPath = config.trim(), preferredLocalPort = lp!!,
                        remotePort = rp!!, argsTemplate = args.trim(), forwardMode = mode))
                },
            ) { Text("Save") }
            if (onDelete != null) {
                OutlinedButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}

@Composable
fun SettingsDialog(
    settings: AppSettings,
    detectedAdb: String,
    detectedDhu: String,
    onSave: (AppSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    var adb by remember { mutableStateOf(settings.adbPath) }
    var dhu by remember { mutableStateOf(settings.dhuPath) }
    var poll by remember { mutableStateOf(settings.pollIntervalMs.toString()) }
    var focus by remember { mutableStateOf(settings.focusOnStart) }
    var autoStop by remember { mutableStateOf(settings.autoStopOnDisconnect) }
    var openCmd by remember { mutableStateOf(settings.openAndroidAutoCommand) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settings") },
        confirmButton = {
            Button(onClick = {
                onSave(
                    settings.copy(
                        adbPath = adb.trim(), dhuPath = dhu.trim(),
                        pollIntervalMs = poll.toLongOrNull()?.coerceIn(500, 60_000) ?: settings.pollIntervalMs,
                        focusOnStart = focus, autoStopOnDisconnect = autoStop,
                        openAndroidAutoCommand = openCmd.trim().ifBlank { AppSettings.DEFAULT_OPEN_AA_COMMAND },
                    ),
                )
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        text = {
            Column(Modifier.width(640.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PathField("adb path", adb, { adb = it }, "Auto: $detectedAdb")
                PathField("desktop-head-unit path", dhu, { dhu = it }, "Auto: $detectedDhu")
                OutlinedTextField(poll, { poll = it.filter(Char::isDigit) }, label = { Text("Device poll interval (ms)") }, singleLine = true)
                LabeledSwitch("Bring DHU window to front on start", focus) { focus = it }
                LabeledSwitch("Stop DHU when its device disconnects", autoStop) { autoStop = it }
                HorizontalDivider()
                Text("Open Android Auto", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Shown when the head unit server isn't running. Opens Android Auto; the user then picks " +
                        "⋮ → Start head unit server.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(openCmd, { openCmd = it }, label = { Text("adb shell command") }, modifier = Modifier.fillMaxWidth())
            }
        },
    )
}

@Composable
private fun PathField(label: String, value: String, onChange: (String) -> Unit, hint: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value, onChange, label = { Text(label) }, singleLine = true,
            placeholder = { Text("Leave blank to auto-detect") },
            supportingText = { Text(hint) }, modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { pickFile("Choose $label")?.let(onChange) }) { Icon(Icons.Default.FolderOpen, "Browse") }
    }
}

@Composable
private fun LabeledSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(checked, onChange); Spacer(Modifier.width(10.dp)); Text(label)
    }
}

private fun pickFile(title: String): String? {
    val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD)
    dialog.isVisible = true
    return dialog.file?.let { dialog.directory + it }
}
