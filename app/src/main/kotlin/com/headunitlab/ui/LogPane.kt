package com.headunitlab.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.headunitlab.engine.LogBuffer
import com.headunitlab.ui.theme.HeadunitTheme
import com.headunitlab.ui.theme.MonoSmall
import com.headunitlab.ui.theme.StatusColors

/** Terminal-style, collapsible log pane. Dark in both themes. */
@Composable
fun LogPane(
    title: String,
    log: LogBuffer,
    tabs: List<String> = emptyList(),
    selectedTab: Int = 0,
    onTab: (Int) -> Unit = {},
    expanded: Boolean,
    onToggle: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = HeadunitTheme.status
    val shape = MaterialTheme.shapes.large
    val lines = log.lines
    val listState = rememberLazyListState()
    // Follow new lines until the user scrolls up, and again once they are back at the end.
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling -> if (!scrolling) follow = !listState.canScrollForward }
    }
    LaunchedEffect(lines.isEmpty()) { if (lines.isEmpty()) follow = true }
    LaunchedEffect(log.total, expanded, selectedTab) {
        if (expanded && follow && lines.isNotEmpty()) listState.scrollToItem(lines.lastIndex)
    }
    val chevron by animateFloatAsState(if (expanded) 0f else 180f, label = "chevron")

    Column(
        modifier
            .clip(shape)
            .background(c.terminalBg)
            .border(1.dp, c.terminalDim.copy(alpha = 0.25f), shape),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Terminal, null, Modifier.size(16.dp), tint = c.terminalAccent)
            Spacer(Modifier.width(8.dp))
            Text("Log", style = MaterialTheme.typography.labelLarge, color = c.terminalFg)
            Spacer(Modifier.width(8.dp))
            Text(title, style = MonoSmall, color = c.terminalDim, maxLines = 1)
            tabs.forEachIndexed { i, t ->
                Spacer(Modifier.width(8.dp))
                val sel = i == selectedTab
                Text(
                    t, style = MaterialTheme.typography.labelMedium,
                    color = if (sel) c.terminalBg else c.terminalDim,
                    modifier = Modifier.clip(MaterialTheme.shapes.extraSmall)
                        .background(if (sel) c.terminalAccent else c.terminalDim.copy(alpha = 0.15f))
                        .clickable { onTab(i) }
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                "${lines.size}",
                style = MaterialTheme.typography.labelSmall,
                color = c.terminalDim,
                modifier = Modifier.clip(MaterialTheme.shapes.extraSmall)
                    .background(c.terminalDim.copy(alpha = 0.18f)).padding(horizontal = 6.dp, vertical = 1.dp),
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onClear, colors = ButtonDefaults.textButtonColors(contentColor = c.terminalDim)) {
                Text("Clear")
            }
            IconButton(onClick = onToggle) {
                Icon(Icons.Default.ExpandMore, if (expanded) "Collapse" else "Expand",
                    Modifier.rotate(chevron), tint = c.terminalDim)
            }
        }
        AnimatedVisibility(expanded) {
            Box(Modifier.fillMaxWidth().height(150.dp)) {
                if (lines.isEmpty()) {
                    Text(
                        "No output yet.",
                        style = MonoSmall, color = c.terminalDim,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
                SelectionContainer {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 12.dp),
                    ) {
                        // Numbered from the start of the log, so the view stays put when old lines drop off.
                        val first = log.total - lines.size
                        itemsIndexed(lines, key = { i, _ -> first + i }) { _, line -> LogLine(line, c) }
                    }
                }
            }
        }
    }
}

private val appTime = Regex("^\\d\\d:\\d\\d:\\d\\d {2}$")
private val ws = Regex("\\s+")

@Composable
private fun LogLine(line: String, c: StatusColors) {
    // App lines: "HH:mm:ss  message". Logcat lines: "MM-DD HH:MM:SS.mmm  PID  TID L Tag: msg".
    val appLine = appTime.matches(line.take(10))
    val time = if (appLine) line.take(8) else ""
    val msg = if (appLine) line.drop(10) else line
    val level = if (appLine) null else line.trimStart().split(ws, limit = 6).getOrNull(4)
    val msgColor = when {
        msg.startsWith("$ ") || msg.startsWith("> ") -> c.terminalAccent
        msg.startsWith("ERROR") || msg.contains("exited with code") && !msg.endsWith("code 0") -> c.terminalError
        level == "E" || level == "F" -> c.terminalError
        level == "W" -> HeadunitTheme.status.warning.fg
        else -> c.terminalFg
    }
    Text(
        buildAnnotatedString {
            if (time.isNotEmpty()) {
                withStyle(SpanStyle(color = c.terminalDim)) { append(time) }
                append("  ")
            }
            withStyle(SpanStyle(color = msgColor)) { append(msg) }
        },
        style = MonoSmall,
    )
}
