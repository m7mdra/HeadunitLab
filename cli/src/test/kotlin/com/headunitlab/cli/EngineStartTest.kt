package com.headunitlab.cli

import com.github.ajalt.clikt.core.parse
import com.headunitlab.control.ControlFile
import com.headunitlab.control.EngineLock
import com.headunitlab.store.StateStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** `hlab` starting a real engine process, in the test's own home folder. */
class EngineStartTest {
    private val config = File(StateStore.appDataDir(), "test-config.json").apply {
        parentFile.mkdirs()
        writeText("""{"settings":{"adbPath":"/nowhere/adb","dockerPath":"/nowhere/docker","mirrorPath":"/nowhere/scrcpy","checkForUpdates":false}}""")
    }

    private fun hlab(vararg args: String): String {
        val out = ByteArrayOutputStream()
        val old = System.out
        System.setOut(PrintStream(out, true))
        try { cli().parse(listOf("--config", config.path) + args) } finally { System.setOut(old) }
        return out.toString()
    }

    @AfterTest fun stop() { hlab("engine", "stop") }

    @Test
    fun aCommandRightAfterAnEngineStopWaitsForTheOldEngine() {
        // The old engine: no control file anymore, but still busy ending its sessions.
        val old = assertNotNull(EngineLock.acquire())
        thread { Thread.sleep(3_000); old.close() }
        assertTrue("adb unavailable" in hlab("status"), "answered by the new engine")
        assertNotNull(ControlFile.live())
    }
}
