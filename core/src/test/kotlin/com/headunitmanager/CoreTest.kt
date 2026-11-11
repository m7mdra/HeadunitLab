package com.headunitmanager

import com.headunitmanager.engine.PortAllocator
import com.headunitmanager.engine.normalized
import com.headunitmanager.engine.profileFor
import com.headunitmanager.dhu.DhuArgs
import com.headunitmanager.model.HeadunitProfile
import com.headunitmanager.model.PersistedState
import com.headunitmanager.store.StateStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DhuArgsTest {
    @Test
    fun defaultTemplateWithConfig() {
        assertEquals(
            listOf("--adb=5278", "-c", "config/default_720p.ini"),
            DhuArgs.build(HeadunitProfile.DEFAULT_ARGS_TEMPLATE, 5278, "config/default_720p.ini", "abc"),
        )
    }

    @Test
    fun defaultTemplateWithoutConfigDropsFlag() {
        assertEquals(listOf("--adb=5277"), DhuArgs.build(HeadunitProfile.DEFAULT_ARGS_TEMPLATE, 5277, "", "abc"))
    }

    @Test
    fun quotedPathsWithSpaces() {
        assertEquals(
            listOf("--adb=5280", "-c", "/Users/me/My Configs/car.ini"),
            DhuArgs.build("--adb={port} -c \"{config}\"", 5280, "/Users/me/My Configs/car.ini", "x"),
        )
    }

    @Test
    fun serialPlaceholder() {
        assertEquals(listOf("--adb=5277", "--tag=emulator-5554"), DhuArgs.build("--adb={port} --tag={serial}", 5277, "", "emulator-5554"))
    }
}

class MirrorArgsTest {
    @Test
    fun defaultTemplateKeepsWindowTitleAsOneArg() {
        assertEquals(
            listOf("-s", "R9AMC1BF8VJ", "--window-title", "SM G973F (R9AMC1BF8VJ)", "--stay-awake"),
            com.headunitmanager.mirror.MirrorArgs.build(
                com.headunitmanager.model.AppSettings.DEFAULT_MIRROR_ARGS, "R9AMC1BF8VJ", "SM G973F",
            ),
        )
    }
}

class ScrcpyDetectionTest {
    @Test
    fun recognisesScrcpyVersionOutput() {
        val out = "scrcpy 3.1 <https://github.com/Genymobile/scrcpy>\n\nDependencies (compiled / linked):\n - SDL: 2.30.9"
        kotlin.test.assertTrue(com.headunitmanager.mirror.MirrorLauncher.isScrcpy(out))
        kotlin.test.assertFalse(com.headunitmanager.mirror.MirrorLauncher.isScrcpy("Usage: ls [OPTION]... [FILE]..."))
        kotlin.test.assertFalse(com.headunitmanager.mirror.MirrorLauncher.isScrcpy(null))
    }

    @Test
    fun rejectsNonScrcpyExecutable() {
        val launcher = com.headunitmanager.mirror.MirrorLauncher(mirrorPath = { "/bin/true" }, adbPath = { "adb" })
        kotlin.test.assertFalse(launcher.isAvailable())
        kotlin.test.assertFalse(com.headunitmanager.mirror.MirrorLauncher(mirrorPath = { null }, adbPath = { "adb" }).isAvailable())
    }
}

class PortAllocatorTest {
    @Test
    fun usesPreferredWhenFree() {
        assertEquals(5277, PortAllocator({ true }).allocate(5277, emptySet()))
    }

    @Test
    fun skipsReservedAndBusyPorts() {
        // Matches the user's machine: 5277/5278/5279 forwarded, 5280 bound by something else.
        val reserved = setOf(5277, 5278, 5279, 65493)
        assertEquals(5281, PortAllocator({ it != 5280 }).allocate(5277, reserved))
    }

    @Test
    fun failsWhenExhausted() {
        assertFailsWith<IllegalStateException> { PortAllocator({ false }, maxAttempts = 5).allocate(5277, emptySet()) }
    }
}

class StateTest {
    @Test
    fun unknownAssignmentFallsBackToDefault() {
        val s = PersistedState(assignments = mapOf("abc" to "missing"))
        assertEquals(HeadunitProfile.DEFAULT_ID, s.profileFor("abc").id)
    }

    @Test
    fun assignedProfileIsUsed() {
        val p = HeadunitProfile(id = "p720", name = "720p", configPath = "config/default_720p.ini")
        val s = PersistedState(profiles = listOf(HeadunitProfile.default(), p), assignments = mapOf("abc" to "p720"))
        assertEquals("720p", s.profileFor("abc").name)
    }

    @Test
    fun normalizedRestoresDefault() {
        val s = PersistedState(profiles = listOf(HeadunitProfile(id = "x", name = "X"))).normalized()
        assertEquals(listOf(HeadunitProfile.DEFAULT_ID, "x"), s.profiles.map { it.id })
    }

    @Test
    fun roundTripsThroughDisk() {
        val file = Files.createTempDirectory("hum").resolve("state.json").toFile()
        val store = StateStore(file)
        val state = PersistedState(
            profiles = listOf(HeadunitProfile.default(), HeadunitProfile(id = "n", name = "Night", configPath = "config/night.ini")),
            assignments = mapOf("R9AMC1BF8VJ" to "n"),
        )
        store.save(state)
        assertEquals(state, store.load())
    }
}
