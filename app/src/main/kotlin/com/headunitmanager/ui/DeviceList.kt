package com.headunitmanager.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import com.headunitmanager.engine.DeviceManager
import com.headunitmanager.model.*
import com.headunitmanager.ui.theme.HeadunitTheme
import com.headunitmanager.ui.theme.MonoSmall
import com.headunitmanager.ui.theme.StatusColors
import com.headunitmanager.ui.theme.Tone

@Composable
fun DeviceList(
    rows: List<DeviceRow>,
    profiles: List<HeadunitProfile>,
    selectedSerial: String?,
    onSelect: (String?) -> Unit,
    onStart: (String) -> Unit,
    onStop: (String) -> Unit,
    onFocus: (String) -> Unit,
    onOpenAndroidAuto: (String) -> Unit,
    onAssignProfile: (String, String) -> Unit,
    mirrorAvailable: Boolean,
    onToggleMirror: (String) -> Unit,
    engine: DeviceManager,
    modifier: Modifier = Modifier,
) {
    if (rows.isEmpty()) {
        EmptyState(modifier)
        return
    }
    LazyColumn(
        modifier,
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(
                "DEVICES",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
            )
        }
        items(rows, key = { it.device.serial }) { row ->
            DeviceCard(
                row = row,
                profiles = profiles,
                selected = row.device.serial == selectedSerial,
                onClick = { onSelect(if (row.device.serial == selectedSerial) null else row.device.serial) },
                onStart = { onStart(row.device.serial) },
                onStop = { onStop(row.device.serial) },
                onFocus = { onFocus(row.device.serial) },
                onOpenAndroidAuto = { onOpenAndroidAuto(row.device.serial) },
                onAssignProfile = { onAssignProfile(row.device.serial, it) },
                mirrorAvailable = mirrorAvailable,
                onToggleMirror = { onToggleMirror(row.device.serial) },
                engine = engine,
            )
        }
    }
}

@Composable
private fun EmptyState(modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(88.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.UsbOff, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(16.dp))
            Text("No devices connected", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "Plug in a phone with USB debugging, or start an emulator.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DeviceCard(
    row: DeviceRow,
    profiles: List<HeadunitProfile>,
    selected: Boolean,
    onClick: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onFocus: () -> Unit,
    onOpenAndroidAuto: () -> Unit,
    onAssignProfile: (String) -> Unit,
    mirrorAvailable: Boolean,
    onToggleMirror: () -> Unit,
    engine: DeviceManager,
) {
    val d = row.device
    var renaming by remember { mutableStateOf(false) }
    var dropHover by remember { mutableStateOf(false) }
    val status = HeadunitTheme.status
    val colors = MaterialTheme.colorScheme
    val running = row.session is SessionStatus.Running

    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val borderColor by animateColorAsState(
        when {
            running -> status.success.fg.copy(alpha = 0.55f)
            dropHover -> colors.tertiary
            selected -> colors.primary
            hovered -> colors.outline
            else -> colors.outlineVariant
        },
        label = "border",
    )
    val elevation by animateDpAsState(if (hovered || selected) 6.dp else 0.dp, label = "elev")
    val shape = MaterialTheme.shapes.large

    Row(
        Modifier
            .fillMaxWidth()
            .shadow(elevation, shape, ambientColor = colors.primary.copy(alpha = 0.15f), spotColor = colors.primary.copy(alpha = 0.15f))
            .clip(shape)
            .background(colors.surfaceContainer)
            .border(if (selected || running) 1.5.dp else 1.dp, borderColor, shape)
            .hoverable(interaction)
            .apkDropTarget(enabled = d.state.isUsable, onHover = { dropHover = it }) { apk -> engine.installAsync(listOf(d.serial), apk) }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val avatarTone = if (d.isEmulator) Tone(colors.onTertiaryContainer, colors.tertiaryContainer)
        else Tone(colors.onPrimaryContainer, colors.primaryContainer)
        IconTile(
            if (d.isEmulator) Icons.Default.DeveloperMode else Icons.Outlined.PhoneAndroid,
            SolidColor(avatarTone.bg),
            avatarTone.fg,
        )
        Spacer(Modifier.width(14.dp))

        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(row.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                if (d.isEmulator) {
                    Spacer(Modifier.width(8.dp))
                    Tag("Emulator", Tone(colors.onTertiaryContainer, colors.tertiaryContainer))
                }
                if (row.autoStart) {
                    Spacer(Modifier.width(6.dp))
                    Tag("Auto", Tone(colors.onSecondaryContainer, colors.secondaryContainer))
                }
                if (row.profile.transport == Transport.USB && !d.isEmulator) {
                    Spacer(Modifier.width(6.dp))
                    Tag("USB", Tone(colors.onSurfaceVariant, colors.surfaceContainerHighest))
                }
            }
            Text(
                if (row.alias != null) "${d.serial} · ${d.displayName}" else d.serial,
                style = MonoSmall, color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill(d.state.label, adbTone(d.state, status))
                if (d.state.isUsable) {
                    StatusPill("HU server ${serverLabel(row.serverStatus)}", serverTone(row.serverStatus, status))
                }
                SessionPill(row.session, status)
                if (row.mirroring) StatusPill("Mirroring", Tone(colors.onTertiaryContainer, colors.tertiaryContainer), pulsing = true)
                row.route?.let { rt ->
                    StatusPill("Route ${(rt.fraction * 100).toInt()}% · ${rt.speedKmh.toInt()} km/h", status.info, pulsing = true)
                }
                if (row.logcat) StatusPill("Logcat", status.neutral)
            }
        }

        Spacer(Modifier.width(12.dp))
        if (mirrorAvailable && d.state.isUsable) {
            MirrorButton(row.mirroring, onToggleMirror)
            Spacer(Modifier.width(8.dp))
        }
        ProfilePicker(row.profile, profiles, enabled = !running, onAssignProfile)
        Spacer(Modifier.width(10.dp))
        Actions(row, onStart, onStop, onFocus, onOpenAndroidAuto)
        Spacer(Modifier.width(2.dp))
        MoreMenu(row, engine, onRename = { renaming = true })
    }

    if (renaming) {
        RenameDialog(row.alias ?: "", d.displayName, onDismiss = { renaming = false }) { engine.setAlias(d.serial, it); renaming = false }
    }
}

@Composable
private fun MoreMenu(row: DeviceRow, engine: DeviceManager, onRename: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val serial = row.device.serial
    val usable = row.device.state.isUsable
    val running = row.session is SessionStatus.Running
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, "More") }
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.medium, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
            DropdownMenuItem(
                text = { Text("Rename…") }, leadingIcon = { Icon(Icons.Default.Edit, null) },
                onClick = { open = false; onRename() },
            )
            DropdownMenuItem(
                text = { Text("Auto-start DHU") },
                leadingIcon = { Icon(if (row.autoStart) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank, null) },
                onClick = { open = false; engine.setAutoStart(serial, !row.autoStart) },
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Install APK…") }, leadingIcon = { Icon(Icons.Default.InstallMobile, null) }, enabled = usable,
                onClick = { open = false; pickFile("Install APK on ${row.title}")?.let { engine.installAsync(listOf(serial), it) } },
            )
            DropdownMenuItem(
                text = { Text(if (row.logcat) "Stop logcat" else "Stream logcat") }, leadingIcon = { Icon(Icons.Default.Article, null) }, enabled = usable,
                onClick = { open = false; engine.toggleLogcat(serial) },
            )
            DropdownMenuItem(
                text = { Text("Open Android Auto") }, leadingIcon = { Icon(Icons.Default.DirectionsCar, null) }, enabled = usable,
                onClick = { open = false; engine.openAndroidAuto(serial) },
            )
            if (running) {
                DropdownMenuItem(
                    text = { Text("Screenshot") }, leadingIcon = { Icon(Icons.Default.PhotoCamera, null) },
                    onClick = { open = false; engine.screenshotAsync(serial) },
                )
            }
        }
    }
}

@Composable
private fun RenameDialog(current: String, fallback: String, onDismiss: () -> Unit, onSave: (String?) -> Unit) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("Rename device") },
        text = {
            OutlinedTextField(
                text, { text = it }, singleLine = true, shape = MaterialTheme.shapes.small,
                label = { Text("Name") }, placeholder = { Text(fallback) },
                supportingText = { Text("Also usable as a target in the hum CLI. Leave empty to use the model name.") },
            )
        },
        confirmButton = { Button(onClick = { onSave(text.trim().ifEmpty { null }) }, shape = MaterialTheme.shapes.small) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Actions(
    row: DeviceRow,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onFocus: () -> Unit,
    onOpenAndroidAuto: () -> Unit,
) {
    val usable = row.device.state.isUsable
    val status = HeadunitTheme.status
    val btnShape = MaterialTheme.shapes.small
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (usable && row.serverStatus == ServerStatus.NOT_RUNNING && row.session !is SessionStatus.Running) {
            OutlinedButton(onClick = onOpenAndroidAuto, shape = btnShape) {
                Icon(Icons.Default.DirectionsCar, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Open Android Auto")
            }
        }
        when (val s = row.session) {
            is SessionStatus.Running -> {
                FilledTonalIconButton(onClick = onFocus, shape = btnShape) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, "Show DHU window", Modifier.size(18.dp))
                }
                Button(
                    onClick = onStop,
                    shape = btnShape,
                    colors = ButtonDefaults.buttonColors(containerColor = status.danger.bg, contentColor = status.danger.fg),
                    modifier = Modifier.widthIn(min = 104.dp),
                ) {
                    Icon(Icons.Default.Stop, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Stop")
                }
            }
            is SessionStatus.Starting -> {
                Button(onClick = {}, enabled = false, shape = btnShape, modifier = Modifier.widthIn(min = 104.dp)) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp)); Text(s.step)
                }
            }
            else -> {
                Button(
                    onClick = onStart,
                    enabled = usable,
                    shape = btnShape,
                    modifier = Modifier.widthIn(min = 104.dp),
                ) {
                    Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Start")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MirrorButton(mirroring: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(if (mirroring) "Stop screen mirroring" else "Mirror device screen (scrcpy)") } },
        state = rememberTooltipState(),
    ) {
        if (mirroring) {
            FilledTonalIconButton(
                onClick = onClick,
                shape = MaterialTheme.shapes.small,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = colors.tertiaryContainer,
                    contentColor = colors.onTertiaryContainer,
                ),
            ) { Icon(Icons.Default.StopScreenShare, "Stop mirroring", Modifier.size(20.dp)) }
        } else {
            OutlinedIconButton(
                onClick = onClick,
                shape = MaterialTheme.shapes.small,
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.outline),
            ) { Icon(Icons.Default.ScreenShare, "Mirror screen", Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
        }
    }
}

@Composable
private fun ProfilePicker(
    current: HeadunitProfile,
    profiles: List<HeadunitProfile>,
    enabled: Boolean,
    onPick: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box {
        Row(
            Modifier
                .clip(MaterialTheme.shapes.small)
                .background(colors.surfaceContainerHigh)
                .clickable(enabled = enabled) { open = true }
                .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Tune, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Column {
                Text("PROFILE", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Text(
                    current.name,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Icon(Icons.Default.UnfoldMore, null, Modifier.size(18.dp).padding(start = 2.dp), tint = colors.onSurfaceVariant)
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = MaterialTheme.shapes.medium,
            containerColor = colors.surfaceContainerHigh,
        ) {
            profiles.forEach { p ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(p.name, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                p.summary(),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    },
                    leadingIcon = {
                        if (p.id == current.id) Icon(Icons.Default.Check, null, tint = colors.primary)
                        else Spacer(Modifier.size(24.dp))
                    },
                    onClick = { onPick(p.id); open = false },
                )
            }
        }
    }
}

@Composable
private fun SessionPill(s: SessionStatus, status: StatusColors) {
    when (s) {
        is SessionStatus.Running -> StatusPill(s.localPort?.let { "Live · :$it" } ?: "Live · USB", status.success, pulsing = true)
        is SessionStatus.Failed -> StatusPill(s.message, status.danger, modifier = Modifier.widthIn(max = 420.dp))
        else -> {}
    }
}

private fun adbTone(s: AdbState, c: StatusColors) = when (s) {
    AdbState.DEVICE -> c.success
    AdbState.UNAUTHORIZED, AdbState.AUTHORIZING, AdbState.CONNECTING -> c.warning
    AdbState.OFFLINE, AdbState.NO_PERMISSIONS -> c.danger
    else -> c.neutral
}

private fun serverTone(s: ServerStatus, c: StatusColors) = when (s) {
    ServerStatus.RUNNING -> c.info
    ServerStatus.NOT_RUNNING -> c.warning
    ServerStatus.UNKNOWN -> c.neutral
}

private fun serverLabel(s: ServerStatus) = when (s) {
    ServerStatus.RUNNING -> "ready"
    ServerStatus.NOT_RUNNING -> "off"
    ServerStatus.UNKNOWN -> "unknown"
}
