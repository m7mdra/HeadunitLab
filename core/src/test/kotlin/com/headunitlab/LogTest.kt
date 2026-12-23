package com.headunitlab

import com.headunitlab.engine.DeviceManager
import com.headunitlab.engine.LogBuffer
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class LogBufferTest {
    private fun filled(n: Int) = (1..n).fold(LogBuffer()) { log, i -> log + "line $i" }

    @Test
    fun keepsTheNewestLinesAndCountsAll() {
        val log = filled(2005)
        assertEquals(2000, log.lines.size)
        assertEquals("line 6" to "line 2005", log.lines.first() to log.lines.last())
        assertEquals(2005, log.total)
    }

    @Test
    fun sinceReturnsOnlyNewLines() {
        val log = LogBuffer() + "a" + "b" + "a"
        assertEquals(listOf("b", "a"), log.since(1))
        assertEquals(emptyList(), log.since(3))
        assertEquals(log.lines, log.since(99), "a count from an earlier engine")
        assertEquals(2000, filled(2005).since(0).size)
    }

    @Test
    fun clearingKeepsCounting() {
        val log = filled(3).cleared() + "new"
        assertEquals(listOf("new"), log.since(3))
    }
}

class LogcatRestartTest {
    @Test
    fun logcatConnectsAgainWhenItEnds() = runBlocking<Unit> {
        FakeTools("A").use { fake ->
            fun line(n: Int) = "11-11 08:00:0$n.000  4242  4250 I GH.Car: frame $n\n"
            fake.put("logcat", line(1))
            val engine = fake.engine()
            engine.refresh()
            engine.setLogcat("A", true)
            fun log() = engine.logs.value[DeviceManager.logcatKey("A")]?.lines.orEmpty()
            waitUntil("first stream ended") { log().any { "connecting again" in it } }
            fake.put("logcat", line(2))
            waitUntil("second stream") { log().any { "frame 2" in it } }

            engine.setLogcat("A", false)
            Thread.sleep(300)
            val calls = fake.lines("calls").size
            Thread.sleep(2500)
            assertEquals(calls, fake.lines("calls").size, "adb calls after logcat was turned off")
        }
    }
}
