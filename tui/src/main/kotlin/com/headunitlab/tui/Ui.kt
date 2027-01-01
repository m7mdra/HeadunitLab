package com.headunitlab.tui

import com.github.ajalt.mordant.input.KeyboardEvent
import com.headunitlab.control.ControlJson
import com.headunitlab.engine.DeviceManager.Companion.FAILED
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.util.concurrent.ConcurrentLinkedQueue

/** What fills the terminal, or with [size] a box on top of it. */
internal interface Screen {
    /** Shown in the bottom line. */
    val keys: String

    /** The size of a box for a terminal this large; null fills it. */
    fun size(width: Int, height: Int): Pair<Int, Int>? = null
    val title: String

    /** Whether keys are text here, so that ctrl and alt combinations reach [onKey]. */
    val typing: Boolean get() = false

    /** The log this screen shows, which [Ui.poll] then keeps up to date. */
    val log: LogView? get() = null

    fun draw(area: Area)
    fun onKey(key: KeyboardEvent)
}

internal data class Notice(val text: String, val ok: Boolean)

/**
 * The screens and everything they share. Only the thread that draws touches this state: engine calls run on
 * [background], and their results wait in [results] until [settle].
 */
internal class Ui(private val engine: Engine, val version: String, val canUpdate: Boolean = true, private val background: (() -> Unit) -> Unit) {
    private val stack = ArrayDeque<Screen>()
    private val results = ConcurrentLinkedQueue<() -> Unit>()
    @Volatile private var messagesSeen: Long? = null
    /** The process of the engine that has every method this interface needs. */
    @Volatile private var checked: Long? = null
    /** When the [poll] that waits for an answer began. */
    @Volatile private var asked: Long? = null
    private var shownWaiting = false
    @Volatile private var restarting = false
    /** Since a restart until an engine has answered. */
    private var reconnecting = false

    var status: Status? = null
        private set
    var notice: Notice? = null
        private set
    @Volatile var closed = false
        private set
    /** Whether something changed since the last frame. */
    var dirty = true
        private set

    /** Asks for a [poll] right now. Set by the program loop. */
    var wake: () -> Unit = {}

    init { stack += DevicesScreen(this) }

    fun open(screen: Screen) { stack += screen; wake() }
    fun close(screen: Screen) { if (screen === stack.first()) closed = true else stack -= screen; wake() }
    fun quit() { closed = true }

    fun say(text: String, ok: Boolean = true) { notice = Notice(text, ok) }

    /** Runs a method of the engine and hands its answer to [done]; a failure only shows its message. */
    fun call(method: String, vararg params: Pair<String, Any?>, done: (JsonObject) -> Unit = ::sayResult) =
        work({ engine.call(method, JsonObject(params.toMap().filterValues { it != null }.mapValues { (_, v) -> v.toJson() })) }, done)

    /** Like [call], for an answer that opens a screen: it is dropped when the user has moved on. */
    fun ask(method: String, vararg params: Pair<String, Any?>, done: (JsonObject) -> Unit) {
        val from = stack.last()
        call(method, *params) { if (stack.last() === from) done(it) }
    }

    private fun <T> work(block: () -> T, done: (T) -> Unit) = background {
        try {
            val result = block()
            results += { done(result) }
        } catch (e: Exception) {
            results += { failed(e) }
        }
        wake()
    }

    /** Reads the status, the engine's messages and the log on screen. Runs on a background thread. */
    fun poll() {
        asked = System.nanoTime()
        try {
            val status = ControlJson.decodeFromJsonElement(Status.serializer(), engine.call("status"))
            // Another engine may have taken over since the last time.
            if (checked != status.pid || status.pid == 0L) {
                if (!engine.call("help").keys.containsAll(REQUIRED)) throw EngineTooOld()
                checked = status.pid
                messagesSeen = null
            }
            results += {
                this.status = status
                stack.removeAll { it is GoneScreen }
                if (reconnecting) { reconnecting = false; say("Connected") }
            }
            val seen = messagesSeen
            val messages = engine.call("logs", JsonObject(mapOf("target" to JsonPrimitive("app"), "source" to JsonPrimitive("messages"), if (seen == null) "tail" to JsonPrimitive(1) else "after" to JsonPrimitive(seen))))
            messagesSeen = messages.long("next")
            if (seen != null) messages.strings("lines").lastOrNull()?.let { results += { say(it.removePrefix(FAILED), ok = !it.startsWith(FAILED)) } }
            // The engine knows no log of a device that is gone.
            logOnScreen?.takeIf { log -> log.serial == null || status.devices.any { it.serial == log.serial } }?.read(engine::call)?.let { results += it }
        } catch (e: Exception) {
            results += { failed(e) }
        } finally {
            asked = null
        }
    }

    private val waiting: Boolean get() = asked?.let { System.nanoTime() - it > WAITING_NS } == true

    @Volatile private var logOnScreen: LogView? = null

    private fun failed(e: Exception) {
        if (e !is EngineGone && e !is EngineTooOld) return say(if (e is EngineException) e.message!! else "Unexpected answer from the engine: $e", ok = false)
        if (restarting) return say(STARTING)
        val screen = if (e is EngineGone) GoneScreen("The engine has stopped", listOf("Start it again", "Quit"), "")
        else GoneScreen("Another engine has taken over", listOf("Try again", "Quit"), e.message!!)
        if (stack.any { it is GoneScreen && it.title == screen.title }) return
        status = null
        checked = null
        stack.removeAll { it is GoneScreen }
        stack += screen
        if (notice?.text == STARTING) notice = null
        reconnecting = false
    }

    /** Goes away by itself as soon as a usable engine answers. */
    private inner class GoneScreen(title: String, options: List<String>, text: String) : Pick<String>(this, title, options, { it }, { choice ->
        if (choice == "Quit") quit() else restart()
    }, text) {
        override val keys = "↑↓ select · enter choose"
        override fun cancel() {}
    }

    private fun restart() {
        if (restarting) return
        restarting = true
        reconnecting = true
        say(STARTING)
        work({ try { engine.restart() } finally { restarting = false } }) {}
    }

    /** Applies what the background threads have brought. */
    fun settle() {
        while (true) {
            val result = results.poll() ?: break
            try { result() } catch (e: Exception) { failed(e) }
            dirty = true
        }
        if (waiting != shownWaiting) dirty = true
        logOnScreen = stack.lastOrNull { it.log != null }?.log
    }

    fun onKey(key: KeyboardEvent) {
        dirty = true
        if (key.ctrl && !key.alt && key.key == "c") return quit()
        if ((key.ctrl || key.alt) && !stack.last().typing) return
        notice = null
        stack.last().onKey(key)
        logOnScreen = stack.lastOrNull { it.log != null }?.log
    }

    fun draw(width: Int, height: Int): Canvas {
        dirty = false
        val canvas = Canvas(width, height)
        if (width < MIN_WIDTH || height < MIN_HEIGHT) {
            canvas.area.put(0, 0, "Headunit Lab needs a terminal of at least $MIN_WIDTH × $MIN_HEIGHT.")
            return canvas
        }
        val area = canvas.area
        val bottom = stack.indexOfLast { it.size(width, height) == null }
        val base = stack[bottom]
        val at = area.put(1, 0, "Headunit Lab $version", Style.TITLE)
        area.put(at, 0, " · ${base.title}", Style.BOLD)
        shownWaiting = waiting
        if (shownWaiting) area.put(width - WAITING.length - 1, 0, WAITING, Style.WARN)
        val body = area.part(0, 2, width, height - 4)
        base.draw(body)
        for (popup in stack.drop(bottom + 1)) {
            val (w, h) = popup.size(body.width, body.height)!!
            val boxWidth = w.coerceIn(minOf(30, body.width), body.width)
            val boxHeight = (h + 2).coerceIn(3, body.height)
            popup.draw(body.part((body.width - boxWidth) / 2, (body.height - boxHeight) / 2, boxWidth, boxHeight).box(popup.title))
        }
        notice?.let {
            val lines = wrap(it.text, width - 2).take(4)
            lines.forEachIndexed { i, line ->
                val y = height - 1 - lines.size + i
                area.fill(y, Style.PLAIN)
                area.put(1, y, line, if (it.ok) Style.GOOD else Style.BAD)
            }
        }
        area.put(1, height - 1, shortened(stack.last().keys, width - 2), Style.DIM)
        return canvas
    }

    private fun sayResult(answer: JsonObject) {
        val results = (answer["results"] as? JsonArray)?.map { it as JsonObject } ?: listOf(answer)
        val text = results.joinToString(" · ") { r ->
            val device = r.string("serial")?.takeIf { results.size > 1 }?.let { s -> status?.devices?.find { it.serial == s }?.title ?: s }
            (listOfNotNull(device, r.string("message")).joinToString(": ") + r.strings("warnings").joinToString("") { " · $it" })
        }.ifBlank { answer.string("message") ?: return }
        say(text, results.all { (it["ok"] as? JsonPrimitive)?.booleanOrNull != false })
    }

    companion object {
        const val MIN_WIDTH = 60
        const val MIN_HEIGHT = 16
        private const val WAITING = "waiting for the engine…"
        private const val STARTING = "Starting the engine…"
        private const val WAITING_NS = 3_000_000_000L

        /** Methods that engines up to 1.3.0 don't have. */
        val REQUIRED = setOf("settings", "saveProfile", "deleteProfile", "preview", "clearLog", "focus", "export", "import", "checkUpdate")
    }
}

private fun Any?.toJson(): JsonElement = when (this) {
    is JsonElement -> this
    is Boolean -> JsonPrimitive(this)
    is Number -> JsonPrimitive(this)
    else -> JsonPrimitive(toString())
}

internal fun JsonObject.string(k: String): String? = (get(k) as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.long(k: String): Long? = (get(k) as? JsonPrimitive)?.longOrNull
internal fun JsonObject.strings(k: String): List<String> = (get(k) as? JsonArray)?.map { (it as JsonPrimitive).content }.orEmpty()
internal fun JsonObject.objects(k: String): List<JsonObject> = (get(k) as? JsonArray)?.map { it as JsonObject }.orEmpty()

/** Leaves out keys from the middle of a line that is too long; the last two are how to get help and out. */
private fun shortened(keys: String, width: Int): String {
    val parts = keys.split(" · ").toMutableList()
    while (parts.size > 3 && cellWidth(parts.joinToString(" · ")) > width) parts.removeAt(parts.size - 3)
    return parts.joinToString(" · ")
}

/** A terminal reports shift and a letter as the capital, which is easy to misread as the key without shift. */
internal fun keyLabel(key: String): String = if (key.length == 1 && key[0].isUpperCase()) "shift+${key.lowercase()}" else key
