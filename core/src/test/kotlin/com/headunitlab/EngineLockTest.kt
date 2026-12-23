package com.headunitlab

import com.headunitlab.control.ControlFile
import com.headunitlab.control.ControlInfo
import com.headunitlab.control.ControlServer
import com.headunitlab.control.EngineHost
import com.headunitlab.control.EngineLock
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EngineLockTest {
    private val dir = Files.createTempDirectory("hlab-lock").toFile()
    private val control = File(dir, "control.json")
    private val me = ProcessHandle.current().pid()

    private fun write(port: Int, token: String = "t", pid: Long = me) =
        ControlFile.write(ControlInfo(port, token, pid, "gui", "1", "x"), control)

    @Test
    fun onlyOneEngineGetsTheLock() {
        val first = assertNotNull(EngineLock.acquire(dir = dir))
        assertNull(EngineLock.acquire(dir = dir))
        thread { Thread.sleep(300); first.close() }
        assertNotNull(EngineLock.acquire(waitMs = 5_000, dir = dir), "free after the first engine ended").close()
    }

    @Test
    fun theControlFileIsTheOwnersAlone() {
        control.writeText("left by an earlier engine") // readable by others
        write(port = 1)
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(control.toPath())))
        assertEquals("t", ControlFile.read(control)?.token)
        assertEquals(listOf("control.json"), dir.list()!!.toList())
    }

    @Test
    fun aFileLeftByACrashIsIgnored() {
        write(port = ServerSocket(0).use { it.localPort }) // our own live pid, but nothing listens there
        assertNull(ControlFile.live(control))
    }

    @Test
    fun aPortTakenOverByAnotherEngineIsIgnored() {
        val server = ControlServer("new") { JsonObject(emptyMap()) }.start()
        try {
            write(server.port, token = "old")
            assertNull(ControlFile.live(control))
            write(server.port, token = "new")
            assertEquals(server.port, ControlFile.live(control)?.port)
        } finally { server.stop() }
    }

    @Test
    fun aBusyEngineStillCounts() {
        val server = ControlServer("t") { Thread.sleep(4_000); JsonObject(emptyMap()) }.start()
        try {
            write(server.port)
            assertNotNull(ControlFile.live(control))
        } finally { server.stop() }
    }
}

/** An engine that is still ending its sessions has no control file anymore, but it has the lock. */
class EngineHandoverTest {
    private val fake = FakeTools("A").apply { put("dhu-quit", "1.5") }

    @AfterTest fun close() { fake.close(); ControlFile.file().delete() }

    private fun runningEngine() = EngineHost(fake.engine(), mode = "headless", lock = assertNotNull(EngineLock.acquire())).start().also {
        runBlocking { it.engine.ensureRefreshed(); it.engine.startSession("A") }
    }

    private fun assertEnded() {
        assertEquals(emptyList(), fake.lines("forwards"), "the earlier engine ended its session first")
        assertTrue("quit" in fake.lines("dhu-input"))
    }

    @Test
    fun aHeadlessEngineWaitsForOneThatIsStopping() {
        val old = runningEngine()
        assertNull(EngineHost.lockForHeadless(), "refused while the other one is live")
        val stopping = thread { old.stop() }
        waitUntil("control file gone") { !ControlFile.file().exists() }
        assertNotNull(EngineHost.lockForHeadless(waitMs = 10_000)).close()
        stopping.join()
        assertEnded()
    }

    @Test
    fun theAppWaitsForAnEngineThatIsStopping() {
        val old = runningEngine()
        val stopping = thread { old.stop() }
        waitUntil("control file gone") { !ControlFile.file().exists() }
        assertNotNull(EngineHost.lockForApp(waitMs = 10_000)).close()
        stopping.join()
        assertEnded()
    }

    @Test
    fun theAppAsksAHeadlessEngineToHandOver() {
        runningEngine()
        assertNotNull(EngineHost.lockForApp(waitMs = 10_000)).close()
        assertEnded()
    }

    @Test
    fun theAppStartsOnlyOnce() {
        val app = EngineHost(fake.engine(), mode = "gui", lock = assertNotNull(EngineLock.acquire())).start()
        val began = System.nanoTime()
        assertNull(EngineHost.lockForApp())
        assertTrue(System.nanoTime() - began < 3_000_000_000, "answers right away")
        app.stop()
    }
}

/** An engine from before the lock existed (1.2.0): it answers, but holds no lock, and drops its control file first when it stops. */
class EngineWithoutLockTest {
    private val process = ProcessBuilder("sleep", "60").start()
    private var askedToStop = 0
    private val server = ControlServer("old") { req ->
        if (req.method == "shutdown") {
            askedToStop++
            ControlFile.file().delete()
            thread { Thread.sleep(1_500); process.destroy() } // still ending its sessions
        }
        JsonObject(emptyMap())
    }.start()

    private var lock: EngineLock? = null

    @AfterTest fun close() { lock?.close(); process.destroy(); server.stop(); ControlFile.file().delete() }

    private fun live(mode: String) = ControlFile.write(ControlInfo(server.port, "old", process.pid(), mode, "1.2.0", "x"))

    @Test
    fun aHeadlessEngineDoesNotStartNextToIt() {
        live("headless")
        lock = EngineHost.lockForHeadless()
        assertNull(lock)
        assertEquals(0, askedToStop)
    }

    @Test
    fun theAppTakesOverOnceItHasEnded() {
        live("headless")
        lock = EngineHost.lockForApp(waitMs = 10_000)
        assertNotNull(lock)
        assertEquals(1, askedToStop)
        assertTrue(!process.isAlive, "the earlier engine has ended")
    }

    @Test
    fun theAppDoesNotStartNextToAnEarlierApp() {
        live("gui")
        lock = EngineHost.lockForApp()
        assertNull(lock)
        assertEquals(0, askedToStop)
    }
}
