package com.headunitmanager.model

import kotlinx.serialization.Serializable
import java.util.UUID

/** State reported by `adb devices`. */
enum class AdbState(val raw: String, val label: String) {
    DEVICE("device", "Online"),
    OFFLINE("offline", "Offline"),
    UNAUTHORIZED("unauthorized", "Unauthorized"),
    NO_PERMISSIONS("no permissions", "No permissions"),
    AUTHORIZING("authorizing", "Authorizing"),
    CONNECTING("connecting", "Connecting"),
    BOOTLOADER("bootloader", "Bootloader"),
    RECOVERY("recovery", "Recovery"),
    SIDELOAD("sideload", "Sideload"),
    UNKNOWN("unknown", "Unknown");

    val isUsable: Boolean get() = this == DEVICE

    companion object {
        fun parse(raw: String): AdbState =
            entries.firstOrNull { raw.startsWith(it.raw) } ?: UNKNOWN
    }
}

data class AdbDevice(
    val serial: String,
    val state: AdbState,
    val model: String? = null,
    val product: String? = null,
    val deviceName: String? = null,
    val transportId: String? = null,
) {
    /** Emulators are listed as `emulator-<consolePort>`. */
    val isEmulator: Boolean get() = serial.startsWith("emulator-")

    /** Console port of an emulator (used for `adb emu redir`). */
    val emulatorConsolePort: Int?
        get() = if (isEmulator) serial.removePrefix("emulator-").toIntOrNull() else null

    val displayName: String
        get() = model?.replace('_', ' ') ?: deviceName ?: serial
}

/** How the host port reaches the head unit server on the device. */
@Serializable
enum class ForwardMode {
    /** `adb -s <serial> forward tcp:<local> tcp:<remote>` — works for phones and emulators. */
    ADB_FORWARD,

    /** `adb -s emulator-N emu redir add tcp:<local>:<remote>` — emulators only; survives adb restarts. */
    EMULATOR_REDIR,
}

/**
 * A DHU launch profile. Assigned per device (by serial).
 *
 * [argsTemplate] placeholders: `{port}`, `{config}`, `{serial}`.
 * Tokens containing `{config}` are dropped when [configPath] is blank.
 */
@Serializable
data class HeadunitProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    /** DHU .ini file (resolution, dpi, night mode, input...). Blank = DHU default. */
    val configPath: String = "",
    /** Preferred host port. If taken, the next free port is used. */
    val preferredLocalPort: Int = DEFAULT_HU_PORT,
    /** Port the head unit server listens on, on the device. */
    val remotePort: Int = DEFAULT_HU_PORT,
    val argsTemplate: String = DEFAULT_ARGS_TEMPLATE,
    val forwardMode: ForwardMode = ForwardMode.ADB_FORWARD,
) {
    companion object {
        const val DEFAULT_HU_PORT = 5277
        const val DEFAULT_ARGS_TEMPLATE = "--adb={port} -c {config}"
        const val DEFAULT_ID = "default"

        fun default() = HeadunitProfile(id = DEFAULT_ID, name = "Default")
    }
}

@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Serializable
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Blank = auto-detect from ANDROID_HOME / ANDROID_SDK_ROOT / default SDK locations / PATH. */
    val adbPath: String = "",
    val dhuPath: String = "",
    val pollIntervalMs: Long = 2000,
    /** Bring the DHU window to front right after it starts. */
    val focusOnStart: Boolean = true,
    /** Stop DHU + remove forward when its device disappears. */
    val autoStopOnDisconnect: Boolean = true,
    /**
     * Opens Android Auto on the device; the user then picks ⋮ → "Start head unit server".
     * (Google documents no adb command to start the server itself.)
     */
    val openAndroidAutoCommand: String = DEFAULT_OPEN_AA_COMMAND,
) {
    companion object {
        const val AA_PACKAGE = "com.google.android.projection.gearhead"
        const val DEFAULT_OPEN_AA_COMMAND =
            "monkey -p $AA_PACKAGE -c android.intent.category.LAUNCHER 1"
    }
}

/** Everything persisted to disk. */
@Serializable
data class PersistedState(
    val settings: AppSettings = AppSettings(),
    val profiles: List<HeadunitProfile> = listOf(HeadunitProfile.default()),
    /** serial -> profile id */
    val assignments: Map<String, String> = emptyMap(),
)

/** Whether the Android Auto head unit server is listening on the device. */
enum class ServerStatus { UNKNOWN, RUNNING, NOT_RUNNING }

sealed interface SessionStatus {
    data object Idle : SessionStatus
    data class Starting(val step: String) : SessionStatus
    data class Running(val localPort: Int, val pid: Long) : SessionStatus
    data class Failed(val message: String) : SessionStatus
}

/** Everything the UI needs to render one device row. */
data class DeviceRow(
    val device: AdbDevice,
    val profile: HeadunitProfile,
    val serverStatus: ServerStatus,
    val session: SessionStatus,
)
