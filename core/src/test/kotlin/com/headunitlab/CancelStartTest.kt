package com.headunitlab

import com.headunitlab.engine.DeviceManager
import com.headunitlab.model.AppSettings
import com.headunitlab.model.DisplayMode
import com.headunitlab.model.HeadunitProfile
import com.headunitlab.model.PersistedState
import com.headunitlab.model.SessionStatus
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CancelStartTest {
    private val fake = FakeTools("A")

    @AfterTest fun close() = fake.close()

    private val embedded get() = PersistedState(
        settings = AppSettings(dockerPath = fake.dockerPath),
        profiles = listOf(HeadunitProfile.default().copy(display = DisplayMode.EMBEDDED)),
    )

    /** Starts from outside the engine's own scope, like a control-API request. */
    private fun DeviceManager.startInBackground(): Deferred<SessionStatus> {
        runBlocking { refresh() }
        return GlobalScope.async(Dispatchers.IO) { startSession("A") }
    }

    private fun DeviceManager.waitForStep(step: String) =
        waitUntil("step $step") { (session("A") as? SessionStatus.Starting)?.step?.startsWith(step) == true }

    private fun assertNothingLeft() {
        assertEquals(emptyList(), fake.lines("forwards"))
        assertEquals(emptyList(), fake.dir.list()!!.filter { it.startsWith("container-") })
    }

    @Test
    fun stopDuringTheServerCheckCancelsTheStart() = runBlocking<Unit> {
        fake.put("delay-shell", "1")
        val engine = fake.engine()
        val start = engine.startInBackground()
        engine.waitForStep("Checking head unit server")
        assertTrue(engine.stopSession("A"))
        assertEquals(SessionStatus.Idle, start.await())
        waitUntil("idle") { engine.session("A") == SessionStatus.Idle }
        assertEquals(emptyList(), fake.lines("dhu-calls"))
        assertNothingLeft()

        fake.remove("delay-shell")
        assertIs<SessionStatus.Running>(engine.startSession("A"))
        assertFalse(engine.stopSession("nobody"))
    }

    @Test
    fun stopDuringTheForwardLeavesNoForward() = runBlocking<Unit> {
        fake.put("delay-forward", "0.4")
        val engine = fake.engine()
        val start = engine.startInBackground()
        engine.waitForStep("Forwarding port")
        engine.stopAllAndWait()
        assertEquals(SessionStatus.Idle, start.await())
        Thread.sleep(600) // longer than the forward would have taken
        assertNothingLeft()
    }

    @Test
    fun aDisconnectDuringAStartEndsIt() = runBlocking<Unit> {
        fake.put("delay-shell", "1")
        val engine = fake.engine()
        val start = engine.startInBackground()
        engine.waitForStep("Checking head unit server")
        fake.devices()
        engine.refresh()
        assertEquals(SessionStatus.Idle, start.await())
        assertEquals(emptyList(), fake.lines("dhu-calls"))
    }

    @Test
    fun shutdownDuringAStartLeavesNothingRunning() = runBlocking<Unit> {
        fake.put("delay-forward", "0.4")
        val engine = fake.engine()
        val start = engine.startInBackground()
        engine.waitForStep("Forwarding port")
        engine.shutdown()
        assertFalse(start.await() is SessionStatus.Running)
        assertFalse(engine.startSession("A") is SessionStatus.Running)
        assertEquals(emptyList(), fake.lines("dhu-calls"))
        assertNothingLeft()
    }

    @Test
    fun stopEndsTheImageBuild() = runBlocking<Unit> {
        fake.put("delay-build", "30")
        val engine = fake.engine(embedded)
        val start = engine.startInBackground()
        waitUntil("build running") { fake.lines("build-pid").isNotEmpty() }
        assertTrue(engine.stopSession("A"))
        assertEquals(SessionStatus.Idle, start.await())
        val build = fake.lines("build-pid").single().toLong()
        waitUntil("build ended") { !ProcessHandle.of(build).map { it.isAlive }.orElse(false) }
        assertFalse(File(fake.dir, "image").exists())
    }

    @Test
    fun stopRemovesAContainerThatIsStillComingUp() = runBlocking<Unit> {
        fake.put("image")
        val engine = fake.engine(embedded)
        val start = engine.startInBackground()
        waitUntil("container created") { fake.dir.list()!!.any { it.startsWith("container-") } }
        engine.stopSession("A")
        assertEquals(SessionStatus.Idle, start.await())
        assertNothingLeft()
    }

    @Test
    fun stopRemovesAContainerCreatedJustAfterwards() = runBlocking<Unit> {
        fake.put("image")
        fake.put("delay-run", "0.7")
        val engine = fake.engine(embedded)
        val start = engine.startInBackground()
        waitUntil("docker run") { fake.lines("docker-calls").any { it.startsWith("run ") } }
        engine.stopSession("A")
        assertEquals(SessionStatus.Idle, start.await())
        assertNothingLeft()
    }

    @Test
    fun anEmbeddedSessionRunsAndStops() = runBlocking<Unit> {
        fake.put("pipe")
        val engine = fake.engine(embedded)
        engine.refresh()
        val running = assertIs<SessionStatus.Running>(engine.startSession("A"))
        assertEquals(5901, running.vnc?.port)
        assertEquals(listOf(running.vnc?.password), fake.lines("vnc-password"))
        assertFalse(fake.lines("docker-calls").any { running.vnc!!.password in it }, "the password is in docker's arguments")
        assertTrue(engine.send("A", "night").ok)
        waitUntil("command arrived") { fake.lines("dhu-input") == listOf("night") }
        engine.stopSession("A")
        assertNothingLeft()
    }

    @Test
    fun aDhuThatExitsAtOnceIsNeverShownAsRunning() = runBlocking<Unit> {
        fake.put("dhu-exit", "0 3")
        val engine = fake.engine()
        engine.refresh()
        repeat(10) {
            engine.startSession("A")
            waitUntil("failed") { engine.session("A") is SessionStatus.Failed }
        }
        assertNothingLeft()
    }
}
