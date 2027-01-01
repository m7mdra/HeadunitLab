package com.headunitlab.tui

import com.github.ajalt.mordant.terminal.Terminal
import com.headunitlab.platform.Os
import com.headunitlab.platform.currentOs
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference

/** Makes the Windows console show UTF-8 and follow escape sequences until [close]. */
class WindowsConsole private constructor() : AutoCloseable {
    @Suppress("FunctionName")
    private interface Kernel32 : Library {
        fun GetStdHandle(which: Int): Pointer
        fun GetConsoleMode(handle: Pointer, mode: IntByReference): Boolean
        fun SetConsoleMode(handle: Pointer, mode: Int): Boolean
        fun GetConsoleOutputCP(): Int
        fun SetConsoleOutputCP(codePage: Int): Boolean
    }

    private val kernel = Native.load("kernel32", Kernel32::class.java)
    private val output = kernel.GetStdHandle(STD_OUTPUT_HANDLE)
    private val mode = IntByReference().also { kernel.GetConsoleMode(output, it) }.value
    private val codePage = kernel.GetConsoleOutputCP()

    init {
        kernel.SetConsoleOutputCP(UTF_8)
        kernel.SetConsoleMode(output, mode or ENABLE_PROCESSED_OUTPUT or ENABLE_VIRTUAL_TERMINAL_PROCESSING)
    }

    override fun close() {
        kernel.SetConsoleMode(output, mode)
        kernel.SetConsoleOutputCP(codePage)
    }

    companion object {
        private const val STD_OUTPUT_HANDLE = -11
        private const val UTF_8 = 65001
        private const val ENABLE_PROCESSED_OUTPUT = 1
        private const val ENABLE_VIRTUAL_TERMINAL_PROCESSING = 4

        /** Null on other systems, and where native code can't be loaded: that only costs the special characters. */
        fun open(): WindowsConsole? = if (currentOs != Os.WINDOWS) null else runCatching {
            Terminal().terminalInfo // Mordant only copes with a failure to load JNA if it is the first to try
            WindowsConsole()
        }.getOrNull()
    }
}
