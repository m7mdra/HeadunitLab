package com.headunitlab

import com.headunitlab.control.ControlJson
import com.headunitlab.control.EngineRpc
import com.headunitlab.control.RpcException
import com.headunitlab.control.RpcRequest
import com.headunitlab.model.AppSettings
import com.headunitlab.model.DhuConfig
import com.headunitlab.model.DisplayMode
import com.headunitlab.engine.DeviceManager
import com.headunitlab.model.HeadunitProfile
import com.headunitlab.model.PersistedState
import com.headunitlab.model.SessionStatus
import com.headunitlab.update.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class EngineRpcTest {
    private val fake = FakeTools("A", "B")

    private var latestRelease = "1.0.0"
    private val updates = UpdateChecker("1.0.0", fake.dir) { latestRelease }

    @AfterTest fun close() = fake.close()

    private fun rpc(engine: DeviceManager, onShutdown: () -> Unit = {}) = EngineRpc(engine, updates, onShutdown)

    private suspend fun EngineRpc.call(method: String, vararg params: Pair<String, String>) =
        handle(RpcRequest(method, JsonObject(params.associate { (k, v) -> k to JsonPrimitive(v) }))).jsonObject

    private fun JsonObject.sessions() = this["devices"]!!.jsonArray.map { it.jsonObject["session"]!!.jsonObject["state"]!!.jsonPrimitive.content }

    @Test
    fun statusShowsAStartRightAway() = runBlocking<Unit> {
        val rpc = rpc(fake.engine())
        assertEquals("true", rpc.call("start", "target" to "A")["ok"]!!.jsonPrimitive.content)
        assertEquals(listOf("running", "idle"), rpc.call("status").sessions())
    }

    @Test
    fun statusNamesANewerRelease() = runBlocking<Unit> {
        val rpc = rpc(fake.engine())
        updates.check()
        assertEquals(null, rpc.call("status")["update"])
        latestRelease = "1.1.0"
        updates.check()
        assertEquals("1.1.0", rpc.call("status")["update"]!!.jsonObject["latest"]!!.jsonPrimitive.content)
    }

    @Test
    fun theFirstCommandWaitsForTheFirstScan() = runBlocking<Unit> {
        fake.put("delay-devices", "1")
        val engine = fake.engine()
        engine.startPolling() // as when hlab has just started the engine
        Thread.sleep(200)
        val rpc = rpc(engine)
        val both = List(2) { async { rpc.call("status").sessions().size } }
        assertEquals(listOf(2, 2), both.map { it.await() })
        assertEquals("true", rpc.call("start", "target" to "A")["ok"]!!.jsonPrimitive.content)
    }

    @Test
    fun laterCommandsDoNotWaitForARunningScan() = runBlocking<Unit> {
        val engine = fake.engine()
        val rpc = rpc(engine)
        rpc.call("status")
        fake.put("delay-shell", "2") // a phone that answers slowly
        val scan = launch(Dispatchers.IO) { engine.refresh() }
        waitUntil("scan running") { fake.lines("calls").count { "devices" in it } == 2 }
        val began = System.nanoTime()
        assertEquals(2, rpc.call("status").sessions().size)
        val ms = (System.nanoTime() - began) / 1_000_000
        assertTrue(ms < 1000 && scan.isActive, "status took $ms ms")
        scan.join()
    }

    @Test
    fun stopSaysWhenNothingWasRunning() = runBlocking<Unit> {
        val rpc = rpc(fake.engine())
        fun JsonObject.messages() = this["results"]!!.jsonArray.map { it.jsonObject["message"]!!.jsonPrimitive.content }
        val nothing = rpc.call("stop", "target" to "all")
        assertEquals("Nothing is running" to 0, nothing["message"]!!.jsonPrimitive.content to nothing["results"]!!.jsonArray.size)
        assertEquals(listOf("Not running"), rpc.call("stop", "target" to "A").messages())
        rpc.call("start", "target" to "A")
        assertEquals(listOf("Stopped"), rpc.call("stop", "target" to "A").messages())
    }

    @Test
    fun stopAllReachesEveryDeviceOfAStartAll() = runBlocking<Unit> {
        fake.put("delay-shell", "1")
        val engine = fake.engine()
        engine.refresh()
        val rpc = rpc(engine)
        val start = async(Dispatchers.IO) { rpc.call("start", "target" to "all") }
        waitUntil("a start in progress") { engine.currentRows().any { it.session is SessionStatus.Starting } }
        Thread.sleep(200)
        assertEquals(2, rpc.call("stop", "target" to "all")["results"]!!.jsonArray.size)
        assertEquals("false", start.await()["ok"]!!.jsonPrimitive.content)
        assertEquals(emptyList(), fake.lines("dhu-calls"))
    }

    @Test
    fun oneDeviceCommandsRefuseSeveral() = runBlocking<Unit> {
        val rpc = rpc(fake.engine())
        for (method in listOf("alias", "logs", "screenshot")) {
            assertEquals("\"all\" must be a single device", assertFailsWith<RpcException> { rpc.call(method, "target" to "all") }.message)
        }
    }

    @Test
    fun logsContinueAfterThePreviousAnswer() = runBlocking<Unit> {
        val engine = fake.engine()
        val rpc = rpc(engine)
        fun JsonObject.lines() = this["lines"]!!.jsonArray.map { it.jsonPrimitive.content.substringAfter("  ") }
        engine.log("A", "one"); engine.log("A", "two")
        val first = rpc.call("logs", "target" to "A", "tail" to "1")
        assertEquals(listOf("two"), first.lines())
        engine.log("A", "one"); engine.log("A", "two")
        assertEquals(listOf("one", "two"), rpc.call("logs", "target" to "A", "after" to first["next"]!!.jsonPrimitive.content).lines())
    }

    @Test
    fun shutdownDoesNotWaitForAdb() = runBlocking<Unit> {
        fake.put("delay-devices", "3")
        var asked = false
        val engine = fake.engine()
        engine.startPolling()
        val began = System.nanoTime()
        rpc(engine) { asked = true }.call("shutdown")
        assertTrue(asked && System.nanoTime() - began < 1_000_000_000)
    }

    @Test
    fun aFailingAdbIsReportedOnceTheScanIsOver() = runBlocking<Unit> {
        fake.remove("adb")
        val rpc = rpc(fake.engine())
        assertTrue("adb unavailable" in rpc.call("status")["adbError"]!!.jsonPrimitive.content)
        assertFailsWith<RpcException> { rpc.call("start", "target" to "A") }
    }

    private suspend fun EngineRpc.callWith(method: String, vararg params: Pair<String, JsonElement>) = handle(RpcRequest(method, JsonObject(params.toMap()))).jsonObject

    private fun JsonObject.text(k: String) = getValue(k).jsonPrimitive.content

    private fun json(p: HeadunitProfile) = ControlJson.encodeToJsonElement(HeadunitProfile.serializer(), p)

    @Test
    fun profilesCanBeReadChangedAndDeleted() = runBlocking<Unit> {
        val engine = fake.engine()
        val rpc = rpc(engine)
        suspend fun profiles() = rpc.call("profiles")["profiles"]!!.jsonArray.map { it.jsonObject }
        val wide = HeadunitProfile(id = "w", name = "Wide", dhu = DhuConfig(resolution = "1920x1080", sensors = setOf("fuel")))
        rpc.callWith("saveProfile", "profile" to json(wide))
        rpc.call("assign", "target" to "A", "profile" to "wide")
        rpc.call("alias", "target" to "A", "alias" to "Pixel")
        val saved = profiles().single { it.text("id") == "w" }
        assertEquals(wide, ControlJson.decodeFromJsonElement(HeadunitProfile.serializer(), saved["profile"]!!))
        assertEquals("1920x1080 · 1 sensors", saved.text("summary"))
        assertEquals("Pixel", saved["usedBy"]!!.jsonArray.single().jsonPrimitive.content)
        assertTrue("--adb=6000" in rpc.callWith("preview", "profile" to json(wide.copy(preferredLocalPort = 6000))).text("command"))
        assertEquals(wide, engine.state.value.profiles.last(), "a preview changes nothing")

        rpc.callWith("saveProfile", "profile" to json(wide.copy(name = "Wider")))
        rpc.call("deleteProfile", "profile" to "Wider")
        assertEquals(listOf("default"), profiles().map { it.text("id") })
        assertEquals("default", rpc.call("status")["devices"]!!.jsonArray.first().jsonObject.text("profileId"))
        assertFailsWith<RpcException> { rpc.call("deleteProfile", "profile" to "default") }
        assertFailsWith<RpcException> { rpc.callWith("saveProfile", "profile" to json(wide.copy(name = " "))) }
        assertFailsWith<RpcException> { rpc.callWith("saveProfile", "profile" to JsonPrimitive("Wide")) }
    }

    @Test
    fun settingsChangeOnlyWhatIsNamed() = runBlocking<Unit> {
        val engine = fake.engine()
        val rpc = rpc(engine)
        val before = engine.state.value.settings
        val answer = rpc.callWith("settings", "set" to JsonObject(mapOf("tileWindows" to JsonPrimitive(false), "pollIntervalMs" to JsonPrimitive(900))))
        assertEquals(before.copy(tileWindows = false, pollIntervalMs = 900), engine.state.value.settings)
        assertEquals("900", answer["settings"]!!.jsonObject.text("pollIntervalMs"))
        assertEquals(engine.store.file.absolutePath, answer.text("config"))
        val bad = assertFailsWith<RpcException> { rpc.callWith("settings", "set" to JsonObject(mapOf("tile" to JsonPrimitive(false)))) }
        assertTrue("No setting \"tile\"" in bad.message!!)
        assertFailsWith<RpcException> { rpc.callWith("settings", "set" to JsonObject(mapOf("themeMode" to JsonPrimitive("pink")))) }
    }

    @Test
    fun configurationsCanBeExportedAndImported() = runBlocking<Unit> {
        val file = File(fake.dir, "export.json")
        rpc(fake.engine(PersistedState(profiles = listOf(HeadunitProfile.default(), HeadunitProfile(id = "w", name = "Wide"))))).call("export", "path" to file.path)
        val other = fake.engine()
        assertEquals("Imported 1 profile(s) from export.json: Wide", rpc(other).call("import", "path" to file.path).text("message"))
        assertEquals("false", rpc(other).call("import", "path" to "/nowhere.json").text("ok"))
    }

    @Test
    fun messagesAndClearedLogs() = runBlocking<Unit> {
        val engine = fake.engine()
        val rpc = rpc(engine)
        fun JsonObject.lines() = this["lines"]!!.jsonArray.map { it.jsonPrimitive.content }
        engine.importProfiles(File("/nowhere.json"))
        assertTrue(rpc.call("logs", "target" to "app", "source" to "messages").lines().single().startsWith("ERROR: Import failed"))
        assertTrue(rpc.call("logs", "target" to "app").lines().isNotEmpty())
        rpc.call("clearLog", "target" to "app")
        assertEquals(emptyList(), rpc.call("logs", "target" to "app").lines())
    }

    @Test
    fun checkUpdateAsksNow() = runBlocking<Unit> {
        val rpc = rpc(fake.engine())
        assertEquals("Headunit Lab 1.0.0 is up to date", rpc.call("checkUpdate").text("message"))
        latestRelease = "1.1.0"
        assertEquals("1.1.0", rpc.call("checkUpdate").text("latest"))
    }

    @Test
    fun savingAProfileKeepsWhatOthersChanged() = runBlocking<Unit> {
        val before = HeadunitProfile(id = "w", name = "Wide", dhu = DhuConfig(resolution = "1920x1080", dpi = 160))
        val engine = fake.engine(PersistedState(profiles = listOf(HeadunitProfile.default(), before)))
        val rpc = rpc(engine)
        fun json(p: HeadunitProfile) = ControlJson.encodeToJsonElement(HeadunitProfile.serializer(), p)

        engine.upsertProfile(before.copy(name = "Wider", dhu = before.dhu.copy(dpi = 200)))
        val mine = before.copy(preferredLocalPort = 6000, dhu = before.dhu.copy(resolution = null, sensors = setOf("speed")))
        rpc.callWith("saveProfile", "profile" to json(mine), "base" to json(before))
        val expected = HeadunitProfile(id = "w", name = "Wider", preferredLocalPort = 6000, dhu = DhuConfig(dpi = 200, sensors = setOf("speed")))
        assertEquals(expected, engine.state.value.profiles.last())

        // Sensors that both sides switched
        val now = engine.state.value.profiles.last()
        engine.upsertProfile(now.copy(dhu = now.dhu.copy(sensors = setOf("speed", "fuel"))))
        rpc.callWith("saveProfile", "profile" to json(now.copy(dhu = now.dhu.copy(sensors = setOf("compass")))), "base" to json(now))
        assertEquals(setOf("fuel", "compass"), engine.state.value.profiles.last().dhu.sensors)

        engine.deleteProfile("w")
        val e = assertFailsWith<RpcException> { rpc.callWith("saveProfile", "profile" to json(mine), "base" to json(before)) }
        assertTrue("deleted" in e.message!!)
        assertEquals(listOf("default"), engine.state.value.profiles.map { it.id })
    }

    @Test
    fun wrongValuesAreRefused() = runBlocking<Unit> {
        val engine = fake.engine()
        val rpc = rpc(engine)
        val before = engine.state.value.settings
        for (ms in listOf("499", "9000000000000")) {
            assertFailsWith<RpcException> { rpc.callWith("settings", "set" to JsonObject(mapOf("pollIntervalMs" to ControlJson.parseToJsonElement(ms)))) }
        }
        assertEquals(before, engine.state.value.settings)
        // An old config file may have one; that is no reason to refuse another setting.
        engine.updateSettings { it.copy(pollIntervalMs = 250) }
        rpc.callWith("settings", "set" to JsonObject(mapOf("showLog" to JsonPrimitive(true))))
        assertTrue(engine.state.value.settings.showLog)
        val noId = ControlJson.encodeToJsonElement(HeadunitProfile.serializer(), HeadunitProfile(id = "", name = "X"))
        assertFailsWith<RpcException> { rpc.callWith("saveProfile", "profile" to noId) }
        val focus = rpc.call("focus", "target" to "A")
        assertEquals("false", focus["ok"]!!.jsonPrimitive.content)
    }

    @Test
    fun anEmbeddedDhuHasNoWindowToFocus() = runBlocking<Unit> {
        fake.put("image"); fake.put("pipe")
        val engine = fake.engine(PersistedState(
            settings = AppSettings(dockerPath = fake.dockerPath),
            profiles = listOf(HeadunitProfile.default().copy(display = DisplayMode.EMBEDDED)),
        ))
        engine.refresh(); engine.startSession("A")
        val answer = rpc(engine).call("focus", "target" to "A")
        assertEquals("false", answer.text("ok"))
        assertTrue("no window of its own" in answer["results"]!!.jsonArray.single().jsonObject.text("message"))
    }
}
