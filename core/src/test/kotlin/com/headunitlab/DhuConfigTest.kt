package com.headunitlab

import com.headunitlab.dhu.DhuArgs
import com.headunitlab.dhu.DhuIni
import com.headunitlab.dhu.DhuLauncher
import com.headunitlab.model.DhuConfig
import com.headunitlab.model.HeadunitProfile
import com.headunitlab.model.PersistedState
import com.headunitlab.store.StateStore
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DhuArgsMultiConfigTest {
    @Test
    fun repeatsFlagForEachConfig_baseFirst() {
        assertEquals(
            listOf("--adb=5278", "-c", "config/default_720p.ini", "-c", "/data/generated/p.ini"),
            DhuArgs.build("--adb={port} -c {config}", 5278, listOf("config/default_720p.ini", "/data/generated/p.ini"), "s"),
        )
    }

    @Test
    fun longFormIsRepeatedWhole() {
        assertEquals(
            listOf("--adb=5277", "--config=a.ini", "--config=b.ini"),
            DhuArgs.build("--adb={port} --config={config}", 5277, listOf("a.ini", "b.ini"), "s"),
        )
    }

    @Test
    fun noConfigsDropsFlag() {
        assertEquals(listOf("--adb=5277"), DhuArgs.build("--adb={port} -c {config}", 5277, emptyList(), "s"))
    }
}

class DhuIniTest {
    private val full = DhuConfig(
        inputMode = "rotary", touchpad = true, resolution = "1280x720", dpi = 240, framerate = 60,
        margins = "0,0,140,140", cropMargins = true, instrumentCluster = true, driverPosition = "right",
        windowLeft = 100, windowTop = 50, fuelTypes = listOf("unleaded", "electric"), evConnectors = listOf("combo-2"),
        sensors = setOf("speed", "location", "night_mode"),
        extraIni = "[display:cluster]\ndisplaytype = cluster\nresolution = 800x480",
    )

    @Test
    fun rendersOnlySetKeys() {
        val ini = DhuIni.render(full)
        assertTrue(ini.startsWith("[general]\n"))
        assertTrue("inputmode = rotary" in ini)
        assertTrue("resolution = 1280x720" in ini)
        assertTrue("fueltypes = unleaded,electric" in ini)
        assertTrue("[sensors]\nlocation = true\nnight_mode = true\nspeed = true" in ini) // documented order
        assertTrue(ini.trimEnd().endsWith("resolution = 800x480"))
        assertFalse("touch =" in ini) // unset → omitted
        assertFalse("realdpi" in ini)
    }

    @Test
    fun emptyConfigRendersNothing() {
        assertEquals("", DhuIni.render(DhuConfig()))
        assertEquals("", DhuIni.render(DhuConfig(alwaysOnTop = true))) // CLI flag, not an ini key
    }

    @Test
    fun roundTrips() {
        assertEquals(full, DhuIni.parse(DhuIni.render(full)))
    }

    @Test
    fun importsGoogleSampleAndKeepsUnknownKeys() {
        val sample = """
            # sample
            [general]
            touch = true
            touchpad = false
            controller = false
            instrumentcluster = false
            resolution = 800x480
            dpi = 160
            framerate = 30
            fueltypes = unleaded,electric,hydrogen
            evconnectors = supercharger
            futurekey = 7

            [sensors]
            location = true
            fuel = false
        """.trimIndent()
        val c = DhuIni.parse(sample)
        assertEquals(true, c.touch)
        assertEquals(false, c.controller)
        assertEquals(160, c.dpi)
        assertEquals(listOf("unleaded", "electric", "hydrogen"), c.fuelTypes)
        assertEquals(setOf("location"), c.sensors)
        assertEquals("[general]\nfuturekey = 7", c.extraIni)
    }
}

class GeneratedConfigTest {
    private val dir = Files.createTempDirectory("hlab-gen").toFile()
    private val launcher = DhuLauncher(dhuPath = { "/sdk/extras/google/auto/desktop-head-unit" }, generatedConfigDir = dir)

    @Test
    fun writesIntoAppFolderOnlyAndLayersAfterBase() {
        val p = HeadunitProfile(id = "p1", name = "Wide", configPath = "config/default_720p.ini",
            dhu = DhuConfig(marginHeight = 220, alwaysOnTop = true))
        val gen = launcher.writeGeneratedConfig(p)!!
        assertEquals(dir, gen.parentFile)
        assertTrue("marginheight = 220" in gen.readText())
        assertEquals(
            listOf("--adb=5280", "-c", "config/default_720p.ini", "-c", gen.absolutePath, "-t"),
            launcher.buildArgs(p, 5280, "serial", gen.absolutePath),
        )
    }

    @Test
    fun noGeneratedFileWhenNothingSet() {
        val p = HeadunitProfile(id = "p2", name = "Plain")
        File(dir, "p2.ini").writeText("stale")
        assertNull(launcher.writeGeneratedConfig(p))
        assertFalse(File(dir, "p2.ini").exists())
    }
}

class StartupConfigTest {
    private val wd = Files.createTempDirectory("hlab-wd").toFile()

    @Test
    fun argumentWins() {
        File(wd, StateStore.LOCAL_FILE_NAME).writeText("{}")
        val s = StateStore.resolve(arrayOf("--config", "/tmp/team.json"), env = { "/tmp/env.json" }, workingDir = wd)
        assertEquals(StateStore.Source.ARGUMENT, s.source)
        assertEquals(File("/tmp/team.json"), s.file)
        assertEquals("/tmp/x.json", StateStore.configArg(arrayOf("--config=/tmp/x.json")))
    }

    @Test
    fun thenEnvironment_thenWorkingDir_thenDefault() {
        assertEquals(StateStore.Source.ENVIRONMENT, StateStore.resolve(emptyArray(), env = { "/tmp/env.json" }, workingDir = wd).source)
        assertEquals(StateStore.Source.DEFAULT, StateStore.resolve(emptyArray(), env = { null }, workingDir = wd).source)
        File(wd, StateStore.LOCAL_FILE_NAME).writeText("{}")
        val local = StateStore.resolve(emptyArray(), env = { null }, workingDir = wd)
        assertEquals(StateStore.Source.WORKING_DIR, local.source)
        assertEquals(File(wd, StateStore.LOCAL_FILE_NAME).absoluteFile, local.file)
    }

    @Test
    fun sharedFileIsCompactAndRoundTrips() {
        val f = File(wd, "shared.json")
        val store = StateStore(f)
        val state = PersistedState(
            profiles = listOf(HeadunitProfile.default(), HeadunitProfile(id = "n", name = "Night 720p",
                dhu = DhuConfig(resolution = "1280x720", sensors = setOf("night_mode")))),
        )
        store.save(state)
        val text = f.readText()
        assertFalse("null" in text) // unset DHU options aren't written
        assertEquals(state, store.load())
    }
}

class LegacyNamesTest {
    @Test
    fun oldConfigFileAndVariableStillWork() {
        val wd = Files.createTempDirectory("hl-legacy").toFile()
        assertEquals(
            StateStore.Source.ENVIRONMENT,
            StateStore.resolve(emptyArray(), env = { if (it == StateStore.LEGACY_ENV_VAR) "/tmp/old.json" else null }, workingDir = wd).source,
        )
        File(wd, StateStore.LEGACY_LOCAL_FILE_NAME).writeText("{}")
        val old = StateStore.resolve(emptyArray(), env = { null }, workingDir = wd)
        assertEquals(File(wd, "headunit-manager.json").absoluteFile, old.file)
        File(wd, StateStore.LOCAL_FILE_NAME).writeText("{}")
        assertEquals(File(wd, "headunit-lab.json").absoluteFile, StateStore.resolve(emptyArray(), env = { null }, workingDir = wd).file)
    }
}
