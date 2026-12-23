package com.headunitlab.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.headunitlab.model.ThemeMode
import com.headunitlab.ui.theme.HeadunitTheme
import com.headunitlab.vnc.RfbClient
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalTestApi::class)
class VncViewTest {
    private val server = FakeVncServer(rgb = 0x2060C0)
    private val otherView = FocusRequester()
    private var shown by mutableStateOf(true)
    private val window = object : WindowInfo {
        override var isWindowFocused by mutableStateOf(true)
    }

    @AfterTest fun stop() = server.close()

    private fun ComposeUiTest.show(giveUpAfter: Duration = 30.seconds, connect: (RfbClient) -> Unit = { it.connect() }) = setContent {
        CompositionLocalProvider(LocalWindowInfo provides window) {
            HeadunitTheme(ThemeMode.DARK) {
                Column {
                    Box(Modifier.size(10.dp).focusRequester(otherView).focusable())
                    if (shown) VncView(server.endpoint, Modifier.fillMaxSize().testTag("view"), giveUpAfter, connect)
                }
            }
        }
    }

    private fun ComposeUiTest.waitFor(what: String, condition: () -> Boolean) = waitUntil(what, 5000, condition)

    private fun ComposeUiTest.waitForPicture() = waitFor("the server's picture") {
        val pixels = onNodeWithTag("view").captureToImage().toPixelMap()
        pixels[pixels.width / 2, pixels.height / 2] == Color(0xFF2060C0)
    }

    private fun ComposeUiTest.holdAltAndCtrl() {
        onNodeWithTag("view").performKeyInput { keyDown(Key.AltLeft); keyDown(Key.CtrlLeft) }
        waitFor("both keys down") { server.keys.size == 2 }
        assertEquals(listOf(ALT to true, CTRL to true), server.keys.toList())
    }

    private fun ComposeUiTest.assertKeysReleased() {
        waitFor("both keys up") { server.keys.size == 4 }
        assertEquals(setOf(ALT to false, CTRL to false), server.keys.drop(2).toSet())
    }

    @Test
    fun firstFrameIsShownWhenItArrivesBeforeConnectReturns() = runComposeUiTest {
        show(connect = { it.connect(); server.frameRead.await(5, TimeUnit.SECONDS) })
        waitForPicture()
        onAllNodesWithText("Connecting", substring = true).assertCountEquals(0)
    }

    @Test
    fun heldKeysAreReleasedWhenAnotherViewTakesTheFocus() = runComposeUiTest {
        show()
        waitForPicture()
        holdAltAndCtrl()
        runOnIdle { otherView.requestFocus() }
        assertKeysReleased()
    }

    @Test
    fun heldKeysAreReleasedWhenTheWindowLosesTheFocus() = runComposeUiTest {
        show()
        waitForPicture()
        holdAltAndCtrl()
        window.isWindowFocused = false
        assertKeysReleased()
    }

    @Test
    fun retryConnectsAfterGivingUp() = runComposeUiTest {
        server.refusing = true
        show(giveUpAfter = 100.milliseconds)
        waitFor("the Retry button") { onAllNodesWithText("Retry").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Can't reach the DHU container's screen").assertExists()

        server.refusing = false
        onNodeWithText("Retry").performClick()
        waitForPicture()
        onAllNodesWithText("Retry").assertCountEquals(0)
        holdAltAndCtrl() // the view has the keyboard again
    }

    @Test
    fun reconnectsWhenTheStreamDrops() = runComposeUiTest {
        show()
        waitForPicture()
        server.dropConnections()
        waitFor("a second connection") { server.served.get() == 2 }
        waitForPicture()
    }

    @Test
    fun closingTheViewClosesItsConnection() = runComposeUiTest {
        show()
        waitForPicture()
        shown = false
        waitFor("the connection to end") { server.ended.get() == 1 }
    }

    @Test
    fun closingTheViewWhileItConnectsClosesTheConnection() = runComposeUiTest {
        val closed = CountDownLatch(1)
        show(connect = { it.connect(); closed.await(5, TimeUnit.SECONDS) })
        waitFor("a connection") { server.served.get() == 1 }
        shown = false
        waitForIdle()
        closed.countDown()
        waitFor("the connection to end") { server.ended.get() == 1 }
    }

    private companion object {
        const val ALT = 0xffe9
        const val CTRL = 0xffe3
    }
}
