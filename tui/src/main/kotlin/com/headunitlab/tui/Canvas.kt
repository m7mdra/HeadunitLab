package com.headunitlab.tui

/** The terminal's own 16 colors, so it fits light and dark themes. */
internal enum class Style(val sgr: String) {
    PLAIN(""), DIM("2"), BOLD("1"), TITLE("1;36"), ACCENT("36"), GOOD("32"), WARN("33"), BAD("31"), SELECTED("7")
}

/** One frame: a grid of cells. Text that doesn't fit is cut, and control characters never reach the terminal. */
internal class Canvas(val width: Int, val height: Int) {
    private val text = Array(height) { Array(width) { " " } }
    private val styles = Array(height) { Array(width) { Style.PLAIN } }

    val area: Area get() = Area(this, 0, 0, width, height)

    fun set(x: Int, y: Int, cell: String, style: Style) {
        // What is left of a wide character that is half overwritten becomes a space.
        if (text[y][x].isEmpty() && cell.isNotEmpty() && x > 0) text[y][x - 1] = " "
        if (x + 1 < width && text[y][x + 1].isEmpty()) text[y][x + 1] = " "
        text[y][x] = cell
        styles[y][x] = style
    }

    /** The plain text of each line. */
    fun lines(): List<String> = text.map { it.joinToString("").trimEnd() }

    /** Each line with its escape sequences; without colors only bold, dim and reverse are left. */
    fun encode(colors: Boolean): List<String> = List(height) { y ->
        buildString {
            var current: Style? = null
            for (x in 0 until width) {
                val style = styles[y][x]
                if (style != current) {
                    val sgr = if (colors) style.sgr else style.sgr.split(';').filter { it.length == 1 }.joinToString(";")
                    append("\u001b[0").append(if (sgr.isEmpty()) "" else ";$sgr").append('m')
                    current = style
                }
                append(text[y][x])
                // Terminals don't agree on the width of every character; this keeps the columns after a wide one.
                if (x + 1 < width && text[y][x + 1].isEmpty()) append("\u001b[").append(x + 3).append('G')
            }
            append("\u001b[0m")
        }
    }
}

/** A rectangle of a [Canvas] with its own coordinates. */
internal class Area(private val canvas: Canvas, private val left: Int, private val top: Int, val width: Int, val height: Int) {

    /** Writes [value] at [x], [y] and returns the column after it. What doesn't fit ends in an ellipsis. */
    fun put(x: Int, y: Int, value: String, style: Style = Style.PLAIN, max: Int = width - x): Int {
        if (y !in 0 until height) return x
        val end = minOf(width, x + max)
        val cut = cellWidth(value) > end - x && end - x > 1
        var at = x
        var i = 0
        while (i < value.length) {
            val cp = value.codePointAt(i)
            i += Character.charCount(cp)
            val w = cellWidth(cp)
            if (w == 0) continue
            if (at + w > if (cut) end - 1 else end) break
            if (at >= 0) {
                canvas.set(left + at, top + y, if (Character.isISOControl(cp)) " " else String(Character.toChars(cp)), style)
                if (w == 2) canvas.set(left + at + 1, top + y, "", style)
            }
            at += w
        }
        if (cut && at >= 0) canvas.set(left + at++, top + y, "…", style)
        return at
    }

    /** Fills a whole line, for example with a selected row. */
    fun fill(y: Int, style: Style, char: String = " ") {
        if (y in 0 until height) for (x in 0 until width) canvas.set(left + x, top + y, char, style)
    }

    fun clear() = repeat(height) { fill(it, Style.PLAIN) }

    fun part(x: Int, y: Int, width: Int, height: Int) =
        Area(canvas, left + x, top + y, width.coerceIn(0, this.width - x), height.coerceIn(0, maxOf(0, this.height - y)))

    fun below(y: Int) = part(0, y, width, height - y)

    /** Draws a frame with [title] and returns the area inside it. */
    fun box(title: String, style: Style = Style.ACCENT): Area {
        clear()
        val line = "─".repeat(maxOf(0, width - 2))
        put(0, 0, "┌$line┐", style)
        for (y in 1 until height - 1) { put(0, y, "│", style); put(width - 1, y, "│", style) }
        put(0, height - 1, "└$line┘", style)
        put(2, 0, " $title ", Style.TITLE, width - 4)
        return part(2, 1, width - 4, height - 2)
    }
}

internal fun cellWidth(text: String): Int = text.codePoints().map(::cellWidth).sum()

private fun cellWidth(cp: Int): Int = when {
    Character.getType(cp).toByte() in ZERO_WIDTH -> 0
    cp < 0x1100 -> 1
    WIDE.any { cp in it } -> 2
    else -> 1
}

private val ZERO_WIDTH = setOf(Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.FORMAT)

/** East Asian scripts and emoji take two cells. */
private val WIDE = listOf(
    0x231A..0x231B, 0x23E9..0x23EC, 0x23F0..0x23F0, 0x23F3..0x23F3, 0x25FD..0x25FE, 0x2614..0x2615, 0x2648..0x2653,
    0x267F..0x267F, 0x2693..0x2693, 0x26A1..0x26A1, 0x26AA..0x26AB, 0x26BD..0x26BE, 0x26C4..0x26C5, 0x26CE..0x26CE,
    0x26D4..0x26D4, 0x26EA..0x26EA, 0x26F2..0x26F3, 0x26F5..0x26F5, 0x26FA..0x26FA, 0x26FD..0x26FD, 0x2705..0x2705,
    0x270A..0x270B, 0x2728..0x2728, 0x274C..0x274C, 0x274E..0x274E, 0x2753..0x2755, 0x2757..0x2757, 0x2795..0x2797,
    0x27B0..0x27B0, 0x27BF..0x27BF, 0x2B1B..0x2B1C, 0x2B50..0x2B50, 0x2B55..0x2B55,
    0x1100..0x115F, 0x2E80..0xA4CF, 0xAC00..0xD7A3, 0xF900..0xFAFF, 0xFE30..0xFE6F, 0xFF00..0xFF60, 0xFFE0..0xFFE6,
    0x1F004..0x1F004, 0x1F0CF..0x1F0CF, 0x1F18E..0x1F18E, 0x1F191..0x1F19A, 0x1F200..0x1F265, 0x1F300..0x1FAFF, 0x20000..0x3FFFD,
)

/** Splits [text] into lines of at most [width] cells, at spaces where possible. */
internal fun wrap(text: String, width: Int): List<String> = if (width <= 0) text.lines() else text.lines().flatMap { line ->
    val out = mutableListOf<String>()
    var start = 0
    var used = 0
    var space = -1
    var i = 0
    while (i < line.length) {
        val cp = line.codePointAt(i)
        val w = cellWidth(cp)
        if (used + w > width && i > start) {
            if (cp == ' '.code) space = i
            // A space far to the left would waste most of the line.
            val at = space.takeIf { it > start + (i - start) / 2 } ?: i
            out += line.substring(start, at).trimEnd()
            start = at
            while (start < line.length && line[start] == ' ') start++
            i = start
            used = 0
            space = -1
            continue
        }
        if (cp == ' '.code) space = i
        used += w
        i += Character.charCount(cp)
    }
    if (start < line.length || out.isEmpty()) out += line.substring(start)
    out
}
