package com.headunitlab

import com.headunitlab.adb.AdbClient
import com.headunitlab.adb.CommandRunner
import com.headunitlab.adb.ProcessResult
import com.headunitlab.adb.ProcessRunner
import com.headunitlab.engine.DeviceManager
import com.headunitlab.engine.EngineTools
import com.headunitlab.model.SessionStatus
import com.headunitlab.store.StateStore
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HostPortTest {
    private val fake = FakeTools("A", "B", "C", "D")

    @AfterTest fun close() = fake.close()

    @Test
    fun startingAllDevicesGivesEachItsOwnPort() = runBlocking<Unit> {
        fake.put("delay-forward", "0.2")
        val engine = fake.engine()
        engine.refresh()
        val ports = engine.startAllAndWait().mapValues { assertIs<SessionStatus.Running>(it.value).localPort }
        assertEquals(4, ports.values.toSet().size, "ports: $ports")
        assertEquals(ports.map { (serial, port) -> "$serial tcp:$port tcp:5277" }.toSet(), fake.lines("forwards").toSet())
    }

    @Test
    fun portsAreFreeAgainAfterAStop() = runBlocking<Unit> {
        val engine = fake.engine()
        engine.refresh()
        val first = assertIs<SessionStatus.Running>(engine.startSession("A")).localPort
        engine.stopSession("A")
        assertEquals(first, assertIs<SessionStatus.Running>(engine.startSession("B")).localPort)
    }

    @Test
    fun aForwardWeDidNotSeeIsNeverTakenOver() = runBlocking<Unit> {
        fake.put("forwards", "other tcp:5277 tcp:5277\n")
        val settings = fake.engine().store.file
        // Another program forwards the port right after we listed the forwards.
        val blind = CommandRunner { cmd, ms -> if (cmd.drop(1) == listOf("forward", "--list")) ProcessResult(0, "", "") else ProcessRunner.run(cmd, ms) }
        val engine = DeviceManager(StateStore(settings), dataDir = File(fake.dir, "data2"), tools = { e ->
            val real = EngineTools.installed(e, File(fake.dir, "data2"))
            EngineTools(AdbClient(e::resolvedAdbPath, blind), real.launcher, real.mirror, real.containers)
        })
        engine.refresh()
        val port = assertIs<SessionStatus.Running>(engine.startSession("A")).localPort!!
        engine.stopSession("A")
        engine.shutdown()
        assertTrue(port != 5277)
        assertEquals(listOf("other tcp:5277 tcp:5277"), fake.lines("forwards"))
    }
}
