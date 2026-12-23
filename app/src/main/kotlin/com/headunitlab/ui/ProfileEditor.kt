package com.headunitlab.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.headunitlab.dhu.DhuIni
import com.headunitlab.model.DhuConfig
import com.headunitlab.model.ForwardMode
import com.headunitlab.model.HeadunitProfile
import com.headunitlab.model.PersistedState
import com.headunitlab.ui.theme.HeadunitTheme
import com.headunitlab.ui.theme.MonoSmall
import java.io.File
import java.util.UUID

/** One-line description of a profile for lists and pickers. */
fun HeadunitProfile.summary(): String {
    val d = dhu
    val parts = listOfNotNull(
        d.resolution, d.dpi?.let { "${it}dpi" }, d.inputMode?.takeIf { it != "default" },
        "cluster".takeIf { d.instrumentCluster == true || d.navCluster == true || d.phoneCluster == true },
        "${d.sensors.size} sensors".takeIf { d.sensors.isNotEmpty() },
    )
    val base = configPath.substringAfterLast('/').substringAfterLast('\\').ifBlank { null }
    return (listOfNotNull(base) + parts).joinToString(" · ").ifBlank { "DHU defaults" }
}

/** Names of the devices assigned to a profile: the alias, or the serial without one. */
internal fun PersistedState.devicesUsing(profileId: String): List<String> =
    assignments.filterValues { it == profileId }.keys.map { aliases[it] ?: it }

private fun HeadunitProfile.isValid(): Boolean =
    name.isNotBlank() && preferredLocalPort in 1024..65535 && remotePort in 1..65535

@Composable
fun ProfilesDialog(
    profiles: List<HeadunitProfile>,
    onSave: (HeadunitProfile) -> Unit,
    onDelete: (String) -> Unit,
    /** Names of the devices assigned to a profile id. */
    devicesUsing: (String) -> List<String>,
    previewCommand: (HeadunitProfile) -> String,
    onDismiss: () -> Unit,
    /** Asks for a file with the given title; null when cancelled. */
    chooseFile: (String) -> String? = ::pickFile,
) {
    var selectedId by remember { mutableStateOf(profiles.first().id) }
    val selected = profiles.firstOrNull { it.id == selectedId } ?: profiles.first()
    var draft by remember(selected.id) { mutableStateOf(selected) }
    val dirty = draft != selected
    var pendingLeave by remember { mutableStateOf<(() -> Unit)?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme

    /** Runs [action], which drops the draft; asks first when there is something to lose. */
    fun leave(action: () -> Unit) { if (dirty) pendingLeave = action else action() }
    fun add(p: HeadunitProfile) { onSave(p); selectedId = p.id }

    Dialog(onDismissRequest = { leave(onDismiss) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = colors.surfaceContainer,
            tonalElevation = 2.dp,
            // Fits small main windows: dialogs are drawn inside the window on desktop.
            modifier = Modifier.fillMaxWidth(0.96f).widthIn(max = 1060.dp).heightIn(max = 720.dp).fillMaxHeight(0.94f),
        ) {
            BoxWithConstraints {
            val listWidth = if (maxWidth < 760.dp) 170.dp else 250.dp
            Row(Modifier.fillMaxSize()) {
                // ---------------------------------------------------------------- profile list
                Column(
                    Modifier.width(listWidth).fillMaxHeight().background(colors.surfaceContainerHigh).padding(12.dp),
                ) {
                    Text("Profiles", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(8.dp))
                    Text(
                        "Assign a profile to each device from its card.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                    )
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(profiles, key = { it.id }) { p ->
                            val sel = p.id == selected.id
                            Column(
                                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                                    .background(if (sel) colors.primaryContainer else Color.Transparent)
                                    .clickable { if (!sel) leave { selectedId = p.id } }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                Text(p.name, style = MaterialTheme.typography.titleSmall,
                                    color = if (sel) colors.onPrimaryContainer else colors.onSurface)
                                Text(p.summary(), style = MaterialTheme.typography.bodySmall, maxLines = 1,
                                    color = if (sel) colors.onPrimaryContainer.copy(alpha = 0.75f) else colors.onSurfaceVariant)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { leave { add(HeadunitProfile(name = "New profile")) } },
                        shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth(),
                    ) { Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("New profile") }
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        // Unsaved edits move to the copy; the original keeps its saved values.
                        onClick = { add(draft.copy(id = UUID.randomUUID().toString(), name = "${draft.name} copy")) },
                        enabled = !dirty || draft.isValid(),
                        shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth(),
                    ) { Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Duplicate") }
                }

                // ---------------------------------------------------------------- editor
                key(selected.id) {
                    ProfileEditor(
                        draft = draft,
                        dirty = dirty,
                        onChange = { draft = it },
                        onRevert = { draft = selected },
                        onSave = { onSave(draft) },
                        onDelete = if (selected.id == HeadunitProfile.DEFAULT_ID) null else {
                            { confirmDelete = true }
                        },
                        previewCommand = previewCommand,
                        chooseFile = chooseFile,
                        onClose = { leave(onDismiss) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
            }
        }
    }

    pendingLeave?.let { action ->
        UnsavedChangesDialog(
            name = selected.name,
            canSave = draft.isValid(),
            onSave = { pendingLeave = null; onSave(draft); action() },
            onDiscard = { pendingLeave = null; action() },
            onCancel = { pendingLeave = null },
        )
    }
    if (confirmDelete) {
        DeleteProfileDialog(
            name = selected.name,
            devices = devicesUsing(selected.id),
            fallback = profiles.firstOrNull { it.id == HeadunitProfile.DEFAULT_ID }?.name ?: "Default",
            onDelete = { confirmDelete = false; onDelete(selected.id); selectedId = HeadunitProfile.DEFAULT_ID },
            onCancel = { confirmDelete = false },
        )
    }
}

@Composable
private fun UnsavedChangesDialog(name: String, canSave: Boolean, onSave: () -> Unit, onDiscard: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("Unsaved changes") },
        text = {
            Text(
                if (canSave) "Save your changes to \"$name\" first?"
                else "Your changes to \"$name\" can't be saved yet: the profile needs a name and valid ports.",
            )
        },
        confirmButton = { Button(onClick = onSave, enabled = canSave, shape = MaterialTheme.shapes.small) { Text("Save") } },
        dismissButton = {
            TextButton(onClick = onCancel) { Text("Cancel") }
            TextButton(onClick = onDiscard) { Text("Discard", color = HeadunitTheme.status.danger.fg) }
        },
    )
}

@Composable
private fun DeleteProfileDialog(name: String, devices: List<String>, fallback: String, onDelete: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("Delete \"$name\"?") },
        text = {
            Text(
                if (devices.isEmpty()) "No device uses this profile. This can't be undone."
                else "Devices that will use \"$fallback\" instead: ${devices.joinToString()}. This can't be undone.",
            )
        },
        confirmButton = {
            TextButton(onClick = onDelete) { Text("Delete", color = HeadunitTheme.status.danger.fg) }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

private enum class EditorTab(val title: String) {
    GENERAL("General"), DISPLAY("Display"), INPUT("Input"), WINDOWS("Windows & vehicle"),
    SENSORS("Sensors"), ADVANCED("Advanced"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileEditor(
    draft: HeadunitProfile,
    dirty: Boolean,
    onChange: (HeadunitProfile) -> Unit,
    onRevert: () -> Unit,
    onSave: () -> Unit,
    onDelete: (() -> Unit)?,
    previewCommand: (HeadunitProfile) -> String,
    chooseFile: (String) -> String?,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    var tab by remember { mutableStateOf(EditorTab.GENERAL) }
    fun dhu(f: (DhuConfig) -> DhuConfig) = onChange(draft.copy(dhu = f(draft.dhu)))

    Column(modifier) {
        // header
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                draft.name, { onChange(draft.copy(name = it)) },
                label = { Text("Profile name") }, singleLine = true, shape = MaterialTheme.shapes.small,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            if (onDelete != null) {
                IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, "Delete profile", tint = HeadunitTheme.status.danger.fg) }
            }
            TextButton(onClick = onRevert, enabled = dirty) { Text("Revert") }
            Button(onClick = onSave, enabled = dirty && draft.isValid(), shape = MaterialTheme.shapes.small) { Text("Save") }
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Close") }
        }

        PrimaryScrollableTabRow(
            selectedTabIndex = tab.ordinal,
            edgePadding = 20.dp,
            containerColor = Color.Transparent,
            divider = { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) },
            modifier = Modifier.padding(top = 8.dp),
        ) {
            EditorTab.entries.forEach { t ->
                Tab(selected = tab == t, onClick = { tab = t }, text = { Text(t.title) })
            }
        }

        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when (tab) {
                EditorTab.GENERAL -> GeneralTab(draft, chooseFile, onChange)
                EditorTab.DISPLAY -> DisplayTab(draft.dhu, ::dhu)
                EditorTab.INPUT -> InputTab(draft.dhu, ::dhu)
                EditorTab.WINDOWS -> WindowsTab(draft.dhu, ::dhu)
                EditorTab.SENSORS -> SensorsTab(draft.dhu, ::dhu)
                EditorTab.ADVANCED -> AdvancedTab(draft, ::dhu)
            }
        }

        // command preview
        val c = HeadunitTheme.status
        Column(Modifier.fillMaxWidth().background(c.terminalBg).padding(horizontal = 24.dp, vertical = 10.dp)) {
            Text("COMMAND PREVIEW", style = MaterialTheme.typography.labelSmall, color = c.terminalDim)
            SelectionContainer {
                Text(
                    "$ " + previewCommand(draft), style = MonoSmall, color = c.terminalAccent,
                    modifier = Modifier.horizontalScroll(rememberScrollState()).padding(top = 2.dp),
                    softWrap = false,
                )
            }
        }
    }
}

// ==================================================================== tabs

@Composable
private fun GeneralTab(p: HeadunitProfile, chooseFile: (String) -> String?, update: (HeadunitProfile) -> Unit) {
    var importError by remember { mutableStateOf<String?>(null) }
    Section("Base configuration", "Optional .ini loaded first (read only). Values set in the other tabs override it.") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                p.configPath, { update(p.copy(configPath = it)) },
                label = { Text("Base .ini") },
                placeholder = { Text("e.g. config/default_720p.ini (relative to the DHU folder)") },
                singleLine = true, shape = MaterialTheme.shapes.small, modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { chooseFile("Choose base DHU config")?.let { update(p.copy(configPath = it)) } }) {
                Icon(Icons.Default.FolderOpen, "Browse")
            }
        }
        OutlinedButton(
            onClick = {
                chooseFile("Import DHU .ini into this profile")?.let { path ->
                    runCatching { DhuIni.parse(File(path).readText()) }
                        .onSuccess { update(p.copy(dhu = it.copy(alwaysOnTop = p.dhu.alwaysOnTop))); importError = null }
                        .onFailure { importError = "Couldn't import ${File(path).name}: ${it.message ?: it::class.simpleName}" }
                }
            },
            shape = MaterialTheme.shapes.small,
        ) {
            Icon(Icons.Outlined.FileOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
            Text("Import .ini into profile fields")
        }
        importError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = HeadunitTheme.status.danger.fg) }
    }

    Section(
        "Display",
        "Window: DHU's own window, docked next to the controls. Embedded: DHU runs in a Linux container " +
            "(needs Docker Desktop or OrbStack) and appears inside the session window — about one CPU core per " +
            "head unit; the first start builds the image (a few minutes). No audio in embedded mode.",
    ) {
        Choice(
            options = listOf(com.headunitlab.model.DisplayMode.WINDOW to "Window", com.headunitlab.model.DisplayMode.EMBEDDED to "Embedded"),
            selected = p.display,
            onSelect = { update(p.copy(display = it)) },
        )
    }

    Section("Transport", "USB (Android Open Accessory) needs no head unit server or port forward, but only works for physical phones and may interfere with adb on Windows.") {
        Choice(
            options = listOf(com.headunitlab.model.Transport.ADB to "ADB tunnel", com.headunitlab.model.Transport.USB to "USB (AOA)"),
            selected = p.transport,
            onSelect = { update(p.copy(transport = it)) },
        )
    }

    Section("Connection") {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NumberField("Preferred host port", p.preferredLocalPort, { update(p.copy(preferredLocalPort = it ?: 0)) },
                "Next free port is used if taken", Modifier.weight(1f))
            NumberField("Device port", p.remotePort, { update(p.copy(remotePort = it ?: 0)) },
                "Head unit server, normally 5277", Modifier.weight(1f))
        }
        Text("Emulator forwarding", style = MaterialTheme.typography.labelLarge)
        Choice(
            options = listOf(ForwardMode.ADB_FORWARD to "adb forward", ForwardMode.EMULATOR_REDIR to "adb emu redir"),
            selected = p.forwardMode,
            onSelect = { update(p.copy(forwardMode = it)) },
        )
        Hint("Physical devices always use adb forward.")
    }

    Section("Launch arguments") {
        OutlinedTextField(
            p.argsTemplate, { update(p.copy(argsTemplate = it)) },
            label = { Text("DHU arguments") }, singleLine = true, shape = MaterialTheme.shapes.small,
            supportingText = { Text("{port} {serial} {config}. {config} expands to the base .ini and the generated .ini, each with its own -c.") },
            modifier = Modifier.fillMaxWidth(),
        )
        LabeledSwitch("Keep DHU windows on top (-t)", p.dhu.alwaysOnTop) { update(p.copy(dhu = p.dhu.copy(alwaysOnTop = it))) }
    }
}

@Composable
private fun DisplayTab(d: DhuConfig, dhu: ((DhuConfig) -> DhuConfig) -> Unit) {
    Section("Resolution", "Android Auto supports 480p, 720p and 1080p. Use margins for other aspect ratios.") {
        Choice(
            options = listOf<Pair<String?, String>>(null to "Default") + DhuConfig.RESOLUTIONS.map { it to it },
            selected = d.resolution,
            onSelect = { v -> dhu { it.copy(resolution = v) } },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NumberField("DPI", d.dpi, { v -> dhu { it.copy(dpi = v) } }, "Default 160", Modifier.weight(1f))
            NumberField("Real DPI", d.realDpi, { v -> dhu { it.copy(realDpi = v) } }, "Default 160", Modifier.weight(1f))
            NumberField("Frame rate", d.framerate, { v -> dhu { it.copy(framerate = v) } }, "Default 30", Modifier.weight(1f))
            TextOpt("Pixel ratio", d.pixelAspectRatio, { v -> dhu { it.copy(pixelAspectRatio = v) } }, "Default 1.0", Modifier.weight(1f))
        }
        TriState("Normalize DPI (shrink window for large DPI)", d.normalizeDpi) { v -> dhu { it.copy(normalizeDpi = v) } }
    }
    Section("Margins", "Letterbox / pillarbox. 'Margins' overrides width/height when set.") {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NumberField("Margin width", d.marginWidth, { v -> dhu { it.copy(marginWidth = v) } }, null, Modifier.weight(1f))
            NumberField("Margin height", d.marginHeight, { v -> dhu { it.copy(marginHeight = v) } }, null, Modifier.weight(1f))
        }
        InsetsField("Margins", d.margins) { v -> dhu { it.copy(margins = v) } }
        TriState("Crop margins from displayed video", d.cropMargins) { v -> dhu { it.copy(cropMargins = v) } }
    }
    Section("Content insets") {
        InsetsField("Content insets", d.contentInsets) { v -> dhu { it.copy(contentInsets = v) } }
        InsetsField("Stable content insets", d.stableContentInsets) { v -> dhu { it.copy(stableContentInsets = v) } }
    }
}

@Composable
private fun InputTab(d: DhuConfig, dhu: ((DhuConfig) -> DhuConfig) -> Unit) {
    Section("Input mode", "touch / rotary / hybrid set touch + controller for you. 'default' uses the switches below.") {
        Choice(
            options = listOf<Pair<String?, String>>(null to "Not set") + DhuConfig.INPUT_MODES.map { it to it },
            selected = d.inputMode,
            onSelect = { v -> dhu { it.copy(inputMode = v) } },
        )
    }
    Section("Devices") {
        TriState("Touchscreen", d.touch) { v -> dhu { it.copy(touch = v) } }
        TriState("Rotary controller", d.controller) { v -> dhu { it.copy(controller = v) } }
        TriState("Touchpad", d.touchpad) { v -> dhu { it.copy(touchpad = v) } }
    }
    Section("Touchpad behaviour") {
        TriState("Use touchpad for UI navigation", d.touchpadNavigation) { v -> dhu { it.copy(touchpadNavigation = v) } }
        TriState("Tap on touchpad selects", d.touchpadTapAsSelect) { v -> dhu { it.copy(touchpadTapAsSelect = v) } }
        TriState("Absolute touches (vs. gestures)", d.touchpadUiAbsolute) { v -> dhu { it.copy(touchpadUiAbsolute = v) } }
    }
}

@Composable
private fun WindowsTab(d: DhuConfig, dhu: ((DhuConfig) -> DhuConfig) -> Unit) {
    Section("Extra windows") {
        TriState("Instrument cluster (nav + phone)", d.instrumentCluster) { v -> dhu { it.copy(instrumentCluster = v) } }
        TriState("Navigation cluster only", d.navCluster) { v -> dhu { it.copy(navCluster = v) } }
        TriState("Phone cluster only", d.phoneCluster) { v -> dhu { it.copy(phoneCluster = v) } }
        TriState("Media playback status", d.playbackStatus) { v -> dhu { it.copy(playbackStatus = v) } }
        Hint("For a rich cluster display, add a [display:cluster] section under Advanced.")
    }
    Section("Main window position") {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NumberField("Left (px)", d.windowLeft, { v -> dhu { it.copy(windowLeft = v) } }, null, Modifier.weight(1f))
            NumberField("Top (px)", d.windowTop, { v -> dhu { it.copy(windowTop = v) } }, null, Modifier.weight(1f))
        }
        Hint("Handy with several devices: give each profile its own position so DHU windows don't stack.")
    }
    Section("Vehicle") {
        Text("Driver position", style = MaterialTheme.typography.labelLarge)
        Choice(
            options = listOf<Pair<String?, String>>(null to "Default") + DhuConfig.DRIVER_POSITIONS.map { it to it },
            selected = d.driverPosition,
            onSelect = { v -> dhu { it.copy(driverPosition = v) } },
        )
        Text("Fuel types", style = MaterialTheme.typography.labelLarge)
        MultiChips(DhuConfig.FUEL_TYPES, d.fuelTypes) { v -> dhu { it.copy(fuelTypes = v) } }
        Text("EV connectors (used when fuel types include electric)", style = MaterialTheme.typography.labelLarge)
        MultiChips(DhuConfig.EV_CONNECTORS, d.evConnectors) { v -> dhu { it.copy(evConnectors = v) } }
    }
}

@Composable
private fun SensorsTab(d: DhuConfig, dhu: ((DhuConfig) -> DhuConfig) -> Unit) {
    Section("Enabled sensors", "Written to [sensors]. Data for a sensor is only accepted by Android Auto when it's enabled here; send values with DHU console commands (fuel, speed, location, gear…).") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DhuConfig.SENSORS.forEach { s ->
                val on = s in d.sensors
                FilterChip(
                    selected = on,
                    onClick = { dhu { it.copy(sensors = if (on) it.sensors - s else it.sensors + s) } },
                    label = { Text(s.replace('_', ' ')) },
                    leadingIcon = if (on) {{ Icon(Icons.Default.Check, null, Modifier.size(16.dp)) }} else null,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { dhu { it.copy(sensors = DhuConfig.SENSORS.toSet()) } }) { Text("Enable all") }
            TextButton(onClick = { dhu { it.copy(sensors = emptySet()) } }) { Text("Clear") }
        }
    }
}

@Composable
private fun AdvancedTab(p: HeadunitProfile, dhu: ((DhuConfig) -> DhuConfig) -> Unit) {
    Section("Raw .ini", "Appended as-is to the generated file, e.g. a cluster display or keys this editor doesn't cover.") {
        OutlinedTextField(
            p.dhu.extraIni, { v -> dhu { it.copy(extraIni = v) } },
            placeholder = { Text("[display:cluster]\ndisplaytype = cluster\nresolution = 800x480\ndpi = 160", fontFamily = FontFamily.Monospace) },
            textStyle = MonoSmall, shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
        )
    }
    Section("Generated .ini", "Written to the app's data folder on every Start and passed after the base .ini. Global DHU and SDK config files are never modified.") {
        val text = DhuIni.render(p.dhu)
        val c = HeadunitTheme.status
        SelectionContainer {
            Text(
                text.ifBlank { "# nothing set — DHU defaults (or the base .ini) apply" },
                style = MonoSmall.copy(fontSize = 12.sp), color = c.terminalFg,
                modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(c.terminalBg).padding(12.dp),
            )
        }
        TextButton(onClick = { dhu { DhuConfig(alwaysOnTop = it.alwaysOnTop) } }) { Text("Reset all DHU options") }
    }
}

// ==================================================================== field helpers

@Composable
private fun Section(title: String, hint: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionTitle(title)
        if (hint != null) Hint(hint)
        content()
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Default / On / Off — "Default" leaves the key out of the generated .ini. */
@Composable
private fun TriState(label: String, value: Boolean?, onChange: (Boolean?) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Choice(
            options = listOf<Pair<Boolean?, String>>(null to "Default", true to "On", false to "Off"),
            selected = value,
            onSelect = onChange,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Choice(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow {
        options.forEachIndexed { i, (value, label) ->
            SegmentedButton(
                modifier = Modifier.widthIn(min = 72.dp),
                selected = selected == value,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                icon = {},
            ) { Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false) }
        }
    }
}

@Composable
private fun NumberField(label: String, value: Int?, onChange: (Int?) -> Unit, hint: String?, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value?.toString().orEmpty(),
        { s -> onChange(s.filter(Char::isDigit).take(6).toIntOrNull()) },
        label = { Text(label) },
        placeholder = { Text("default") },
        supportingText = hint?.let { { Text(it) } },
        singleLine = true, shape = MaterialTheme.shapes.small, modifier = modifier,
    )
}

@Composable
private fun TextOpt(label: String, value: String?, onChange: (String?) -> Unit, hint: String?, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value.orEmpty(), { onChange(it.trim().ifBlank { null }) },
        label = { Text(label) }, placeholder = { Text("default") },
        supportingText = hint?.let { { Text(it) } },
        singleLine = true, shape = MaterialTheme.shapes.small, modifier = modifier,
    )
}

/** Four numbers (top, bottom, left, right) stored as "t,b,l,r"; all blank = not set. */
@Composable
private fun InsetsField(label: String, value: String?, onChange: (String?) -> Unit) {
    val parts = (value?.split(',')?.map { it.trim() } ?: emptyList()).let { l -> List(4) { l.getOrNull(it).orEmpty() } }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Top", "Bottom", "Left", "Right").forEachIndexed { i, side ->
                OutlinedTextField(
                    parts[i],
                    { s ->
                        val next = parts.toMutableList().also { it[i] = s.filter(Char::isDigit).take(5) }
                        onChange(if (next.all { it.isBlank() }) null else next.joinToString(",") { it.ifBlank { "0" } })
                    },
                    label = { Text(side) }, placeholder = { Text("0") },
                    singleLine = true, shape = MaterialTheme.shapes.small, modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun MultiChips(options: List<String>, selected: List<String>?, onChange: (List<String>?) -> Unit) {
    val current = selected.orEmpty()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { o ->
            val on = o in current
            FilterChip(
                selected = on,
                onClick = {
                    val next = if (on) current - o else options.filter { it in current || it == o }
                    onChange(next.ifEmpty { null })
                },
                label = { Text(o) },
            )
        }
    }
}
