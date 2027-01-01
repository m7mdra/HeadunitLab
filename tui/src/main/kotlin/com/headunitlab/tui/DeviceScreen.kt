package com.headunitlab.tui

import com.github.ajalt.mordant.input.KeyboardEvent
import com.headunitlab.engine.DhuCommands
import java.io.File

/** Everything that can be done with one device. */
internal class DeviceScreen(private val ui: Ui, private val serial: String) : Screen {
    internal class Action(val key: String, val label: String, val run: () -> Unit)

    override val title get() = device?.title ?: serial
    override val keys = "←→↑↓ enter choose, or press the key · tab log · esc back"
    override val log = LogView(ui)
    private val device get() = ui.status?.devices?.find { it.serial == serial }

    private var group = 0
    private var item = 0
    private var speed = 0
    private var fuel = 75
    private var gear = DhuCommands.Gear.P
    private var brake = true

    private fun call(method: String, vararg params: Pair<String, Any?>) = ui.call(method, "target" to serial, *params)
    private fun send(command: String) = call("send", "command" to command)
    private fun <T> pick(title: String, options: List<T>, label: (T) -> String, stay: Boolean = false, initial: Int = 0, onPick: (T) -> Unit) =
        ui.open(Pick(ui, title, options, label, onPick, stay = stay, initial = initial))

    private fun setSpeed(kmh: Int) { speed = kmh.coerceIn(0, 200); send(DhuCommands.speedKmh(speed.toDouble())) }

    internal fun groups(d: Device): List<Pair<String, List<Action>>> = listOf(
        "Head unit" to listOfNotNull(
            Action("s", if (d.session.active) "Stop" else "Start") { ui.startOrStop(d) },
            Action("f", "Bring to front") { call("focus") },
            Action("c", "Screenshot") { call("screenshot") },
            Action("h", "Open Android Auto") { call("openAndroidAuto") },
        ),
        "Mode" to listOf(
            Action("d", "Day") { send("day") },
            Action("n", "Night") { send("night") },
            Action("D", "Drive") { gear = DhuCommands.Gear.D; brake = false; send(DhuCommands.drive()) },
            Action("P", "Park") { gear = DhuCommands.Gear.P; brake = true; speed = 0; send(DhuCommands.park()) },
        ),
        "Vehicle" to listOf(
            Action("v", "Speed $speed km/h") { ui.open(Prompt(ui, "Speed in km/h", "$speed", "0 to 200", check = Prompt.number(0..200)) { setSpeed(it.toInt()) }) },
            Action("g", "Gear $gear") {
                val gears = DhuCommands.Gear.entries.sortedBy { "PRND".indexOf(it.name) }
                pick("Gear", gears, { it.name }, initial = gears.indexOf(gear)) { gear = it; send(DhuCommands.gear(it)) }
            },
            Action("u", "Fuel $fuel %") { ui.open(Prompt(ui, "Fuel or charge in %", "$fuel", "0 to 100", check = Prompt.number(0..100)) { fuel = it.toInt(); send(DhuCommands.fuel(fuel)) }) },
            Action("b", "Parking brake ${if (brake) "on" else "off"}") { brake = !brake; send(DhuCommands.parkingBrake(brake)) },
        ),
        "Input" to listOf(
            Action("k", "Head unit key…") { pick("Press a key of the head unit", DhuCommands.KEYCODES, { it.replace('_', ' ') }, stay = true) { send(DhuCommands.keycode(it)) } },
            Action("m", "Voice sample…") {
                ui.ask("micSamples") { answer -> pick("Play a voice sample", answer.strings("samples"), { it }, stay = true) { call("mic", "sample" to it) } }
            },
            Action(":", "Console command…") { ui.open(Prompt(ui, "Head unit console command", hint = "For example: restrict all; speed 15", check = { if (it.isBlank()) "Type a command" else null }) { send(it) }) },
        ),
        "Route" to listOf(
            if (d.route != null) Action("r", "Stop ${d.route.name}") { call("routeStop") } else Action("r", "Play a GPX file…", ::playRoute),
        ),
        "Phone" to listOf(
            Action("M", if (d.mirroring) "Stop mirroring" else "Mirror the screen") {
                if (d.mirroring || ui.status?.mirrorAvailable == true) call("mirror", "on" to !d.mirroring)
                else ui.say("scrcpy not found. Install it, or set its path in the settings.", ok = false)
            },
            Action("i", "Install an APK…") { ui.open(Prompt(ui, "APK to install", path = true, check = Prompt.file(".apk")) { call("install", "apk" to it) }) },
            Action("l", "Logcat ${if (d.logcat) "off" else "on"}") { call("logcat", "on" to !d.logcat) },
        ),
        "Device" to listOf(
            Action("p", "Profile…", ::chooseProfile),
            Action("a", "Rename…") { ui.open(Prompt(ui, "Name of this device", d.alias.orEmpty(), "Leave it empty to use the model's name") { call("alias", "alias" to it) }) },
            Action("A", "Auto-start ${if (d.autoStart) "off" else "on"}") { call("autostart", "on" to !d.autoStart) },
        ),
    )

    private fun playRoute() = ui.open(Prompt(ui, "GPX file", hint = "Sets the car's location and speed, and the GPS of an emulator.", path = true, check = Prompt.file(".gpx")) { gpx ->
        val options = listOf(false, true).flatMap { loop -> listOf(1, 5, 20).map { it to loop } }
        pick("Play ${File(gpx).name}", options, { (factor, loop) -> "×$factor${if (loop) ", again and again" else ""}" }) { (factor, loop) ->
            call("route", "gpx" to gpx, "speedFactor" to factor, "loop" to loop)
        }
    })

    private fun chooseProfile() = ui.ask("profiles") { answer ->
        val profiles = answer.objects("profiles")
        pick(if (device?.session?.active == true) "Profile, from the next start on" else "Profile", profiles, { "${it.string("name")}  ${it.string("summary").orEmpty()}" }, initial = profiles.indexOfFirst { it.string("id") == device?.profileId }) {
            call("assign", "profile" to it.string("id"))
        }
    }

    override fun draw(area: Area) {
        val d = device ?: return area.put(1, 1, "$serial is not connected.", Style.WARN).let {}
        log.show(d)
        val (session, color) = d.sessionText()
        var x = area.put(1, 0, session, color)
        for (flag in d.flags()) x = area.put(x + 2, 0, flag, Style.ACCENT)
        area.put(1, 1, listOfNotNull(d.serial, d.model?.takeIf { d.alias != null }, d.connection, "profile ${d.profile}").joinToString(" · "), Style.DIM)
        var y = 2
        d.route?.let { r ->
            val width = (area.width - 2).coerceAtMost(40)
            val done = (r.progress * width).toInt().coerceIn(0, width)
            val end = area.put(1, y, "█".repeat(done) + "░".repeat(width - done), Style.ACCENT)
            area.put(end + 1, y++, "${r.name} · ${r.speedKmh.toInt()} km/h · ${r.elapsedSec}/${r.totalSec} s")
        }
        y++
        val groups = groups(d)
        group = group.coerceIn(groups.indices)
        item = item.coerceIn(groups[group].second.indices)
        val lines = lines(groups, area.width)
        val body = area.below(y)
        // In a low terminal only the part around the selected action fits.
        val top = (lines.indexOfFirst { line -> line.actions.any { it.first == group && it.second == item } } - body.height / 2).coerceIn(0, maxOf(0, lines.size - body.height))
        lines.drop(top).take(body.height).forEachIndexed { row, line ->
            line.name?.let { body.put(1, row, it, Style.TITLE) }
            var at = 12
            for ((g, i) in line.actions) {
                val action = groups[g].second[i]
                val selected = g == group && i == item
                at = body.put(at, row, " ${keyLabel(action.key)} ", if (selected) Style.SELECTED else Style.BOLD)
                at = body.put(at, row, "${action.label} ", if (selected) Style.SELECTED else Style.PLAIN) + 1
            }
        }
        log.draw(body.below(minOf(lines.size + 1, body.height)))
    }

    /** One line of actions, as the index of their group and their own. */
    private class Line(val name: String?, val actions: List<Pair<Int, Int>>)

    private fun lines(groups: List<Pair<String, List<Action>>>, width: Int): List<Line> = groups.flatMapIndexed { g, (name, actions) ->
        val lines = mutableListOf(mutableListOf<Pair<Int, Int>>())
        var at = 12
        actions.forEachIndexed { i, action ->
            val need = keyLabel(action.key).length + cellWidth(action.label) + 4
            if (at + need > width && lines.last().isNotEmpty()) { lines += mutableListOf<Pair<Int, Int>>(); at = 12 }
            lines.last() += g to i
            at += need
        }
        lines.mapIndexed { n, line -> Line(name.takeIf { n == 0 }, line) }
    }

    override fun onKey(key: KeyboardEvent) {
        if (key.key == "Escape" || key.key == "q") return ui.close(this)
        if (log.onKey(key)) return
        val groups = groups(device ?: return)
        when (key.key) {
            "ArrowUp" -> group = (group - 1).coerceAtLeast(0)
            "ArrowDown" -> group = (group + 1).coerceAtMost(groups.size - 1)
            "ArrowLeft" -> item = (item - 1).coerceAtLeast(0)
            "ArrowRight" -> item = (item + 1).coerceAtMost(groups[group].second.size - 1)
            "Enter" -> groups.getOrNull(group)?.second?.getOrNull(item)?.run?.invoke()
            "+", "=" -> setSpeed(speed + 10)
            "-" -> setSpeed(speed - 10)
            else -> groups.flatMap { it.second }.find { it.key == key.key }?.run?.invoke()
        }
    }
}
