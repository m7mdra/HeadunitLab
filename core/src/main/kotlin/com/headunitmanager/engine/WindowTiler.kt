package com.headunitmanager.engine

import java.awt.GraphicsEnvironment

/**
 * Screen placement for session windows (controls panel + DHU). Coordinates are screen points with a
 * top-left origin, the same space AWT/Compose windows and DHU's windowleft/windowtop use.
 */
object WindowTiler {
    data class Size(val w: Int, val h: Int)

    data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
        val right get() = x + w
        val bottom get() = y + h
        fun overlaps(o: Rect) = x < o.right && o.x < right && y < o.bottom && o.y < bottom
        fun contains(o: Rect) = o.x >= x && o.y >= y && o.right <= right && o.bottom <= bottom
    }

    /** Usable desktop area (excludes the macOS menu bar / Dock, Windows taskbar). */
    fun screenArea(): Rect = runCatching {
        if (GraphicsEnvironment.isHeadless()) null
        else GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds.let { Rect(it.x, it.y, it.width, it.height) }
    }.getOrNull() ?: Rect(0, 0, 1920, 1080)

    fun screenSize(): Size = screenArea().let { Size(it.w, it.h) }

    /** DHU window size estimate from a `WxH` resolution (plus title bar / borders). */
    fun windowSize(resolution: String?): Size {
        val (w, h) = resolution?.split('x')?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.size == 2 } ?: listOf(800, 480)
        return Size(w + 16, h + 40)
    }

    /**
     * First free spot inside [area] for a window of [size] that keeps [margin] away from every rect in
     * [occupied], or null if there is none. Candidates: the area's top-left corner and positions right of,
     * left of and below each occupied rect; scanned top-to-bottom, then left-to-right.
     */
    fun tryPlace(size: Size, occupied: List<Rect>, area: Rect, margin: Int = 24): Pair<Int, Int>? {
        val left = area.x + margin
        val top = area.y + margin
        val candidates = (listOf(left to top) + occupied.flatMap { r ->
            listOf(
                (r.right + margin) to r.y,
                (r.x - size.w - margin) to r.y,
                r.x to (r.bottom + margin),
                left to (r.bottom + margin),
                (r.right + margin) to top,
                (r.x - size.w - margin) to top,
            )
        }).distinct().sortedWith(compareBy({ it.second }, { it.first }))
        val inner = Rect(area.x + margin, area.y + margin, area.w - 2 * margin, area.h - 2 * margin)
        for ((x, y) in candidates) {
            val r = Rect(x, y, size.w, size.h)
            if (!inner.contains(r)) continue
            val padded = Rect(x - margin / 2, y - margin / 2, size.w + margin, size.h + margin)
            if (occupied.none { it.overlaps(padded) }) return x to y
        }
        return null
    }

    /** Like [tryPlace], cascading from the top-left when nothing is free. */
    fun place(size: Size, occupied: List<Rect>, area: Rect, margin: Int = 24): Pair<Int, Int> =
        tryPlace(size, occupied, area, margin)
            ?: (area.x + margin + occupied.size * 40) to (area.y + margin + occupied.size * 40)

    fun place(size: Size, occupied: List<Rect>, screen: Size, margin: Int = 24): Pair<Int, Int> =
        place(size, occupied, Rect(0, 0, screen.w, screen.h), margin)

    /** Result of planning a new session: where the pair goes, and a new main-window rect if it must move. */
    data class Plan(val x: Int, val y: Int, val newMainWindow: Rect?)

    /**
     * Places a session pair around existing [sessions] and the [mainWindow]. If there's no room and
     * [allowCompact] is set, docks the main window as a [compactWidth]-wide column on the right edge
     * of the screen and places the pair in the space that frees. Cascades as a last resort.
     */
    fun plan(
        size: Size,
        sessions: List<Rect>,
        mainWindow: Rect?,
        area: Rect,
        allowCompact: Boolean,
        compactWidth: Int = 440,
        margin: Int = 24,
    ): Plan {
        tryPlace(size, sessions + listOfNotNull(mainWindow), area, margin)?.let { return Plan(it.first, it.second, null) }
        if (mainWindow != null && allowCompact) {
            val compact = Rect(area.right - compactWidth - margin, area.y + margin, compactWidth, area.h - 2 * margin)
            if (compact != mainWindow) {
                tryPlace(size, sessions + compact, area, margin)?.let { return Plan(it.first, it.second, compact) }
            }
        }
        // Nothing fits (e.g. a 720p DHU + controls is wider than a laptop screen): still dock the main window
        // so it covers as little as possible, and cascade the pair from the top-left.
        val (x, y) = place(size, sessions, area, margin)
        val dock = if (mainWindow != null && allowCompact) Rect(area.right - compactWidth - margin, area.y + margin, compactWidth, area.h - 2 * margin) else null
        return Plan(x, y, dock?.takeIf { it != mainWindow && mainWindow!!.overlaps(Rect(x, y, size.w, size.h)) })
    }

    fun position(slot: Int, window: Size, screen: Size, margin: Int = 24): Pair<Int, Int> {
        val cols = ((screen.w - margin) / (window.w + margin)).coerceAtLeast(1)
        val rows = ((screen.h - margin) / (window.h + margin)).coerceAtLeast(1)
        val perScreen = cols * rows
        val page = slot / perScreen
        val i = slot % perScreen
        val x = margin + (i % cols) * (window.w + margin) + page * 40
        val y = margin + (i / cols) * (window.h + margin) + page * 40
        return x to y
    }
}
