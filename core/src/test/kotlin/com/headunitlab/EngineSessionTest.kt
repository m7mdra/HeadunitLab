package com.headunitlab

import com.headunitlab.model.DhuConfig
import com.headunitlab.model.HeadunitProfile
import com.headunitlab.model.PersistedState
import com.headunitlab.model.SessionStatus
import com.headunitlab.model.Transport
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The engine end to end, with stand-in adb and DHU programs. */
class EngineSessionTest {
    private val fake = FakeTools("A", "B")

    @AfterTest fun close() = fake.close()

    @Test
    fun startForwardsAPortAndStopRemovesIt() = runBlocking<Unit> {
        val engine = fake.engine()
        engine.refresh()
        val running = assertIs<SessionStatus.Running>(engine.startSession("A"))
        assertEquals(listOf("A tcp:${running.localPort} tcp:5277"), fake.lines("forwards"))
        waitUntil("DHU started") { fake.lines("dhu-calls").isNotEmpty() }
        assertTrue(fake.lines("dhu-calls").single().startsWith("--adb=${running.localPort} -c "))

        assertTrue(engine.stopSession("A"))
        assertEquals(emptyList(), fake.lines("forwards"))
        waitUntil("idle") { engine.session("A") == SessionStatus.Idle }
    }

    @Test
    fun aForwardMadeBySomeoneElseIsReusedAndKept() = runBlocking<Unit> {
        fake.put("forwards", "A tcp:6100 tcp:5277\n")
        val engine = fake.engine()
        engine.refresh()
        assertEquals(6100, assertIs<SessionStatus.Running>(engine.startSession("A")).localPort)
        engine.stopSession("A")
        assertEquals(listOf("A tcp:6100 tcp:5277"), fake.lines("forwards"))
    }

    @Test
    fun aDeviceWithoutHeadUnitServerFails() = runBlocking<Unit> {
        fake.put("server-off")
        val engine = fake.engine()
        engine.refresh()
        assertTrue("server not running" in assertIs<SessionStatus.Failed>(engine.startSession("A")).message)
    }

    @Test
    fun aDisconnectStopsTheSession() = runBlocking<Unit> {
        val engine = fake.engine()
        engine.refresh()
        engine.startSession("A")
        fake.devices("B")
        engine.refresh()
        assertEquals(emptyList(), fake.lines("forwards"))
        waitUntil("DHU quit") { "quit" in fake.lines("dhu-input") }
    }

    @Test
    fun aDhuThatExitsWithAnErrorIsShownAsFailed() = runBlocking<Unit> {
        fake.put("dhu-exit", "0.3 7")
        val engine = fake.engine()
        engine.refresh()
        engine.startSession("A")
        waitUntil("failed") { (engine.session("A") as? SessionStatus.Failed)?.message?.contains("code 7") == true }
        assertEquals(emptyList(), fake.lines("forwards"))
    }

    @Test
    fun aUsbProfileUsesAdbForADeviceOnWifi() = runBlocking<Unit> {
        fake.devices("192.0.2.1:5555", "PHONE")
        val engine = fake.engine(PersistedState(profiles = listOf(HeadunitProfile.default().copy(transport = Transport.USB))))
        engine.refresh()
        val wifi = assertIs<SessionStatus.Running>(engine.startSession("192.0.2.1:5555"))
        assertEquals(null, assertIs<SessionStatus.Running>(engine.startSession("PHONE")).localPort)
        waitUntil("both DHUs started") { fake.lines("dhu-calls").size == 2 }
        assertTrue(fake.lines("dhu-calls").any { it.startsWith("--adb=${wifi.localPort}") })
        assertTrue(fake.lines("dhu-calls").any { it.startsWith("--usb=PHONE") })
    }

    @Test
    fun commandsReachDhuWithAWarningForMissingSensors() = runBlocking<Unit> {
        val withSpeed = HeadunitProfile.default().copy(dhu = DhuConfig(sensors = setOf("speed")))
        val engine = fake.engine(PersistedState(profiles = listOf(withSpeed)))
        engine.refresh()
        engine.startSession("A")
        assertEquals(emptyList(), engine.send("A", "speed 10").warnings)
        assertTrue(engine.send("A", "gear 100").warnings.single().contains("\"gear\""))
        waitUntil("commands") { fake.lines("dhu-input") == listOf("speed 10", "gear 100") }
    }
}
