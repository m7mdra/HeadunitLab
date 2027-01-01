package com.headunitlab.tui

import com.github.ajalt.mordant.input.KeyboardEvent
import com.headunitlab.engine.DhuCommands

/** The first screen: all devices, and the log of the selected one. */
internal class DevicesScreen(private val ui: Ui) : Screen {
    override val title = "Devices"
    override val keys = "enter open · s start/stop · p profiles · w Wi-Fi · o settings · ? help · q quit"
    override val log = LogView(ui)
    private val cursor = Cursor()
    /** The device the user chose. It stays so while it is gone, to be selected again when it returns. */
    private var chosen: String? = null
    /** The one that is selected meanwhile. */
    private var standIn: String? = null
    private val devices get() = ui.status?.devices.orEmpty()
    private val selected get() = devices.getOrNull(cursor.index)

    override fun draw(area: Area) {
        var y = 0
        val status = ui.status
        status?.configError?.let { for (line in wrap(it, area.width - 2)) area.put(1, y++, line, Style.BAD) }
        status?.adbError?.let { for (line in wrap(it, area.width - 2)) area.put(1, y++, line, Style.BAD) }
        status?.update?.let {
            val how = if (ui.canUpdate) "To install it, quit and run: hlab update" else "Download it from ${it.url}"
            val news = "Headunit Lab ${it.latest} is available (this is ${it.current})."
            val gap = if (cellWidth("$news $how") > area.width - 2) "\n" else " "
            for (line in wrap(news + gap + how, area.width - 2)) area.put(1, y++, line, Style.WARN)
        }
        follow()
        log.show(selected)
        if (devices.isEmpty()) {
            area.put(1, y + 1, if (status == null) "Connecting to the engine…" else "No devices connected", Style.BOLD)
            if (status != null) area.put(1, y + 2, "Plug in a phone with USB debugging, or start an emulator. w connects over Wi-Fi.", Style.DIM)
            y += 4
        } else {
            val visible = cursor.visible(devices.size, maxOf(3, (area.height - y) / 2))
            for (i in visible) row(area, y++, devices[i], i == cursor.index)
            if (devices.size > 1) area.put(1, y++, "${keyLabel("S")} start all · ${keyLabel("X")} stop all", Style.DIM)
            y++
        }
        log.draw(area.below(y))
    }

    private fun follow() {
        val at = listOf(chosen, standIn).map { serial -> devices.indexOfFirst { it.serial == serial } }.find { it >= 0 }
        cursor.move(at ?: cursor.index, devices.size)
        standIn = selected?.serial ?: standIn
        if (chosen == null) chosen = standIn
    }

    /** The selected device, which from now on is the chosen one. */
    private fun choose(): Device? = selected?.also { chosen = it.serial }

    private fun row(area: Area, y: Int, d: Device, selected: Boolean) {
        fun style(s: Style) = if (selected) Style.SELECTED else s
        if (selected) area.fill(y, Style.SELECTED)
        val name = area.width * 3 / 10
        val profile = area.width / 5
        area.put(1, y, d.title, style(Style.BOLD), name - 2)
        area.put(name, y, d.connection, style(Style.DIM), 9)
        area.put(name + 9, y, d.profile, style(Style.PLAIN), profile - 1)
        val (text, color) = d.sessionText()
        var x = area.put(name + 9 + profile, y, text, style(color))
        for (flag in d.flags()) x = area.put(x + 2, y, flag, style(Style.ACCENT))
    }

    override fun onKey(key: KeyboardEvent) {
        follow()
        // Page and End belong to the log.
        if (key.key in setOf("ArrowUp", "ArrowDown", "Home") && cursor.onKey(key, devices.size)) { choose(); return }
        if (log.onKey(key)) return
        when (key.key) {
            "Enter" -> choose()?.let { ui.open(DeviceScreen(ui, it.serial)) }
            "s" -> choose()?.let { ui.startOrStop(it) }
            "S" -> ui.call("start", "target" to "all", "wait" to false)
            "X" -> ui.call("stop", "target" to "all")
            "p" -> ui.open(ProfilesScreen(ui))
            "w" -> ui.open(WirelessScreen(ui))
            "o" -> openSettings(ui)
            "?" -> ui.open(TextScreen(ui, "Help", HELP))
            "q" -> ui.quit()
        }
    }
}

internal fun Ui.startOrStop(d: Device) =
    if (d.session.active) call("stop", "target" to d.serial) else call("start", "target" to d.serial, "wait" to false)

internal fun Device.sessionText(): Pair<String, Style> = when {
    !usable -> state to Style.WARN
    session.state == "running" -> "● running" + (session.port?.let { " :$it" } ?: " over USB") to Style.GOOD
    session.state == "starting" -> "◌ ${session.step ?: "starting"}" to Style.ACCENT
    session.state == "failed" -> "✕ ${session.message ?: "failed"}" to Style.BAD
    transport == "adb" && headUnitServer == "not_running" -> "○ no head unit server" to Style.WARN
    else -> "○ ready" to Style.DIM
}

internal fun Device.flags(): List<String> = listOfNotNull(
    route?.let { "route ${(it.progress * 100).toInt()}%" }, "mirror".takeIf { mirroring }, "logcat".takeIf { logcat }, "auto".takeIf { autoStart },
)

private val HELP = """
DEVICES
  enter         open the selected device: its controls, route, profile and more
  s             start its head unit, or stop it
  shift+s       start the head units of all devices
  shift+x       stop them all
  p             profiles: resolution, input, sensors and the other head unit options
  w             pair and connect a phone over Wi-Fi
  o             settings
  q, ctrl+c     quit; head units keep running in the engine

LOG
  tab           head unit log, logcat, or the app's log
  pgup / pgdn   scroll; end follows the log again
  shift+c       clear

CONTROLS OF A DEVICE
  ←→↑↓ + enter  choose an action, or press the key next to it
  + / -         10 km/h faster or slower
  :             any head unit console command, for example: restrict all; speed 15
  Speed, gear, fuel and location need their sensor in the profile.
  Keys of the head unit: ${DhuCommands.KEYCODES.joinToString()}

FORMS
  ↑↓            field;  ←→ or space changes a choice;  enter edits
  tab           next page
  s / esc       save / back

PROFILES
  enter / n / c edit / new / duplicate;  x deletes

WI-FI
  enter         pair with or connect to the selected phone
  p / c / r     pair with an address / connect to an address / look again

The head unit itself opens in its own window on the computer that runs the engine. The embedded display and the
window next to each head unit exist only in the Headunit Lab app.
""".trim()
