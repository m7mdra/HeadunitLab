package com.headunitlab.tui

import com.github.ajalt.mordant.input.KeyboardEvent
import com.headunitlab.control.ControlJson
import com.headunitlab.dhu.DhuIni
import com.headunitlab.model.DhuConfig
import com.headunitlab.model.DisplayMode
import com.headunitlab.model.ForwardMode
import com.headunitlab.model.HeadunitProfile
import com.headunitlab.model.Transport
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.util.UUID

internal class ProfilesScreen(private val ui: Ui) : Screen {
    private class Entry(answer: JsonObject) {
        val profile = ControlJson.decodeFromJsonElement(HeadunitProfile.serializer(), answer.getValue("profile"))
        val preview = answer.string("preview").orEmpty()
        val usedBy = answer.strings("usedBy")
    }

    override val title = "Profiles"
    override val keys = "enter edit · n new · c duplicate · x delete · esc back"
    private val cursor = Cursor()
    private var profiles = emptyList<Entry>()

    init { load() }

    private fun load(select: String? = null) = ui.call("profiles") { answer ->
        show(answer)
        select?.let { id -> cursor.move(profiles.indexOfFirst { it.profile.id == id }, profiles.size) }
    }

    private fun show(answer: JsonObject) { profiles = answer.objects("profiles").map(::Entry) }

    override fun draw(area: Area) {
        val list = area.part(0, 0, area.width, area.height - 5)
        cursor.visible(profiles.size, list.height).forEachIndexed { y, i ->
            val style = if (i == cursor.index) Style.SELECTED else Style.PLAIN
            if (i == cursor.index) list.fill(y, style)
            list.put(1, y, profiles[i].profile.name, style, 26)
            list.put(28, y, profiles[i].profile.summary(), if (i == cursor.index) style else Style.DIM)
        }
        val selected = profiles.getOrNull(cursor.index) ?: return
        val info = area.below(area.height - 5)
        info.fill(0, Style.DIM, "─")
        info.put(1, 1, when {
            selected.profile.id == HeadunitProfile.DEFAULT_ID -> "Used by every device that has no other profile"
            selected.usedBy.isEmpty() -> "Not assigned to a device"
            else -> "Used by ${selected.usedBy.joinToString()}"
        })
        wrap("$ ${selected.preview}", info.width - 2).take(3).forEachIndexed { i, line -> info.put(1, 2 + i, line, Style.DIM) }
    }

    override fun onKey(key: KeyboardEvent) {
        if (cursor.onKey(key, profiles.size)) return
        val selected = profiles.getOrNull(cursor.index)
        when (key.key) {
            "Enter" -> selected?.let { current(it, ::edit) }
            "n" -> edit(HeadunitProfile(name = "New profile"), isNew = true)
            "c" -> selected?.let { entry -> current(entry) { edit(it.copy(id = UUID.randomUUID().toString(), name = "${it.name} copy"), isNew = true) } }
            "x" -> selected?.let(::delete)
            "Escape", "q" -> ui.close(this)
        }
    }

    /** Opens a profile as it is now: another client may have changed it since the list was read. */
    private fun current(entry: Entry, open: (HeadunitProfile) -> Unit) = ui.ask("profiles") { answer ->
        show(answer)
        profiles.find { it.profile.id == entry.profile.id }?.let { open(it.profile) } ?: ui.say("\"${entry.profile.name}\" was deleted in the meantime", ok = false)
    }

    private fun delete(entry: Entry) {
        if (entry.profile.id == HeadunitProfile.DEFAULT_ID) return ui.say("The default profile can't be deleted", ok = false)
        val text = if (entry.usedBy.isEmpty()) "" else "${entry.usedBy.joinToString()} will use the default profile."
        ui.open(Pick(ui, "Delete \"${entry.profile.name}\"?", listOf("Keep", "Delete"), { it }, {
            if (it == "Delete") ui.call("deleteProfile", "profile" to entry.profile.id) { ui.say("Deleted \"${entry.profile.name}\""); load() }
        }, text))
    }

    private fun edit(profile: HeadunitProfile) = edit(profile, isNew = false)

    private fun edit(profile: HeadunitProfile, isNew: Boolean) {
        var preview = ""
        var newest = profile
        ui.open(Form(
            ui, "Profile", profile, isNew,
            problem = { p -> if (p.isValid) null else "A profile needs a name, a host port from 1024 and a device port" },
            onChange = { p ->
                newest = p
                // Answers can arrive in another order than the changes.
                ui.call("preview", "profile" to json(p)) { if (newest == p) preview = it.string("command").orEmpty() }
            },
            footer = { "$ $preview" },
            onSave = { p, done ->
                fun save(base: HeadunitProfile?) = ui.call("saveProfile", "profile" to json(p), "base" to base?.let(::json)) { ui.say(it.string("message").orEmpty()); done(); load(p.id) }
                if (isNew) save(null) else ui.ask("profiles") { answer ->
                    if (answer.objects("profiles").map(::Entry).any { it.profile.id == p.id }) save(profile)
                    else ui.open(Pick(ui, "This profile was deleted in the meantime", listOf("Save it as a new one", "Keep editing"), { it }, { if (it.startsWith("Save")) save(null) }))
                }
            },
            tabs = PROFILE_TABS,
        ))
    }

    private fun json(p: HeadunitProfile) = ControlJson.encodeToJsonElement(HeadunitProfile.serializer(), p)
}

private typealias ProfileRows = Rows<HeadunitProfile>

private fun <V> dhu(get: (DhuConfig) -> V): (HeadunitProfile) -> V = { get(it.dhu) }
private fun <V> dhu(set: (DhuConfig, V) -> DhuConfig): (HeadunitProfile, V) -> HeadunitProfile = { p, v -> p.copy(dhu = set(p.dhu, v)) }

private fun ProfileRows.pixels(label: String, get: (DhuConfig) -> Int?, set: (DhuConfig, Int?) -> DhuConfig, hint: String = "") =
    number(label, dhu(get), dhu(set), 0..999_999, hint)

private fun ProfileRows.option(label: String, get: (DhuConfig) -> Boolean?, set: (DhuConfig, Boolean?) -> DhuConfig) = triState(label, dhu(get), dhu(set))

private fun ProfileRows.oneOf(label: String, values: List<String>, get: (DhuConfig) -> String?, set: (DhuConfig, String?) -> DhuConfig, hint: String = "") =
    choice(label, listOf<Pair<String?, String>>(null to "not set") + values.map { it to it }, dhu(get), dhu(set), hint)

private val FOUR_NUMBERS = Regex("\\d{1,5}(,\\d{1,5}){3}")

private fun ProfileRows.insets(label: String, get: (DhuConfig) -> String?, set: (DhuConfig, String?) -> DhuConfig) = text(
    label, { get(it.dhu).orEmpty() }, { p, v -> p.copy(dhu = set(p.dhu, v.replace(" ", "").ifEmpty { null })) },
    "top,bottom,left,right in pixels, for example 0,0,40,40. Empty is the default.", "default",
    check = { if (it.isBlank() || FOUR_NUMBERS.matches(it.replace(" ", ""))) null else "Four numbers with commas between them" },
)

private val PROFILE_TABS = arrayOf<Pair<String, ProfileRows.() -> Unit>>(
    "General" to {
        heading("Profile")
        text("Name", { it.name }, { p, v -> p.copy(name = v) }, check = { if (it.isBlank()) "A profile needs a name" else null })
        text("Base .ini", { it.configPath }, { p, v -> p.copy(configPath = v) }, "Loaded first and never changed; the other pages override it. For example config/default_720p.ini, relative to the DHU folder.", "none")
        action("Import an .ini into these fields…", "Replaces the DHU options of this profile with those of a file.", ::importIni)
        heading("Connection")
        choice("Display", listOf(DisplayMode.WINDOW to "window", DisplayMode.EMBEDDED to "embedded (Docker)"), { it.display }, { p, v -> p.copy(display = v) }, "Embedded runs DHU in a container and shows it in the window of the Headunit Lab app, without sound. In a terminal, use a window.")
        choice("Transport", listOf(Transport.ADB to "adb tunnel", Transport.USB to "USB (AOA)"), { it.transport }, { p, v -> p.copy(transport = v) }, "USB needs no head unit server, but only works for phones on a cable.")
        number("Preferred host port", { it.preferredLocalPort }, { p, v -> p.copy(preferredLocalPort = v ?: 0) }, 1024..65535, "The next free port is used if it is taken.", optional = false)
        number("Device port", { it.remotePort }, { p, v -> p.copy(remotePort = v ?: 0) }, 1..65535, "Of the head unit server, normally 5277.", optional = false)
        choice("Emulator forwarding", listOf(ForwardMode.ADB_FORWARD to "adb forward", ForwardMode.EMULATOR_REDIR to "adb emu redir"), { it.forwardMode }, { p, v -> p.copy(forwardMode = v) }, "Phones always use adb forward.")
        heading("Start")
        text("DHU arguments", { it.argsTemplate }, { p, v -> p.copy(argsTemplate = v) }, "{port} {serial} {config}. {config} becomes the base .ini and the generated .ini, each with its own -c.")
        toggle("Keep DHU windows on top", { it.dhu.alwaysOnTop }, { p, v -> p.copy(dhu = p.dhu.copy(alwaysOnTop = v)) })
    },
    "Display" to {
        heading("Resolution")
        oneOf("Resolution", DhuConfig.RESOLUTIONS, { it.resolution }, { d, v -> d.copy(resolution = v) }, "Use margins for other aspect ratios.")
        pixels("DPI", { it.dpi }, { d, v -> d.copy(dpi = v) }, "Default 160")
        pixels("Real DPI", { it.realDpi }, { d, v -> d.copy(realDpi = v) }, "Default 160")
        pixels("Frame rate", { it.framerate }, { d, v -> d.copy(framerate = v) }, "Default 30")
        text("Pixel ratio", { it.dhu.pixelAspectRatio.orEmpty() }, { p, v -> p.copy(dhu = p.dhu.copy(pixelAspectRatio = v.ifEmpty { null })) }, "Default 1.0", "default")
        option("Normalize DPI", { it.normalizeDpi }, { d, v -> d.copy(normalizeDpi = v) })
        heading("Margins")
        pixels("Margin width", { it.marginWidth }, { d, v -> d.copy(marginWidth = v) })
        pixels("Margin height", { it.marginHeight }, { d, v -> d.copy(marginHeight = v) })
        insets("Margins", { it.margins }, { d, v -> d.copy(margins = v) })
        option("Crop margins from the video", { it.cropMargins }, { d, v -> d.copy(cropMargins = v) })
        heading("Content insets")
        insets("Content insets", { it.contentInsets }, { d, v -> d.copy(contentInsets = v) })
        insets("Stable content insets", { it.stableContentInsets }, { d, v -> d.copy(stableContentInsets = v) })
    },
    "Input" to {
        heading("Input mode")
        oneOf("Input mode", DhuConfig.INPUT_MODES, { it.inputMode }, { d, v -> d.copy(inputMode = v) }, "touch, rotary and hybrid set the devices for you; \"default\" uses the switches below.")
        heading("Devices")
        option("Touchscreen", { it.touch }, { d, v -> d.copy(touch = v) })
        option("Rotary controller", { it.controller }, { d, v -> d.copy(controller = v) })
        option("Touchpad", { it.touchpad }, { d, v -> d.copy(touchpad = v) })
        heading("Touchpad")
        option("Navigates the UI", { it.touchpadNavigation }, { d, v -> d.copy(touchpadNavigation = v) })
        option("Tap selects", { it.touchpadTapAsSelect }, { d, v -> d.copy(touchpadTapAsSelect = v) })
        option("Absolute touches", { it.touchpadUiAbsolute }, { d, v -> d.copy(touchpadUiAbsolute = v) })
    },
    "Windows & vehicle" to {
        heading("Extra windows")
        option("Instrument cluster", { it.instrumentCluster }, { d, v -> d.copy(instrumentCluster = v) })
        option("Navigation cluster only", { it.navCluster }, { d, v -> d.copy(navCluster = v) })
        option("Phone cluster only", { it.phoneCluster }, { d, v -> d.copy(phoneCluster = v) })
        option("Media playback status", { it.playbackStatus }, { d, v -> d.copy(playbackStatus = v) })
        heading("Main window")
        pixels("Left", { it.windowLeft }, { d, v -> d.copy(windowLeft = v) }, "In pixels")
        pixels("Top", { it.windowTop }, { d, v -> d.copy(windowTop = v) }, "In pixels")
        heading("Vehicle")
        oneOf("Driver position", DhuConfig.DRIVER_POSITIONS, { it.driverPosition }, { d, v -> d.copy(driverPosition = v) })
        several("Fuel types", DhuConfig.FUEL_TYPES, { it.dhu.fuelTypes.orEmpty() }, { p, v -> p.copy(dhu = p.dhu.copy(fuelTypes = v.ifEmpty { null })) })
        several("EV connectors", DhuConfig.EV_CONNECTORS, { it.dhu.evConnectors.orEmpty() }, { p, v -> p.copy(dhu = p.dhu.copy(evConnectors = v.ifEmpty { null })) }, "Used when the fuel types include electric.")
    },
    "Sensors" to {
        heading("Sensors")
        note { "Android Auto only accepts values (speed, fuel, location, gear…) of sensors that are on." }
        for (sensor in DhuConfig.SENSORS) toggle(
            sensor.replace('_', ' '), { sensor in it.dhu.sensors },
            { p, on -> p.copy(dhu = p.dhu.copy(sensors = if (on) p.dhu.sensors + sensor else p.dhu.sensors - sensor)) },
        )
        action("All on") { it.change(it.value.copy(dhu = it.value.dhu.copy(sensors = DhuConfig.SENSORS.toSet()))) }
        action("All off") { it.change(it.value.copy(dhu = it.value.dhu.copy(sensors = emptySet()))) }
    },
    "Advanced" to {
        heading("Raw .ini")
        rows += Field("Extra lines", "Added as they are to the generated file, for example a [display:cluster] section.", { it.dhu.extraIni.ifEmpty { "none" } }) { form ->
            form.ui.open(TextEditor(form.ui, "Extra .ini lines", form.value.dhu.extraIni) { form.change(form.value.copy(dhu = form.value.dhu.copy(extraIni = it))) })
        }
        action("Reset all DHU options") { it.change(it.value.copy(dhu = DhuConfig(alwaysOnTop = it.value.dhu.alwaysOnTop))) }
        heading("Generated .ini")
        note { DhuIni.render(it.dhu).ifBlank { "Nothing set: the defaults of DHU, or the base .ini, apply." } }
    },
)

private fun importIni(form: Form<HeadunitProfile>) = form.ui.open(Prompt(form.ui, "DHU .ini file", path = true, check = Prompt.file()) { path ->
    runCatching { DhuIni.parse(File(path).readText()) }
        .onSuccess { form.change(form.value.copy(dhu = it.copy(alwaysOnTop = form.value.dhu.alwaysOnTop))); form.ui.say("Imported ${File(path).name}") }
        .onFailure { form.ui.say("Couldn't import ${File(path).name}: ${it.message ?: it::class.simpleName}", ok = false) }
})
