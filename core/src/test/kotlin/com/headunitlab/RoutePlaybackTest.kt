package com.headunitlab

import com.headunitlab.route.RoutePlan
import com.headunitlab.route.RoutePoint
import com.headunitlab.route.playRoute
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoutePlaybackTest {
    private val fake = FakeTools("emulator-5554")
    private val serial = "emulator-5554"

    @AfterTest fun close() = fake.close()

    private fun route(name: String) = File(fake.dir, "$name.gpx").apply {
        writeText("""<gpx><rte><rtept lat="0" lon="0"/><rtept lat="0" lon="1"/></rte></gpx>""")
    }.path

    @Test
    fun aRouteThatReplacedAnotherCanStillBeStopped() = runBlocking<Unit> {
        fake.put("delay-geo", "0.4")
        val engine = fake.engine()
        engine.refresh()
        engine.startSession(serial)
        engine.startRoute(serial, route("first"))
        waitUntil("first route is moving the emulator") { fake.lines("calls").any { "geo fix" in it } }
        engine.startRoute(serial, route("second"))
        waitUntil("second route reports") { engine.currentRows().single().route?.name == "second" }
        Thread.sleep(600) // the first route's last call is over by now
        assertEquals("second", engine.currentRows().single().route?.name)

        assertTrue(engine.stopRoute(serial))
        Thread.sleep(600)
        val sent = fake.lines("dhu-input").size
        Thread.sleep(1500)
        assertEquals(sent, fake.lines("dhu-input").size, "commands after the stop")
        assertEquals(null, engine.currentRows().single().route)
        assertFalse(engine.stopRoute(serial))
    }

    @Test
    fun speedFactorIsChecked() = runBlocking<Unit> {
        val engine = fake.engine()
        engine.refresh()
        engine.startSession(serial)
        for (factor in listOf(0.0, -1.0, 51.0, Double.NaN)) assertFalse(engine.startRoute(serial, route("r"), factor).ok, "$factor")
        assertTrue(engine.startRoute(serial, route("r"), 50.0).ok)
    }

    @Test
    fun aRouteWithoutLengthIsRejected() {
        val p = RoutePoint(1.0, 1.0)
        assertFailsWith<IllegalArgumentException> { RoutePlan.build(listOf(p, p)) }
    }

    @Test
    fun aVeryShortLoopStillWaitsBetweenRounds() = runBlocking<Unit> {
        val plan = RoutePlan.build(listOf(RoutePoint(1.0, 1.0), RoutePoint(1.0, 1.0000001)))
        var commands = 0
        withTimeoutOrNull(500) { playRoute(plan, speedFactor = 50.0, loop = true, tickMs = 50, send = { commands++ }) }
        assertTrue(commands in 4..60, "$commands commands in 0.5 s")
    }
}
