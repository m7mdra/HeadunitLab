package com.headunitlab.tui

import com.github.ajalt.mordant.input.KeyboardEvent
import com.headunitlab.engine.LogBuffer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A log that grows at the bottom: of a device (DHU or logcat) or of the app. */
internal class LogView(private val ui: Ui) {
    private data class Source(val target: String, val source: String, val title: String)

    private class Position(val source: Source, val next: Long?)

    @Volatile private var position = Position(APP, null)

    /** The device whose log this is, or null for the app's. */
    val serial: String? get() = position.source.target.takeIf { it != APP.target }

    private var lines = emptyList<String>()
    /** How many of the newest lines are below the visible part; 0 follows the log. */
    private var back = 0
    private var device: Device? = null
    private var kind = 0

    /** Shows the logs of [device], or the app's without one. */
    fun show(device: Device?) {
        this.device = device
        val source = when {
            device == null || kind == 2 -> APP
            kind == 1 -> Source(device.serial, "logcat", "${device.title} · logcat${if (device.logcat) "" else " (off)"}")
            else -> Source(device.serial, "dhu", "${device.title} · DHU")
        }
        val now = position.source
        if (source.target == now.target && source.source == now.source) {
            if (source != now) position = Position(source, position.next)
            return
        }
        position = Position(source, null)
        lines = emptyList()
        back = 0
        ui.wake()
    }

    /** Fetches the new lines on a background thread; the returned function adds them. */
    fun read(call: (String, JsonObject) -> JsonObject): () -> Unit {
        val asked = position
        val range = asked.next?.let { "after" to JsonPrimitive(it) } ?: ("tail" to JsonPrimitive(500))
        val answer = call("logs", JsonObject(mapOf("target" to JsonPrimitive(asked.source.target), "source" to JsonPrimitive(asked.source.source), range)))
        val new = answer.strings("lines")
        return {
            if (position === asked) {
                lines = (lines + new).takeLast(LogBuffer.MAX_LINES)
                if (back > 0) back = (back + new.size).coerceAtMost(maxOf(0, lines.size - 1))
                position = Position(asked.source, answer.long("next"))
            }
        }
    }

    fun onKey(key: KeyboardEvent): Boolean {
        when (key.key) {
            "PageUp" -> back = (back + 10).coerceAtMost(maxOf(0, lines.size - 1))
            "PageDown" -> back = maxOf(0, back - 10)
            "End" -> back = 0
            "Tab" -> { kind = (kind + 1) % 3; show(device) }
            "C" -> {
                val source = position.source
                ui.call("clearLog", "target" to source.target, "source" to source.source)
                lines = emptyList()
                back = 0
            }
            else -> return false
        }
        return true
    }

    fun draw(area: Area) {
        if (area.height < 2) return
        area.fill(0, Style.DIM, "─")
        area.put(2, 0, " Log: ${position.source.title}${if (back > 0) " · $back newer below (end follows)" else ""} ", Style.ACCENT)
        // The newest lines that fit; what wraps is indented.
        val rows = ArrayDeque<Triple<Int, String, Style>>()
        for (line in lines.dropLast(back).asReversed()) {
            val style = style(line)
            wrap(line, area.width - 4).withIndex().reversed().forEach { (i, part) -> rows.addFirst(Triple(if (i == 0) 1 else 3, part, style)) }
            if (rows.size >= area.height - 1) break
        }
        rows.takeLast(area.height - 1).forEachIndexed { y, (x, text, style) -> area.put(x, y + 1, text, style) }
    }

    /** App lines are "HH:mm:ss  message", logcat lines "MM-DD HH:MM:SS.mmm  PID  TID L Tag: message". */
    private fun style(line: String): Style = when (if (position.source.source == "logcat") line.trim().split(SPACES, limit = 6).getOrNull(4) else null) {
        "E", "F" -> Style.BAD
        "W" -> Style.WARN
        null -> if ("  ERROR" in line || "exited with code" in line && !line.endsWith("code 0")) Style.BAD else Style.PLAIN
        else -> Style.PLAIN
    }

    private companion object {
        val SPACES = Regex("\\s+")
        val APP = Source("app", "dhu", "app")
    }
}
