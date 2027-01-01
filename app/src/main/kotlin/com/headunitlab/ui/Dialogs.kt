package com.headunitlab.ui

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
import com.headunitlab.dhu.DhuArgs
import com.headunitlab.model.AppSettings
import com.headunitlab.model.ForwardMode
import com.headunitlab.model.HeadunitProfile
import com.headunitlab.model.ThemeMode
import androidx.compose.ui.draw.clip
import com.headunitlab.update.UpdateChecker
import java.awt.FileDialog
import java.awt.Frame

@Composable
fun SettingsDialog(
    settings: AppSettings,
    updates: UpdateChecker,
    detectedAdb: String,
    detectedDhu: String,
    detectedMirror: String?,
    detectedDocker: String?,
    configFile: String,
    configSource: String,
    onExport: () -> Unit,
    onImportProfiles: () -> Unit,
    onSave: (AppSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    var adb by remember { mutableStateOf(settings.adbPath) }
    var dhu by remember { mutableStateOf(settings.dhuPath) }
    var poll by remember { mutableStateOf(settings.pollIntervalMs.toString()) }
    var focus by remember { mutableStateOf(settings.focusOnStart) }
    var autoStop by remember { mutableStateOf(settings.autoStopOnDisconnect) }
    var openCmd by remember { mutableStateOf(settings.customOpenAndroidAutoCommand) }
    var theme by remember { mutableStateOf(settings.themeMode) }
    var tile by remember { mutableStateOf(settings.tileWindows) }
    var companionWin by remember { mutableStateOf(settings.companionWindow) }
    var together by remember { mutableStateOf(settings.keepTogether) }
    var compactMain by remember { mutableStateOf(settings.compactMainWindow) }
    var showLog by remember { mutableStateOf(settings.showLog) }
    var checkUpdates by remember { mutableStateOf(settings.checkForUpdates) }
    var logcatPkgs by remember { mutableStateOf(settings.logcatPackages.joinToString(", ")) }
    var mirrorPath by remember { mutableStateOf(settings.mirrorPath) }
    var dockerPath by remember { mutableStateOf(settings.dockerPath) }
    var mirrorArgs by remember { mutableStateOf(settings.mirrorArgsTemplate) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("Settings") },
        confirmButton = {
            Button(onClick = {
                onSave(
                    settings.copy(
                        adbPath = adb.trim(), dhuPath = dhu.trim(),
                        pollIntervalMs = poll.toLongOrNull()?.coerceIn(AppSettings.POLL_INTERVAL_MS) ?: settings.pollIntervalMs,
                        focusOnStart = focus, autoStopOnDisconnect = autoStop, themeMode = theme,
                        customOpenAndroidAutoCommand = openCmd.trim(),
                        tileWindows = tile,
                        companionWindow = companionWin,
                        keepTogether = together,
                        compactMainWindow = compactMain,
                        showLog = showLog,
                        checkForUpdates = checkUpdates,
                        logcatPackages = logcatPkgs.split(',', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() },
                        mirrorPath = mirrorPath.trim(),
                        dockerPath = dockerPath.trim(),
                        mirrorArgsTemplate = mirrorArgs.trim().ifBlank { AppSettings.DEFAULT_MIRROR_ARGS },
                    ),
                )
                onDismiss()
            }, shape = MaterialTheme.shapes.small) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        text = {
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionTitle("Configuration file")
                Text(configFile, style = com.headunitlab.ui.theme.MonoSmall)
                Text(
                    "Loaded from: $configSource. Changes are saved back to this file. Pick another at startup with " +
                        "--config <file>, the HEADUNIT_LAB_CONFIG variable, or a headunit-lab.json in the launch folder.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onExport, shape = MaterialTheme.shapes.small) {
                        Icon(Icons.Default.Upload, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Export…")
                    }
                    OutlinedButton(onClick = onImportProfiles, shape = MaterialTheme.shapes.small) {
                        Icon(Icons.Default.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Import profiles…")
                    }
                }
                Spacer(Modifier.height(4.dp))
                SectionTitle("Appearance")
                SingleChoiceSegmentedButtonRow {
                    ThemeMode.entries.forEachIndexed { i, m ->
                        SegmentedButton(
                            selected = theme == m,
                            onClick = { theme = m },
                            shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                            icon = {
                                Icon(
                                    when (m) {
                                        ThemeMode.SYSTEM -> Icons.Default.Contrast
                                        ThemeMode.LIGHT -> Icons.Default.LightMode
                                        ThemeMode.DARK -> Icons.Default.DarkMode
                                    },
                                    null, Modifier.size(16.dp),
                                )
                            },
                        ) { Text(m.name.lowercase().replaceFirstChar(Char::uppercase)) }
                    }
                }
                Spacer(Modifier.height(4.dp))
                SectionTitle("Updates")
                LabeledSwitch("Check for a new version once a day (asks github.com)", checkUpdates) { checkUpdates = it }
                CheckForUpdate(updates)
                Spacer(Modifier.height(4.dp))
                SectionTitle("Tools")
                PathField("adb path", adb, { adb = it }, "Auto: $detectedAdb")
                PathField("desktop-head-unit path", dhu, { dhu = it }, "Auto: $detectedDhu")
                PathField(
                    "docker path (embedded display)", dockerPath, { dockerPath = it },
                    detectedDocker?.let { "Auto: $it" } ?: "Docker not found — install Docker Desktop or OrbStack to use the embedded display",
                )
                Spacer(Modifier.height(4.dp))
                SectionTitle("Screen mirroring")
                PathField(
                    "scrcpy path", mirrorPath, { mirrorPath = it },
                    detectedMirror?.let { "Auto: $it" } ?: "scrcpy not found — install it (brew install scrcpy) or set a path",
                )
                OutlinedTextField(
                    mirrorArgs, { mirrorArgs = it },
                    label = { Text("Mirroring arguments") },
                    supportingText = { Text("Placeholders: {serial} {name}. The app's adb is passed to scrcpy via the ADB variable.") },
                    singleLine = true, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
                SectionTitle("Behaviour")
                OutlinedTextField(poll, { poll = it.filter(Char::isDigit) }, label = { Text("Device poll interval (ms)") }, singleLine = true, shape = MaterialTheme.shapes.small)
                LabeledSwitch("Bring DHU window to front on start", focus) { focus = it }
                LabeledSwitch("Stop DHU when its device disconnects", autoStop) { autoStop = it }
                LabeledSwitch("Tile DHU windows (unless a profile sets a position)", tile) { tile = it }
                LabeledSwitch("Open a controls window next to each DHU", companionWin) { companionWin = it }
                LabeledSwitch("Move DHU with its controls window (macOS: needs Accessibility)", together) { together = it }
                LabeledSwitch("Dock this window to the right edge when head units need the room", compactMain) { compactMain = it }
                LabeledSwitch("Show log in this window", showLog) { showLog = it }
                OutlinedTextField(
                    logcatPkgs, { logcatPkgs = it },
                    label = { Text("Logcat: your app packages") },
                    placeholder = { Text("com.example.myapp, com.example.other") },
                    supportingText = { Text("Shown in the Logcat tab together with Android Auto.") },
                    singleLine = true, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
                SectionTitle("Open Android Auto")
                Text(
                    "Shown when the head unit server isn't running. Opens Android Auto settings; the user then picks " +
                        "⋮ → Start head unit server. The activity is found through the package manager automatically; " +
                        "add your own command to try it first.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(shape = MaterialTheme.shapes.small, value = openCmd, onValueChange = { openCmd = it }, label = { Text("Custom adb shell command (optional)") }, placeholder = { Text(AppSettings.OPEN_ANDROID_AUTO_FALLBACK) }, modifier = Modifier.fillMaxWidth())
            }
        },
    )
}

@Composable
internal fun PathField(label: String, value: String, onChange: (String) -> Unit, hint: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value, onChange, label = { Text(label) }, singleLine = true,
            placeholder = { Text("Leave blank to auto-detect") },
            shape = MaterialTheme.shapes.small,
            supportingText = { Text(hint) }, modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { pickFile("Choose $label")?.let(onChange) }) { Icon(Icons.Default.FolderOpen, "Browse") }
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
internal fun LabeledSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(checked, onChange); Spacer(Modifier.width(10.dp)); Text(label)
    }
}

internal fun pickFile(title: String): String? {
    val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD)
    dialog.isVisible = true
    return dialog.file?.let { dialog.directory + it }
}

internal fun pickSaveFile(title: String, suggestedName: String): String? {
    val dialog = FileDialog(null as Frame?, title, FileDialog.SAVE)
    dialog.file = suggestedName
    dialog.isVisible = true
    return dialog.file?.let { dialog.directory + it }
}
