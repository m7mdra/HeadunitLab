package com.headunitmanager.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.headunitmanager.ui.theme.Tone

/** Small rounded status pill with a leading dot, e.g. ● Online. */
@Composable
fun StatusPill(text: String, tone: Tone, pulsing: Boolean = false, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(tone.bg)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (pulsing) PulsingDot(tone.fg, 7.dp) else Dot(tone.fg, 7.dp)
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = tone.fg, maxLines = 1)
    }
}

/** Tag without a dot, e.g. EMULATOR. */
@Composable
fun Tag(text: String, tone: Tone) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = tone.fg,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(tone.bg)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
fun Dot(color: Color, size: Dp) {
    Box(Modifier.size(size).clip(CircleShape).background(color))
}

@Composable
fun PulsingDot(color: Color, size: Dp) {
    val t = rememberInfiniteTransition(label = "pulse")
    val s by t.animateFloat(1f, 2.4f, infiniteRepeatable(tween(1200, easing = FastOutSlowInEasing)), label = "s")
    val a by t.animateFloat(0.55f, 0f, infiniteRepeatable(tween(1200, easing = FastOutSlowInEasing)), label = "a")
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Box(Modifier.size(size).scale(s).alpha(a).clip(CircleShape).background(color))
        Dot(color, size)
    }
}

/** Rounded-square icon tile used for device avatars and the app logo. */
@Composable
fun IconTile(icon: ImageVector, bg: Brush, tint: Color, size: Dp = 44.dp, iconSize: Dp = 22.dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(iconSize))
    }
}

@Composable
fun brandGradient(): Brush = Brush.linearGradient(
    listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary),
)
