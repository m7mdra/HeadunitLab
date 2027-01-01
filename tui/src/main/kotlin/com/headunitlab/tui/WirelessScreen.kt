package com.headunitlab.tui

import com.github.ajalt.mordant.input.KeyboardEvent

/** Pairs and connects phones over Wi-Fi (Android 11 and newer). */
internal class WirelessScreen(private val ui: Ui) : Screen {
    private class Found(val address: String, val name: String, val kind: String)

    override val title = "Wi-Fi debugging"
    override val keys = "enter use · p pair with… · c connect to… · r look again · esc back"
    private val cursor = Cursor()
    private var found: List<Found>? = null

    init { scan() }

    private fun scan() {
        found = null
        ui.call("discover") { answer ->
            found = answer.objects("services").map { Found(it.string("address").orEmpty(), it.string("name").orEmpty(), it.string("kind").orEmpty()) }
        }
    }

    override fun draw(area: Area) {
        var y = 0
        for (line in wrap("On the phone: Developer options → Wireless debugging → Pair device with pairing code. The phone and this computer must be on the same network.", area.width - 2)) area.put(1, y++, line, Style.DIM)
        area.put(1, ++y, "FOUND ON THE NETWORK", Style.TITLE)
        y++
        val list = found
        if (list.isNullOrEmpty()) return area.put(1, y, if (list == null) "Looking…" else "Nothing found. p and c take an address.").let {}
        val rows = area.below(y)
        cursor.visible(list.size, rows.height).forEachIndexed { i, index ->
            val style = if (index == cursor.index) Style.SELECTED else Style.PLAIN
            if (index == cursor.index) rows.fill(i, style)
            rows.put(1, i, list[index].kind, style, 9)
            rows.put(11, i, "${list[index].address}  ${list[index].name}", style)
        }
    }

    override fun onKey(key: KeyboardEvent) {
        val list = found.orEmpty()
        if (cursor.onKey(key, list.size)) return
        when (key.key) {
            "Enter" -> list.getOrNull(cursor.index)?.let { if (it.kind == "pairing") pair(it.address) else ui.call("connect", "address" to it.address) }
            "p" -> address("Pair with") { pair(it) }
            "c" -> address("Connect to") { ui.call("connect", "address" to it) }
            "r" -> scan()
            "Escape", "q" -> ui.close(this)
        }
    }

    private fun address(title: String, onDone: (String) -> Unit) =
        ui.open(Prompt(ui, title, hint = "IP address and port, for example 192.168.1.23:41235", check = { if (Regex("\\S+:\\d+").matches(it)) null else "An address looks like 192.168.1.23:41235" }, onDone = onDone))

    private fun pair(address: String) =
        ui.open(Prompt(ui, "Pairing code for $address", hint = "The six digits on the phone", check = { if (Regex("\\d{6}").matches(it)) null else "Six digits" }) { ui.call("pair", "address" to address, "code" to it) })
}
