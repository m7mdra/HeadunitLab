package com.headunitlab.control

import com.headunitlab.store.StateStore
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.time.Duration
import java.util.HexFormat
import java.util.concurrent.Executors

/**
 * Local control API: the engine (GUI or headless) listens on 127.0.0.1 with a random port and a
 * random token, both written to `control.json` in the per-user app data folder (owner-only).
 * Clients (`hlab`) read that file and POST `{"method": ..., "params": {...}}` to `/rpc`.
 */
@Serializable
data class ControlInfo(
    val port: Int,
    val token: String,
    val pid: Long,
    /** "gui" or "headless". */
    val mode: String,
    val version: String,
    val configFile: String,
)

@Serializable
data class RpcRequest(val method: String, val params: JsonObject = JsonObject(emptyMap()))

@Serializable
data class RpcResponse(val ok: Boolean, val result: JsonElement? = null, val error: String? = null)

class RpcException(message: String) : Exception(message)

val ControlJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    prettyPrint = false
}

/** [current] with what differs between [base] and [new], so that changes others made to the rest of it stay. */
internal fun <T> Json.changed(type: KSerializer<T>, current: T, base: T, new: T): T {
    fun merge(current: JsonObject, base: JsonObject, new: JsonObject): JsonObject {
        val merged = current.toMutableMap()
        for (key in base.keys + new.keys) {
            val (now, from, to) = Triple(current[key], base[key], new[key])
            when {
                to == from -> {}
                to == null -> merged -= key
                to is JsonObject && from is JsonObject && now is JsonObject -> merged[key] = merge(now, from, to)
                // Lists are used as sets here, like the sensors: what was added and removed counts.
                to is JsonArray && from is JsonArray && now is JsonArray -> merged[key] = JsonArray(now.filter { it in to || it !in from } + to.filter { it !in from && it !in now })
                else -> merged[key] = to
            }
        }
        return JsonObject(merged)
    }
    fun json(value: T) = encodeToJsonElement(type, value) as JsonObject
    return decodeFromJsonElement(type, merge(json(current), json(base), json(new)))
}

object ControlFile {
    const val TOKEN_HEADER = "X-Hlab-Token"

    fun file(dir: File = StateStore.appDataDir()): File = File(dir, "control.json")

    /** The file is the owner's alone from the moment it exists, and is never seen half written. */
    fun write(info: ControlInfo, target: File = file()) {
        target.parentFile.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.${info.pid}.tmp").toPath()
        Files.deleteIfExists(tmp)
        try {
            Files.createFile(tmp, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        } catch (_: UnsupportedOperationException) {
            Files.createFile(tmp) // Windows: the app data folder already belongs to the user alone
        }
        Files.writeString(tmp, ControlJson.encodeToString(ControlInfo.serializer(), info))
        Files.move(tmp, target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    fun read(target: File = file()): ControlInfo? =
        runCatching { ControlJson.decodeFromString(ControlInfo.serializer(), target.readText()) }.getOrNull()

    /**
     * The control info of a live engine, or null if none is running. A file left behind by a crash is ignored,
     * also when another process has its pid or port by now.
     */
    fun live(target: File = file()): ControlInfo? =
        read(target)?.takeIf { info -> ProcessHandle.of(info.pid).map { it.isAlive }.orElse(false) && ControlClient(info).isEngine() }

    fun deleteIfOwned(pid: Long, target: File = file()) {
        if (read(target)?.pid == pid) target.delete()
    }

    fun newToken(): String = HexFormat.of().formatHex(ByteArray(24).also { SecureRandom().nextBytes(it) })
}

/** Serves `/rpc` on 127.0.0.1 only. [handler] runs on a worker thread. */
class ControlServer(
    private val token: String,
    private val handler: suspend (RpcRequest) -> JsonElement,
) {
    private var server: HttpServer? = null
    val port: Int get() = server?.address?.port ?: -1

    fun start(port: Int = 0): ControlServer {
        val s = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 16)
        // No fixed number of threads: a start can take minutes and must not keep other requests waiting.
        s.executor = Executors.newCachedThreadPool { r -> Thread(r, "hlab-control").apply { isDaemon = true } }
        s.createContext("/rpc") { ex ->
            val response: Pair<Int, RpcResponse> = try {
                when {
                    ex.requestMethod != "POST" -> 405 to RpcResponse(false, error = "POST only")
                    ex.requestHeaders.getFirst(ControlFile.TOKEN_HEADER) != token -> 401 to RpcResponse(false, error = BAD_TOKEN)
                    else -> {
                        val req = ControlJson.decodeFromString(RpcRequest.serializer(), ex.requestBody.readBytes().decodeToString())
                        200 to RpcResponse(true, result = runBlocking { handler(req) })
                    }
                }
            } catch (e: RpcException) {
                200 to RpcResponse(false, error = e.message)
            } catch (e: Exception) {
                200 to RpcResponse(false, error = e.message ?: e::class.simpleName)
            }
            val bytes = ControlJson.encodeToString(RpcResponse.serializer(), response.second).encodeToByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(response.first, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        s.start()
        server = s
        return this
    }

    fun stop() {
        server?.stop(0)
        server = null
    }
}

private const val BAD_TOKEN = "bad token"

class ControlClient(private val info: ControlInfo) {
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()

    /** Whether the engine described by [info] answers. One that is too busy to answer in time counts as there. */
    fun isEngine(): Boolean = try {
        call("ping", timeout = Duration.ofSeconds(2)).error != BAD_TOKEN
    } catch (_: HttpTimeoutException) {
        true
    } catch (_: Exception) {
        false
    }

    fun call(method: String, params: JsonObject = JsonObject(emptyMap()), timeout: Duration = Duration.ofMinutes(6)): RpcResponse {
        val body = ControlJson.encodeToString(RpcRequest.serializer(), RpcRequest(method, params))
        val req = HttpRequest.newBuilder(URI("http://127.0.0.1:${info.port}/rpc"))
            .timeout(timeout)
            .header("Content-Type", "application/json")
            .header(ControlFile.TOKEN_HEADER, info.token)
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val res = http.send(req, HttpResponse.BodyHandlers.ofString())
        return ControlJson.decodeFromString(RpcResponse.serializer(), res.body())
    }
}
