package com.headunitlab.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.CliktError
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.findOrSetObject
import com.github.ajalt.clikt.core.main
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.multiple
import com.github.ajalt.clikt.parameters.arguments.optional
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.versionOption
import com.github.ajalt.clikt.parameters.types.choice
import com.github.ajalt.clikt.parameters.types.double
import com.github.ajalt.clikt.parameters.types.int
import com.headunitlab.control.ControlJson
import com.headunitlab.control.EngineHost
import com.headunitlab.engine.DhuCommands
import com.headunitlab.update.Releases
import com.headunitlab.update.UpdateChecker
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException

class Globals(val json: Boolean, val config: String?) {
    val engine by lazy { EngineConnection(config) }
}

/** Base for commands that talk to the engine. */
abstract class EngineCommand(name: String, private val helpText: String) : CliktCommand(name) {
    protected val g by requireObject<Globals>()
    override fun help(context: Context) = helpText

    /** Calls [method] and prints the result (human or JSON). Exits 1 if anything failed. */
    protected fun call(method: String, params: JsonObject = JsonObject(emptyMap()), render: (JsonObject) -> Unit = Output::results) {
        val obj = request(method, params)
        if (g.json) println(Output.pretty(obj)) else render(obj)
        if ((obj["ok"] as? JsonPrimitive)?.content == "false") throw ProgramResult(1)
    }

    /** Calls [method] and returns its result. Prints the error and exits 1 if the engine refuses. */
    protected fun request(method: String, params: JsonObject): JsonObject {
        val res = g.engine.call(method, params)
        if (!res.ok) {
            if (g.json) println(ControlJson.encodeToString(JsonElement.serializer(), buildJsonObject { put("ok", false); put("error", res.error) }))
            else System.err.println("error: ${res.error}")
            throw ProgramResult(1)
        }
        return res.result as? JsonObject ?: JsonObject(emptyMap())
    }

    protected fun send(target: String, command: String) =
        call("send", params("target" to target, "command" to command))
}

fun params(vararg pairs: Pair<String, Any?>): JsonObject = buildJsonObject {
    pairs.forEach { (k, v) ->
        when (v) {
            null -> {}
            is Boolean -> put(k, v)
            is Number -> put(k, v)
            else -> put(k, v.toString())
        }
    }
}

class Hlab : CliktCommand("hlab") {
    private val json by option("--json", help = "Machine-readable JSON output (for scripts and LLM agents)").flag()
    private val config by option("--config", help = "Config file for a headless engine started by this command")
    override fun help(context: Context) = """
        Control Android Auto Desktop Head Unit sessions from the terminal.

        Talks to the running Headunit Lab app, or starts a headless engine if none is running.
        TARGET is a serial, an alias, a unique part of the model name, or "all".
    """.trimIndent()

    init {
        versionOption(com.headunitlab.control.EngineHost.VERSION, names = setOf("--version", "-V"))
    }

    override fun run() {
        currentContext.findOrSetObject { Globals(json, config) }
    }
}

// ==================================================================== sessions

class Status : EngineCommand("status", "List devices, head unit servers and DHU sessions") {
    override fun run() = call("status", render = Output::status)
}

class Start : EngineCommand("start", "Start DHU for TARGET (forward port, launch with its profile)") {
    val target by argument()
    val noWait by option("--no-wait", help = "Return immediately").flag()
    override fun run() = call("start", params("target" to target, "wait" to !noWait))
}

class Stop : EngineCommand("stop", "Stop DHU for TARGET") {
    val target by argument()
    override fun run() = call("stop", params("target" to target))
}

// ==================================================================== DHU console

class Send : EngineCommand("send", "Send a raw DHU console command, e.g. hlab send pixel \"speed 20; gear 100\"") {
    val target by argument()
    val command by argument().multiple(required = true)
    override fun run() = send(target, command.joinToString(" "))
}

class Day : EngineCommand("day", "Day mode") { val target by argument(); override fun run() = send(target, "day") }
class Night : EngineCommand("night", "Night mode") { val target by argument(); override fun run() = send(target, "night") }
class Drive : EngineCommand("drive", "Simulate driving: restrictions on, gear D, parking brake off") {
    val target by argument(); override fun run() = send(target, DhuCommands.drive())
}
class Park : EngineCommand("park", "Simulate parking: restrictions off, speed 0, gear P, parking brake on") {
    val target by argument(); override fun run() = send(target, DhuCommands.park())
}
class Speed : EngineCommand("speed", "Set vehicle speed in km/h (needs the speed sensor)") {
    val target by argument(); val kmh by argument().double()
    override fun run() = send(target, DhuCommands.speedKmh(kmh))
}
class GearCmd : EngineCommand("gear", "Set gear: P, R, N or D (needs the gear sensor)") {
    val target by argument(); val gear by argument().choice("P", "R", "N", "D", ignoreCase = true)
    override fun run() = send(target, DhuCommands.gear(DhuCommands.Gear.valueOf(gear.uppercase())))
}
class Fuel : EngineCommand("fuel", "Set fuel level % and optionally range (needs the fuel sensor)") {
    val target by argument(); val percent by argument().int()
    val rangeKm by option("--range", help = "Range in km").int()
    override fun run() = send(target, listOfNotNull(DhuCommands.fuel(percent), rangeKm?.let(DhuCommands::range)).joinToString("; "))
}
class Location : EngineCommand("location", "Set car location (needs the location sensor)") {
    override val treatUnknownOptionsAsArgs = true // -33.8 is a latitude, not an option
    val target by argument(); val lat by argument().double(); val lon by argument().double()
    override fun run() = send(target, DhuCommands.location(lat, lon))
}
class Key : EngineCommand("key", "Press a head unit key: ${DhuCommands.KEYCODES.joinToString()}") {
    val target by argument(); val keycode by argument().choice(*DhuCommands.KEYCODES.toTypedArray())
    override fun run() = send(target, DhuCommands.keycode(keycode))
}
class Mic : EngineCommand("mic", "Play a voice command sample (name like navhome, or a .wav path). --list shows samples") {
    val target by argument().optional(); val sample by argument().optional()
    val list by option("--list").flag()
    override fun run() {
        if (list || target == null) return call("micSamples", render = Output.list("samples"))
        call("mic", params("target" to target, "sample" to (sample ?: throw UsageError("Name a sample or a .wav file. hlab mic --list shows the samples"))))
    }
}
class Screenshot : EngineCommand("screenshot", "Save a DHU screenshot (prints the path)") {
    val target by argument(); val path by argument().optional()
    override fun run() = call("screenshot", params("target" to target, "path" to path?.let { File(it).absolutePath }))
}

// ==================================================================== routes

class Route : EngineCommand("route", "Play a GPX route: car location + speed via DHU, and emulator GPS too") {
    val target by argument(); val gpx by argument()
    val speedFactor by option("--speed-factor", "-x", help = "Playback speed multiplier, 0.1 to 50").double().default(1.0)
    val loop by option("--loop").flag()
    val kmh by option("--kmh", help = "Speed used when the GPX has no timestamps").double().default(50.0)
    override fun run() = call("route", params(
        "target" to target, "gpx" to File(gpx).absolutePath, "speedFactor" to speedFactor, "loop" to loop, "defaultSpeedKmh" to kmh,
    ))
}
class RouteStop : EngineCommand("route-stop", "Stop route playback") {
    val target by argument(); override fun run() = call("routeStop", params("target" to target))
}

// ==================================================================== device helpers

class Mirror : EngineCommand("mirror", "Mirror the phone screen with scrcpy") {
    val target by argument(); val off by option("--off").flag()
    override fun run() = call("mirror", params("target" to target, "on" to !off))
}
class OpenAa : EngineCommand("open-aa", "Open Android Auto settings on the phone (then ⋮ → Start head unit server)") {
    val target by argument(); override fun run() = call("openAndroidAuto", params("target" to target))
}
class Install : EngineCommand("install", "Install an APK (adb install -r -d)") {
    val target by argument(); val apk by argument()
    override fun run() = call("install", params("target" to target, "apk" to File(apk).absolutePath))
}
class Logcat : EngineCommand("logcat", "Start/stop streaming Android Auto + your app's logcat into the engine") {
    val target by argument(); val off by option("--off").flag()
    override fun run() = call("logcat", params("target" to target, "on" to !off))
}
class Logs : EngineCommand("logs", "Print a device's DHU/app log (or --logcat), or the engine log") {
    val target by argument().optional()
    val logcat by option("--logcat", help = "Filtered logcat instead of the DHU log").flag()
    val tail by option("--tail", "-n").int().default(100)
    val follow by option("--follow", "-f").flag()
    override fun run() {
        val log = arrayOf("target" to (target ?: "app"), "source" to if (logcat) "logcat" else "dhu")
        if (!follow) return call("logs", params(*log, "tail" to tail), Output.list("lines"))
        var res = request("logs", params(*log, "tail" to tail))
        while (true) {
            Output.strings(res, "lines").forEach(::println)
            val next = (res["next"] as? JsonPrimitive)?.longOrNull
                ?: throw CliktError("The running engine is an older version. Restart it to use --follow.")
            Thread.sleep(FOLLOW_MS)
            res = request("logs", params(*log, "after" to next))
        }
    }

    private companion object { const val FOLLOW_MS = 1000L }
}

// ==================================================================== wireless adb

class PairCmd : EngineCommand("pair", "Pair over Wi-Fi (Android 11+): ADDRESS is the IP:port from \"Pair device with pairing code\"") {
    val address by argument(); val code by argument()
    override fun run() = call("pair", params("address" to address, "code" to code), Output::single)
}
class Connect : EngineCommand("connect", "adb connect IP:port") {
    val address by argument(); override fun run() = call("connect", params("address" to address), Output::single)
}
class Disconnect : EngineCommand("disconnect", "adb disconnect IP:port") {
    val address by argument(); override fun run() = call("disconnect", params("address" to address), Output::single)
}
class Discover : EngineCommand("discover", "List devices advertising wireless debugging (mDNS)") {
    override fun run() = call("discover", render = Output::services)
}

// ==================================================================== profiles & devices

class Profiles : EngineCommand("profiles", "List profiles and the DHU command each would run") {
    override fun run() = call("profiles", render = Output::profiles)
}
class Assign : EngineCommand("assign", "Assign a profile (id or name) to TARGET") {
    val target by argument(); val profile by argument()
    override fun run() = call("assign", params("target" to target, "profile" to profile))
}
class Alias : EngineCommand("alias", "Name a device; omit NAME to clear") {
    val target by argument(); val name by argument().optional()
    override fun run() = call("alias", params("target" to target, "alias" to (name ?: "")))
}
class AutoStart : EngineCommand("autostart", "Start DHU automatically when TARGET connects (on|off)") {
    val target by argument(); val state by argument().choice("on", "off")
    override fun run() = call("autostart", params("target" to target, "on" to (state == "on")))
}

// ==================================================================== raw + engine

class Rpc : EngineCommand("rpc", "Raw API call: hlab rpc METHOD ['{\"json\":\"params\"}']. hlab rpc help lists methods") {
    val method by argument(); val json by argument().optional()
    override fun run() {
        val p = json?.let {
            runCatching { ControlJson.parseToJsonElement(it) }.getOrNull() as? JsonObject ?: throw UsageError("PARAMS must be a JSON object, e.g. '{\"target\":\"all\"}'")
        }
        call(method, p ?: JsonObject(emptyMap())) { println(Output.pretty(it)) }
    }
}

/** Asks GitHub itself: it is about this `hlab`, which can differ from the version of a running engine. */
class Update(private val updates: UpdateChecker = UpdateChecker()) : CliktCommand("update") {
    override fun help(context: Context) = "Check for a newer release and show how to install it"
    private val g by requireObject<Globals>()
    override fun run() {
        val newer = try {
            runBlocking { updates.check() }
        } catch (e: IOException) {
            val error = "Couldn't check for a new version: ${e.message ?: e::class.simpleName}"
            if (g.json) println(Output.pretty(buildJsonObject { put("ok", false); put("error", error) })) else System.err.println("error: $error")
            throw ProgramResult(1)
        }
        val command = newer?.let { Releases.installCommand("--core") }
        if (g.json) println(Output.pretty(buildJsonObject {
            put("current", updates.current); put("latest", newer ?: updates.current); put("available", newer != null)
            if (newer != null) { put("url", Releases.page(newer)); put("install", command) }
        })) else Output.update(updates.current, newer, command)
    }
}

class Engine : CliktCommand("engine") {
    override fun help(context: Context) = "Manage the background engine: run | stop | status"
    val action by argument().choice("run", "stop", "status")
    private val g by requireObject<Globals>()
    override fun run() {
        when (action) {
            "run" -> EngineHost.runHeadless(listOfNotNull(g.config?.let { "--config=$it" }).toTypedArray())
            "stop" -> println(g.engine.stopEngine())
            "status" -> println(g.engine.describe())
        }
    }
}

fun main(args: Array<String>) {
    // Always emit UTF-8 (engine messages contain arrows/dashes), whatever the platform default is.
    System.setOut(java.io.PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.out), true, Charsets.UTF_8))
    System.setErr(java.io.PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.err), true, Charsets.UTF_8))
    cli().main(args)
}

fun cli(updates: UpdateChecker = UpdateChecker()) = Hlab().subcommands(
    Status(), Start(), Stop(),
    Send(), Day(), Night(), Drive(), Park(), Speed(), GearCmd(), Fuel(), Location(), Key(), Mic(), Screenshot(),
    Route(), RouteStop(),
    Mirror(), OpenAa(), Install(), Logcat(), Logs(),
    PairCmd(), Connect(), Disconnect(), Discover(),
    Profiles(), Assign(), Alias(), AutoStart(),
    Rpc(), Update(updates), Engine(),
)
