package com.headunitmanager.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.headunitmanager.ui.theme.HeadunitTheme
import com.headunitmanager.ui.theme.MonoSmall
import com.headunitmanager.ui.theme.StatusColors

/** Terminal-style, collapsible log pane. Dark in both themes. */
@Composable
fun LogPane(
    title: String,
    lines: List<String>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = HeadunitTheme.status
    val shape = MaterialTheme.shapes.large
    val listState = rememberLazyListState()
    LaunchedEffect(lines.size, expanded) {
        if (expanded && lines.isNotEmpty()) listState.scrollToItem(lines.lastIndex)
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
                        items(lines) { line -> LogLine(line, c) }
                    }
                }
            }
        }
    }
}

@Composable
private fun LogLine(line: String, c: StatusColors) {
    // Lines look like "HH:mm:ss  message".
    val time = line.take(8)
    val msg = line.drop(10)
    val msgColor = when {
        msg.startsWith("$ ") -> c.terminalAccent
        msg.startsWith("ERROR") || msg.contains("exited with code") && !msg.endsWith("code 0") -> c.terminalError
        else -> c.terminalFg
    }
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = c.terminalDim)) { append(time) }
            append("  ")
            withStyle(SpanStyle(color = msgColor)) { append(msg) }
        },
        style = MonoSmall,
    )
}
