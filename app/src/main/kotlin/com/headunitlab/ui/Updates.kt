package com.headunitlab.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.headunitlab.ui.theme.HeadunitTheme
import com.headunitlab.ui.theme.MonoSmall
import com.headunitlab.update.Releases
import com.headunitlab.update.UpdateChecker
import kotlinx.coroutines.launch
import java.awt.datatransfer.StringSelection
import java.io.IOException

/** Shown above the device list when a newer release is out. "Later" hides it until the next start or release. */
@Composable
fun UpdateBanner(updates: UpdateChecker) {
    val latest by updates.update.collectAsState()
    var later by remember { mutableStateOf<String?>(null) }
    var showHow by remember { mutableStateOf(false) }
    val version = latest?.takeIf { it != later } ?: return
    Banner("Headunit Lab $version is available", HeadunitTheme.status.info, Icons.Default.SystemUpdateAlt) {
        BannerButton("Update…") { showHow = true }
        BannerButton("Later") { later = version }
    }
    if (showHow) UpdateDialog(version, updates.current) { showHow = false }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun UpdateDialog(
    version: String, current: String,
    command: String? = Releases.installCommand("--gui"),
    onDismiss: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val page = Releases.page(version)
    var copied by remember { mutableStateOf(false) }
    var browserFailed by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("Update to $version") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "You have $current. " + if (command != null) "Quit the app, then run this in a terminal:"
                    else "Download the .msi from the release page, quit the app and run it.",
                )
                if (command != null) Row(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(HeadunitTheme.status.terminalBg).padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SelectionContainer(Modifier.weight(1f).padding(vertical = 10.dp)) {
                        Text(command, style = MonoSmall, color = HeadunitTheme.status.terminalFg)
                    }
                    TextButton(onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(StringSelection(command))); copied = true } }) { Text(if (copied) "Copied" else "Copy") }
                }
                if (browserFailed) SelectionContainer { Text(page, style = MonoSmall) }
            }
        },
        confirmButton = {
            Button(onClick = { browserFailed = runCatching { uriHandler.openUri(page) }.isFailure }, shape = MaterialTheme.shapes.small) {
                Text("Open release page")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** "Check now" with its answer, for the settings. */
@Composable
internal fun CheckForUpdate(updates: UpdateChecker) {
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var answer by remember { mutableStateOf("This is version ${updates.current}.") }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(
            onClick = {
                scope.launch {
                    checking = true
                    answer = try {
                        updates.check()?.let { "Version $it is available. This is ${updates.current}." } ?: "Version ${updates.current} is the latest."
                    } catch (e: IOException) {
                        "Couldn't check: ${e.message ?: e::class.simpleName}"
                    }
                    checking = false
                }
            },
            enabled = !checking, shape = MaterialTheme.shapes.small,
        ) { Text("Check now") }
        Text(answer, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    }
}
