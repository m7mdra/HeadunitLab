package com.headunitlab

import com.headunitlab.engine.DeviceManager
import com.headunitlab.model.HeadunitProfile
import com.headunitlab.model.PersistedState
import com.headunitlab.store.StateStore
import java.io.File
import java.nio.file.Files
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConfigSaveTest {
    private val dir = Files.createTempDirectory("hlab-save").toFile()
    private val file = File(dir, "state.json")

    private fun profiles(n: Int) = (1..n).map { HeadunitProfile(id = "p$it", name = "Profile $it") }

    @Test
    fun overlappingSavesNeverLoseTheFile() {
        val store = StateStore(file)
        store.save(PersistedState())
        val writers = (1..8).map { i -> thread { repeat(25) { store.save(PersistedState(aliases = mapOf("S" to "$i-$it"))) } } }
        var unreadable = 0
        while (writers.any { it.isAlive }) if (runCatching { store.read(file) }.isFailure) unreadable++
        assertEquals(0, unreadable, "times the config was missing or half written while saving")
        assertTrue(file.exists(), "config file is gone")
        assertTrue(store.read(file).aliases.containsKey("S"))
        assertEquals(listOf(file.name), dir.list()!!.toList(), "temporary files left behind")
    }

    @Test
    fun manyChangesInARowEndUpOnDisk() {
        repeat(20) { round ->
            val f = File(dir, "round-$round/state.json")
            val engine = DeviceManager(StateStore(f))
            profiles(5).forEach(engine::upsertProfile)
            engine.shutdown()
            assertEquals(6, StateStore(f).read(f).profiles.size, "round $round") // plus Default
        }
    }

    @Test
    fun aLinkedConfigStaysALink() {
        val real = File(dir, "dotfiles.json")
        StateStore(real).save(PersistedState())
        Files.createSymbolicLink(file.toPath(), real.toPath())
        StateStore(file).save(PersistedState(aliases = mapOf("S" to "x")))
        assertTrue(Files.isSymbolicLink(file.toPath()))
        assertEquals("x", StateStore(real).read(real).aliases["S"])
    }

    @Test
    fun aFailedSaveIsReported() {
        val notAFolder = File(dir, "blocked").apply { writeText("x") }
        val engine = DeviceManager(StateStore(File(notAFolder, "state.json")))
        engine.setAlias("S", "x")
        engine.shutdown()
        assertTrue(engine.logs.value[DeviceManager.GLOBAL_LOG]?.lines.orEmpty().any { "Couldn't save" in it })
    }
}
