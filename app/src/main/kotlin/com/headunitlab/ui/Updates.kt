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
import com.headunitlab.AppUpdate
import com.headunitlab.ui.theme.HeadunitTheme
import com.headunitlab.ui.theme.MonoSmall
import com.headunitlab.update.Releases
import com.headunitlab.update.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.awt.datatransfer.StringSelection
import java.io.File
import java.io.IOException

/** Shown above the device list when a newer release is out. "Later" hides it until the next start or release. */
@Composable
fun UpdateBanner(updates: UpdateChecker, appUpdate: AppUpdate, quit: () -> Unit) {
    val latest by updates.update.collectAsState()
    var later by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf(false) }
    val version = latest?.takeIf { it != later } ?: return
    Banner("Headunit Lab $version is available", HeadunitTheme.status.info, Icons.Default.SystemUpdateAlt) {
        BannerButton("Update…") { open = true }
        BannerButton("Later") { later = version }
    }
    if (open) UpdateDialog(version, updates.current, appUpdate, quit) { open = false }
}

/** Updates the app where it can do that itself; elsewhere it tells how. Closing it cancels a download. */
@Composable
internal fun UpdateDialog(version: String, current: String, appUpdate: AppUpdate, quit: () -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var progress by remember { mutableStateOf<Double?>(null) }
    var downloaded by remember { mutableStateOf<File?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) { onDispose { downloaded?.deleteRecursively() } }

    fun download() = scope.launch {
        error = null
        progress = 0.0
        try {
            downloaded = runInterruptible(Dispatchers.IO) { appUpdate.download(version) { progress = it } }
        } catch (e: IOException) {
            error = "Couldn't download the update: ${e.message ?: e::class.simpleName}"
        }
        progress = null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("Update to $version") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("You have $current. " + when {
                    downloaded != null -> "The app restarts to finish the update, and running head units stop."
                    progress != null -> "Downloading…"
                    appUpdate.possible -> "The app downloads the new version and restarts."
                    appUpdate.command != null -> "Quit the app, then run this in a terminal:"
                    else -> "Download the .msi from the release page, quit the app and run it."
                })
                progress?.let { LinearProgressIndicator({ it.toFloat() }, Modifier.fillMaxWidth()) }
                if (!appUpdate.possible) appUpdate.command?.let { CommandToCopy(it) }
                error?.let { Text(it, color = HeadunitTheme.status.danger.fg) }
            }
        },
        confirmButton = {
            val files = downloaded
            if (files != null) Button(onClick = { downloaded = null; appUpdate.installAfterExit(files); quit() }, shape = MaterialTheme.shapes.small) { Text("Restart now") }
            else if (appUpdate.possible) Button(onClick = { download() }, enabled = progress == null, shape = MaterialTheme.shapes.small) { Text("Update") }
        },
        dismissButton = {
            TextButton(onClick = {
                val page = Releases.page(version)
                if (runCatching { uriHandler.openUri(page) }.isFailure) error = "No browser found. The address is $page"
            }) { Text("Release page") }
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun CommandToCopy(command: String) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(HeadunitTheme.status.terminalBg).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SelectionContainer(Modifier.weight(1f).padding(vertical = 10.dp)) { Text(command, style = MonoSmall, color = HeadunitTheme.status.terminalFg) }
        TextButton(onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(StringSelection(command))); copied = true } }) { Text(if (copied) "Copied" else "Copy") }
    }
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
