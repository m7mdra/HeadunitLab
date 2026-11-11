package com.headunitmanager.model

import kotlinx.serialization.Serializable

/**
 * Every DHU `.ini` option documented at developer.android.com/training/cars/testing/dhu.
 * `null` means "not set": the key is left out of the generated file, so DHU's default
 * (or the profile's base .ini) applies.
 */
@Serializable
data class DhuConfig(
    // ---- input
    val inputMode: String? = null,          // default | touch | rotary | hybrid
    val touch: Boolean? = null,
    val controller: Boolean? = null,
    val touchpad: Boolean? = null,
    val touchpadNavigation: Boolean? = null,
    val touchpadTapAsSelect: Boolean? = null,
    val touchpadUiAbsolute: Boolean? = null,

    // ---- video
    val resolution: String? = null,         // 800x480 | 1280x720 | 1920x1080
    val dpi: Int? = null,
    val realDpi: Int? = null,
    val normalizeDpi: Boolean? = null,
    val framerate: Int? = null,
    val marginWidth: Int? = null,
    val marginHeight: Int? = null,
    val margins: String? = null,            // top,bottom,left,right
    val contentInsets: String? = null,
    val stableContentInsets: String? = null,
    val cropMargins: Boolean? = null,
    val pixelAspectRatio: String? = null,

    // ---- windows / misc
    val instrumentCluster: Boolean? = null,
    val navCluster: Boolean? = null,
    val phoneCluster: Boolean? = null,
    val playbackStatus: Boolean? = null,
    val driverPosition: String? = null,     // left | center | right
    val windowLeft: Int? = null,
    val windowTop: Int? = null,
    val fuelTypes: List<String>? = null,
    val evConnectors: List<String>? = null,

    // ---- [sensors]: names of enabled sensors
    val sensors: Set<String> = emptySet(),

    /** Raw .ini text appended as-is (e.g. a `[display:cluster]` section). */
    val extraIni: String = "",

    /** Command-line flag `-t`: keep DHU windows on top. */
    val alwaysOnTop: Boolean = false,
) {
    val isEmpty: Boolean get() = this == DhuConfig(alwaysOnTop = alwaysOnTop)

    companion object {
        val INPUT_MODES = listOf("default", "touch", "rotary", "hybrid")
        val RESOLUTIONS = listOf("800x480", "1280x720", "1920x1080")
        val DRIVER_POSITIONS = listOf("left", "center", "right")
        val FUEL_TYPES = listOf(
            "unleaded", "leaded", "diesel-1", "diesel-2", "biodiesel", "e85",
            "lpg", "cng", "lng", "hydrogen", "electric", "other", "unknown",
        )
        val EV_CONNECTORS = listOf(
            "j1772", "mennekes", "chademo", "combo-1", "combo-2", "roadster",
            "hpwc", "gbt", "supercharger", "other", "unknown",
        )
        val SENSORS = listOf(
            "accelerometer", "compass", "driving_status", "fuel", "gyroscope", "location",
            "night_mode", "odometer", "speed", "toll_card", "gps_satellite", "parking_brake", "gear",
        )
    }
}
