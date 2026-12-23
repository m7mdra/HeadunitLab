package com.headunitlab

import com.headunitlab.adb.AdbClient
import com.headunitlab.adb.AdbParser
import com.headunitlab.adb.ProcessResult
import com.headunitlab.model.AdbState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AdbParserTest {

    @Test
    fun parsesMixedDeviceList() {
        val out = """
            * daemon not running; starting now at tcp:5037
            * daemon started successfully
            List of devices attached
            R58M12ABCDE            device usb:1-1 product:beyond1lte model:SM_G973F device:beyond1 transport_id:3
            emulator-5554          device product:sdk_gphone64_arm64 model:sdk_gphone64_arm64 device:emu64a transport_id:1
            0123abcd               unauthorized usb:1-2 transport_id:4
            9A281FFAZ00XYZ         no permissions (missing udev rules? user is in the plugdev group); see [http://developer.android.com/tools/device.html] usb:1-3 transport_id:5
            0123456789ABCDEF       offline transport_id:6

        """.trimIndent()

        val devices = AdbParser.parseDevices(out)
        assertEquals(5, devices.size)

        val phone = devices[0]
        assertEquals("R58M12ABCDE", phone.serial)
        assertEquals(AdbState.DEVICE, phone.state)
        assertEquals("SM_G973F", phone.model)
        assertEquals("SM G973F", phone.displayName)
        assertFalse(phone.isEmulator)

        val emu = devices[1]
        assertTrue(emu.isEmulator)
        assertEquals(5554, emu.emulatorConsolePort)

        assertEquals(AdbState.UNAUTHORIZED, devices[2].state)
        assertNull(devices[2].model)
        assertEquals(AdbState.NO_PERMISSIONS, devices[3].state)
        assertEquals(AdbState.OFFLINE, devices[4].state)
        assertFalse(devices[4].state.isUsable)
    }

    @Test
    fun serialsCanContainSpaces() {
        val serial = "adb-R9-Xyz (2)._adb-tls-connect._tcp"
        val d = AdbParser.parseDevices("$serial device product:p model:M device:d transport_id:1").single()
        assertEquals(listOf(serial, AdbState.DEVICE, "M"), listOf(d.serial, d.state, d.model))
        assertTrue(d.isWireless)
        assertEquals(AdbParser.Forward(serial, "tcp:5278", "tcp:5277"), AdbParser.parseForwardList("$serial tcp:5278 tcp:5277").single())
        val s = com.headunitlab.adb.WirelessParser.parseServices("adb-R9-Xyz (2)\t_adb-tls-connect._tcp\t192.0.2.1:37145").single()
        assertEquals("adb-R9-Xyz (2)" to "_adb-tls-connect._tcp", s.name to s.type)
    }

    @Test
    fun anUnknownStateKeepsTheFirstWordAsSerial() {
        val d = AdbParser.parseDevices("ABC123 rescue usb:1-1 transport_id:2").single()
        assertEquals("ABC123" to AdbState.UNKNOWN, d.serial to d.state)
    }

    @Test
    fun emptyListWhenNoDevices() {
        assertEquals(emptyList(), AdbParser.parseDevices("List of devices attached\n\n"))
    }

    @Test
    fun detectsListeningPortInProcNetTcp() {
        // 5277 = 0x149D, state 0A = LISTEN
        val procNet = """
              sl  local_address                         remote_address                        st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
               0: 00000000000000000000000000000000:149D 00000000000000000000000000000000:0000 0A 00000000:00000000 00:00000000 00000000 10123        0 123 1
               1: 0100007F:13AD 00000000:0000 0A 00000000:00000000 00:00000000 00000000  2000        0 456 1
        """.trimIndent()
        assertTrue(AdbParser.isPortListening(procNet, 5277))
        assertTrue(AdbParser.isPortListening(procNet, 5037))
        assertFalse(AdbParser.isPortListening(procNet, 5278))
    }

    @Test
    fun establishedConnectionIsNotListening() {
        val procNet = "   0: 0100007F:149D 0100007F:C350 01 00000000:00000000 00:00000000 00000000 10123 0 1 1"
        assertFalse(AdbParser.isPortListening(procNet, 5277))
    }

    @Test
    fun parsesResolvedComponent() {
        val brief = """
            priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=false
            com.google.android.projection.gearhead/.companion.settings.DefaultSettingsActivity
        """.trimIndent()
        assertEquals(
            "com.google.android.projection.gearhead/.companion.settings.DefaultSettingsActivity",
            AdbParser.parseResolvedComponent(brief),
        )
        assertEquals(
            "com.google.android.projection.gearhead/com.google.android.apps.auto.Foo\$Bar",
            AdbParser.parseResolvedComponent("com.google.android.projection.gearhead/com.google.android.apps.auto.Foo\$Bar\n"),
        )
        assertNull(AdbParser.parseResolvedComponent("No activity found"))
        assertNull(AdbParser.parseResolvedComponent(""))
    }

    @Test
    fun detectsFailedActivityLaunches() {
        // monkey on Android 10+, where Android Auto has no launcher icon
        assertTrue(AdbParser.launchFailed("  bash arg: -p\n** No activities found to run, monkey aborted."))
        assertTrue(AdbParser.launchFailed("Error: Activity class {com.google.android.projection.gearhead/x} does not exist."))
        assertTrue(AdbParser.launchFailed("Error: Activity not started, unable to resolve Intent { act=foo }"))
        assertFalse(AdbParser.launchFailed("Starting: Intent { act=com.android.settings.action.IA_SETTINGS pkg=com.google.android.projection.gearhead }"))
        assertFalse(AdbParser.launchFailed("Events injected: 1\n## Network stats: elapsed time=12ms"))
    }

    @Test
    fun netstatFallback() {
        val ns = """
            Proto Recv-Q Send-Q Local Address           Foreign Address         State
            tcp6       0      0 :::5277                 :::*                    LISTEN
        """.trimIndent()
        assertTrue(AdbParser.isPortListeningNetstat(ns, 5277))
        assertFalse(AdbParser.isPortListeningNetstat(ns, 52770))
        assertFalse(AdbParser.isPortListeningNetstat(ns, 277))
    }

    /** Real `adb forward --list` output from a machine running three DHU sessions. */
    private val realForwardList = """
        0123abcd tcp:5278 tcp:5277
        R58M12ABCDE tcp:65493 localabstract:com.example.app
        R58M12ABCDE tcp:5279 tcp:5277
        emulator-5554 tcp:5277 tcp:5277
    """.trimIndent()

    @Test
    fun parsesForwardListHostPorts() {
        val ports = AdbParser.parseForwardList(realForwardList).mapNotNull { it.hostPort }.toSet()
        assertEquals(setOf(5278, 65493, 5279, 5277), ports)
    }

    @Test
    fun findsExistingHeadunitForwardsPerDevice() = runTest {
        val client = AdbClient(adbPath = { "adb" }, runner = { _, _ -> ProcessResult(0, realForwardList, "") })
        assertEquals(listOf(5278), client.existingForwards("0123abcd", 5277))
        // localabstract forward must not be mistaken for a head unit forward
        assertEquals(listOf(5279), client.existingForwards("R58M12ABCDE", 5277))
        assertEquals(listOf(5277), client.existingForwards("emulator-5554", 5277))
        assertEquals(emptyList(), client.existingForwards("unknown", 5277))
    }
}
