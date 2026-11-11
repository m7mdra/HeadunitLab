package com.headunitmanager.engine

import java.util.Locale

/**
 * Builders for DHU console commands (developer.android.com/training/cars/testing/dhu#dhu-commands)
 * and the `[sensors]` each one needs to be accepted by Android Auto.
 */
object DhuCommands {
    private val sensorFor = mapOf(
        "speed" to "speed",
        "fuel" to "fuel",
        "range" to "fuel",
        "lowfuel" to "fuel",
        "location" to "location",
        "gear" to "gear",
        "parking_brake" to "parking_brake",
        "accel" to "accelerometer",
        "gyro" to "gyroscope",
        "compass" to "compass",
        "odometer" to "odometer",
        "tollcard" to "toll_card",
        "gps_satellite" to "gps_satellite",
    )

    /** Sensors a (possibly `;`-joined) command line depends on. */
    fun requiredSensors(commandLine: String): Set<String> =
        commandLine.split(';').mapNotNull { sensorFor[it.trim().substringBefore(' ').lowercase()] }.toSet()

    /** DHU gear values: 0 neutral, 100 drive, 101 park, 102 reverse. */
    enum class Gear(val value: Int) { N(0), D(100), P(101), R(102) }

    fun gear(g: Gear) = "gear ${g.value}"
    fun speedKmh(kmh: Double) = "speed %.2f".format(Locale.ROOT, kmh / 3.6)
    fun fuel(percent: Int) = "fuel ${percent.coerceIn(0, 100)}"
    fun range(km: Int) = "range ${km.coerceAtLeast(0)}"
    fun parkingBrake(engaged: Boolean) = "parking_brake $engaged"
    fun location(lat: Double, lon: Double) = "location %.6f %.6f".format(Locale.ROOT, lat, lon)
    fun keycode(name: String) = "keycode $name"

    /** "Drive": restrictions on, parking brake off, gear D. "Park": the reverse. */
    fun drive() = "restrict all; parking_brake false; gear ${Gear.D.value}"
    fun park() = "restrict none; speed 0; gear ${Gear.P.value}; parking_brake true"

    val KEYCODES = listOf(
        "home", "back", "call", "endcall", "search", "media_play_pause", "media_play", "media_pause",
        "media_next", "media_previous", "media", "navigation", "tel",
    )
}
