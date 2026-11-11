package com.headunitmanager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.headunitmanager.model.*

private val Green = Color(0xFF2E7D32)
private val Amber = Color(0xFFF9A825)
private val Red = Color(0xFFC62828)
private val Grey = Color(0xFF9E9E9E)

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
    modifier: Modifier = Modifier,
) {
    if (rows.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.UsbOff, null, Modifier.size(48.dp), tint = Grey)
                Spacer(Modifier.height(8.dp))
                Text("No adb devices", style = MaterialTheme.typography.titleMedium)
                Text("Connect a phone with USB debugging or start an emulator.", color = Grey)
            }
        }
        return
    }
    LazyColumn(modifier, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
) {
    val d = row.device
    ElevatedCard(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = if (selected) CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        else CardDefaults.elevatedCardColors(),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (d.isEmulator) Icons.Default.DeveloperMode else Icons.Default.PhoneAndroid,
                contentDescription = if (d.isEmulator) "Emulator" else "Device",
                modifier = Modifier.size(32.dp),
            )
            Spacer(Modifier.width(12.dp))

            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(d.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(8.dp))
                    if (d.isEmulator) AssistChip(onClick = {}, label = { Text("Emulator") })
                }
                Text(d.serial, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = Grey)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(adbColor(d.state), "adb: ${d.state.label}")
                    if (d.state.isUsable) StatusDot(serverColor(row.serverStatus), "HU server: ${serverLabel(row.serverStatus)}")
                    SessionLabel(row.session)
                }
            }

            ProfilePicker(row.profile, profiles, enabled = row.session !is SessionStatus.Running, onAssignProfile)
            Spacer(Modifier.width(12.dp))
            Actions(row, onStart, onStop, onFocus, onOpenAndroidAuto)
        }
    }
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
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (usable && row.serverStatus == ServerStatus.NOT_RUNNING && row.session !is SessionStatus.Running) {
            OutlinedButton(onClick = onOpenAndroidAuto) {
                Icon(Icons.Default.DirectionsCar, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Open Android Auto")
            }
        }
        when (val s = row.session) {
            is SessionStatus.Running -> {
                IconButton(onClick = onFocus) { Icon(Icons.AutoMirrored.Filled.OpenInNew, "Show DHU window") }
                Button(onClick = onStop, colors = ButtonDefaults.buttonColors(containerColor = Red)) {
                    Icon(Icons.Default.Stop, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Stop")
                }
            }
            is SessionStatus.Starting -> {
                Button(onClick = {}, enabled = false) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp)); Text(s.step)
                }
            }
            else -> {
                Button(onClick = onStart, enabled = usable) {
                    Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Start")
                }
            }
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
    Box {
        OutlinedButton(onClick = { open = true }, enabled = enabled) {
            Icon(Icons.Default.DirectionsCar, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(current.name, maxLines = 1)
            Icon(Icons.Default.ArrowDropDown, null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            profiles.forEach { p ->
                DropdownMenuItem(
                    text = { Text(p.name) },
                    leadingIcon = { if (p.id == current.id) Icon(Icons.Default.Check, null) },
                    onClick = { onPick(p.id); open = false },
                )
            }
        }
    }
}

@Composable
private fun StatusDot(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(5.dp))
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SessionLabel(s: SessionStatus) {
    when (s) {
        is SessionStatus.Running -> StatusDot(Green, "DHU running · port ${s.localPort} · pid ${s.pid}")
        is SessionStatus.Failed -> Text(s.message, color = Red, style = MaterialTheme.typography.bodySmall, maxLines = 2)
        else -> {}
    }
}

private fun adbColor(s: AdbState) = when (s) {
    AdbState.DEVICE -> Green
    AdbState.UNAUTHORIZED, AdbState.AUTHORIZING, AdbState.CONNECTING -> Amber
    AdbState.OFFLINE, AdbState.NO_PERMISSIONS -> Red
    else -> Grey
}

private fun serverColor(s: ServerStatus) = when (s) {
    ServerStatus.RUNNING -> Green
    ServerStatus.NOT_RUNNING -> Red
    ServerStatus.UNKNOWN -> Grey
}

private fun serverLabel(s: ServerStatus) = when (s) {
    ServerStatus.RUNNING -> "running"
    ServerStatus.NOT_RUNNING -> "not running"
    ServerStatus.UNKNOWN -> "unknown"
}
