package com.headunitlab

import com.headunitlab.control.EngineRpc
import com.headunitlab.control.RpcException
import com.headunitlab.control.RpcRequest
import com.headunitlab.engine.DeviceManager
import com.headunitlab.model.SessionStatus
import com.headunitlab.update.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
}
