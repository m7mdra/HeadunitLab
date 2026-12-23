package com.headunitlab

import com.headunitlab.engine.DeviceManager
import com.headunitlab.model.DisplayMode
import com.headunitlab.model.PersistedState
import com.headunitlab.store.StateStore
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class UnreadableConfigTest {
    private val dir = Files.createTempDirectory("hlab-bad").toFile()
    private val file = File(dir, "state.json")
    private val typo = """{"profiles":[{"id":"x","name":"Tuned",}],"aliases":{"S1":"pixel"}}"""

    @Test
    fun theOriginalIsKeptBeforeTheFirstSave() {
        file.writeText(typo)
        val engine = DeviceManager(StateStore(file))
        assertNotNull(engine.configProblem)
        assertEquals(listOf("state.json"), dir.list()!!.toList(), "nothing is written before a change")

        engine.setAlias("S2", "tablet")
        engine.setAlias("S3", "phone")
        engine.shutdown()

        val kept = dir.listFiles { f -> ".bad-" in f.name }!!.single()
        assertEquals(typo, kept.readText())
        assertEquals(setOf("S2", "S3"), StateStore(file).read(file).aliases.keys)
    }

    @Test
    fun theOriginalSurvivesWhenItCannotBeCopied() {
        file.mkdirs() // a folder can be neither read as a config nor copied over
        File(file, "content").writeText("x")
        val store = StateStore(file)
        store.load()
        assertNotNull(store.loadProblem)
        assertFailsWith<Exception> { store.save(PersistedState()) }
        assertEquals("x", File(file, "content").readText())
    }

    @Test
    fun anUnknownEnumValueOnlyResetsThatField() {
        file.writeText("""{"profiles":[{"id":"x","name":"Tuned","display":"FUTURE_MODE","dhu":{"dpi":240}}],"aliases":{"S1":"pixel"}}""")
        val store = StateStore(file)
        val state = store.load()
        assertNull(store.loadProblem)
        val p = state.profiles.single()
        assertEquals(listOf("Tuned", 240, DisplayMode.WINDOW), listOf(p.name, p.dhu.dpi, p.display))
        assertEquals("pixel", state.aliases["S1"])
    }

    @Test
    fun aMissingFileIsNotAProblem() {
        val store = StateStore(file)
        store.load()
        assertNull(store.loadProblem)
        assertNull(store.save(PersistedState()))
    }
}
