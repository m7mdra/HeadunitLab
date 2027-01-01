package com.headunitlab.model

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

    /** Connected over Wi-Fi: serial is `ip:port` or an mDNS name (`adb-…._adb-tls-connect._tcp`). */
    val isWireless: Boolean
        get() = !isEmulator && (Regex("^[\\w.\\[\\]:-]+:\\d+$").matches(serial) || "_adb-tls-connect" in serial)

    /** Console port of an emulator (used for `adb emu redir`). */
    val emulatorConsolePort: Int?
        get() = if (isEmulator) serial.removePrefix("emulator-").toIntOrNull() else null

    val displayName: String
        get() = model?.replace('_', ' ') ?: deviceName ?: serial
}

/** How DHU talks to the phone. */
@Serializable
enum class Transport {
    /** Head unit server on the phone + `adb forward` (works for phones and emulators). */
    ADB,

    /** Android Open Accessory over USB (`--usb=<serial>`). Physical devices only; no head unit server needed. */
    USB,
}

/** Where DHU is shown. */
@Serializable
enum class DisplayMode {
    /** DHU's own native window, docked next to the controls window. */
    WINDOW,

    /** DHU runs in a Linux container (Docker) and is shown inside the controls window over VNC. */
    EMBEDDED,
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
 * `{config}` expands to every config file for the launch (base .ini first, then the generated one,
 * so profile settings win); a preceding flag such as `-c` is repeated for each file.
 */
@Serializable
data class HeadunitProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    /**
     * Optional base DHU .ini, read only (e.g. `config/default_720p.ini`, relative to the DHU folder).
     * Settings in [dhu] are layered on top of it.
     */
    val configPath: String = "",
    /** DHU options edited in the app; written to a generated .ini at launch. */
    val dhu: DhuConfig = DhuConfig(),
    /** Preferred host port. If taken, the next free port is used. */
    val preferredLocalPort: Int = DEFAULT_HU_PORT,
    /** Port the head unit server listens on, on the device. */
    val remotePort: Int = DEFAULT_HU_PORT,
    val argsTemplate: String = DEFAULT_ARGS_TEMPLATE,
    val forwardMode: ForwardMode = ForwardMode.ADB_FORWARD,
    val transport: Transport = Transport.ADB,
    val display: DisplayMode = DisplayMode.WINDOW,
) {
    val isValid: Boolean get() = id.isNotBlank() && name.isNotBlank() && preferredLocalPort in 1024..65535 && remotePort in 1..65535

    /** One line for lists and pickers. */
    fun summary(): String {
        val parts = listOfNotNull(
            configPath.substringAfterLast('/').substringAfterLast('\\').ifBlank { null },
            dhu.resolution, dhu.dpi?.let { "${it}dpi" }, dhu.inputMode?.takeIf { it != "default" },
            "cluster".takeIf { dhu.instrumentCluster == true || dhu.navCluster == true || dhu.phoneCluster == true },
            "${dhu.sensors.size} sensors".takeIf { dhu.sensors.isNotEmpty() },
        )
        return parts.joinToString(" · ").ifBlank { "DHU defaults" }
    }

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
    /** Give each running DHU its own window position (unless its profile sets one). */
    val tileWindows: Boolean = true,
    /** Open a controls window per session, docked to the left of its DHU window. */
    val companionWindow: Boolean = true,
    /** Move the DHU window along when its controls window is moved (macOS needs Accessibility permission). */
    val keepTogether: Boolean = true,
    /** When head units don't fit next to the main window, dock it as a narrow list on the right edge. */
    val compactMainWindow: Boolean = true,
    /** Show the log pane in the main window (each session window always has its own log). */
    val showLog: Boolean = false,
    /** Ask GitHub once a day whether a newer release is out. */
    val checkForUpdates: Boolean = true,
    /** Extra app packages whose logcat output is shown (Android Auto is always included). */
    val logcatPackages: List<String> = emptyList(),
    /** docker CLI for the embedded display mode. Blank = auto-detect (Docker Desktop, OrbStack, PATH). */
    val dockerPath: String = "",
    /** Screen mirroring tool (scrcpy or compatible). Blank = auto-detect scrcpy. */
    val mirrorPath: String = "",
    /** Placeholders: {serial}, {name}. */
    val mirrorArgsTemplate: String = DEFAULT_MIRROR_ARGS,
    /**
     * Optional `adb shell` command that opens Android Auto, tried before the built-in ones.
     * The user then picks ⋮ → "Start head unit server" (Google documents no adb command for that).
     */
    val customOpenAndroidAutoCommand: String = "",
) {
    companion object {
        val POLL_INTERVAL_MS = 500L..60_000L
        const val DEFAULT_MIRROR_ARGS = "-s {serial} --window-title \"{name} ({serial})\" --stay-awake"
        const val AA_PACKAGE = "com.google.android.projection.gearhead"

        /**
         * Intents resolved through the package manager (`cmd package resolve-activity`) against the
         * Android Auto package, in order. The first one that resolves is started with `am start -n`.
         * Since Android 10 Android Auto has no launcher icon, so MAIN/LAUNCHER only helps on older devices.
         */
        val OPEN_ANDROID_AUTO_INTENTS = listOf(
            "-a com.android.settings.action.IA_SETTINGS",
            "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER",
            "-a android.intent.action.APPLICATION_PREFERENCES",
        )

        /** Last resort when nothing resolves: a component name known from current Android Auto builds. */
        const val OPEN_ANDROID_AUTO_FALLBACK =
            "am start -n $AA_PACKAGE/.companion.settings.DefaultSettingsActivity"
    }
}

/** Everything persisted to disk. */
@Serializable
data class PersistedState(
    val settings: AppSettings = AppSettings(),
    val profiles: List<HeadunitProfile> = listOf(HeadunitProfile.default()),
    /** serial -> profile id */
    val assignments: Map<String, String> = emptyMap(),
    /** serial -> friendly name */
    val aliases: Map<String, String> = emptyMap(),
    /** Devices whose DHU starts automatically when connected (and restarts if it crashes). */
    val autoStart: Set<String> = emptySet(),
) {
    /** Names of the devices assigned to a profile: the alias, or the serial without one. */
    fun devicesUsing(profileId: String): List<String> =
        assignments.filterValues { it == profileId }.keys.map { aliases[it] ?: it }
}

/** Whether the Android Auto head unit server is listening on the device. */
enum class ServerStatus { UNKNOWN, RUNNING, NOT_RUNNING }

sealed interface SessionStatus {
    data object Idle : SessionStatus
    data class Starting(val step: String) : SessionStatus
    /** [localPort] is null for USB (AOA) sessions; [vnc] is set for the embedded display mode. */
    data class Running(val localPort: Int?, val pid: Long, val vnc: VncEndpoint? = null) : SessionStatus
    data class Failed(val message: String) : SessionStatus
}

/** Where to reach an embedded DHU's screen. */
data class VncEndpoint(val host: String, val port: Int, val password: String)

/** Everything the UI needs to render one device row. */
data class DeviceRow(
    val device: AdbDevice,
    val profile: HeadunitProfile,
    val serverStatus: ServerStatus,
    val session: SessionStatus,
    val mirroring: Boolean = false,
    val alias: String? = null,
    val autoStart: Boolean = false,
    val route: RouteProgress? = null,
    val logcat: Boolean = false,
) {
    val title: String get() = alias ?: device.displayName
}

/** Screen placement of a session: our controls window docked to the left of the DHU window. */
data class SessionLayout(
    val panelX: Int?, val panelY: Int?, val panelW: Int, val panelH: Int,
    val dhuX: Int?, val dhuY: Int?, val dhuW: Int, val dhuH: Int,
)

/** Progress of a GPX route being played to a device. */
data class RouteProgress(
    val name: String,
    val fraction: Double,
    val speedKmh: Double,
    val elapsedSec: Long,
    val totalSec: Long,
)
