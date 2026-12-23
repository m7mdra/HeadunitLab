package com.headunitlab.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import com.headunitlab.engine.LogBuffer
import com.headunitlab.model.ThemeMode
import com.headunitlab.ui.theme.HeadunitTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class LogPaneTest {
    private fun filled(n: Int) = LogBuffer((1..n).map { "line $it" }, n.toLong())
    private var log by mutableStateOf(LogBuffer())

    private fun pane(start: LogBuffer, test: ComposeUiTest.() -> Unit) = runComposeUiTest {
        log = start
        setContent {
            HeadunitTheme(ThemeMode.DARK) { LogPane(title = "", log = log, expanded = true, onToggle = {}, onClear = {}) }
        }
        waitForIdle()
        test()
    }

    private fun ComposeUiTest.wheel(delta: Float) {
        onNode(hasScrollToIndexAction()).performMouseInput { moveTo(center); scroll(delta) }
        waitForIdle()
    }

    private fun ComposeUiTest.visibleLines() =
        onAllNodes(hasText("line ", substring = true)).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].single().text }

    @Test
    fun followsNewLines() {
        for (size in listOf(100, LogBuffer.MAX_LINES)) pane(filled(size)) {
            onNodeWithText("line $size").assertIsDisplayed()
            repeat(30) { log += "new $it" }
            onNodeWithText("new 29").assertIsDisplayed()
        }
    }

    @Test
    fun followsAgainAfterClear() = pane(filled(100)) {
        wheel(-20f)
        log = log.cleared()
        waitForIdle()
        repeat(40) { log += "new $it" }
        onNodeWithText("new 39").assertIsDisplayed()
    }

    @Test
    fun staysWhereTheUserScrolledTo() {
        for (size in listOf(100, LogBuffer.MAX_LINES)) pane(filled(size)) {
            wheel(-20f)
            val before = visibleLines()
            assertFalse("line $size" in before)
            repeat(5) { log += "new $it" }
            waitForIdle()
            assertEquals(before, visibleLines(), "with $size lines")

            wheel(5000f)
            log += "newest"
            onNodeWithText("newest").assertIsDisplayed()
        }
    }
}
