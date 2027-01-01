package com.headunitlab.tui

import com.github.ajalt.mordant.input.KeyboardEvent
import com.headunitlab.control.ControlJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Answers from a table and remembers every call that isn't part of polling. */
class FakeEngine : Engine {
    val calls = mutableListOf<String>()
    /** The parameters of the last call of each method. */
    val last = mutableMapOf<String, JsonObject>()
    val answers = mutableMapOf<String, (JsonObject) -> String>()
    var devices = """[{"serial":"A","title":"Pixel","state":"device","profile":"Default","profileId":"default","headUnitServer":"running","session":{"state":"idle"}},
        {"serial":"1.2.3.4:5","title":"Tablet","state":"offline","wireless":true,"profile":"Wide"}]"""
    var extra = ""
    var log = listOf<String>()
    var messages = listOf<String>()
    /** 0 is an engine from before the terminal interface. */
    var pid = 1
    var gone = false
    var restarts = 0

    override fun call(method: String, params: JsonObject): JsonObject {
        if (gone) throw EngineGone()
        last[method] = params
        return parse(when (method) {
            "status" -> """{${if (pid == 0) "" else "\"pid\":$pid,"}"mirrorAvailable":false$extra,"devices":$devices}"""
            "help" -> if (pid == 0) """{"status":""}""" else Ui.REQUIRED.joinToString(",", "{", "}") { "\"$it\":\"\"" }
            "logs" -> lines(params)
            else -> {
                calls += (listOf(method) + params.values.map { (it as? JsonPrimitive)?.content ?: it.toString() }).joinToString(" ")
                answers[method]?.invoke(params) ?: """{"message":"$method done"}"""
            }
        })
    }

    private fun lines(p: JsonObject): String {
        val target = p.string("target")
        if (p.string("source") == "messages") {
            val new = p.long("after")?.let { messages.drop(it.toInt()) } ?: messages.takeLast(1)
            return """{"lines":[${new.joinToString { JsonPrimitive(it).toString() }}],"next":${messages.size}}"""
        }
        if (target != "app" && "\"$target\"" !in devices) throw EngineException("No device matches \"$target\"")
        val new = p.long("after")?.let { log.drop(it.toInt()) } ?: log.takeLast(p.long("tail")!!.toInt())
        return """{"lines":[${new.joinToString { JsonPrimitive("$target/${p.string("source")} $it").toString() }}],"next":${log.size}}"""
    }

    private fun parse(text: String) = ControlJson.parseToJsonElement(text) as JsonObject

    var restartProblem: String? = null

    override fun restart() {
        restarts++
        restartProblem?.let { throw EngineException(it) }
        gone = false
    }
}

/** The interface without a terminal: keys go in, the text of the screen comes out. Engine calls run at once. */
internal class Screenplay(val engine: FakeEngine = FakeEngine(), var width: Int = 90, var height: Int = 30, canUpdate: Boolean = true) {
    /** While true, engine calls wait for [release]. */
    var hold = false
    private val held = mutableListOf<() -> Unit>()
    val ui = Ui(engine, "1.4.0", canUpdate) { if (hold) held += it else it() }

    fun release() { hold = false; held.forEach { it() }; held.clear(); ui.settle() }

    init { refresh() }

    fun refresh(): Screenplay { repeat(2) { ui.settle(); text(); ui.poll() }; ui.settle(); return this }

    fun text(): String = ui.draw(width, height).lines().joinToString("\n")

    fun line(part: String): String = text().lines().firstOrNull { part in it } ?: throw AssertionError("No \"$part\" in:\n${text()}")

    fun isRed(part: String) = ui.draw(width, height).encode(colors = true).any { part in it.substringAfter("\u001b[0;31m", "") }

    /** Presses keys by name; a text with spaces around it is typed. */
    fun press(vararg keys: String): Screenplay {
        for (key in keys) {
            ui.onKey(when {
                key.startsWith("ctrl+") -> KeyboardEvent(key.removePrefix("ctrl+"), ctrl = true)
                else -> KeyboardEvent(key)
            })
            ui.settle()
            text()
        }
        return this
    }

    fun type(text: String): Screenplay = press(*text.map { it.toString() }.toTypedArray())
}
