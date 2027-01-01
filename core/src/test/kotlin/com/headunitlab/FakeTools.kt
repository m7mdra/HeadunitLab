package com.headunitlab

import com.headunitlab.engine.DeviceManager
import com.headunitlab.model.PersistedState
import com.headunitlab.model.SessionStatus
import com.headunitlab.store.StateStore
import java.io.File
import java.nio.file.Files

/** Real engines driving the stand-in `adb`, DHU and `docker` from `resources/fake`, which describe their settings files. */
class FakeTools(vararg serials: String) : AutoCloseable {
    val dir: File = Files.createTempDirectory("hlab-fake").toFile()
    private val engines = mutableListOf<DeviceManager>()

    init {
        for (name in listOf("adb", "dhu", "docker")) File(dir, name).apply {
            writeBytes(FakeTools::class.java.getResourceAsStream("/fake/$name")!!.readBytes())
            setExecutable(true)
        }
        devices(*serials)
    }

    fun devices(vararg serials: String) = put("devices", serials.joinToString("") { "$it\n" })
    fun put(name: String, text: String = "") = File(dir, name).writeText(text)
    fun remove(name: String) { File(dir, name).delete() }
    fun lines(name: String): List<String> = File(dir, name).takeIf { it.exists() }?.readLines().orEmpty()

    val dockerPath: String get() = File(dir, "docker").path

    fun engine(state: PersistedState = PersistedState()): DeviceManager {
        val settings = state.settings.copy(
            adbPath = File(dir, "adb").path, dhuPath = File(dir, "dhu").path,
            dockerPath = state.settings.dockerPath.ifBlank { File(dir, "no-docker").path },
            mirrorPath = state.settings.mirrorPath.ifBlank { File(dir, "no-scrcpy").path },
            pollIntervalMs = 500, focusOnStart = false, checkForUpdates = false,
        )
        val store = StateStore(File(dir, "state-${engines.size}.json")).also { it.save(state.copy(settings = settings)) }
        return DeviceManager(store, dataDir = File(dir, "data")).also { engines += it }
    }

    override fun close() = engines.forEach { it.shutdown() }
}

fun DeviceManager.session(serial: String): SessionStatus? = rows.value.firstOrNull { it.device.serial == serial }?.session

/** Waits for [condition]; fails with [what] when it takes longer than [ms]. */
fun waitUntil(what: String, ms: Long = 8000, condition: () -> Boolean) {
    val end = System.nanoTime() + ms * 1_000_000
    while (!condition()) {
        if (System.nanoTime() > end) throw AssertionError("Timed out waiting: $what")
        Thread.sleep(20)
    }
}
