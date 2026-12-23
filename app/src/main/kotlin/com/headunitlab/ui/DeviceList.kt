package com.headunitlab.ui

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
import com.headunitlab.engine.DeviceManager
import com.headunitlab.model.*
import com.headunitlab.ui.theme.HeadunitTheme
import com.headunitlab.ui.theme.MonoSmall
import com.headunitlab.ui.theme.StatusColors
import com.headunitlab.ui.theme.Tone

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
    compact: Boolean = false,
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
                compact = compact,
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
    compact: Boolean,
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
        if (!compact) {
            val avatarTone = if (d.isEmulator) Tone(colors.onTertiaryContainer, colors.tertiaryContainer)
            else Tone(colors.onPrimaryContainer, colors.primaryContainer)
            IconTile(
                if (d.isEmulator) Icons.Default.DeveloperMode else Icons.Outlined.PhoneAndroid,
                SolidColor(avatarTone.bg),
                avatarTone.fg,
            )
            Spacer(Modifier.width(14.dp))
        }

        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(row.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            }
            Text(
                if (row.alias != null) "${d.serial} · ${d.displayName}" else d.serial,
                style = MonoSmall, color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill(d.state.label, adbTone(d.state, status))
                if (d.isEmulator) StatusPill("Emulator", Tone(colors.onTertiaryContainer, colors.tertiaryContainer))
                if (d.isWireless) StatusPill("Wi-Fi", Tone(colors.onTertiaryContainer, colors.tertiaryContainer))
                if (row.profile.transport == Transport.USB && !d.isEmulator && !d.isWireless) StatusPill("USB", status.neutral)
                if (row.autoStart) StatusPill("Auto-start", Tone(colors.onSecondaryContainer, colors.secondaryContainer))
                if (d.state.isUsable) {
                    StatusPill("HU server ${serverLabel(row.serverStatus)}", serverTone(row.serverStatus, status))
                }
                SessionPill(row.session, status)
                if (row.mirroring) StatusPill("Mirroring", Tone(colors.onTertiaryContainer, colors.tertiaryContainer), pulsing = true)
                row.route?.let { rt ->
                    StatusPill("Route ${(rt.fraction * 100).toInt()}% · ${rt.speedKmh.toInt()} km/h", status.info, pulsing = true)
                }
                if (row.logcat) StatusPill("Logcat", status.neutral)
                ProfileTag(row.profile.name)
            }
        }

        Spacer(Modifier.width(12.dp))
        Actions(row, onStart, onStop, onFocus, onOpenAndroidAuto, compact)
        Spacer(Modifier.width(2.dp))
        MoreMenu(row, engine, profiles, mirrorAvailable, onAssignProfile, onToggleMirror, onRename = { renaming = true })
    }

    if (renaming) {
        RenameDialog(row.alias ?: "", d.displayName, onDismiss = { renaming = false }) { engine.setAlias(d.serial, it); renaming = false }
    }
}

@Composable
private fun ProfileTag(name: String) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
            .background(colors.surfaceContainerHigh)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Tune, null, Modifier.size(12.dp), tint = colors.onSurfaceVariant)
        Spacer(Modifier.width(5.dp))
        Text(name, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun MoreMenu(
    row: DeviceRow,
    engine: DeviceManager,
    profiles: List<HeadunitProfile>,
    mirrorAvailable: Boolean,
    onAssignProfile: (String) -> Unit,
    onToggleMirror: () -> Unit,
    onRename: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var profileMenu by remember { mutableStateOf(false) }
    val serial = row.device.serial
    val usable = row.device.state.isUsable
    val running = row.session is SessionStatus.Running
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, "More") }
        // Profile list replaces the main menu in place (Compose has no nested submenus).
        DropdownMenu(profileMenu, { profileMenu = false }, shape = MaterialTheme.shapes.medium, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Text(
                if (running) "PROFILE (applies on next start)" else "PROFILE",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            profiles.forEach { p ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(p.name, style = MaterialTheme.typography.bodyMedium)
                            Text(p.summary(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    leadingIcon = {
                        if (p.id == row.profile.id) Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary)
                        else Spacer(Modifier.size(24.dp))
                    },
                    onClick = { onAssignProfile(p.id); profileMenu = false },
                )
            }
        }
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.medium, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
            DropdownMenuItem(
                text = { Text("Profile: ${row.profile.name}") },
                leadingIcon = { Icon(Icons.Default.Tune, null) },
                trailingIcon = { Icon(Icons.Default.ChevronRight, null) },
                onClick = { open = false; profileMenu = true },
            )
            if (mirrorAvailable) {
                DropdownMenuItem(
                    text = { Text(if (row.mirroring) "Stop mirroring" else "Mirror screen (scrcpy)") },
                    leadingIcon = { Icon(if (row.mirroring) Icons.Default.StopScreenShare else Icons.Default.ScreenShare, null) },
                    enabled = usable,
                    onClick = { open = false; onToggleMirror() },
                )
            }
            HorizontalDivider()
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
                supportingText = { Text("Also usable as a target in the hlab CLI. Leave empty to use the model name.") },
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
    compact: Boolean,
) {
    val usable = row.device.state.isUsable
    val status = HeadunitTheme.status
    val btnShape = MaterialTheme.shapes.small
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (usable && row.serverStatus == ServerStatus.NOT_RUNNING && row.session !is SessionStatus.Running) {
            if (compact) {
                OutlinedIconButton(onClick = onOpenAndroidAuto, shape = btnShape) { Icon(Icons.Default.DirectionsCar, "Open Android Auto", Modifier.size(18.dp)) }
            } else OutlinedButton(onClick = onOpenAndroidAuto, shape = btnShape) {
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
                if (compact) {
                    FilledIconButton(
                        onClick = onStop, shape = btnShape,
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = status.danger.bg, contentColor = status.danger.fg),
                    ) { Icon(Icons.Default.Stop, "Stop", Modifier.size(20.dp)) }
                } else Button(
                    onClick = onStop,
                    shape = btnShape,
                    colors = ButtonDefaults.buttonColors(containerColor = status.danger.bg, contentColor = status.danger.fg),
                    modifier = Modifier.widthIn(min = 104.dp),
                ) {
                    Icon(Icons.Default.Stop, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Stop")
                }
            }
            is SessionStatus.Starting -> {
                if (!compact) Text(
                    s.step, Modifier.widthIn(max = 220.dp), maxLines = 2,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                if (compact) {
                    OutlinedIconButton(onClick = onStop, shape = btnShape) { Icon(Icons.Default.Close, "Cancel", Modifier.size(20.dp)) }
                } else OutlinedButton(onClick = onStop, shape = btnShape, modifier = Modifier.widthIn(min = 104.dp)) { Text("Cancel") }
            }
            else -> {
                if (compact) {
                    FilledIconButton(onClick = onStart, enabled = usable, shape = btnShape) {
                        Icon(Icons.Default.PlayArrow, "Start", Modifier.size(20.dp))
                    }
                } else Button(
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
