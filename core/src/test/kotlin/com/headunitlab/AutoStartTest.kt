package com.headunitlab

import com.headunitlab.engine.DeviceManager
import com.headunitlab.engine.RestartLimit
import com.headunitlab.engine.RestartLimit.Decision.GIVE_UP
import com.headunitlab.engine.RestartLimit.Decision.START
import com.headunitlab.engine.RestartLimit.Decision.WAIT
import com.headunitlab.model.PersistedState
import com.headunitlab.model.SessionStatus
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class RestartLimitTest {
    @Test
    fun threeStartsThenGivesUpOnceAndForGood() {
        val limit = RestartLimit()
        val decisions = (0L..300_000 step 1000).map { it to limit.next(it) }.filter { it.second != WAIT }
        assertEquals(listOf(0L to START, 5_000L to START, 10_000L to START, 15_000L to GIVE_UP), decisions)
    }

    @Test
    fun crashesFarApartNeverUseUpTheLimit() {
        val limit = RestartLimit()
        assertEquals(List(20) { START }, (0 until 20).map { limit.next(it * 31_000L) })
    }
}

class AutoStartTest {
    private val fake = FakeTools("A")

    @AfterTest fun close() = fake.close()

    private fun engine() = fake.engine(PersistedState(autoStart = setOf("A")))
    private fun DeviceManager.poll(times: Int) = repeat(times) { runBlocking { refresh() }; Thread.sleep(100) }

    @Test
    fun aCrashingDhuIsNotRestartedRightAway() {
        fake.put("dhu-exit", "0.1 1")
        val engine = engine()
        engine.poll(15)
        assertEquals(1, fake.lines("dhu-calls").size)
    }

    @Test
    fun aManualStartAndAReconnectResetTheLimit() = runBlocking<Unit> {
        fake.put("dhu-exit", "0 1")
        val engine = engine()
        fun waitForCrash(launches: Int) = waitUntil("crash $launches") {
            fake.lines("dhu-calls").size == launches && engine.session("A") is SessionStatus.Failed
        }
        engine.poll(1)
        waitForCrash(1)
        engine.startSession("A")
        waitForCrash(2)
        engine.poll(1) // auto-start tries again after a manual start
        waitForCrash(3)

        fake.devices(); engine.poll(1)
        fake.devices("A"); engine.poll(1) // and after a reconnect
        waitForCrash(4)
    }

    @Test
    fun aManualStopIsRespected() = runBlocking<Unit> {
        val engine = engine()
        engine.poll(1)
        waitUntil("auto-started") { engine.session("A") is SessionStatus.Running }
        engine.stopSession("A")
        engine.poll(5)
        assertEquals(1, fake.lines("dhu-calls").size)
        assertIs<SessionStatus.Idle>(engine.session("A"))
    }
}
