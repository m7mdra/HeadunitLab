package com.headunitlab.tui

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** How the terminal interface reaches the engine: the methods of the control API. */
interface Engine {
    /** Fails with an [EngineException] whose message is for the user. */
    fun call(method: String, params: JsonObject = JsonObject(emptyMap())): JsonObject

    /** Starts an engine after [EngineGone], or finds the one that runs by now. */
    fun restart()
}

open class EngineException(message: String) : Exception(message)

class EngineGone : EngineException("The engine has stopped")

internal class EngineTooOld : EngineException("The running engine is an older version. Quit the Headunit Lab app or run `hlab engine stop`, then try again.")

/** The answer of the `status` method. */
@Serializable
internal data class Status(
    val pid: Long = 0,
    val adbError: String? = null,
    val configError: String? = null,
    val mirrorAvailable: Boolean = false,
    val update: Update? = null,
    val devices: List<Device> = emptyList(),
) {
    @Serializable
    data class Update(val current: String, val latest: String, val url: String = "")
}

@Serializable
internal data class Device(
    val serial: String,
    val title: String,
    val state: String,
    val emulator: Boolean = false,
    val wireless: Boolean = false,
    val profile: String,
    val profileId: String = "",
    val transport: String = "adb",
    val headUnitServer: String = "unknown",
    val session: Session = Session(),
    val alias: String? = null,
    val model: String? = null,
    val mirroring: Boolean = false,
    val autoStart: Boolean = false,
    val logcat: Boolean = false,
    val route: Route? = null,
) {
    val usable: Boolean get() = state == "device"
    val connection: String get() = if (emulator) "emulator" else if (wireless) "Wi-Fi" else "USB"

    @Serializable
    data class Session(
        val state: String = "idle",
        val step: String? = null,
        val port: Int? = null,
        val embedded: Boolean = false,
        val message: String? = null,
    ) {
        val active: Boolean get() = state == "starting" || state == "running"
    }

    @Serializable
    data class Route(val name: String, val progress: Double, val speedKmh: Double, val elapsedSec: Long, val totalSec: Long)
}
