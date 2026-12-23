package com.headunitlab.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import com.headunitlab.model.DhuConfig
import com.headunitlab.model.HeadunitProfile
import com.headunitlab.model.PersistedState
import com.headunitlab.model.ThemeMode
import com.headunitlab.ui.theme.HeadunitTheme
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ProfilesDialogTest {
    private val default = HeadunitProfile.default()
    private val car = HeadunitProfile(id = "car", name = "Car", dhu = DhuConfig(dpi = 160))

    private var state by mutableStateOf(
        PersistedState(
            profiles = listOf(default, car),
            assignments = mapOf("phone-1" to "car", "phone-2" to "car", "phone-3" to "default"),
            aliases = mapOf("phone-1" to "Test phone"),
        ),
    )
    private var closed by mutableStateOf(false)
    private var pickedFile: File? = null

    private fun profile(id: String) = state.profiles.first { it.id == id }

    private fun save(p: HeadunitProfile) {
        val known = state.profiles.any { it.id == p.id }
        state = state.copy(profiles = if (known) state.profiles.map { if (it.id == p.id) p else it } else state.profiles + p)
    }

    private fun dialog(test: ComposeUiTest.() -> Unit) = runComposeUiTest {
        setContent {
            HeadunitTheme(ThemeMode.DARK) {
                if (!closed) ProfilesDialog(
                    profiles = state.profiles,
                    onSave = ::save,
                    onDelete = { id -> state = state.copy(profiles = state.profiles.filterNot { it.id == id }) },
                    devicesUsing = { state.devicesUsing(it) },
                    previewCommand = { "dhu" },
                    onDismiss = { closed = true },
                    chooseFile = { pickedFile?.path },
                )
            }
        }
        test()
    }

    private fun ComposeUiTest.nameField() = onNode(hasSetTextAction() and hasText("Profile name"))
    private fun ComposeUiTest.inList(name: String) = onNode(hasClickAction() and hasText(name) and !hasSetTextAction())
    private fun ComposeUiTest.promptButton(text: String) = onNode(hasClickAction() and hasText(text) and hasAnyAncestor(isDialog()) and hasNoEditor())
    private fun ComposeUiTest.pressEscape() = onAllNodes(isRoot()).onLast().performKeyInput { pressKey(Key.Escape) }

    /** The editor's dialog also has a Save button; the prompt's own nodes sit in a dialog without the editor. */
    private fun hasNoEditor() = !hasAnyAncestor(isDialog() and hasAnyDescendant(hasText("COMMAND PREVIEW")))

    private fun ComposeUiTest.renameTo(name: String) = nameField().performTextReplacement(name)

    private fun ComposeUiTest.assertPrompt(shown: Boolean = true) =
        onAllNodesWithText("Unsaved changes").assertCountEquals(if (shown) 1 else 0)

    /** The ways out of the profile being edited, and what tells that each one happened. */
    private val exits: Map<String, Pair<ComposeUiTest.() -> Unit, () -> Boolean>> = mapOf(
        "New profile" to Pair({ onNode(hasClickAction() and hasText("New profile")).performClick() }, { state.profiles.any { it.name == "New profile" } }),
        "Close" to Pair({ onNodeWithContentDescription("Close").performClick() }, { closed }),
        "Escape" to Pair({ pressEscape() }, { closed }),
    )

    private fun reset() { state = state.copy(profiles = listOf(default, car)); closed = false }

    @Test
    fun choosingAnotherProfileAsksAboutUnsavedChanges() = dialog {
        renameTo("Bench")
        inList("Car").performClick()
        assertPrompt()

        promptButton("Cancel").performClick()
        assertPrompt(shown = false)
        nameField().assert(hasText("Bench"))
        assertEquals("Default", profile("default").name)

        inList("Car").performClick()
        promptButton("Save").performClick()
        assertEquals("Bench", profile("default").name)
        nameField().assert(hasText("Car"))

        renameTo("Van")
        inList("Bench").performClick()
        promptButton("Discard").performClick()
        nameField().assert(hasText("Bench"))
        assertEquals("Car", profile("car").name)
    }

    @Test
    fun everyWayOutAsksAboutUnsavedChanges() = exits.forEach { (name, exit) ->
        val (leave, happened) = exit
        reset()
        dialog {
            renameTo("Bench")
            leave()
            assertPrompt()
            assertFalse(happened(), "$name went ahead without an answer")

            promptButton("Cancel").performClick()
            nameField().assert(hasText("Bench"))
            assertFalse(happened(), "$name went ahead after Cancel")

            leave()
            promptButton("Discard").performClick()
            waitForIdle()
            assertTrue(happened(), "$name didn't go ahead after Discard")
            assertEquals("Default", profile("default").name)
        }
        reset()
        dialog {
            renameTo("Bench")
            leave()
            promptButton("Save").performClick()
            waitForIdle()
            assertTrue(happened(), "$name didn't go ahead after Save")
            assertEquals("Bench", profile("default").name)
        }
    }

    @Test
    fun nothingIsAskedWithoutChanges() = exits.forEach { (name, exit) ->
        val (leave, happened) = exit
        reset()
        dialog {
            leave()
            waitForIdle()
            assertPrompt(shown = false)
            assertTrue(happened(), "$name didn't go ahead")
        }
    }

    @Test
    fun escapeInThePromptKeepsEditing() = dialog {
        renameTo("Bench")
        pressEscape()
        assertPrompt()
        pressEscape()
        assertPrompt(shown = false)
        assertFalse(closed)
        nameField().assert(hasText("Bench"))
    }

    @Test
    fun invalidDraftCantBeSavedOrDuplicated() = dialog {
        renameTo("")
        onNode(hasClickAction() and hasText("Duplicate")).assertIsNotEnabled()
        inList("Car").performClick()
        promptButton("Save").assertIsNotEnabled()
        promptButton("Discard").performClick()
        nameField().assert(hasText("Car"))
        assertEquals("Default", profile("default").name)
    }

    @Test
    fun duplicateCopiesUnsavedEdits() = dialog {
        inList("Car").performClick()
        renameTo("Van")
        onNode(hasClickAction() and hasText("Duplicate")).performClick()

        assertPrompt(shown = false)
        nameField().assert(hasText("Van copy"))
        val copy = state.profiles.last()
        assertEquals("Van copy", copy.name)
        assertEquals(car.dhu, copy.dhu)
        assertEquals(car, profile("car"))
    }

    @Test
    fun deleteAsksAndNamesTheDevices() = dialog {
        inList("Car").performClick()
        onNodeWithContentDescription("Delete profile").performClick()
        onNode(hasText("Delete \"Car\"?")).assertExists()
        onNode(hasText("Test phone, phone-2", substring = true)).assertExists()
        assertEquals(car, profile("car"))

        promptButton("Cancel").performClick()
        assertEquals(car, profile("car"))

        onNodeWithContentDescription("Delete profile").performClick()
        promptButton("Delete").performClick()
        assertNull(state.profiles.find { it.id == "car" })
        nameField().assert(hasText("Default"))
    }

    @Test
    fun deleteSaysWhenNoDeviceUsesTheProfile() {
        state = state.copy(assignments = emptyMap())
        dialog {
            inList("Car").performClick()
            onNodeWithContentDescription("Delete profile").performClick()
            onNode(hasText("No device uses this profile", substring = true)).assertExists()
        }
    }

    @Test
    fun failedImportIsShownUntilOneWorks() {
        val dir = Files.createTempDirectory("ini").toFile()
        dialog {
            pickedFile = File(dir, "missing.ini")
            onNodeWithText("Import .ini into profile fields").performClick()
            onNode(hasText("Couldn't import missing.ini", substring = true)).assertExists()
            onNode(hasClickAction() and hasText("Revert")).assertIsNotEnabled()

            pickedFile = File(dir, "car.ini").apply { writeText("[general]\ndpi = 213\n") }
            onNodeWithText("Import .ini into profile fields").performClick()
            onAllNodes(hasText("Couldn't import", substring = true)).assertCountEquals(0)
            onNode(hasClickAction() and hasText("Save")).performClick()
            assertEquals(213, profile("default").dhu.dpi)
        }
    }
}
