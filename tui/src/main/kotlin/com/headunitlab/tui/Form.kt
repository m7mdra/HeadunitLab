package com.headunitlab.tui

import com.github.ajalt.mordant.input.KeyboardEvent

/** A line of a form over an immutable value [T]. */
internal sealed interface Row<T>

internal class Heading<T>(val text: String) : Row<T>

internal class Note<T>(val text: (T) -> String) : Row<T>

/** [step] is what the left and right keys (and space) do, [open] what enter does. */
internal class Field<T>(
    val label: String,
    val hint: String = "",
    val show: (T) -> String,
    val step: ((T, Int) -> T)? = null,
    val open: (Form<T>) -> Unit,
) : Row<T>

/** Builds the rows of a tab. Every `set` returns a changed copy of the value. */
internal class Rows<T> {
    val rows = mutableListOf<Row<T>>()

    fun heading(text: String) { rows += Heading(text) }
    fun note(text: (T) -> String) { rows += Note(text) }

    fun action(label: String, hint: String = "", run: (Form<T>) -> Unit) { rows += Field(label, hint, { "" }, null, run) }

    fun text(label: String, get: (T) -> String, set: (T, String) -> T, hint: String = "", empty: String = "", program: Boolean = false, check: (String) -> String? = { null }) {
        rows += Field(label, hint, { get(it).ifEmpty { empty } }) { form ->
            form.ui.open(Prompt(form.ui, label, get(form.value), hint, program, check, command = program) { form.change(set(form.value, it)) })
        }
    }

    /** An empty answer is null, "not set". */
    fun number(label: String, get: (T) -> Int?, set: (T, Int?) -> T, range: IntRange, hint: String = "", optional: Boolean = true) =
        text(label, { get(it)?.toString().orEmpty() }, { v, s -> set(v, s.toIntOrNull()) }, hint, "default", check = { if (optional && it.isEmpty()) null else Prompt.number(range)(it) })

    fun <V> choice(label: String, options: List<Pair<V, String>>, get: (T) -> V, set: (T, V) -> T, hint: String = "") {
        fun index(value: T) = options.indexOfFirst { it.first == get(value) }
        rows += Field(
            label, hint,
            show = { v -> options.getOrNull(index(v))?.second ?: get(v).toString() },
            step = { v, by -> set(v, options[Math.floorMod(index(v) + by, options.size)].first) },
        ) { form ->
            form.ui.open(Pick(form.ui, label, options, { it.second }, { form.change(set(form.value, it.first)) }, initial = index(form.value)))
        }
    }

    fun toggle(label: String, get: (T) -> Boolean, set: (T, Boolean) -> T, hint: String = "") {
        rows += Field(label, hint, { if (get(it)) "on" else "off" }, { v, _ -> set(v, !get(v)) }) { it.change(set(it.value, !get(it.value))) }
    }

    /** "default" leaves the option out. */
    fun triState(label: String, get: (T) -> Boolean?, set: (T, Boolean?) -> T) =
        choice(label, listOf(null to "default", true to "on", false to "off"), get, set)

    fun several(label: String, options: List<String>, get: (T) -> Collection<String>, set: (T, List<String>) -> T, hint: String = "") {
        rows += Field(label, hint, { get(it).joinToString(", ").replace('_', ' ').ifEmpty { "none" } }) { form ->
            form.ui.open(PickSeveral(form.ui, label, options, get(form.value)) { form.change(set(form.value, it)) })
        }
    }
}

/** Edits a [value] on one or more tabs and hands it to [onSave]. */
internal class Form<T>(
    val ui: Ui,
    override val title: String,
    private val saved: T,
    private val isNew: Boolean = false,
    private val problem: (T) -> String? = { null },
    private val onChange: (T) -> Unit = {},
    private val footer: () -> String = { "" },
    private val onSave: (T, done: () -> Unit) -> Unit,
    private vararg val tabs: Pair<String, Rows<T>.() -> Unit>,
) : Screen {
    var value = saved
        private set
    private var tab = 0
    private val cursors = tabs.map { Cursor() }
    override val keys: String get() = "↑↓ field · ←→ change · enter edit · ${if (tabs.size > 1) "tab next page · " else ""}s save · esc back"

    init { onChange(value) }

    fun change(to: T) { value = to; onChange(to) }

    private fun rows() = Rows<T>().apply(tabs[tab].second).rows

    override fun draw(area: Area) {
        var x = 1
        if (tabs.size > 1) tabs.forEachIndexed { i, (name, _) ->
            x = area.put(x, 0, " $name ", if (i == tab) Style.SELECTED else Style.DIM) + 1
        }
        if (value != saved || isNew) area.put(area.width - 9, 0, "unsaved", Style.WARN)

        val rows = rows()
        val fields = rows.filterIsInstance<Field<T>>()
        val cursor = cursors[tab]
        cursor.move(cursor.index, fields.size)
        val current = fields[cursor.index]
        // The lines of the whole tab, of which the part around the selected field is shown.
        val lines = rows.flatMap { row ->
            when (row) {
                is Heading -> listOf(row to "", row to row.text)
                is Note -> wrap(row.text(value), area.width - 4).map { row to it }
                is Field -> listOf(row to row.label)
            }
        }
        val below = wrap(current.hint, area.width - 4).filter { it.isNotEmpty() } + wrap(footer(), area.width - 4).filter { it.isNotEmpty() }.take(3)
        val body = area.part(0, 1, area.width, area.height - 1 - below.size - 1)
        val at = lines.indexOfFirst { it.first === current }
        val top = (at - body.height / 2).coerceIn(0, maxOf(0, lines.size - body.height))
        val labelWidth = minOf(fields.maxOf { cellWidth(it.label) } + 3, area.width * 3 / 5)
        lines.drop(top).take(body.height).forEachIndexed { y, (row, text) ->
            when (row) {
                is Heading -> body.put(1, y, text.uppercase(), Style.TITLE)
                is Note -> body.put(2, y, text, Style.DIM)
                is Field -> {
                    val style = if (row === current) Style.SELECTED else Style.PLAIN
                    if (row === current) body.fill(y, style)
                    body.put(2, y, text, style, labelWidth - 1)
                    val shown = row.show(value).replace('\n', ' ')
                    body.put(2 + labelWidth, y, if (row.step != null && row === current) "‹ $shown ›" else shown, if (row === current) style else Style.ACCENT)
                }
            }
        }
        below.forEachIndexed { i, text -> area.put(2, area.height - below.size + i, text, Style.DIM) }
    }

    override fun onKey(key: KeyboardEvent) {
        val fields = rows().filterIsInstance<Field<T>>()
        val cursor = cursors[tab]
        if (cursor.onKey(key, fields.size)) return
        val field = fields[cursor.index]
        when (key.key) {
            "ArrowLeft" -> field.step?.let { change(it(value, -1)) }
            "ArrowRight", " " -> field.step?.let { change(it(value, 1)) }
            "Enter" -> field.open(this)
            "Tab" -> tab = Math.floorMod(tab + if (key.shift) -1 else 1, tabs.size)
            "s" -> save()
            "Escape" -> if (value == saved && !isNew) ui.close(this) else ui.open(
                Pick(ui, "Unsaved changes", listOf("Save", "Discard", "Keep editing"), { it }, {
                    if (it == "Save") save() else if (it == "Discard") ui.close(this)
                }),
            )
        }
    }

    private fun save() {
        problem(value)?.let { return ui.say(it, ok = false) }
        onSave(value) { ui.close(this) }
    }
}
