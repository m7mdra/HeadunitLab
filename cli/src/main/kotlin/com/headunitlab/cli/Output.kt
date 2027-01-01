package com.headunitlab.cli

import com.headunitlab.control.ControlJson
import com.headunitlab.update.Releases
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Human-readable rendering of control-API results. */
object Output {
    private val prettyJson = Json(ControlJson) { prettyPrint = true }

    fun pretty(e: JsonElement): String = prettyJson.encodeToString(JsonElement.serializer(), e)

    private fun JsonObject.s(k: String): String? = (get(k) as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.o(k: String): JsonObject? = get(k) as? JsonObject
    private fun JsonObject.a(k: String): List<JsonObject> = (get(k) as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    fun strings(o: JsonObject?, key: String): List<String> =
        (o?.get(key) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

    /** `results: [{serial, ok, message, warnings}]` → `[ok]` / `[FAIL]` lines (ASCII: easy to grep and parse). */
    fun results(o: JsonObject) {
        val rs = o.a("results")
        if (rs.isEmpty()) return single(o)
        rs.forEach { r ->
            val mark = if (r.s("ok") == "true") "[ok]" else "[FAIL]"
            println("$mark ${r.s("serial")}: ${r.s("message")}")
            strings(r, "warnings").forEach { println("  warning: $it") }
        }
    }

    fun single(o: JsonObject) {
        o.s("message")?.let { println((if (o.s("ok") == "false") "[FAIL] " else "[ok] ") + it) }
        strings(o, "warnings").forEach { println("  warning: $it") }
    }

    fun list(key: String): (JsonObject) -> Unit = { o -> strings(o, key).forEach(::println) }

    /** [latest] is null when [current] is the latest version; [command] is null where only the release page helps. */
    fun update(current: String, latest: String?, command: String?) {
        if (latest == null) { println("hlab $current is the latest version."); return }
        println("Headunit Lab $latest is available (hlab is $current).")
        if (command != null) {
            println("To update, run:")
            println("  hlab engine stop")
            println("  $command")
        }
        println("Release page: ${Releases.page(latest)}")
    }

    fun status(o: JsonObject) {
        o.o("update")?.let { println("! Headunit Lab ${it.s("latest")} is available (this is ${it.s("current")}). See: hlab update") }
        o.s("configError")?.let { println("! $it") }
        o.s("adbError")?.let { println("! $it") }
        val devices = o.a("devices")
        if (devices.isEmpty()) { println("No devices."); return }
        val rows = devices.map { d ->
            val session = d.o("session")
            val sess = when (session?.s("state")) {
                "running" -> "running" + (session.s("port")?.let { ":$it" } ?: " (usb)")
                "failed" -> "failed"
                null -> "-"
                else -> session.s("state")!!
            }
            val extras = listOfNotNull(
                "auto".takeIf { d.s("autoStart") == "true" },
                "mirror".takeIf { d.s("mirroring") == "true" },
                "logcat".takeIf { d.s("logcat") == "true" },
                d.o("route")?.let { r -> "route ${r.s("name")} ${((r.s("progress")?.toDoubleOrNull() ?: 0.0) * 100).toInt()}%" },
            ).joinToString(",")
            listOf(
                d.s("serial").orEmpty(), d.s("title").orEmpty(), d.s("state").orEmpty(),
                if (d.s("state") == "device") d.s("headUnitServer").orEmpty() else "-",
                sess, d.s("profile").orEmpty(), extras,
            )
        }
        table(listOf("SERIAL", "NAME", "ADB", "HU SERVER", "DHU", "PROFILE", "EXTRA"), rows)
        devices.filter { it.o("session")?.s("state") == "failed" }.forEach {
            println("  ${it.s("serial")}: ${it.o("session")?.s("message")}")
        }
    }

    fun profiles(o: JsonObject) {
        table(listOf("ID", "NAME", "TRANSPORT"), o.a("profiles").map { listOf(it.s("id").orEmpty(), it.s("name").orEmpty(), it.s("transport").orEmpty()) })
        o.a("profiles").forEach { println("  ${it.s("name")}: ${it.s("preview")}") }
    }

    fun services(o: JsonObject) {
        val s = o.a("services")
        if (s.isEmpty()) { println("No wireless debugging devices found (is Wireless debugging on, same network?)."); return }
        table(listOf("KIND", "ADDRESS", "NAME"), s.map { listOf(it.s("kind").orEmpty(), it.s("address").orEmpty(), it.s("name").orEmpty()) })
    }

    fun table(header: List<String>, rows: List<List<String>>) {
        val widths = header.indices.map { i -> (rows.map { it[i].length } + header[i].length).max() }
        fun line(cells: List<String>) = cells.mapIndexed { i, c -> c.padEnd(widths[i]) }.joinToString("  ").trimEnd()
        println(line(header))
        rows.forEach { println(line(it)) }
    }
}
