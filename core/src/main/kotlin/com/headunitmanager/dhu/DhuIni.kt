package com.headunitmanager.dhu

import com.headunitmanager.model.DhuConfig

/** Converts between [DhuConfig] and DHU's `.ini` format. */
object DhuIni {

    /** Renders only the options that are set. Returns "" when nothing is set. */
    fun render(c: DhuConfig): String {
        val general = buildList {
            fun put(key: String, value: Any?) {
                when (value) {
                    null -> {}
                    is List<*> -> if (value.isNotEmpty()) add("$key = ${value.joinToString(",")}")
                    else -> add("$key = $value")
                }
            }
            put("inputmode", c.inputMode)
            put("touch", c.touch)
            put("controller", c.controller)
            put("touchpad", c.touchpad)
            put("touchpadnavigation", c.touchpadNavigation)
            put("touchpadtapasselect", c.touchpadTapAsSelect)
            put("touchpaduiabsolute", c.touchpadUiAbsolute)
            put("resolution", c.resolution)
            put("dpi", c.dpi)
            put("realdpi", c.realDpi)
            put("normalizedpi", c.normalizeDpi)
            put("framerate", c.framerate)
            put("marginwidth", c.marginWidth)
            put("marginheight", c.marginHeight)
            put("margins", c.margins)
            put("contentinsets", c.contentInsets)
            put("stablecontentinsets", c.stableContentInsets)
            put("cropmargins", c.cropMargins)
            put("pixelaspectratio", c.pixelAspectRatio)
            put("instrumentcluster", c.instrumentCluster)
            put("navcluster", c.navCluster)
            put("phonecluster", c.phoneCluster)
            put("playbackstatus", c.playbackStatus)
            put("driverposition", c.driverPosition)
            put("windowleft", c.windowLeft)
            put("windowtop", c.windowTop)
            put("fueltypes", c.fuelTypes)
            put("evconnectors", c.evConnectors)
        }
        val sb = StringBuilder()
        if (general.isNotEmpty()) {
            sb.append("[general]\n")
            general.forEach { sb.append(it).append('\n') }
        }
        if (c.sensors.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append("[sensors]\n")
            DhuConfig.SENSORS.filter { it in c.sensors }.forEach { sb.append(it).append(" = true\n") }
        }
        if (c.extraIni.isNotBlank()) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(c.extraIni.trim()).append('\n')
        }
        return sb.toString()
    }

    /**
     * Imports an existing .ini. Known `[general]` and `[sensors]` keys become structured fields;
     * everything else (unknown keys, other sections such as `[display:cluster]`) goes to [DhuConfig.extraIni].
     */
    fun parse(text: String): DhuConfig {
        var c = DhuConfig()
        val sensors = mutableSetOf<String>()
        val extra = StringBuilder()
        var section = "general" // keys before any header are treated as [general]
        var extraSectionOpen: String? = null

        fun addExtra(line: String) {
            if (extraSectionOpen != section) {
                if (extra.isNotEmpty()) extra.append('\n')
                extra.append('[').append(section).append("]\n")
                extraSectionOpen = section
            }
            extra.append(line).append('\n')
        }

        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length - 1).trim()
                continue
            }
            val eq = line.indexOf('=')
            if (eq <= 0) { addExtra(line); continue }
            val key = line.substring(0, eq).trim().lowercase()
            val value = line.substring(eq + 1).trim()

            when (section.lowercase()) {
                "general" -> {
                    val updated = applyGeneral(c, key, value)
                    if (updated == null) addExtra(line) else c = updated
                }
                "sensors" -> {
                    if (key in DhuConfig.SENSORS) { if (value.toBool() == true) sensors += key }
                    else addExtra(line)
                }
                else -> addExtra(line)
            }
        }
        return c.copy(sensors = sensors, extraIni = extra.toString().trim())
    }

    private fun String.toBool(): Boolean? = when (lowercase()) {
        "true", "1", "yes", "on" -> true
        "false", "0", "no", "off" -> false
        else -> null
    }

    private fun String.toList(): List<String> = split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** Returns the updated config, or null if [key] isn't a known [general] option (or the value is invalid). */
    private fun applyGeneral(c: DhuConfig, key: String, v: String): DhuConfig? = when (key) {
        "inputmode" -> c.copy(inputMode = v)
        "touch" -> v.toBool()?.let { c.copy(touch = it) }
        "controller" -> v.toBool()?.let { c.copy(controller = it) }
        "touchpad" -> v.toBool()?.let { c.copy(touchpad = it) }
        "touchpadnavigation" -> v.toBool()?.let { c.copy(touchpadNavigation = it) }
        "touchpadtapasselect" -> v.toBool()?.let { c.copy(touchpadTapAsSelect = it) }
        "touchpaduiabsolute" -> v.toBool()?.let { c.copy(touchpadUiAbsolute = it) }
        "resolution" -> c.copy(resolution = v)
        "dpi" -> v.toIntOrNull()?.let { c.copy(dpi = it) }
        "realdpi" -> v.toIntOrNull()?.let { c.copy(realDpi = it) }
        "normalizedpi" -> v.toBool()?.let { c.copy(normalizeDpi = it) }
        "framerate" -> v.toIntOrNull()?.let { c.copy(framerate = it) }
        "marginwidth" -> v.toIntOrNull()?.let { c.copy(marginWidth = it) }
        "marginheight" -> v.toIntOrNull()?.let { c.copy(marginHeight = it) }
        "margins" -> c.copy(margins = v)
        "contentinsets" -> c.copy(contentInsets = v)
        "stablecontentinsets" -> c.copy(stableContentInsets = v)
        "cropmargins" -> v.toBool()?.let { c.copy(cropMargins = it) }
        "pixelaspectratio" -> c.copy(pixelAspectRatio = v)
        "instrumentcluster" -> v.toBool()?.let { c.copy(instrumentCluster = it) }
        "navcluster" -> v.toBool()?.let { c.copy(navCluster = it) }
        "phonecluster" -> v.toBool()?.let { c.copy(phoneCluster = it) }
        "playbackstatus" -> v.toBool()?.let { c.copy(playbackStatus = it) }
        "driverposition" -> c.copy(driverPosition = v)
        "windowleft" -> v.toIntOrNull()?.let { c.copy(windowLeft = it) }
        "windowtop" -> v.toIntOrNull()?.let { c.copy(windowTop = it) }
        "fueltypes" -> c.copy(fuelTypes = v.toList())
        "evconnectors" -> c.copy(evConnectors = v.toList())
        else -> null
    }
}
