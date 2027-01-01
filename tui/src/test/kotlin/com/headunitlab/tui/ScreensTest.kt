package com.headunitlab.tui

import com.github.ajalt.mordant.input.KeyboardEvent
import com.headunitlab.control.ControlJson
import com.headunitlab.model.AppSettings
import com.headunitlab.model.DhuConfig
import com.headunitlab.model.HeadunitProfile
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScreensTest {
    private val engine = FakeEngine()
    private val play by lazy { Screenplay(engine) }

    // ---------------------------------------------------------------- devices

    @Test
    fun devicesShowTheirStateAndLog() {
        engine.log = listOf("one", "two")
        engine.extra = ""","update":{"current":"1.4.0","latest":"1.5.0","url":"https://example.com/v1.5.0"},"adbError":"adb unavailable: gone""""
        assertTrue("○ ready" in play.line("Pixel "))
        assertTrue("Wi-Fi" in play.line("Tablet") && "offline" in play.line("Tablet"))
        play.line("A/dhu two")
        play.line("hlab update")
        val other = Screenplay(engine, canUpdate = false)
        other.line("Download it from https://example.com/v1.5.0")
        assertFalse("hlab update" in other.text())
        play.line("adb unavailable: gone")
    }

    @Test
    fun startAndStopFollowTheSession() {
        play.press("s")
        engine.devices = engine.devices.replace("\"idle\"", "\"running\",\"port\":5277")
        play.refresh().press("s", "S", "X")
        play.line("● running :5277")
        assertEquals(listOf("start A false", "stop A", "start all false", "stop all"), engine.calls)
    }

    @Test
    fun theLogSwitchesScrollsAndClears() {
        engine.log = List(100) { "line $it" }
        play.line("line 99")
        play.press("PageUp")
        assertFalse("line 99" in play.text())
        engine.log += "new"
        play.refresh()
        assertFalse("A/dhu new" in play.text(), "a new line doesn't move what is being read")
        play.press("End").line("A/dhu new")
        play.press("Tab").refresh().line("A/logcat new")
        play.press("Tab").refresh().line("app/dhu new")
        play.press("C")
        assertEquals("clearLog app dhu", engine.calls.single())
        assertFalse("app/dhu new" in play.text())
    }

    @Test
    fun aStoppedEngineCanBeStartedAgain() {
        play.line("Pixel")
        engine.gone = true
        play.refresh().refresh().line("The engine has stopped")
        play.press("Enter").refresh()
        assertEquals(1, engine.restarts)
        play.line("Pixel")
        assertFalse("has stopped" in play.text())
    }

    @Test
    fun anOlderEngineThatTakesOverIsNotUsed() {
        play.line("Pixel")
        engine.pid = 0
        play.refresh().line("The running engine is an older version")
        play.press("p", "s")
        assertEquals(emptyList(), engine.calls)
        engine.gone = true
        assertFalse("older version" in play.refresh().text())
        play.line("The engine has stopped")
        engine.gone = false
        play.refresh().line("older version")
        engine.pid = 2
        assertFalse("older version" in play.refresh().text())
        play.line("Pixel")
    }

    @Test
    fun anUnexpectedAnswerIsOnlyAMessage() {
        engine.answers["profiles"] = { """{"profiles":[{"id":"x"}]}""" }
        play.press("p").line("Unexpected answer from the engine")
        play.press("Escape").line("Pixel")
    }

    @Test
    fun theEnginesMessagesAreShownInTheirColor() {
        play.line("Pixel")
        engine.messages = listOf("Saved it")
        assertFalse(play.refresh().isRed("Saved it"))
        play.line("Saved it")
        engine.messages += "ERROR: Couldn't save it"
        assertTrue(play.refresh().isRed("Couldn't save it"))
        assertFalse("ERROR" in play.text())
    }

    @Test
    fun theSelectionStaysOnItsDevice() {
        play.press("ArrowDown")
        engine.devices = engine.devices.replaceFirst("[", """[{"serial":"0","title":"New one","state":"device","profile":"Default"},""")
        play.refresh().press("Enter").line("1.2.3.4:5")
    }

    @Test
    fun aDeviceThatReturnsIsSelectedAgain() {
        play.press("ArrowDown")
        val both = engine.devices
        for (without in listOf("[]", both.replaceAfterLast(",\n", "").removeSuffix(",\n") + "]")) {
            engine.devices = without
            play.refresh()
            engine.devices = both
            play.refresh().press("Enter").line("1.2.3.4:5")
            play.press("Escape")
        }
    }

    @Test
    fun theEngineIsStartedOnlyOnce() {
        play.line("Pixel")
        engine.gone = true
        play.refresh().press("Escape").line("The engine has stopped")
        play.hold = true
        play.press("Enter").line("Starting the engine…")
        play.ui.poll()
        play.ui.settle()
        assertFalse("has stopped" in play.text())
        play.press("Enter", "Enter")
        play.release()
        assertEquals(1, engine.restarts)
        play.refresh().line("Connected")
        play.line("Pixel")
        engine.gone = true
        play.refresh().line("The engine has stopped")
    }

    @Test
    fun aKeyWhileTheEngineStartsGetsAnAnswer() {
        play.line("Pixel")
        engine.gone = true
        play.refresh()
        play.hold = true
        play.press("Enter")
        play.hold = false
        play.press("S").line("Starting the engine…")
    }

    @Test
    fun anEngineThatDoesNotStartCanBeTriedAgain() {
        play.line("Pixel")
        engine.gone = true
        engine.restartProblem = "The engine didn't start"
        play.refresh().press("Enter").line("The engine didn't start")
        play.refresh().line("The engine has stopped")
        play.line("The engine didn't start")
        engine.restartProblem = null
        play.press("Enter").refresh().line("Pixel")
    }

    @Test
    fun anEngineThatEndsRightAfterItsStartIsNotStillStarting() {
        play.line("Pixel")
        engine.gone = true
        play.refresh().press("Enter")
        engine.gone = true
        play.refresh().line("The engine has stopped")
        assertFalse("Starting" in play.text())
    }

    @Test
    fun tryingAgainWithAnOlderEngineIsNotASuccess() {
        play.line("Pixel")
        engine.pid = 0
        play.refresh().press("Enter").refresh().line("older version")
        assertFalse("Connected" in play.text())
    }

    @Test
    fun whileADeviceIsGoneTheSelectionStaysOnItsNeighbour() {
        fun list(vararg names: String) = names.joinToString(",", "[", "]") { """{"serial":"$it","title":"Phone $it","state":"device","profile":"Default"}""" }
        engine.devices = list("B", "C", "D")
        play.press("ArrowDown")
        engine.devices = list("B", "D")
        play.refresh()
        engine.devices = list("A", "B", "D")
        play.refresh().press("s")
        assertEquals("start D false", engine.calls.last())
        engine.devices = list("A", "B", "C", "D")
        play.refresh().press("s")
        assertEquals("start D false", engine.calls.last(), "using it has made it the chosen one")
    }

    @Test
    fun aNarrowTerminalStillShowsTheWayOut() {
        val keys = Screenplay(engine, 60, 20).text().lines().last()
        assertTrue(keys.trim().startsWith("enter open") && keys.endsWith("? help · q quit"), keys)
    }

    @Test
    fun ctrlAndAltAreNoShortcuts() {
        play.press("ctrl+s", "Enter", "ctrl+l", "ctrl+d")
        assertEquals(emptyList(), engine.calls)
    }

    @Test
    fun aSecondKeyPressDoesNotOpenASecondScreen() {
        answerSettings()
        play.hold = true
        play.press("o", "o")
        play.release()
        play.line("Bring the DHU window")
        play.press("Escape").line("Pixel")
        play.hold = true
        play.press("o", "Enter")
        play.release()
        play.line("Open Android Auto")
    }

    @Test
    fun aLongMessageIsShownWhole() {
        val path = "/Users/someone/Library/Application Support/HeadunitLab/screenshots/Pixel-20260101-120000-and-more.png"
        engine.answers["screenshot"] = { """{"results":[{"ok":true,"message":"$path"}]}""" }
        play.width = 60
        play.press("Enter", "c")
        assertTrue(path.replace(" ", "") in play.text().lines().joinToString("") { it.trim() }.replace(" ", ""), play.text())
    }

    @Test
    fun anEngineThatComesBackByItselfClosesTheQuestion() {
        play.line("Pixel")
        engine.gone = true
        play.refresh()
        engine.gone = false
        assertFalse("has stopped" in play.refresh().text())
    }

    @Test
    fun escapeQuitsOnlyWhereItSaysSo() {
        play.press("Escape", "p", "Escape")
        assertFalse(play.ui.closed)
        play.press("q")
        assertTrue(play.ui.closed)
        assertTrue(Screenplay().press("p", "ctrl+c").ui.closed)
    }

    @Test
    fun everyScreenFitsASmallTerminal() {
        answerProfiles()
        answerSettings()
        for ((w, h) in listOf(Ui.MIN_WIDTH to Ui.MIN_HEIGHT, 80 to 24, 200 to 60)) {
            for (keys in listOf("Enter", "Enter v", "Enter k", "Enter p", "Enter :", "p", "p Enter", "p Enter Tab", "p Enter Tab Tab Tab Tab Tab", "p x", "o", "o Tab Tab Tab", "w", "w p", "?")) {
                val play = Screenplay(engine, w, h).press(*keys.split(" ").toTypedArray()).refresh()
                val lines = play.text().lines()
                assertEquals(h, lines.size)
                assertTrue(lines.all { it.length <= w } && lines.last().isNotBlank(), "$keys at $w × $h:\n${play.text()}")
                if (w >= 80) assertFalse(lines.last().length >= w, "the keys are cut: ${lines.last()}")
            }
        }
        assertTrue("at least 60 × 16" in Screenplay(engine, 59, 16).text())
    }

    @Test
    fun everyActionIsReachableInASmallTerminal() {
        val play = Screenplay(engine, Ui.MIN_WIDTH, Ui.MIN_HEIGHT).press("Enter")
        play.line("s Start")
        repeat(7) { play.press("ArrowDown") }
        play.line("p Profile")
        play.press("ArrowRight", "ArrowRight").line("Auto-start on")
    }

    // ---------------------------------------------------------------- one device

    @Test
    fun controlsSendTheSameCommandsAsTheApp() {
        play.press("Enter", "n", "D", "+", "+", "-", "b").press("g", "ArrowUp", "Enter").press("u", "ctrl+u").type("50").press("Enter")
        play.press(":").type("gear 100").press("Enter")
        play.press("k", "ArrowDown", "Enter", "Escape")
        assertEquals(
            listOf("night", "restrict all; parking_brake false; gear 100", "speed 2.78", "speed 5.56", "speed 2.78", "parking_brake true", "gear 0", "fuel 50", "gear 100", "keycode back")
                .map { "send A $it" }, engine.calls,
        )
        play.line("Speed 10 km/h")
    }

    @Test
    fun driveAndParkMoveTheGearAndTheBrake() {
        play.press("Enter", "D").line("Gear D")
        play.line("Parking brake off")
        play.press("+", "P").line("Gear P")
        play.line("Speed 0 km/h")
        play.line("Parking brake on")
    }

    @Test
    fun actionsCanBeChosenWithTheArrows() {
        play.press("Enter", "ArrowDown", "ArrowRight", "Enter")
        assertEquals("send A night", engine.calls.single())
    }

    @Test
    fun everyActionHasItsOwnKey() {
        play.press("Enter")
        val screen = DeviceScreen(play.ui, "A")
        val log = LogView(play.ui)
        val keys = screen.groups(play.ui.status!!.devices.first()).flatMap { it.second }.map { it.key }
        assertEquals(keys.distinct(), keys)
        val taken = setOf("Escape", "q", "Enter", "+", "=", "-", "ArrowUp", "ArrowDown", "ArrowLeft", "ArrowRight")
        assertEquals(emptyList(), keys.filter { it in taken || log.onKey(KeyboardEvent(it)) })
    }

    @Test
    fun keysWithShiftAreSpelledOut() {
        play.line("shift+s start all · shift+x stop all")
        play.press("Enter")
        assertTrue("d Day" in play.line("shift+d Drive") && "shift+p Park" in play.line("shift+d Drive"))
    }

    @Test
    fun aWrongNumberIsNotSent() {
        play.press("Enter", "v", "ctrl+u").type("500").press("Enter").line("A number from 0 to 200")
        assertEquals(emptyList(), engine.calls)
    }

    @Test
    fun aRoutePlaysAtTheChosenSpeed() {
        val gpx = File(Files.createTempDirectory("tui").toFile(), "trip.gpx").apply { writeText("<gpx/>") }
        play.press("Enter", "r").type(gpx.path).press("Enter", "ArrowDown", "End", "Enter")
        assertEquals("route A ${gpx.path} 20 true", engine.calls.single())
        engine.devices = engine.devices.replace("\"profile\":\"Default\"", "\"profile\":\"Default\",\"route\":{\"name\":\"trip\",\"progress\":0.5,\"speedKmh\":42.0,\"elapsedSec\":5,\"totalSec\":10}")
        play.refresh().line("trip · 42 km/h · 5/10 s")
        play.press("r")
        assertEquals("routeStop A", engine.calls.last())
    }

    @Test
    fun phoneAndDeviceActions() {
        val apk = File(Files.createTempDirectory("tui").toFile(), "a.apk").apply { writeText("") }
        play.press("Enter", "M").line("scrcpy not found")
        play.press("i").type(apk.path).press("Enter").press("l", "A", "a").type("Car 1").press("Enter").press("c", "f", "h")
        assertEquals(listOf("install A ${apk.path}", "logcat A true", "autostart A true", "alias A Car 1", "screenshot A", "focus A", "openAndroidAuto A"), engine.calls)
        engine.extra = ""
        answerProfiles()
        play.press("p", "ArrowDown", "Enter")
        assertEquals("assign A w", engine.calls.last())
    }

    @Test
    fun resultsAndWarningsAreShown() {
        engine.answers["send"] = { """{"ok":false,"results":[{"serial":"A","ok":false,"message":"DHU isn't running","warnings":["Sensor off"]}]}""" }
        play.press("Enter", "d").line("DHU isn't running · Sensor off")
    }

    @Test
    fun aDeviceThatLeavesIsNamed() {
        play.press("Enter")
        engine.devices = "[]"
        play.refresh().refresh().line("A is not connected")
        assertFalse("No device matches" in play.text())
        play.press("s", "Escape").line("No devices connected")
    }

    // ---------------------------------------------------------------- profiles

    private val wide = HeadunitProfile(id = "w", name = "Wide", dhu = DhuConfig(resolution = "1920x1080"))

    private fun profileJson(p: HeadunitProfile): JsonElement = ControlJson.encodeToJsonElement(HeadunitProfile.serializer(), p)

    private fun answerProfiles() {
        engine.answers["profiles"] = {
            """{"profiles":[${listOf(HeadunitProfile.default(), wide).joinToString { """{"id":"${it.id}","name":"${it.name}","summary":"${it.summary()}","preview":"dhu","usedBy":["Pixel"],"profile":${profileJson(it)}}""" }}]}"""
        }
        engine.answers["preview"] = { """{"command":"dhu --adb=${(it["profile"] as JsonObject).string("preferredLocalPort")}"}""" }
    }

    private fun savedProfile(): HeadunitProfile =
        ControlJson.decodeFromJsonElement(HeadunitProfile.serializer(), engine.last.getValue("saveProfile").getValue("profile"))

    @Test
    fun aProfileIsEditedOnItsPages() {
        answerProfiles()
        play.press("p", "ArrowDown", "Enter").line("dhu --adb=5277")
        play.press("ArrowDown", "ArrowDown", "ArrowDown", "ArrowDown", "ArrowDown", "Enter", "ctrl+u").type("6000").press("Enter").line("dhu --adb=6000")
        play.press("Tab", "ArrowLeft").line("‹ 1280x720 ›")
        play.press("ArrowDown", "Enter").type("200").press("Enter")
        play.press("Tab", "Tab", "Tab", " ")
        play.line("unsaved")
        play.press("s")
        assertEquals(wide.copy(preferredLocalPort = 6000, dhu = DhuConfig(resolution = "1280x720", dpi = 200, sensors = setOf("accelerometer"))), savedProfile())
        play.line("enter edit")
    }

    @Test
    fun leavingAskedAboutChanges() {
        answerProfiles()
        play.press("p", "Enter", "Escape").line("n new")
        play.press("n", "Escape").line("Unsaved changes")
        play.press("ArrowDown", "ArrowDown", "Enter").line("New profile")
        play.press("Escape", "ArrowDown", "Enter").line("n new")
        assertFalse(engine.calls.any { it.startsWith("saveProfile") })
        play.press("ArrowDown", "c", "Escape", "Enter")
        assertEquals("Wide copy", savedProfile().name)
        assertFalse(savedProfile().id == "w")
    }

    @Test
    fun deletingNeedsAnAnswerAndNeverTakesTheDefault() {
        answerProfiles()
        play.press("p", "x").line("can't be deleted")
        play.press("ArrowDown", "x").line("Pixel will use the default profile")
        play.press("Enter")
        assertFalse(engine.calls.any { it.startsWith("deleteProfile") })
        play.press("x", "ArrowDown", "Enter")
        assertTrue("deleteProfile w" in engine.calls)
    }

    @Test
    fun aProfileIsEditedAsItIsNowAndSavedWithWhatItWas() {
        answerProfiles()
        play.press("p")
        val changed = wide.copy(name = "Wider")
        engine.answers["profiles"] = { """{"profiles":[{"preview":"","profile":${profileJson(HeadunitProfile.default())}},{"preview":"","profile":${profileJson(changed)}}]}""" }
        play.press("ArrowDown", "Enter").line("Wider")
        play.press("End", " ", "s")
        assertEquals(profileJson(changed), engine.last.getValue("saveProfile")["base"])
        assertEquals(changed.copy(dhu = changed.dhu.copy(alwaysOnTop = !changed.dhu.alwaysOnTop)), savedProfile())

        engine.answers["profiles"] = { """{"profiles":[{"preview":"","profile":${profileJson(HeadunitProfile.default())}}]}""" }
        play.press("n", "s")
        assertEquals(null, engine.last.getValue("saveProfile")["base"], "a new one has nothing to compare with")
    }

    @Test
    fun aCopyIsMadeOfTheProfileAsItIsNow() {
        answerProfiles()
        play.press("p", "ArrowDown")
        engine.answers["profiles"] = { """{"profiles":[{"preview":"","profile":${profileJson(HeadunitProfile.default())}},{"preview":"","profile":${profileJson(wide.copy(name = "Wider"))}}]}""" }
        play.press("c", "s")
        assertEquals("Wider copy", savedProfile().name)
    }

    @Test
    fun aProfileDeletedElsewhereIsNotOpened() {
        answerProfiles()
        play.press("p", "ArrowDown")
        engine.answers["profiles"] = { """{"profiles":[{"preview":"","profile":${profileJson(HeadunitProfile.default())}}]}""" }
        play.press("Enter").line("was deleted in the meantime")
    }

    @Test
    fun aProfileDeletedWhileItIsEditedCanStillBeSaved() {
        answerProfiles()
        play.press("p", "ArrowDown", "Enter", "End", " ")
        engine.answers["profiles"] = { """{"profiles":[{"preview":"","profile":${profileJson(HeadunitProfile.default())}}]}""" }
        play.press("s").line("deleted in the meantime")
        assertFalse("saveProfile" in engine.last)
        play.press("Enter")
        assertEquals("w", savedProfile().id)
        assertEquals(null, engine.last.getValue("saveProfile")["base"])
    }

    @Test
    fun leavingTheTextEditorAsksAboutChanges() {
        answerProfiles()
        play.press("p", "Enter", "Tab", "Tab", "Tab", "Tab", "Tab", "Enter", "x", "Escape").line("Drop the changes")
        play.press("Enter", "ctrl+s").line("Extra lines")
        assertTrue("x" in play.line("Extra lines").substringAfter("Extra lines"))
    }

    @Test
    fun anIniFileFillsTheFields() {
        answerProfiles()
        val ini = File(Files.createTempDirectory("tui").toFile(), "a.ini").apply { writeText("[general]\nresolution = 800x480\n") }
        play.press("p", "Enter", "ArrowDown", "ArrowDown", "Enter").type(ini.path).press("Enter", "s")
        assertEquals("800x480", savedProfile().dhu.resolution)
    }

    @Test
    fun extraIniLinesAreEditedAsText() {
        answerProfiles()
        play.press("p", "Enter", "Tab", "Tab", "Tab", "Tab", "Tab", "Enter").type("[a]").press("Enter").type("bc").press("ArrowUp", "End").type(";").press("ctrl+s", "s")
        assertEquals("[a];\nbc", savedProfile().dhu.extraIni)
    }

    // ---------------------------------------------------------------- settings and Wi-Fi

    private fun answerSettings() {
        engine.answers["settings"] = { """{"settings":${ControlJson.encodeToString(AppSettings.serializer(), AppSettings())},"config":"/c.json","configSource":"default","found":{"adbPath":"/sdk/adb"}}""" }
    }

    @Test
    fun onlyChangedSettingsAreSaved() {
        answerSettings()
        play.press("o", " ", "ArrowDown", "ArrowDown", "ArrowDown", "Enter", "ctrl+u").type("900").press("Enter", "Tab").line("auto: /sdk/adb")
        play.press("s").line("Settings saved")
        assertEquals("""settings {"pollIntervalMs":900,"focusOnStart":false}""", engine.calls.last())
    }

    @Test
    fun settingsExportImportAndCheckForUpdates() {
        answerSettings()
        val dir = Files.createTempDirectory("tui").toFile()
        File(dir, "in.json").writeText("{}")
        play.press("o", "End", "Enter").line("checkUpdate done")
        play.press("Tab", "Tab", "Tab", "Enter", "ctrl+u").type("$dir/out.json").press("Enter", "ArrowDown", "Enter").type("$dir/in.json").press("Enter")
        assertEquals(listOf("checkUpdate", "export $dir/out.json", "import $dir/in.json"), engine.calls.filter { !it.startsWith("settings") })

        play.press("ArrowUp", "Enter", "ctrl+u").type("$dir/in.json").press("Enter").line("Replace in.json?")
        play.press("Enter")
        assertEquals(1, engine.calls.count { it.startsWith("export") })
        play.press("Enter", "ctrl+u").type("$dir/in.json").press("Enter", "ArrowDown", "Enter")
        assertEquals("export $dir/in.json", engine.calls.last())
    }

    @Test
    fun aProgramCanBeAPlainName() {
        answerSettings()
        play.press("o", "Tab", "ArrowDown", "ArrowDown", "ArrowDown", "Enter").type("scrcpy").press("Enter", "Enter", "Enter", "s")
        assertEquals("""settings {"mirrorPath":"scrcpy"}""", engine.calls.last())
    }

    @Test
    fun phonesArePairedAndConnected() {
        engine.answers["discover"] = { """{"services":[{"name":"a","address":"10.0.0.2:41000","kind":"pairing"},{"name":"b","address":"10.0.0.2:37000","kind":"connect"}]}""" }
        play.press("w").line("10.0.0.2:41000")
        play.press("Enter").type("12345").press("Enter").line("Six digits")
        play.type("6").press("Enter").press("ArrowDown", "Enter").press("c").type("nope").press("Enter").line("looks like")
        play.press("ctrl+u").type("10.0.0.3:1").press("Enter")
        assertEquals(listOf("pair 10.0.0.2:41000 123456", "connect 10.0.0.2:37000", "connect 10.0.0.3:1"), engine.calls.filter { it != "discover" })
    }
}
