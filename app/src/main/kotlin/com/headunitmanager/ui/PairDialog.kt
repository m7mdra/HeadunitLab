package com.headunitmanager.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.headunitmanager.adb.MdnsService
import com.headunitmanager.engine.ActionResult
import com.headunitmanager.engine.DeviceManager
import com.headunitmanager.ui.theme.HeadunitTheme
import com.headunitmanager.ui.theme.MonoSmall
import kotlinx.coroutines.launch

/** Android 11+ wireless debugging: discover, pair with a code, connect. */
@Composable
fun PairDialog(engine: DeviceManager, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var services by remember { mutableStateOf<List<MdnsService>>(emptyList()) }
    var scanning by remember { mutableStateOf(false) }
    var pairAddress by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var connectAddress by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<ActionResult?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun scan() = scope.launch { scanning = true; services = engine.discover(); scanning = false }
    fun run(block: suspend () -> ActionResult) = scope.launch { busy = true; result = block(); busy = false }
    LaunchedEffect(Unit) { scan() }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("Wireless debugging") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        text = {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "On the phone: Developer options → Wireless debugging → Pair device with pairing code. " +
                        "Phone and computer must be on the same network.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("Found on the network")
                    Spacer(Modifier.weight(1f))
                    if (scanning) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    IconButton(onClick = { scan() }) { Icon(Icons.Default.Refresh, "Rescan") }
                }
                if (services.isEmpty() && !scanning) {
                    Text("Nothing found. You can still type the address below.", style = MaterialTheme.typography.bodySmall)
                }
                services.forEach { s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusPill(
                            if (s.isPairing) "pairing" else "connect",
                            if (s.isPairing) HeadunitTheme.status.warning else HeadunitTheme.status.info,
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.address, style = MonoSmall)
                            Text(s.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { if (s.isPairing) pairAddress = s.address else connectAddress = s.address }) { Text("Use") }
                    }
                }

                SectionTitle("1 · Pair")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(pairAddress, { pairAddress = it }, label = { Text("IP:port") }, singleLine = true,
                        shape = MaterialTheme.shapes.small, modifier = Modifier.weight(1f))
                    OutlinedTextField(code, { code = it.filter(Char::isDigit).take(6) }, label = { Text("Code") }, singleLine = true,
                        shape = MaterialTheme.shapes.small, modifier = Modifier.width(120.dp))
                    Button(
                        onClick = { run { engine.pair(pairAddress, code) } },
                        enabled = !busy && pairAddress.isNotBlank() && code.length == 6, shape = MaterialTheme.shapes.small,
                    ) { Text("Pair") }
                }

                SectionTitle("2 · Connect")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(connectAddress, { connectAddress = it }, label = { Text("IP:port (from the Wireless debugging screen)") },
                        singleLine = true, shape = MaterialTheme.shapes.small, modifier = Modifier.weight(1f))
                    Button(
                        onClick = { run { engine.connect(connectAddress) } },
                        enabled = !busy && connectAddress.isNotBlank(), shape = MaterialTheme.shapes.small,
                    ) { Icon(Icons.Default.Link, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Connect") }
                }

                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                result?.let { r ->
                    val tone = if (r.ok) HeadunitTheme.status.success else HeadunitTheme.status.danger
                    Text(r.message, color = tone.fg, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
    )
}
