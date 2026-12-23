package com.headunitlab

import com.headunitlab.engine.DeviceManager
import com.headunitlab.engine.ProfileImport
import com.headunitlab.model.DhuConfig
import com.headunitlab.model.HeadunitProfile
import com.headunitlab.store.StateStore
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class ProfileImportTest {
    private val mine = HeadunitProfile.default().copy(dhu = DhuConfig(dpi = 240))
    private val night = HeadunitProfile(id = "n", name = "Night", dhu = DhuConfig(dpi = 160))
    private var ids = 0
    private fun merge(existing: List<HeadunitProfile>, imported: List<HeadunitProfile>) = ProfileImport.merge(existing, imported) { "new-${++ids}" }

    @Test
    fun aStockDefaultIsSkipped() {
        assertEquals(listOf(mine, night), merge(listOf(mine), listOf(HeadunitProfile.default(), night)).profiles)
    }

    @Test
    fun aTunedDefaultIsAddedNextToMine() {
        val theirs = HeadunitProfile.default().copy(dhu = DhuConfig(dpi = 320))
        assertEquals(listOf(mine, theirs.copy(id = "new-1", name = "Default (imported)")), merge(listOf(mine), listOf(theirs)).profiles)
    }

    @Test
    fun sameIdWithADifferentNameKeepsItsName() {
        assertEquals("Dusk", merge(listOf(mine, night), listOf(night.copy(name = "Dusk"))).added.single().name)
    }

    @Test
    fun importingTheSameFileAgainAddsNothing() {
        val file = listOf(HeadunitProfile.default().copy(dhu = DhuConfig(dpi = 320)), night)
        val once = merge(listOf(mine), file)
        assertEquals(2, once.added.size)
        assertEquals(emptyList(), merge(once.profiles, file).added)
    }

    @Test
    fun aConfigWithoutProfilesChangesNothing() {
        val dir = Files.createTempDirectory("hlab-import").toFile()
        val other = File(dir, "team.json").apply { writeText("""{"aliases":{"S":"x"}}""") }
        val engine = DeviceManager(StateStore(File(dir, "state.json")))
        engine.upsertProfile(mine)
        engine.importProfiles(other)
        assertEquals(listOf(mine), engine.state.value.profiles)
        engine.shutdown()
    }
}
