package com.headunitmanager.engine

import java.awt.GraphicsEnvironment

/**
 * Places DHU windows in a grid so several sessions don't stack on top of each other.
 * Slot 0 is top-left; slots fill left-to-right, then wrap to the next row (cascading when the screen is full).
 */
object WindowTiler {
    data class Size(val w: Int, val h: Int)

    fun screenSize(): Size = runCatching {
        if (GraphicsEnvironment.isHeadless()) null
        else GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds.let { Size(it.width, it.height) }
    }.getOrNull() ?: Size(1920, 1080)

    /** DHU window size estimate from a `WxH` resolution (plus title bar / borders). */
    fun windowSize(resolution: String?): Size {
        val (w, h) = resolution?.split('x')?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.size == 2 } ?: listOf(800, 480)
        return Size(w + 16, h + 40)
    }

    data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
        fun overlaps(o: Rect) = x < o.x + o.w && o.x < x + w && y < o.y + o.h && o.y < y + h
    }

    /**
     * First free spot for a window of [size] that doesn't overlap [occupied] and fits on [screen]:
     * candidates are the top-left corner and the right/bottom edges of every occupied window, scanned
     * top-to-bottom then left-to-right. Falls back to cascading when the screen is full.
     */
    fun place(size: Size, occupied: List<Rect>, screen: Size, margin: Int = 24): Pair<Int, Int> {
        val candidates = (listOf(margin to margin) + occupied.flatMap { r ->
            listOf((r.x + r.w + margin) to r.y, r.x to (r.y + r.h + margin), margin to (r.y + r.h + margin))
        }).distinct().sortedWith(compareBy({ it.second }, { it.first }))
        for ((x, y) in candidates) {
            val r = Rect(x, y, size.w, size.h)
            val fits = x + size.w <= screen.w && y + size.h <= screen.h
            if (fits && occupied.none { it.overlaps(Rect(x - margin / 2, y - margin / 2, size.w + margin, size.h + margin)) }) return x to y
        }
        val n = occupied.size
        return (margin + n * 40) to (margin + n * 40)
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
