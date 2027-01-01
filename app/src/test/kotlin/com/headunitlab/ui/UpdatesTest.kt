package com.headunitlab.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.*
import com.headunitlab.model.ThemeMode
import com.headunitlab.ui.theme.HeadunitTheme
import com.headunitlab.update.UpdateChecker
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class UpdatesTest {
    private var latest: () -> String = { "1.4.0" }
    private val updates = UpdateChecker("1.3.0", Files.createTempDirectory("hlab-update").toFile()) { latest() }
    private val opened = mutableListOf<String>()
    private var browserWorks = true

    private fun ui(content: @androidx.compose.runtime.Composable () -> Unit, test: ComposeUiTest.() -> Unit) = runComposeUiTest {
        val browser = object : UriHandler {
            override fun openUri(uri: String) { if (browserWorks) opened += uri else throw IllegalArgumentException("no browser") }
        }
        setContent { CompositionLocalProvider(LocalUriHandler provides browser) { HeadunitTheme(ThemeMode.DARK, content) } }
        test()
    }

    @Test
    fun theBannerShowsUntilLater() = ui({ UpdateBanner(updates) }) {
        onNodeWithText("Later").assertDoesNotExist()
        runBlocking { updates.check() }
        onNodeWithText("Headunit Lab 1.4.0 is available").assertExists()
        onNodeWithText("Later").performClick()
        onNodeWithText("Later").assertDoesNotExist()
        latest = { "1.5.0" }
        runBlocking { updates.check() }
        onNodeWithText("Headunit Lab 1.5.0 is available").assertExists()
    }

    @Test
    fun updateOpensTheReleasePage() = ui({ UpdateBanner(updates) }) {
        runBlocking { updates.check() }
        onNodeWithText("Update…").performClick()
        onNodeWithText("Open release page").performClick()
        assertEquals(listOf("https://github.com/m7mdra/HeadunitLab/releases/tag/v1.4.0"), opened)
    }

    @Test
    fun withoutABrowserTheAddressIsShown() {
        browserWorks = false
        ui({ UpdateDialog("1.4.0", "1.3.0", command = null) {} }) {
            onNodeWithText("Open release page").performClick()
            onNodeWithText("https://github.com/m7mdra/HeadunitLab/releases/tag/v1.4.0").assertExists()
        }
    }

    @Test
    fun checkNowGivesTheAnswer() = ui({ CheckForUpdate(updates) }) {
        fun check(expected: String) {
            onNodeWithText("Check now").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(expected).fetchSemanticsNodes().isNotEmpty() }
        }
        check("Version 1.4.0 is available. This is 1.3.0.")
        latest = { "1.3.0" }
        check("Version 1.3.0 is the latest.")
        latest = { throw IOException("offline") }
        check("Couldn't check: offline")
    }
}
