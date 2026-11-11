package com.headunitmanager

import com.headunitmanager.adb.LogcatParser
import com.headunitmanager.adb.WirelessParser
import com.headunitmanager.control.ControlClient
import com.headunitmanager.control.ControlInfo
import com.headunitmanager.control.ControlServer
import com.headunitmanager.control.RpcException
import com.headunitmanager.dhu.DhuLauncher
import com.headunitmanager.engine.DhuCommands
import com.headunitmanager.engine.WindowTiler
import com.headunitmanager.model.HeadunitProfile
import com.headunitmanager.model.Transport
import com.headunitmanager.route.Gpx
import com.headunitmanager.route.RouteCommands
import com.headunitmanager.route.RoutePlan
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RouteTest {
    private val timed = """
        <gpx><trk><trkseg>
          <trkpt lat="24.7136" lon="46.6753"><ele>612</ele><time>2026-11-11T08:00:00Z</time></trkpt>
          <trkpt lat="24.7146" lon="46.6753"><ele>614</ele><time>2026-11-11T08:00:10Z</time></trkpt>
        </trkseg></trk></gpx>
    """.trimIndent()

    @Test
    fun parsesTrackPointsAndUsesTimestamps() {
        val pts = Gpx.parse(timed)
        assertEquals(2, pts.size)
        val plan = RoutePlan.build(pts)
        assertEquals(10.0, plan.durationSec, 1e-6)
        val mid = plan.fixAt(5.0)
        assertEquals(24.7141, mid.lat, 1e-6)
        assertEquals(613.0, mid.altitude!!, 1e-6)
        // 0.001° latitude ≈ 111 m in 10 s ≈ 11.1 m/s, heading north
        assertTrue(abs(mid.speedMps - 11.12) < 0.1, "speed ${mid.speedMps}")
        assertTrue(mid.bearingDeg < 0.5 || mid.bearingDeg > 359.5)
        assertEquals(0.5, mid.fraction, 1e-6)
    }

    @Test
    fun withoutTimestampsUsesDefaultSpeed() {
        val gpx = """<gpx><rte><rtept lat="0" lon="0"/><rtept lat="0" lon="0.01"/></rte></gpx>"""
        val plan = RoutePlan.build(Gpx.parse(gpx), defaultSpeedKmh = 36.0) // 10 m/s
        assertTrue(abs(plan.durationSec - 111.2) < 0.5, "duration ${plan.durationSec}")
        assertEquals(90.0, plan.fixAt(1.0).bearingDeg, 0.5) // east
    }

    @Test
    fun rejectsDoctype() {
        val evil = """<?xml version="1.0"?><!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]><gpx><wpt lat="1" lon="&e;"/></gpx>"""
        assertTrue(runCatching { Gpx.parse(evil) }.isFailure)
    }

    @Test
    fun commandsUseDotDecimalsAndEmulatorOrder() {
        val fix = RoutePlan.build(Gpx.parse(timed)).fixAt(0.0)
        val cmds = RouteCommands.forFix(fix)
        assertTrue(cmds[0].startsWith("location 24.713600 46.675300 5 612.0 "), cmds[0])
        assertTrue(cmds[1].startsWith("speed "))
        assertEquals(listOf("46.675300", "24.713600", "612.0"), RouteCommands.emulatorGeoFix(fix)) // lon first
    }
}

class DhuCommandsTest {
    @Test
    fun sensorsNeededPerCommand() {
        assertEquals(setOf("speed", "gear", "parking_brake"), DhuCommands.requiredSensors("speed 3; gear 100; parking_brake true; night"))
        assertEquals(emptySet(), DhuCommands.requiredSensors("day"))
        assertEquals(setOf("fuel"), DhuCommands.requiredSensors("range 300"))
    }

    @Test
    fun builders() {
        assertEquals("speed 13.89", DhuCommands.speedKmh(50.0))
        assertEquals("gear 101", DhuCommands.gear(DhuCommands.Gear.P))
        assertEquals("fuel 100", DhuCommands.fuel(140))
    }
}

class ParsersTest {
    @Test
    fun mdnsServices() {
        val out = "List of discovered mdns services\nadb-R9-Xyz\t_adb-tls-connect._tcp\t192.168.1.23:37145\nadb-R9-Xyz\t_adb-tls-pairing._tcp.\t192.168.1.23:41235\n"
        val s = WirelessParser.parseServices(out)
        assertEquals(2, s.size)
        assertTrue(s[0].isConnect)
        assertTrue(s[1].isPairing)
        assertEquals("192.168.1.23:41235", s[1].address)
    }

    @Test
    fun wirelessResults() {
        assertTrue(WirelessParser.pairSucceeded("Successfully paired to 192.168.1.23:41235 [guid=adb-x]"))
        assertFalse(WirelessParser.pairSucceeded("Failed: Wrong password or connection was dropped."))
        assertTrue(WirelessParser.connectSucceeded("connected to 192.168.1.23:37145"))
        assertTrue(WirelessParser.connectSucceeded("already connected to 192.168.1.23:37145"))
        assertFalse(WirelessParser.connectSucceeded("failed to connect to 192.168.1.23:37145"))
        assertTrue(WirelessParser.installSucceeded("Performing Streamed Install\nSuccess"))
        assertFalse(WirelessParser.installSucceeded("Performing Streamed Install\nadb: failed to install x.apk: Failure [INSTALL_FAILED_VERSION_DOWNGRADE]"))
    }

    @Test
    fun logcatPid() {
        assertEquals(4242, LogcatParser.pidOf("11-11 08:00:01.000  4242  4250 I GH.Car: frame 1"))
        assertEquals(null, LogcatParser.pidOf("--------- beginning of main"))
        assertEquals(setOf(4242, 77), LogcatParser.parsePidof("4242 77\n"))
    }
}

class TilingAndUsbTest {
    @Test
    fun gridThenCascade() {
        val screen = WindowTiler.Size(1920, 1080)
        val win = WindowTiler.windowSize("800x480")
        assertEquals(24 to 24, WindowTiler.position(0, win, screen))
        assertEquals((24 + win.w + 24) to 24, WindowTiler.position(1, win, screen))
        // 1080p fits 2 × 1 windows of 800x480 (+ frame); the 3rd starts a cascaded second "page".
        assertEquals((24 + 40) to (24 + 40), WindowTiler.position(2, win, screen))
        val big = WindowTiler.Size(2560, 1440) // fits 3 × 2
        assertEquals(24 to (24 + win.h + 24), WindowTiler.position(3, win, big))
    }

    @Test
    fun usbTransportReplacesAdbFlag() {
        val launcher = DhuLauncher({ "/x/desktop-head-unit" }, Files.createTempDirectory("g").toFile())
        val p = HeadunitProfile(name = "usb", transport = Transport.USB)
        assertEquals(listOf("--usb=R9AMC1BF8VJ"), launcher.buildArgs(p, null, "R9AMC1BF8VJ", null, usb = true))
        assertEquals(listOf("--adb=5278"), launcher.buildArgs(p, 5278, "R9AMC1BF8VJ", null, usb = false))
    }
}

class ControlServerTest {
    @Test
    fun roundTripAndTokenCheck() {
        val server = ControlServer("secret") { req ->
            if (req.method == "boom") throw RpcException("nope")
            buildJsonObject { put("echo", req.params["x"]?.jsonPrimitive?.content) }
        }.start()
        try {
            val ok = ControlClient(ControlInfo(server.port, "secret", 1, "test", "0", "")).call("echo", buildJsonObject { put("x", "hi") })
            assertTrue(ok.ok)
            assertEquals(JsonPrimitive("hi"), ok.result!!.jsonObject["echo"])

            val err = ControlClient(ControlInfo(server.port, "secret", 1, "test", "0", "")).call("boom")
            assertFalse(err.ok)
            assertEquals("nope", err.error)

            val denied = ControlClient(ControlInfo(server.port, "wrong", 1, "test", "0", "")).call("echo")
            assertFalse(denied.ok)
            assertEquals("bad token", denied.error)
        } finally {
            server.stop()
        }
    }
}

class PlacementTest {
    // 4K: two pairs per row, two rows. (On 1440p, a 480p pair and a 720p pair can't both fit → cascade.)
    private val screen = WindowTiler.Size(3840, 2160)

    @Test
    fun mixedSizesDontOverlap() {
        val a = WindowTiler.Size(380 + 816, 640)   // controls + 800x480 DHU
        val b = WindowTiler.Size(380 + 1296, 760)  // controls + 1280x720 DHU
        val occupied = mutableListOf<WindowTiler.Rect>()
        repeat(4) { i ->
            val size = if (i % 2 == 0) a else b
            val (x, y) = WindowTiler.place(size, occupied, screen)
            val r = WindowTiler.Rect(x, y, size.w, size.h)
            assertTrue(occupied.none { it.overlaps(r) }, "window $i overlaps: $r vs $occupied")
            assertTrue(x + size.w <= screen.w && y + size.h <= screen.h, "window $i off screen: $r")
            occupied += r
        }
        assertEquals(24 to 24, WindowTiler.place(a, emptyList(), screen))
    }

    @Test
    fun fullScreenCascades() {
        val big = WindowTiler.Size(2400, 1300)
        val first = WindowTiler.place(big, emptyList(), screen)
        val second = WindowTiler.place(big, listOf(WindowTiler.Rect(first.first, first.second, big.w, big.h)), screen)
        assertEquals(64 to 64, second)
    }
}

class MainWindowPlanTest {
    private val area = WindowTiler.Rect(0, 25, 1920, 1055) // below a menu bar
    private val pair = WindowTiler.Size(380 + 816, 640)    // controls + 800x480 DHU

    @Test
    fun placesBesideMainWindowWhenThereIsRoom() {
        val main = WindowTiler.Rect(1250, 49, 650, 700) // leaves 1250 px on the left: pair (1196) + margins fits
        val p = WindowTiler.plan(pair, emptyList(), main, area, allowCompact = true)
        assertEquals(null, p.newMainWindow)
        val r = WindowTiler.Rect(p.x, p.y, pair.w, pair.h)
        assertFalse(r.overlaps(main), "pair $r overlaps main $main")
        assertTrue(p.y >= area.y, "respects menu bar")
    }

    @Test
    fun docksMainWindowWhenItBlocksEverything() {
        val main = WindowTiler.Rect(300, 100, 1240, 820) // centered, leaves no room
        val p = WindowTiler.plan(pair, emptyList(), main, area, allowCompact = true)
        val dock = p.newMainWindow!!
        assertEquals(1920 - 440 - 24, dock.x)
        assertEquals(440, dock.w)
        assertFalse(WindowTiler.Rect(p.x, p.y, pair.w, pair.h).overlaps(dock))
    }

    @Test
    fun withoutCompactItCascadesInstead() {
        val main = WindowTiler.Rect(300, 100, 1240, 820)
        val p = WindowTiler.plan(pair, emptyList(), main, area, allowCompact = false)
        assertEquals(null, p.newMainWindow)
        assertEquals(24 to 49, p.x to p.y)
    }
}

class WirelessDeviceTest {
    @Test
    fun detectsWirelessSerials() {
        val dev = { s: String -> com.headunitmanager.model.AdbDevice(s, com.headunitmanager.model.AdbState.DEVICE) }
        assertTrue(dev("192.168.100.160:39923").isWireless)
        assertTrue(dev("adb-R9AMC1BF8VJ-Xyz12a._adb-tls-connect._tcp").isWireless)
        assertFalse(dev("R9AMC1BF8VJ").isWireless)
        assertFalse(dev("emulator-5554").isWireless)
    }
}

class OversizedPairTest {
    @Test
    fun docksMainWindowEvenWhenThePairCannotFit() {
        val area = WindowTiler.Rect(0, 25, 1512, 957)          // 14" MacBook Pro, default scaling
        val pair = WindowTiler.Size(380 + 1296, 760)            // controls + 1280x720 DHU: wider than the screen
        val main = WindowTiler.Rect(300, 150, 820, 560)
        val p = WindowTiler.plan(pair, emptyList(), main, area, allowCompact = true)
        assertEquals(24 to 49, p.x to p.y)
        assertEquals(1512 - 440 - 24, p.newMainWindow!!.x)
    }
}
