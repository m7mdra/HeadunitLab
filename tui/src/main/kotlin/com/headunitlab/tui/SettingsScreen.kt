package com.headunitlab.tui

import com.headunitlab.control.ControlJson
import com.headunitlab.model.AppSettings
import com.headunitlab.model.ThemeMode
import kotlinx.serialization.json.JsonObject
import java.io.File

/** Opens the settings as the engine has them now. Only what was changed is sent back. */
internal fun openSettings(ui: Ui) = ui.ask("settings") { answer ->
    val saved = ControlJson.decodeFromJsonElement(AppSettings.serializer(), answer.getValue("settings"))
    ui.open(Form(
        ui, "Settings", saved,
        onSave = { value, done ->
            val before = json(saved)
            ui.call("settings", "set" to JsonObject(json(value).filter { (k, v) -> before[k] != v })) { ui.say("Settings saved"); done() }
        },
        tabs = tabs(answer),
    ))
}

private fun json(s: AppSettings) = ControlJson.encodeToJsonElement(AppSettings.serializer(), s) as JsonObject

private fun export(ui: Ui, path: String) {
    if (!File(path).exists()) return ui.call("export", "path" to path)
    ui.open(Pick(ui, "Replace ${File(path).name}?", listOf("Keep it", "Replace"), { it }, { if (it == "Replace") ui.call("export", "path" to path) }, "$path exists already."))
}

private fun tabs(answer: JsonObject): Array<Pair<String, Rows<AppSettings>.() -> Unit>> {
    val found = answer["found"] as? JsonObject ?: JsonObject(emptyMap())
    fun Rows<AppSettings>.tool(label: String, key: String, get: (AppSettings) -> String, set: (AppSettings, String) -> AppSettings) {
        val auto = found.string(key)
        text(label, get, set, "Leave it empty to use " + (auto ?: "the one that is found automatically; there is none now"), "auto: ${auto ?: "not found"}", program = true)
    }
    return arrayOf(
        "General" to {
            heading("Head units")
            toggle("Bring the DHU window to the front on start", { it.focusOnStart }, { s, v -> s.copy(focusOnStart = v) })
            toggle("Stop DHU when its device disconnects", { it.autoStopOnDisconnect }, { s, v -> s.copy(autoStopOnDisconnect = v) })
            toggle("Tile the DHU windows", { it.tileWindows }, { s, v -> s.copy(tileWindows = v) }, "Unless a profile sets a position.")
            number("Read the device list every … ms", { it.pollIntervalMs.toInt() }, { s, v -> s.copy(pollIntervalMs = v!!.toLong()) }, AppSettings.POLL_INTERVAL_MS.let { it.first.toInt()..it.last.toInt() }, "500 to 60000", optional = false)
            heading("Logcat")
            text(
                "Your app packages", { it.logcatPackages.joinToString(", ") },
                { s, v -> s.copy(logcatPackages = v.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }) },
                "Shown in the logcat together with Android Auto, for example com.example.myapp, com.example.other", "only Android Auto",
            )
            heading("Updates")
            toggle("Check for a new version once a day", { it.checkForUpdates }, { s, v -> s.copy(checkForUpdates = v) }, "Asks github.com.")
            action("Check now") { it.ui.call("checkUpdate") }
        },
        "Tools" to {
            heading("Programs")
            tool("adb", "adbPath", { it.adbPath }, { s, v -> s.copy(adbPath = v) })
            tool("Desktop head unit", "dhuPath", { it.dhuPath }, { s, v -> s.copy(dhuPath = v) })
            tool("Docker, for the embedded display", "dockerPath", { it.dockerPath }, { s, v -> s.copy(dockerPath = v) })
            heading("Screen mirroring")
            tool("scrcpy", "mirrorPath", { it.mirrorPath }, { s, v -> s.copy(mirrorPath = v) })
            text("Arguments", { it.mirrorArgsTemplate }, { s, v -> s.copy(mirrorArgsTemplate = v.ifEmpty { AppSettings.DEFAULT_MIRROR_ARGS }) }, "{serial} and {name} are filled in.")
            heading("Open Android Auto")
            text(
                "adb shell command", { it.customOpenAndroidAutoCommand }, { s, v -> s.copy(customOpenAndroidAutoCommand = v) },
                "Tried before the built-in ones, for example ${AppSettings.OPEN_ANDROID_AUTO_FALLBACK}", "automatic",
            )
        },
        "App window" to {
            heading("The window of the Headunit Lab app")
            choice("Theme", ThemeMode.entries.map { it to it.name.lowercase() }, { it.themeMode }, { s, v -> s.copy(themeMode = v) })
            toggle("Controls window next to each DHU", { it.companionWindow }, { s, v -> s.copy(companionWindow = v) })
            toggle("Move DHU with its controls window", { it.keepTogether }, { s, v -> s.copy(keepTogether = v) }, "macOS: needs the Accessibility permission.")
            toggle("Dock the window to the right when head units need room", { it.compactMainWindow }, { s, v -> s.copy(compactMainWindow = v) })
            toggle("Show the log in the window", { it.showLog }, { s, v -> s.copy(showLog = v) })
        },
        "Configuration" to {
            heading("Configuration file")
            note { answer.string("config").orEmpty() }
            note { "Loaded from: ${answer.string("configSource")}. Changes are saved to this file." }
            action("Export to a file…", "Saves all settings, profiles and devices.") { form ->
                form.ui.open(Prompt(form.ui, "Export to", "~/headunit-lab-export.json", path = true, check = { if (it.isEmpty()) "Type a file name" else null }) { export(form.ui, it) })
            }
            action("Import profiles from a file…", "Adds its profiles; yours stay as they are.") { form ->
                form.ui.open(Prompt(form.ui, "Import profiles from", path = true, check = Prompt.file()) { form.ui.call("import", "path" to it) })
            }
        },
    )
}
