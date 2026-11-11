package com.headunitmanager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.unit.dp
import com.headunitmanager.engine.DeviceManager
import com.headunitmanager.engine.DhuCommands
import com.headunitmanager.model.DeviceRow
import com.headunitmanager.ui.theme.HeadunitTheme
import com.headunitmanager.ui.theme.MonoSmall

/**
 * Drives a running DHU session: day/night, driving state, keys, vehicle sensors,
 * GPX route playback, voice samples and raw console commands.
 */
@Composable
fun ControlPanel(row: DeviceRow, engine: DeviceManager, modifier: Modifier = Modifier, framed: Boolean = true) {
    val serial = row.device.serial
    fun send(cmd: String) = engine.sendAsync(serial, cmd)
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.large

    Column(
        (if (framed) modifier.clip(shape).background(colors.surfaceContainer).border(1.dp, colors.outlineVariant, shape) else modifier)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (framed) Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.SettingsRemote, null, tint = colors.primary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Head unit controls", style = MaterialTheme.typography.titleMedium)
                Text(row.title, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }

        Group("Mode") {
            ButtonGrid(
                listOf(
                    Triple("Day", Icons.Default.LightMode) { send("day") },
                    Triple("Night", Icons.Default.DarkMode) { send("night") },
                    Triple("Drive", Icons.Default.Speed) { send(DhuCommands.drive()) },
                    Triple("Park", Icons.Default.LocalParking) { send(DhuCommands.park()) },
                ),
            )
        }

        Group("Keys") {
            ButtonGrid(
                listOf(
                    Triple("Home", Icons.Default.Home) { send("keycode home") },
                    Triple("Back", Icons.AutoMirrored.Filled.ArrowBack) { send("keycode back") },
                    Triple("Media", Icons.Default.MusicNote) { send("keycode media") },
                    Triple("Maps", Icons.Default.Navigation) { send("keycode navigation") },
                    Triple("Play", Icons.Default.PlayCircle) { send("keycode media_play_pause") },
                    Triple("Next", Icons.Default.SkipNext) { send("keycode media_next") },
                    Triple("Call", Icons.Default.Call) { send("keycode call") },
                    Triple("Shot", Icons.Default.PhotoCamera) { engine.screenshotAsync(serial) },
                ),
            )
        }

        Group("Vehicle", "Needs the matching sensors enabled in the profile; you'll get a warning if one is off.") {
            var speed by remember(serial) { mutableStateOf(0f) }
            LabeledValue("Speed", "${speed.toInt()} km/h")
            Slider(
                speed, { speed = it }, valueRange = 0f..200f,
                onValueChangeFinished = { send(DhuCommands.speedKmh(speed.toDouble())) },
            )
            Text("Gear", style = MaterialTheme.typography.labelLarge)
            var gear by remember(serial) { mutableStateOf<DhuCommands.Gear?>(null) }
            SingleSegment(DhuCommands.Gear.entries.sortedBy { "PRND".indexOf(it.name) }, gear, { it.name }) {
                gear = it; send(DhuCommands.gear(it))
            }
            var fuel by remember(serial) { mutableStateOf(75f) }
            LabeledValue("Fuel / charge", "${fuel.toInt()} %")
            Slider(fuel, { fuel = it }, valueRange = 0f..100f, onValueChangeFinished = { send(DhuCommands.fuel(fuel.toInt())) })
            var brake by remember(serial) { mutableStateOf(true) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Parking brake", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(brake, { brake = it; send(DhuCommands.parkingBrake(it)) })
            }
        }

        Group("Route", "Plays a GPX file: car location + speed via DHU${if (row.device.isEmulator) ", plus this emulator's GPS" else ""}.") {
            var factor by remember(serial) { mutableStateOf(1.0) }
            var loop by remember(serial) { mutableStateOf(false) }
            val route = row.route
            if (route != null) {
                LabeledValue(route.name, "${route.speedKmh.toInt()} km/h · ${route.elapsedSec}/${route.totalSec} s")
                LinearProgressIndicator({ route.fraction.toFloat() }, Modifier.fillMaxWidth())
                OutlinedButton(onClick = { engine.stopRoute(serial) }, shape = MaterialTheme.shapes.small) {
                    Icon(Icons.Default.Stop, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Stop route")
                }
            } else {
                Text("Speed", style = MaterialTheme.typography.labelLarge)
                SingleSegment(listOf(1.0, 5.0, 20.0), factor, { "×${it.toInt()}" }) { factor = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(loop, { loop = it }); Text("Loop", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = { pickFile("Choose a GPX route")?.let { engine.startRouteAsync(serial, it, factor, loop) } },
                        shape = MaterialTheme.shapes.small,
                    ) { Icon(Icons.Default.Route, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Play GPX…") }
                }
            }
        }

        val samples = remember { engine.voiceSamples().map { it.nameWithoutExtension } }
        if (samples.isNotEmpty()) {
            Group("Voice") {
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    samples.forEach { s ->
                        AssistChip(onClick = { engine.micPlayAsync(serial, s) }, label = { Text(s) },
                            leadingIcon = { Icon(Icons.Default.Mic, null, Modifier.size(16.dp)) })
                    }
                }
            }
        }

        Group("Console", "Any DHU command; join several with ;") {
            var cmd by remember(serial) { mutableStateOf("") }
            fun submit() { if (cmd.isNotBlank()) { send(cmd); cmd = "" } }
            OutlinedTextField(
                cmd, { cmd = it }, singleLine = true, shape = MaterialTheme.shapes.small,
                placeholder = { Text("e.g. restrict all; speed 15", style = MonoSmall) },
                textStyle = MonoSmall,
                trailingIcon = { IconButton(onClick = ::submit) { Icon(Icons.AutoMirrored.Filled.Send, "Send") } },
                modifier = Modifier.fillMaxWidth().onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown && it.key == Key.Enter) { submit(); true } else false
                },
            )
        }
    }
}

@Composable
private fun Group(title: String, hint: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
private fun LabeledValue(label: String, value: String) {
    Row {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 1)
        Text(value, style = MonoSmall, color = HeadunitTheme.status.info.fg)
    }
}

/** 4-column grid of compact tonal buttons. */
@Composable
private fun ButtonGrid(items: List<Triple<String, ImageVector, () -> Unit>>) {
    items.chunked(4).forEach { rowItems ->
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            rowItems.forEach { (label, icon, onClick) ->
                FilledTonalButton(
                    onClick = onClick,
                    shape = MaterialTheme.shapes.small,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(icon, null, Modifier.size(18.dp))
                        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
            repeat(4 - rowItems.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> SingleSegment(options: List<T>, selected: T?, label: (T) -> String, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, o ->
            SegmentedButton(
                selected = o == selected, onClick = { onSelect(o) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size), icon = {},
            ) { Text(label(o), maxLines = 1) }
        }
    }
}
