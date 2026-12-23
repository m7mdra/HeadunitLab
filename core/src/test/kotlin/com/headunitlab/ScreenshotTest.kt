package com.headunitlab

import com.headunitlab.engine.DeviceManager
import com.headunitlab.model.AppSettings
import com.headunitlab.model.DisplayMode
import com.headunitlab.model.HeadunitProfile
import com.headunitlab.model.PersistedState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScreenshotTest {
    private val fake = FakeTools("A")
    private val shots = File(fake.dir, "shots")
    private val target = File(shots, "shot.png")

    @AfterTest fun close() = fake.close()

    private suspend fun running(): DeviceManager = fake.engine().also { it.refresh(); it.startSession("A") }

    @Test
    fun anOldFileIsNotReportedAsANewScreenshot() = runBlocking<Unit> {
        shots.mkdirs(); target.writeText("old")
        val r = running().screenshot("A", target.path)
        assertFalse(r.ok)
        assertEquals("DHU: Don't have video focus - nothing to screenshot.", r.message)
        assertEquals("old", target.readText())
        assertEquals(listOf("shot.png"), shots.list()!!.toList())
    }

    @Test
    fun theFileIsCompleteWhenItIsReported() = runBlocking<Unit> {
        shots.mkdirs(); target.writeText("old")
        fake.put("dhu-picture", "a complete picture")
        assertTrue(running().screenshot("A", target.path).ok)
        assertEquals("a complete picture", target.readText())
        assertEquals(listOf("shot.png"), shots.list()!!.toList())
    }

    @Test
    fun anEmbeddedScreenshotIsCopiedOutOnceComplete() = runBlocking<Unit> {
        fake.put("image"); fake.put("pipe")
        val engine = fake.engine(PersistedState(
            settings = AppSettings(dockerPath = fake.dockerPath),
            profiles = listOf(HeadunitProfile.default().copy(display = DisplayMode.EMBEDDED)),
        ))
        engine.refresh(); engine.startSession("A")
        fake.put("screenshot", "ha")
        val shot = async(Dispatchers.IO) { engine.screenshot("A", target.path) }
        waitUntil("first copy") { fake.lines("docker-calls").any { it.startsWith("cp ") } }
        fake.put("screenshot", "a complete picture")
        assertTrue(shot.await().ok)
        assertEquals("a complete picture", target.readText())
    }

    /** `/tmp` is such a link on macOS. */
    @Test
    fun theFolderCanBeALink() = runBlocking<Unit> {
        fake.put("dhu-picture", "a complete picture")
        shots.mkdirs()
        val link = Files.createSymbolicLink(File(fake.dir, "link").toPath(), shots.toPath()).toFile()
        val r = running().screenshot("A", File(link, "shot.png").path)
        assertTrue(r.ok, r.message)
        assertEquals("a complete picture", target.readText())
    }

    @Test
    fun aFolderIsNeverReplacedByAPicture() = runBlocking<Unit> {
        fake.put("dhu-picture", "a complete picture")
        target.mkdirs()
        val r = running().screenshot("A", target.path)
        assertTrue(!r.ok && "is a folder" in r.message, r.message)
        assertTrue(target.isDirectory)
    }

    @Test
    fun aFolderThatCannotBeCreatedIsAnError() = runBlocking<Unit> {
        fake.put("file")
        assertTrue("Couldn't save" in running().screenshot("A", File(fake.dir, "file/shot.png").path).message)
    }
}
