package com.headunitlab.tui

import com.github.ajalt.mordant.input.KeyboardEvent
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CanvasTest {
    @Test
    fun textIsCutAtTheEdgeAndNeverLeavesItsArea() {
        val canvas = Canvas(6, 2)
        canvas.area.part(1, 0, 3, 1).apply { put(0, 0, "abcdef"); put(0, 1, "below") }
        assertEquals(listOf(" ab…", ""), canvas.lines())
    }

    @Test
    fun wideAndCombiningCharactersKeepTheirColumns() {
        val canvas = Canvas(6, 1)
        val end = canvas.area.put(0, 0, "日é本x")
        assertEquals(6, cellWidth("日é本x"))
        assertEquals(6, end)
        assertEquals("日…", Canvas(3, 1).apply { area.put(0, 0, "日本") }.lines().single(), "half a character isn't drawn")
    }

    @Test
    fun aLogCannotControlTheTerminal() {
        val canvas = Canvas(20, 1)
        canvas.area.put(0, 0, "a\u001b[2Jb\u0007\tc")
        assertEquals("a [2Jb  c", canvas.lines().single())
        assertTrue("\u001b[2J" !in canvas.encode(colors = true).single())
    }

    @Test
    fun withoutColorsOnlyBoldDimAndReverseAreLeft() {
        val canvas = Canvas(3, 1).apply { area.put(0, 0, "a", Style.TITLE); area.put(1, 0, "b", Style.BAD); area.put(2, 0, "c", Style.SELECTED) }
        assertEquals("\u001b[0;1;36ma\u001b[0;31mb\u001b[0;7mc\u001b[0m", canvas.encode(colors = true).single())
        assertEquals("\u001b[0;1ma\u001b[0mb\u001b[0;7mc\u001b[0m", canvas.encode(colors = false).single())
    }

    @Test
    fun wrapsAtSpacesAndCutsLongWords() {
        assertEquals(listOf("one two", "three"), wrap("one two three", 8))
        assertEquals(listOf("abcd", "efgh", "ij"), wrap("abcdefghij", 4))
        assertEquals(listOf("a", "", "b"), wrap("a\n\nb", 4))
        assertEquals(listOf("one two"), wrap("one two", 7))
        assertEquals(listOf("one", "two"), wrap("one   two", 4))
        assertEquals(listOf("日本", "語"), wrap("日本語", 5))
        assertEquals(listOf(""), wrap("", 5))
    }

    @Test
    fun aVeryLongLineIsWrappedAtOnce() {
        val line = "0123456789".repeat(20_000)
        val start = System.nanoTime()
        assertEquals(2_000, wrap(line, 100).size)
        assertTrue(System.nanoTime() - start < 1_000_000_000)
    }

    @Test
    fun halfOfAWideCharacterBecomesASpace() {
        fun over(x: Int, text: String) = Canvas(6, 1).apply { area.put(0, 0, "日本語"); area.put(x, 0, text) }.lines().single()
        assertEquals(" x本語", over(1, "x"))
        assertEquals("x 本語", over(0, "x"))
        assertEquals(" 一 語", over(1, "一"))
    }

    @Test
    fun commonEmojiTakeTwoCells() {
        assertEquals(7, cellWidth("⚡✅❌a"))
        val line = Canvas(5, 1).apply { area.put(0, 0, "⚡ab") }.encode(colors = false).single()
        assertTrue("⚡\u001b[3Gab" in line, "what follows is put in its column, whatever the terminal thinks")
    }

    @Test
    fun aLineOfTextIsEditedAtTheCursor() {
        val line = TextLine("ab😀")
        fun press(vararg keys: String) = keys.forEach { line.onKey(if (it == "ctrl+u") KeyboardEvent("u", ctrl = true) else KeyboardEvent(it)) }
        press("Backspace", "c"); assertEquals("abc", line.text)
        press("Home", "x", "ArrowRight", "Delete"); assertEquals("xac", line.text)
        press("ArrowLeft", "ctrl+u"); assertEquals("ac", line.text)
        press("F5", "ArrowUp"); assertEquals("ac", line.text)
        line.onKey(KeyboardEvent("@", ctrl = true, alt = true)); assertEquals("@ac", line.text, "AltGr on Windows")
        line.onKey(KeyboardEvent("x", alt = true)); assertEquals("@ac", line.text)
    }

    @Test
    fun pathsAreCompletedAndMadeAbsolute() {
        val dir = Files.createTempDirectory("tui").toFile()
        for (name in listOf("route-a.gpx", "route-b.gpx", ".hidden")) File(dir, name).writeText("")
        File(dir, "sub").mkdirs()
        assertEquals("$dir/route-", completePath("$dir/r"))
        assertEquals("$dir/route-a.gpx", completePath("$dir/route-a"))
        assertEquals("$dir/sub/", completePath("$dir/s"))
        assertEquals("$dir/x", completePath("$dir/x"))
        assertEquals(System.getProperty("user.home") + "/a b.gpx", expandPath(" ~/a\\ b.gpx "))
        assertEquals(File("here.gpx").absolutePath, expandPath("'here.gpx'"))
        assertEquals(null, Prompt.file(".gpx")("$dir/route-a.gpx"))
        assertEquals("Not a .apk file", Prompt.file(".apk")("$dir/route-a.gpx"))
    }
}
