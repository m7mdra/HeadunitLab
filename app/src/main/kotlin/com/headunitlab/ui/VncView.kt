package com.headunitlab.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.headunitlab.model.VncEndpoint
import com.headunitlab.vnc.RfbClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** One finished framebuffer update. Compared by identity, so each update counts as a new one. */
private class Frame(val client: RfbClient)

/**
 * Shows an embedded DHU's screen (VNC) and forwards mouse, wheel and keyboard input to it.
 * The picture keeps DHU's aspect ratio; clicks are mapped back to DHU pixels.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun VncView(
    endpoint: VncEndpoint,
    modifier: Modifier = Modifier,
    /** How long to keep trying to connect before showing an error with a Retry button. */
    giveUpAfter: Duration = 30.seconds,
    /** Connects a new client or throws. Blocks, so it runs off the UI thread. */
    connect: (RfbClient) -> Unit = { it.connect() },
) {
    var client by remember(endpoint) { mutableStateOf<RfbClient?>(null) }
    var image by remember(endpoint) { mutableStateOf<ImageBitmap?>(null) }
    var problem by remember(endpoint) { mutableStateOf<String?>(null) }
    var retries by remember(endpoint) { mutableStateOf(0) }
    val frames = remember(endpoint) { MutableStateFlow<Frame?>(null) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    val focus = remember { FocusRequester() }

    // Connect (the container's VNC server may need a moment), reconnecting if the stream drops.
    LaunchedEffect(endpoint, retries) {
        problem = null
        var giveUp = TimeSource.Monotonic.markNow() + giveUpAfter
        while (giveUp.hasNotPassedNow()) {
            val c = RfbClient(endpoint.host, endpoint.port, endpoint.password, onFrame = { frames.value = Frame(it) })
            try {
                if (withContext(Dispatchers.IO) { runCatching { connect(c) }.isSuccess }) {
                    client = c
                    while (c.isOpen) delay(300)
                    giveUp = TimeSource.Monotonic.markNow() + giveUpAfter
                }
            } finally {
                client = null
                c.close()
            }
            delay(500)
        }
        problem = "Can't reach the DHU container's screen"
    }

    // Turn framebuffer updates into images, at most as fast as we can draw them.
    LaunchedEffect(endpoint) {
        frames.collect { frame -> // StateFlow: already conflated, intermediate frames are skipped
            // The frame brings its own client: the first one can arrive before `client` is set.
            if (frame != null) image = withContext(Dispatchers.Default) { snapshot(frame.client) }
        }
    }

    LaunchedEffect(Unit) { focus.requestFocus() }

    val fb = client
    // Where the picture is drawn inside the view (fit + centred), shared by drawing and input mapping.
    val placement = remember(viewSize, fb?.width, fb?.height) {
        if (fb == null || fb.width == 0 || viewSize == IntSize.Zero) null
        else {
            val scale = min(viewSize.width.toFloat() / fb.width, viewSize.height.toFloat() / fb.height)
            val w = (fb.width * scale).roundToInt(); val h = (fb.height * scale).roundToInt()
            Triple(scale, IntOffset((viewSize.width - w) / 2, (viewSize.height - h) / 2), IntSize(w, h))
        }
    }
    fun toFb(p: Offset): Pair<Int, Int>? {
        val (scale, off, _) = placement ?: return null
        return ((p.x - off.x) / scale).toInt() to ((p.y - off.y) / scale).toInt()
    }

    val pressedKeys = remember { mutableMapOf<Key, Int>() }
    /** The key-up of a held key goes wherever the focus went, so DHU gets it from here. */
    fun releaseKeys() {
        pressedKeys.values.forEach { client?.key(it, false) }
        pressedKeys.clear()
    }
    // The view keeps its focus while another window is in front, so onFocusChanged alone doesn't cover this.
    val window = LocalWindowInfo.current
    LaunchedEffect(endpoint, window) {
        snapshotFlow { window.isWindowFocused }.collect { focused -> if (!focused) releaseKeys() }
    }

    Box(
        modifier
            .background(Color.Black)
            .onSizeChanged { viewSize = it }
            .focusRequester(focus)
            .onFocusChanged { if (!it.isFocused) releaseKeys() }
            .focusable()
            .onPointerEvent(PointerEventType.Press) { focus.requestFocus(); sendPointer(fb, it.changes.first().position, it.buttons.mask(), ::toFb) }
            .onPointerEvent(PointerEventType.Release) { sendPointer(fb, it.changes.first().position, it.buttons.mask(), ::toFb) }
            .onPointerEvent(PointerEventType.Move) { sendPointer(fb, it.changes.first().position, it.buttons.mask(), ::toFb) }
            .onPointerEvent(PointerEventType.Scroll) { e ->
                val pos = e.changes.first().position
                val dy = e.changes.first().scrollDelta.y
                val wheel = if (dy < 0) 8 else 16 // X11 wheel up / down buttons
                if (dy != 0f) {
                    sendPointer(fb, pos, e.buttons.mask() or wheel, ::toFb)
                    sendPointer(fb, pos, e.buttons.mask(), ::toFb)
                }
            }
            .onPreviewKeyEvent { e ->
                val c = fb ?: return@onPreviewKeyEvent false
                when (e.type) {
                    KeyEventType.KeyDown -> {
                        val sym = keysym(e) ?: return@onPreviewKeyEvent false
                        pressedKeys[e.key] = sym; c.key(sym, true); true
                    }
                    KeyEventType.KeyUp -> {
                        val sym = pressedKeys.remove(e.key) ?: keysym(e) ?: return@onPreviewKeyEvent false
                        c.key(sym, false); true
                    }
                    else -> false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val img = image
        if (img != null && placement != null) {
            Canvas(Modifier.fillMaxSize()) {
                val (_, off, size) = placement
                drawImage(img, dstOffset = off, dstSize = size, filterQuality = FilterQuality.Medium)
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (problem == null) CircularProgressIndicator(Modifier.size(28.dp), color = Color.White, strokeWidth = 3.dp)
                Spacer(Modifier.height(10.dp))
                Text(problem ?: "Connecting to the head unit…", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium)
                if (problem != null) {
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = { retries++; focus.requestFocus() }, shape = MaterialTheme.shapes.small) { Text("Retry") }
                }
            }
        }
    }
}

private fun snapshot(c: RfbClient): ImageBitmap {
    val w = c.width; val h = c.height
    val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
    val dst = (img.raster.dataBuffer as DataBufferInt).data
    val src = c.pixels
    System.arraycopy(src, 0, dst, 0, min(src.size, dst.size))
    return img.toComposeImageBitmap()
}

private fun androidx.compose.ui.input.pointer.PointerButtons.mask(): Int =
    (if (isPrimaryPressed) 1 else 0) or (if (isTertiaryPressed) 2 else 0) or (if (isSecondaryPressed) 4 else 0)

private fun sendPointer(c: RfbClient?, p: Offset, buttons: Int, toFb: (Offset) -> Pair<Int, Int>?) {
    c ?: return
    val (x, y) = toFb(p) ?: return
    c.pointer(x, y, buttons)
}

/** Compose key → X11 keysym. Printable keys use their character; DHU's shortcuts are mostly these. */
@OptIn(ExperimentalComposeUiApi::class)
private fun keysym(e: KeyEvent): Int? = when (e.key) {
    Key.Enter, Key.NumPadEnter -> 0xff0d
    Key.Backspace -> 0xff08
    Key.Escape -> 0xff1b
    Key.Tab -> 0xff09
    Key.DirectionLeft -> 0xff51
    Key.DirectionUp -> 0xff52
    Key.DirectionRight -> 0xff53
    Key.DirectionDown -> 0xff54
    Key.ShiftLeft -> 0xffe1
    Key.ShiftRight -> 0xffe2
    Key.CtrlLeft -> 0xffe3
    Key.CtrlRight -> 0xffe4
    Key.AltLeft -> 0xffe9
    Key.AltRight -> 0xffea
    Key.Delete -> 0xffff
    Key.Home -> 0xff50
    Key.MoveEnd -> 0xff57
    Key.Spacebar -> 0x20
    else -> e.utf16CodePoint.takeIf { it in 0x20..0xff }
        ?: ((e.nativeKeyEvent as? java.awt.event.KeyEvent)?.keyChar?.code?.takeIf { it in 0x20..0xff })
}
