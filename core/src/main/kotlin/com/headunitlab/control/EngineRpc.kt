package com.headunitlab.control

import com.headunitlab.engine.ActionResult
import com.headunitlab.engine.DeviceManager
import com.headunitlab.engine.LogBuffer
import com.headunitlab.engine.TargetException
import com.headunitlab.model.DeviceRow
import com.headunitlab.model.SessionStatus
import com.headunitlab.update.Releases
import com.headunitlab.update.UpdateChecker
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Maps control-API methods onto the engine. Every method returns a JSON object; actions on one or
 * more devices return `{"results": [{"serial", "ok", "message", "warnings"}...]}`.
 */
class EngineRpc(private val engine: DeviceManager, private val updates: UpdateChecker, private val onShutdown: () -> Unit) {

    /** Method name → one-line help (also served by the `help` method). */
    val methods = linkedMapOf(
        "status" to "Devices, sessions, routes, mirroring, and \"update\" when a newer release is out",
        "start" to "target, [wait=true] — start DHU",
        "stop" to "target — stop DHU",
        "send" to "target, command — raw DHU console command (e.g. \"night\", \"speed 20; gear 100\")",
        "mic" to "target, sample — play a voice sample by name or .wav path",
        "micSamples" to "List DHU voice samples",
        "screenshot" to "target, [path] — save a DHU screenshot",
        "route" to "target, gpx, [speedFactor=1], [loop=false], [defaultSpeedKmh=50] — play a GPX route",
        "routeStop" to "target — stop route playback",
        "mirror" to "target, on — scrcpy mirroring",
        "openAndroidAuto" to "target — open Android Auto settings on the phone",
        "install" to "target, apk — adb install -r -d",
        "logcat" to "target, on — stream filtered logcat into the engine log",
        "logs" to "target|\"app\", [source=dhu|logcat], [tail=100] or [after=N] — the last lines, or those added after a previous answer's \"next\"",
        "pair" to "address, code — adb pair (Android 11+ wireless debugging)",
        "connect" to "address — adb connect",
        "disconnect" to "address — adb disconnect",
        "discover" to "mDNS-advertised wireless debugging devices",
        "profiles" to "List profiles",
        "assign" to "target, profile (id or name)",
        "alias" to "target, [alias] — name a device (empty clears)",
        "autostart" to "target, on — start DHU automatically when connected",
        "help" to "This list",
        "ping" to "Check that the engine answers",
        "shutdown" to "Stop the engine (headless only)",
    )

    suspend fun handle(req: RpcRequest): JsonElement {
        val p = req.params
        if (req.method !in NO_DEVICES) engine.ensureRefreshed()
        return try {
            when (req.method) {
                "status" -> status()
                "ping" -> buildJsonObject {}
                "help" -> buildJsonObject { methods.forEach { (k, v) -> put(k, v) } }

                "start" -> {
                    val serials = targets(p)
                    val wait = p.bool("wait") ?: true
                    if (!wait) { serials.forEach(engine::start); results(serials.associateWith { ActionResult.ok("Starting") }) }
                    // All at once: a stop then finds every one of them, also those that would still be waiting their turn.
                    else results(coroutineScope { serials.map { s -> async { s to engine.startSession(s).toResult() } }.awaitAll() }.toMap())
                }
                "stop" -> {
                    if (p.str("target").equals("all", true)) {
                        val stopped = engine.stopAllAndWait()
                        val answer = results(stopped.associateWith { ActionResult.ok("Stopped") })
                        // Scripts still find an (empty) list of results.
                        if (stopped.isEmpty()) JsonObject(answer + ("message" to JsonPrimitive("Nothing is running"))) else answer
                    } else results(targets(p).associateWith { ActionResult.ok(if (engine.stopSession(it)) "Stopped" else "Not running") })
                }
                "send" -> {
                    val cmd = p.req("command")
                    results(targets(p).associateWith { engine.send(it, cmd) })
                }
                "mic" -> results(targets(p).associateWith { engine.micPlay(it, p.req("sample")) })
                "micSamples" -> buildJsonObject {
                    putJsonArray("samples") { engine.voiceSampleNames().forEach { add(JsonPrimitive(it)) } }
                }
                "screenshot" -> {
                    val s = engine.resolveTarget(p.req("target"))
                    results(mapOf(s to engine.screenshot(s, p.str("path"))))
                }
                "route" -> results(targets(p).associateWith {
                    engine.startRoute(
                        it, p.req("gpx"),
                        speedFactor = p.double("speedFactor") ?: 1.0,
                        loop = p.bool("loop") ?: false,
                        defaultSpeedKmh = p.double("defaultSpeedKmh") ?: 50.0,
                    )
                })
                "routeStop" -> results(targets(p).associateWith {
                    if (engine.stopRoute(it)) ActionResult.ok("Route stopped") else ActionResult.ok("No route playing")
                })
                "mirror" -> results(targets(p).associateWith { engine.setMirror(it, p.bool("on") ?: true) })
                "openAndroidAuto" -> results(targets(p).associateWith { engine.openAndroidAutoAndWait(it) })
                "install" -> results(engine.install(targets(p), p.req("apk")))
                "logcat" -> results(targets(p).associateWith { engine.setLogcat(it, p.bool("on") ?: true) })
                "logs" -> logs(p)

                "pair" -> result(engine.pair(p.req("address"), p.req("code")))
                "connect" -> result(engine.connect(p.req("address")))
                "disconnect" -> result(engine.disconnect(p.req("address")))
                "discover" -> {
                    val services = engine.discover()
                    buildJsonObject {
                    putJsonArray("services") {
                        services.forEach { s ->
                            add(buildJsonObject {
                                put("name", s.name); put("type", s.type); put("address", s.address)
                                put("kind", if (s.isPairing) "pairing" else if (s.isConnect) "connect" else "other")
                            })
                        }
                    }
                    }
                }

                "profiles" -> buildJsonObject {
                    putJsonArray("profiles") {
                        engine.profiles.value.forEach { pr ->
                            add(buildJsonObject {
                                put("id", pr.id); put("name", pr.name); put("transport", pr.transport.name.lowercase())
                                put("baseConfig", pr.configPath); put("preview", engine.previewCommand(pr))
                            })
                        }
                    }
                }
                "assign" -> {
                    val spec = p.req("profile")
                    val profile = engine.profiles.value.firstOrNull { it.id == spec }
                        ?: engine.profiles.value.firstOrNull { it.name.equals(spec, ignoreCase = true) }
                        ?: throw RpcException("No profile \"$spec\". Known: ${engine.profiles.value.joinToString { it.name }}")
                    results(targets(p, onlyUsable = false).associateWith { engine.assignProfile(it, profile.id); ActionResult.ok("Profile \"${profile.name}\"") })
                }
                "alias" -> {
                    val s = engine.resolveTarget(p.req("target"), onlyUsable = false)
                    val alias = p.str("alias")
                    engine.setAlias(s, alias)
                    results(mapOf(s to ActionResult.ok(if (alias.isNullOrBlank()) "Alias cleared" else "Alias \"$alias\"")))
                }
                "autostart" -> {
                    val on = p.bool("on") ?: true
                    results(targets(p, onlyUsable = false).associateWith { engine.setAutoStart(it, on); ActionResult.ok("Auto-start ${if (on) "on" else "off"}") })
                }
                "shutdown" -> { onShutdown(); buildJsonObject { put("message", "Shutting down") } }
                else -> throw RpcException("Unknown method \"${req.method}\". Try \"help\".")
            }
        } catch (e: TargetException) {
            throw RpcException(e.message ?: "bad target")
        }
    }

    private companion object {
        /** Methods that work without the device list, so they don't wait for the first scan. */
        val NO_DEVICES = setOf("ping", "help", "shutdown", "profiles", "micSamples", "pair", "connect", "disconnect", "discover")
    }

    // ---------------------------------------------------------------- views

    private fun status(): JsonObject = buildJsonObject {
        put("adbError", engine.adbError.value)
        put("configError", engine.configProblem)
        put("mirrorAvailable", engine.mirrorAvailable.value)
        put("config", engine.store.file.absolutePath)
        updates.update.value?.let {
            put("update", buildJsonObject { put("current", updates.current); put("latest", it); put("url", Releases.page(it)) })
        }
        putJsonArray("devices") { engine.currentRows().forEach { add(row(it)) } }
    }

    private fun row(r: DeviceRow): JsonObject = buildJsonObject {
        put("serial", r.device.serial)
        put("title", r.title)
        put("alias", r.alias)
        put("model", r.device.model)
        put("state", r.device.state.raw)
        put("emulator", r.device.isEmulator)
        put("profile", r.profile.name)
        put("transport", r.profile.transport.name.lowercase())
        put("display", r.profile.display.name.lowercase())
        put("headUnitServer", r.serverStatus.name.lowercase())
        put("session", buildJsonObject {
            when (val s = r.session) {
                SessionStatus.Idle -> put("state", "idle")
                is SessionStatus.Starting -> { put("state", "starting"); put("step", s.step) }
                is SessionStatus.Running -> {
                    put("state", "running"); put("port", s.localPort); put("pid", s.pid)
                    s.vnc?.let { put("embedded", true); put("vncPort", it.port) }
                }
                is SessionStatus.Failed -> { put("state", "failed"); put("message", s.message) }
            }
        })
        put("mirroring", r.mirroring)
        put("autoStart", r.autoStart)
        put("logcat", r.logcat)
        r.route?.let { rt ->
            put("route", buildJsonObject {
                put("name", rt.name); put("progress", rt.fraction); put("speedKmh", rt.speedKmh)
                put("elapsedSec", rt.elapsedSec); put("totalSec", rt.totalSec)
            })
        }
    }

    private fun logs(p: JsonObject): JsonObject {
        val target = p.str("target") ?: "app"
        val key = if (target == "app") DeviceManager.GLOBAL_LOG else {
            val s = engine.resolveTarget(target, onlyUsable = false)
            if (p.str("source") == "logcat") DeviceManager.logcatKey(s) else s
        }
        val log = engine.logs.value[key] ?: LogBuffer()
        val lines = p.long("after")?.let(log::since) ?: log.lines.takeLast((p.int("tail") ?: 100).coerceIn(1, LogBuffer.MAX_LINES))
        return buildJsonObject {
            putJsonArray("lines") { lines.forEach { add(JsonPrimitive(it)) } }
            put("next", log.total)
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun targets(p: JsonObject, onlyUsable: Boolean = true): List<String> =
        engine.resolveTargets(p.req("target"), onlyUsable).ifEmpty { throw RpcException("No online devices") }

    private fun results(map: Map<String, ActionResult>): JsonObject = buildJsonObject {
        put("ok", map.values.all { it.ok })
        put("results", buildJsonArray {
            map.forEach { (serial, r) ->
                add(buildJsonObject {
                    put("serial", serial); put("ok", r.ok); put("message", r.message)
                    if (r.warnings.isNotEmpty()) put("warnings", JsonArray(r.warnings.map(::JsonPrimitive)))
                })
            }
        })
    }

    private fun result(r: ActionResult): JsonObject = buildJsonObject {
        put("ok", r.ok); put("message", r.message)
        if (r.warnings.isNotEmpty()) put("warnings", JsonArray(r.warnings.map(::JsonPrimitive)))
    }

    private fun SessionStatus.toResult(): ActionResult = when (this) {
        is SessionStatus.Running -> ActionResult.ok(if (localPort != null) "Running on port $localPort (pid $pid)" else "Running over USB (pid $pid)")
        is SessionStatus.Failed -> ActionResult.fail(message)
        is SessionStatus.Starting -> ActionResult.ok("Starting ($step)")
        SessionStatus.Idle -> ActionResult.fail("The start was cancelled")
    }

    private fun JsonObject.str(k: String): String? = (get(k) as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.req(k: String): String = str(k)?.takeIf { it.isNotBlank() } ?: throw RpcException("Missing parameter \"$k\"")
    private fun JsonObject.bool(k: String): Boolean? = get(k)?.jsonPrimitive?.let { it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull() }
    private fun JsonObject.double(k: String): Double? = get(k)?.jsonPrimitive?.doubleOrNull
    private fun JsonObject.int(k: String): Int? = get(k)?.jsonPrimitive?.intOrNull
    private fun JsonObject.long(k: String): Long? = get(k)?.jsonPrimitive?.longOrNull
}
