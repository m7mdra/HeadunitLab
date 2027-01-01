package com.headunitlab.tui

import com.github.ajalt.mordant.input.KeyboardEvent
import com.github.ajalt.mordant.input.enterRawMode
import com.github.ajalt.mordant.rendering.AnsiLevel
import com.github.ajalt.mordant.terminal.Terminal
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds

/**
 * Shows the terminal interface for [engine] until the user quits. Needs an interactive terminal. [canUpdate] tells
 * whether `hlab update` works here.
 */
fun runTui(engine: Engine, version: String, canUpdate: Boolean) {
    if (!engine.call("help").keys.containsAll(Ui.REQUIRED)) throw EngineTooOld()
    val terminal = Terminal()
    if (!terminal.terminalInfo.interactive) throw EngineException("This needs an interactive terminal")

    val workers = Executors.newCachedThreadPool { Thread(it, "tui").apply { isDaemon = true } }
    val ui = Ui(engine, version, canUpdate) { workers.execute(it) }
    val due = Semaphore(0)
    ui.wake = { due.release() }
    workers.execute {
        while (!ui.closed) {
            ui.poll()
            due.tryAcquire(POLL_MS, TimeUnit.MILLISECONDS)
            due.drainPermits()
        }
    }
    FullScreen(terminal).use { screen ->
        while (!ui.closed) {
            ui.settle()
            val size = terminal.updateSize()
            if (ui.dirty || screen.display.hasOtherSize(size.width, size.height)) screen.display.show(ui.draw(size.width, size.height))
            screen.readKey()?.let(ui::onKey)
        }
    }
    workers.shutdown()
}

private const val POLL_MS = 700L

/** Takes over the terminal. It is given back as it was on [close], and also when the program is ended from outside. */
private class FullScreen(terminal: Terminal) : AutoCloseable {
    private val console = WindowsConsole.open()
    private val keys = terminal.enterRawMode()
    val display = Display(colors = terminal.terminalInfo.ansiLevel != AnsiLevel.NONE)
    private val restored = AtomicBoolean()
    /** A terminal that has stopped reading must not keep the program from ending. */
    private val atExit = Thread { thread(isDaemon = true, block = ::restore).join(1_000) }.also(Runtime.getRuntime()::addShutdownHook)

    /** The next key, or null after a moment without one. */
    fun readKey(): KeyboardEvent? = try {
        keys.readKeyOrNull(50.milliseconds)
    } catch (e: RuntimeException) {
        // What Mordant does on Windows when no key comes.
        if (e.message?.startsWith("Timeout") == true) null else throw e
    }

    private fun restore() {
        if (!restored.getAndSet(true)) listOfNotNull(display, keys, console).forEach { runCatching { it.close() } }
    }

    override fun close() {
        restore()
        runCatching { Runtime.getRuntime().removeShutdownHook(atExit) }
    }
}

/** The alternate screen of the terminal. Only lines that changed are written, and nothing after [close]. */
private class Display(private val colors: Boolean) : AutoCloseable {
    private val out = FileOutputStream(FileDescriptor.out)
    private var shown: Canvas? = null
    private var lines = emptyList<String>()
    private var closed = false

    init { write("\u001b[?1049h\u001b[?7l\u001b[?25l") }

    fun hasOtherSize(width: Int, height: Int) = shown?.let { it.width != width || it.height != height } ?: true

    @Synchronized
    fun show(canvas: Canvas) {
        if (closed) return
        val new = canvas.encode(colors)
        val resized = hasOtherSize(canvas.width, canvas.height)
        write(buildString {
            if (resized) append("\u001b[0m\u001b[2J")
            new.forEachIndexed { y, line -> if (resized || lines[y] != line) append("\u001b[").append(y + 1).append(";1H").append(line) }
        })
        shown = canvas
        lines = new
    }

    private fun write(text: String) { out.write(text.toByteArray()); out.flush() }

    @Synchronized
    override fun close() {
        closed = true
        write("\u001b[0m\u001b[?7h\u001b[?25h\u001b[?1049l")
    }
}
