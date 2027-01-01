package com.headunitlab.tui

import com.github.ajalt.mordant.input.KeyboardEvent
import java.io.File

/** The selected line of a list and the part of it that is visible. */
internal class Cursor {
    var index = 0
        private set
    private var top = 0

    /** Moves for a key, if it is one that moves. */
    fun onKey(key: KeyboardEvent, size: Int, page: Int = 10): Boolean {
        val to = when (key.key) {
            "ArrowUp" -> index - 1
            "ArrowDown" -> index + 1
            "PageUp" -> index - page
            "PageDown" -> index + page
            "Home" -> 0
            "End" -> size - 1
            else -> return false
        }
        move(to, size)
        return true
    }

    fun move(to: Int, size: Int) { index = to.coerceIn(0, maxOf(0, size - 1)) }

    /** The lines that fit in [height], with the selected one among them. */
    fun visible(size: Int, height: Int): IntRange {
        move(index, size)
        if (index < top) top = index
        if (index >= top + height) top = index - height + 1
        top = top.coerceIn(0, maxOf(0, size - height))
        return top until minOf(size, top + height)
    }
}

/** A list to choose from. With [stay] it stays open, to choose again and again. */
internal open class Pick<T>(
    private val ui: Ui,
    override val title: String,
    private val options: List<T>,
    private val label: (T) -> String,
    private val onPick: (T) -> Unit,
    private val text: String = "",
    private val stay: Boolean = false,
    initial: Int = 0,
) : Screen {
    private val cursor = Cursor().apply { move(initial, options.size) }
    override val keys = "↑↓ select · enter choose · esc ${if (stay) "close" else "cancel"}"

    override fun size(width: Int, height: Int): Pair<Int, Int> {
        val w = maxOf(options.maxOf { cellWidth(label(it)) }, cellWidth(title), minOf(cellWidth(text), 60)) + 6
        return w to options.size + textLines(minOf(w, width) - 4).size
    }

    private fun textLines(width: Int) = if (text.isEmpty()) emptyList() else wrap(text, width) + ""

    override fun draw(area: Area) {
        val lines = textLines(area.width)
        lines.forEachIndexed { y, line -> area.put(0, y, line) }
        val list = area.below(lines.size)
        cursor.visible(options.size, list.height).forEachIndexed { y, i ->
            if (i == cursor.index) list.fill(y, Style.SELECTED)
            list.put(1, y, label(options[i]), if (i == cursor.index) Style.SELECTED else Style.PLAIN)
        }
    }

    override fun onKey(key: KeyboardEvent) {
        when {
            cursor.onKey(key, options.size) -> {}
            key.key == "Enter" -> { if (!stay) ui.close(this); onPick(options[cursor.index]) }
            key.key == "Escape" -> cancel()
        }
    }

    open fun cancel() = ui.close(this)
}

/** Several of [options] at once. */
internal class PickSeveral(
    private val ui: Ui,
    override val title: String,
    private val options: List<String>,
    chosen: Collection<String>,
    private val onDone: (List<String>) -> Unit,
) : Screen {
    private val chosen = chosen.toMutableSet()
    private val cursor = Cursor()
    override val keys = "↑↓ select · space on/off · a all · n none · enter done · esc cancel"

    override fun size(width: Int, height: Int) = options.maxOf { it.length } + 12 to options.size

    override fun draw(area: Area) = cursor.visible(options.size, area.height).forEachIndexed { y, i ->
        val style = if (i == cursor.index) Style.SELECTED else Style.PLAIN
        if (i == cursor.index) area.fill(y, style)
        area.put(1, y, (if (options[i] in chosen) "[x] " else "[ ] ") + options[i].replace('_', ' '), style)
    }

    override fun onKey(key: KeyboardEvent) {
        if (cursor.onKey(key, options.size)) return
        when (key.key) {
            " " -> options[cursor.index].let { if (!chosen.remove(it)) chosen += it }
            "a" -> chosen += options
            "n" -> chosen.clear()
            "Enter" -> { ui.close(this); onDone(options.filter { it in chosen }) }
            "Escape" -> ui.close(this)
        }
    }
}

/** One line of text that can be edited. */
internal class TextLine(text: String = "") {
    var text = text
        private set
    var at = text.length
        private set

    fun set(value: String) { text = value; at = value.length }

    fun onKey(key: KeyboardEvent): Boolean {
        // Windows reports AltGr, which types characters like @ and {, as both.
        val ctrl = key.ctrl && !key.alt
        when {
            key.key == "ArrowLeft" -> if (at > 0) at = text.offsetByCodePoints(at, -1)
            key.key == "ArrowRight" -> if (at < text.length) at = text.offsetByCodePoints(at, 1)
            key.key == "Home" || ctrl && key.key == "a" -> at = 0
            key.key == "End" || ctrl && key.key == "e" -> at = text.length
            key.key == "Backspace" -> if (at > 0) { val from = text.offsetByCodePoints(at, -1); text = text.removeRange(from, at); at = from }
            key.key == "Delete" -> if (at < text.length) text = text.removeRange(at, text.offsetByCodePoints(at, 1))
            ctrl && key.key == "u" -> { text = text.substring(at); at = 0 }
            key.ctrl != key.alt || key.key.codePointCount(0, key.key.length) != 1 -> return false
            else -> { text = text.substring(0, at) + key.key + text.substring(at); at += key.key.length }
        }
        return true
    }

    /** Draws the line, scrolled so that the cursor is visible. */
    fun draw(area: Area, y: Int, focused: Boolean = true) {
        var from = 0
        while (cellWidth(text.substring(from, at)) >= area.width) from = text.offsetByCodePoints(from, 1)
        area.put(0, y, text.substring(from))
        if (!focused) return
        val under = if (at < text.length) String(Character.toChars(text.codePointAt(at))) else " "
        area.put(cellWidth(text.substring(from, at)), y, under, Style.SELECTED)
    }
}

/** Asks for a text. [check] returns what is wrong with it, if anything; with [path] the tab key completes file names. */
internal class Prompt(
    private val ui: Ui,
    override val title: String,
    initial: String = "",
    private val hint: String = "",
    private val path: Boolean = false,
    private val check: (String) -> String? = { null },
    /** Also takes the name of a program on the PATH. */
    private val command: Boolean = false,
    private val onDone: (String) -> Unit,
) : Screen {
    override val typing get() = true
    private val line = TextLine(initial)
    private var problem: String? = null
    override val keys = "enter ok · esc cancel · ctrl+u clear" + if (path) " · tab complete" else ""

    override fun size(width: Int, height: Int): Pair<Int, Int> =
        (if (path) width - 4 else 64) to 3 + wrap(hint, minOf(64, width) - 4).size

    override fun draw(area: Area) {
        line.draw(area, 0)
        problem?.let { area.put(0, 1, it, Style.BAD) }
        wrap(hint, area.width).forEachIndexed { i, text -> area.put(0, 2 + i, text, Style.DIM) }
    }

    override fun onKey(key: KeyboardEvent) {
        problem = null
        when (key.key) {
            "Escape" -> ui.close(this)
            "Tab" -> if (path) line.set(completePath(line.text))
            "Enter" -> {
                val value = if (path && !(command && isName(line.text))) expandPath(line.text) else line.text.trim()
                problem = check(value)
                if (problem == null) { ui.close(this); onDone(value) }
            }
            else -> line.onKey(key)
        }
    }

    companion object {
        /** An existing file, whose name ends with one of [endings] if there are any. */
        fun file(vararg endings: String): (String) -> String? = { path ->
            if (!File(path).isFile) "No such file" else if (endings.isNotEmpty() && endings.none { path.endsWith(it, ignoreCase = true) }) "Not a ${endings.joinToString(" or ")} file" else null
        }

        fun number(range: IntRange): (String) -> String? = { if (it.toIntOrNull() in range) null else "A number from ${range.first} to ${range.last}" }
    }
}

private val home: String get() = System.getProperty("user.home")

private fun isSeparator(c: Char) = c == '/' || c == File.separatorChar

/** Whether [text] is a plain name, like `scrcpy`, and no path. */
private fun isName(text: String) = text.none(::isSeparator) && !text.trim().startsWith("~")

/** Turns what was typed or dropped into the terminal into an absolute path; the engine has another working folder. */
internal fun expandPath(text: String): String {
    val path = text.trim().removeSurrounding("'").removeSurrounding("\"").replace("\\ ", " ")
    if (path.isEmpty()) return ""
    return File(if (path == "~" || path.startsWith("~/")) home + path.drop(1) else path).absolutePath
}

/** Adds what all matching file names have in common. */
internal fun completePath(text: String): String {
    val folder = text.substring(0, text.indexOfLast(::isSeparator) + 1)
    val names = File(expandPath(folder.ifEmpty { "." })).listFiles().orEmpty()
        .filter { it.name.startsWith(text.drop(folder.length)) && (!it.isHidden || text.drop(folder.length).startsWith(".")) }
    val common = names.map { it.name }.reduceOrNull { a, b -> a.commonPrefixWith(b) } ?: return text
    return folder + common + if (names.singleOrNull()?.isDirectory == true) "/" else ""
}

/** A text to read. */
internal class TextScreen(private val ui: Ui, override val title: String, private val text: String) : Screen {
    private var top = 0
    override val keys = "↑↓ scroll · esc back"

    override fun draw(area: Area) {
        val lines = text.lines().flatMap { wrap(it, area.width - 2) }
        top = top.coerceIn(0, maxOf(0, lines.size - area.height))
        lines.drop(top).take(area.height).forEachIndexed { y, line ->
            area.put(1, y, line, if (line.isNotEmpty() && line == line.uppercase() && line.any(Char::isLetter)) Style.TITLE else Style.PLAIN)
        }
    }

    override fun onKey(key: KeyboardEvent) {
        when (key.key) {
            "ArrowUp" -> top--
            "ArrowDown" -> top++
            "PageUp" -> top -= 10
            "PageDown" -> top += 10
            "Home" -> top = 0
            "Escape", "q", "?" -> ui.close(this)
        }
    }
}

/** Asks for a text of several lines. */
internal class TextEditor(private val ui: Ui, override val title: String, initial: String, private val onDone: (String) -> Unit) : Screen {
    private val lines = initial.lines().map(::TextLine).toMutableList()
    private val cursor = Cursor()
    private val before = text()
    override val typing get() = true
    override val keys = "ctrl+s done · esc cancel"

    private fun text() = lines.joinToString("\n") { it.text }.trimEnd()

    override fun size(width: Int, height: Int) = width - 4 to height - 4

    override fun draw(area: Area) = cursor.visible(lines.size, area.height).forEachIndexed { y, i -> lines[i].draw(area, y, focused = i == cursor.index) }

    override fun onKey(key: KeyboardEvent) {
        val line = lines[cursor.index]
        when {
            key.ctrl && !key.alt && key.key == "s" -> { ui.close(this); onDone(text()) }
            key.key == "Escape" -> if (text() == before) ui.close(this) else ui.open(
                Pick(ui, "Drop the changes to this text?", listOf("Keep editing", "Drop"), { it }, { if (it == "Drop") ui.close(this) }),
            )
            key.key == "Enter" -> {
                val rest = line.text.substring(line.at)
                line.set(line.text.substring(0, line.at))
                lines.add(cursor.index + 1, TextLine(rest).apply { onKey(KeyboardEvent("Home")) })
                cursor.move(cursor.index + 1, lines.size)
            }
            key.key == "Backspace" && line.at == 0 -> if (cursor.index > 0) {
                val before = lines[cursor.index - 1]
                val joint = before.text.length
                before.set(before.text + line.text)
                repeat(before.text.codePointCount(joint, before.text.length)) { before.onKey(KeyboardEvent("ArrowLeft")) }
                lines.removeAt(cursor.index)
                cursor.move(cursor.index - 1, lines.size)
            }
            key.key != "Home" && key.key != "End" && cursor.onKey(key, lines.size) -> {}
            else -> line.onKey(key)
        }
    }
}
